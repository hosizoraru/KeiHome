#!/usr/bin/env python3
"""Generate optional local APK assets from the inspected, user-owned ColorOS inputs.

Run with: uv run --with pillow --with resvg-py python scripts/prepare-coloros-builtins.py
OEM artwork and generated assets stay under ignored .artifacts/.
"""
import importlib.util
import io
import json
import os
from pathlib import Path
import re
import sys
import tempfile

import resvg_py
from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("coloros_import", ROOT / "scripts/import-coloros-icons.py")
module = importlib.util.module_from_spec(spec)
sys.modules[spec.name] = module
spec.loader.exec_module(module)


MAX_RUNTIME_FALLBACK_ENTRIES = 4500
V1_20261208_SOURCE_FINGERPRINT = "2b2f640deebde56601a9a672c41934c94394464fc8ad10bc2eaee91aea9c75cc"
V1_20261208_LEGACY_IDS = {
    "coloros-classic-art-off": "ecee2e6a18ef5f8b560957c53f264e9e3871fef8dfc5fb1b3f74fa64c0553d71",
    "coloros-classic-art-on": "eb88d7dbe3af24af8ea7833fe68ef4c8ac0b577f47d69f2babab9e84f222035a",
    "coloros-daylight-art-off": "b55b9f31b3baf0588df44375d5fbbc61f01e09c2638ce4b79f6f535a1c1a5470",
    "coloros-daylight-art-on": "58e1f64d849cd9a77f041f7ebfa0c1dfbb9801b6708b147c06e8267de78321ef",
    "coloros-material-art-off": "63d2cbd8e7d38a1271ca504944c3c124c05653e57e0680e5b8db89f70d085443",
    "coloros-material-art-on": "ef532a005431e5e898d33eb639310a8941255b187f23c0daad37352c3527fb80",
    "coloros-nightshadow-art-off": "357c005b94e4dd739de85be902e30483b4252317a7e94e3ecf1ed7d8977372e9",
    "coloros-nightshadow-art-on": "81b019d20f019bda1012955f047d6e4f898ec13914174ec1fa954b0bbe89fc7c",
    "coloros-pebble-art-off": "73de70677023adc7ec2d773f14ba4b983c85ba55280ddd45c312ded0ce2334a9",
    "coloros-pebble-art-on": "1e46bcbc2c063a4ce11df5fc1e9ac2cb49ec19d1013de2d3978bd3adc8499782",
    "coloros-runtime-fallback": "a9d55cad3ad4d07d615b04a08e8bb81703977d65af9316629fb26dcdf5b01ca3",
}


def compute_source_fingerprint(tree: object) -> str:
    payload = {
        "framework": tree.inputs["framework"]["sha256"],
        "framework_res": module.FRAMEWORK_RES_SHA256,
        "allApps": tree.inputs["allApps"]["sha256"],
        "runtime": tree.inputs.get("runtime", {}).get("inventory_sha256", ""),
        "aliases": module.sha256((ROOT / "docs/coloros-hyperos-aliases.json").read_bytes()),
        "exclusions": module.sha256((ROOT / "docs/coloros-hyperos-exclusions.json").read_bytes()),
        "runtime_exclusions": module.sha256((ROOT / "docs/coloros-runtime-fallback-exclusions.json").read_bytes()),
    }
    return module.sha256(module.json_bytes(payload))


def build_builtins(
    inputs: Path | None = None,
    dump: Path | None = None,
    generated: Path | None = None,
    scratch: Path | None = None,
) -> list[dict]:
    inputs = inputs or ROOT / ".artifacts/inputs/coloros"
    dump = dump or ROOT / ".artifacts/research/coloros/framework-resources.txt"
    generated = generated or ROOT / ".artifacts/generated/assets/builtin-icon-packs"
    scratch = scratch or ROOT / ".artifacts/generated/coloros-masks"
    audit_manifests = ROOT / ".artifacts/generated/coloros-manifests"
    framework_res = inputs / "oplus-framework-res.apk"
    if not framework_res.is_file():
        raise FileNotFoundError(f"Missing framework resource APK: {framework_res}")
    framework_res_sha = module.sha256(framework_res.read_bytes())
    if framework_res_sha != module.FRAMEWORK_RES_SHA256:
        raise ValueError(
            f"oplus-framework-res.apk SHA-256 mismatch: {framework_res_sha} != {module.FRAMEWORK_RES_SHA256}"
        )
    scratch.mkdir(parents=True, exist_ok=True)
    generated.mkdir(parents=True, exist_ok=True)
    runtime = inputs / "runtime-uxicons"
    tree = module.SourceTree(
        inputs / "uxicons/hdpi",
        inputs / "allApps.xml",
        inputs / "oplus-framework.jar",
        runtime if runtime.is_dir() else None,
    )
    source_fingerprint = compute_source_fingerprint(tree)
    revision = f"coloros-{source_fingerprint[:12]}"
    legacy_map = V1_20261208_LEGACY_IDS if source_fingerprint == V1_20261208_SOURCE_FINGERPRINT else {}
    webp_cache: dict[str, bytes] = {}
    webp_cache_dir = ROOT / ".artifacts/generated/webp-lossless-cache"
    webp_cache_dir.mkdir(parents=True, exist_ok=True)
    text = dump.read_text()
    results: list[dict] = []
    with tempfile.TemporaryDirectory(prefix=".builtin-stage-", dir=generated.parent) as stage_dir:
        stage = Path(stage_dir)
        staged_outputs: list[tuple[Path, Path, dict]] = []
        for style in module.STYLES:
            resource = "icon_mask_theme_pebble" if style == "pebble" else "icon_mask_theme_rectangle"
            match = re.search(r"resource (0x[0-9a-f]+) string/" + resource + r' PUBLIC\n\s+\(\) "([^"]+)"', text)
            if not match:
                raise ValueError("Missing inspected shape resource " + resource)
            shape = f'<path fill="white" d="{match[2]}"/>'
            if style == "material":
                # ConfigParser's default radius is 8 in a 150-unit viewport; custom G2 is separate.
                shape = '<rect width="150" height="150" rx="8" fill="white"/>'
            svg = f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 150 150">{shape}</svg>'
            raw = resvg_py.svg_to_bytes(svg_string=svg, width=240, height=240)
            mask = scratch / f"{style}.png"
            Image.open(io.BytesIO(raw)).save(mask)
            proof = scratch / f"{style}.json"
            proof.write_text(json.dumps({
                "resource": "config:material-radius-8" if style == "material" else f"{match[1]} string/{resource}",
                "sourceViewport": 150,
                "sourceSha256": framework_res_sha,
            }))
            for art in ("on", "off"):
                stem = f"coloros-{style}-art-{art}"
                meta = {
                    "family": "coloros",
                    "role": "PRIMARY",
                    "styleKey": style,
                    "revision": revision,
                    "legacyIds": [legacy_map[stem]] if stem in legacy_map else [],
                }
                cli_args = [
                    "--styles", style, "--art", art, "--aliases", str(ROOT / "docs/coloros-hyperos-aliases.json"),
                    "--exclude-packages", str(ROOT / "docs/coloros-hyperos-exclusions.json"),
                    "--mask", str(mask), "--mask-provenance", str(proof), "--resource-dump", str(dump),
                    "--image-format", "webp", "--slim-manifest", "--audit-manifest-dir", str(audit_manifests),
                    "--output", str(stage),
                ]
                if style in ("classic", "daylight", "pebble", "material"):
                    cli_args.append("--unmasked-rectangle-fallback")
                args = module.argument_parser().parse_args(cli_args)
                path, manifest = module.export_pack(
                    tree, args, style, art, webp_cache=webp_cache, webp_cache_dir=webp_cache_dir, pack_meta=meta,
                )
                _verify_pack_invariants(path, manifest, tree, style, art, require_live=(style == "classic"))
                staged_outputs.append((path, generated / path.name, manifest))
                print(f"[staged {len(staged_outputs)}/11] {path.name} cache={len(webp_cache)}", flush=True)
                if style == "classic" and art == "on" and runtime.is_dir():
                    # A hidden, cache-only layer for opt-in fallback of external packs.
                    # Firmware redraws retain their higher priority in normal ColorOS packs.
                    runtime_stage = stage / "runtime-fallback"
                    args.runtime_only = True
                    args.output = runtime_stage
                    args.aliases = None
                    args.exclude_packages = ROOT / "docs/coloros-runtime-fallback-exclusions.json"
                    fallback_meta = {
                        "family": "coloros",
                        "role": "FALLBACK",
                        "styleKey": "classic",
                        "revision": revision,
                        "legacyIds": [legacy_map["coloros-runtime-fallback"]]
                        if "coloros-runtime-fallback" in legacy_map else [],
                    }
                    fallback, fallback_manifest = module.export_pack(
                        tree, args, style, art, webp_cache=webp_cache, webp_cache_dir=webp_cache_dir,
                        pack_meta=fallback_meta,
                    )
                    _verify_pack_invariants(fallback, fallback_manifest, tree, style, art, require_live=False)
                    if len(fallback_manifest["entries"]) > MAX_RUNTIME_FALLBACK_ENTRIES:
                        raise ValueError(
                            f"coloros-runtime-fallback entries ({len(fallback_manifest['entries'])}) "
                            f"exceed budget ({MAX_RUNTIME_FALLBACK_ENTRIES}) below NativeDefaultAliasCompletion limit"
                        )
                    staged_outputs.append((fallback, generated / "coloros-runtime-fallback.zip", fallback_manifest))
                    print(f"[staged {len(staged_outputs)}/11] coloros-runtime-fallback.zip cache={len(webp_cache)}", flush=True)
        for staged_path, dest_path, manifest in staged_outputs:
            os.replace(staged_path, dest_path)
            manifest_size = len(module.json_bytes(manifest))
            summary = {
                "name": dest_path.name,
                "exported_counts": manifest["exported_counts"],
                "entries": len(manifest["entries"]),
                "manifest_bytes": manifest_size,
                "zip_bytes": dest_path.stat().st_size,
            }
            results.append(summary)
            print(dest_path.name, manifest["exported_counts"], f"full_manifest={manifest_size}B",
                  f"zip={summary['zip_bytes']:,}B", flush=True)
    return results


def _verify_pack_invariants(
    path: Path,
    manifest: dict,
    tree: object,
    style: str,
    art: str,
    require_live: bool,
) -> None:
    if not isinstance(manifest.get("fallback"), dict):
        raise ValueError(f"{path.name}: missing fallback metadata (would fail ColorOsPackProfile.parse)")
    if require_live:
        templates = manifest.get("dynamic_templates", {})
        for tpl in ("ic_launcher_calender", "ic_launcher_clock"):
            if templates.get(tpl, {}).get("status") != "exported":
                raise ValueError(f"{path.name}: dynamic template {tpl} not exported")
    import zipfile
    with zipfile.ZipFile(path) as archive:
        slim = json.loads(archive.read("coloros-source-manifest.json").decode("utf-8"))
    if slim.get("schema_version") != 2 or slim.get("style") != style or slim.get("art") != art:
        raise ValueError(f"{path.name}: invalid slim manifest header")
    if slim.get("fallback") != manifest.get("fallback"):
        raise ValueError(f"{path.name}: slim fallback mismatch")
    if slim.get("unmasked_paths", []) != manifest.get("unmasked_paths", []):
        raise ValueError(f"{path.name}: slim unmasked_paths mismatch")
    full_rows = manifest["entries"]
    slim_rows = slim["entries"]
    if len(full_rows) != len(slim_rows):
        raise ValueError(f"{path.name}: slim entry count mismatch")
    for full_row, slim_row in zip(full_rows, slim_rows):
        if slim_row["c"] != full_row["component"]:
            raise ValueError(f"{path.name}: slim component mismatch")
        if slim_row.get("m") != full_row.get("monochrome", {}).get("path"):
            raise ValueError(f"{path.name}: slim monochrome mismatch for {full_row['component']}")
        if slim_row.get("d") != full_row.get("dynamic_source", {}).get("icon_names"):
            raise ValueError(f"{path.name}: slim dynamic mismatch for {full_row['component']}")
        expected_r = 0
        if any(tree.files.get(k, {}).get("origin") == "runtime" for k in full_row["modes"]["light"].get("source_keys", ())):
            expected_r |= 1
        if any(tree.files.get(k, {}).get("origin") == "runtime" for k in full_row["modes"]["dark"].get("source_keys", ())):
            expected_r |= 2
        mono_key = full_row.get("monochrome", {}).get("source_key", "")
        if mono_key and tree.files.get(mono_key, {}).get("origin") == "runtime":
            expected_r |= 4
        if slim_row.get("r", 0) != expected_r:
            raise ValueError(f"{path.name}: slim runtime flags mismatch for {full_row['component']}")
    manifest_bytes = len(module.json_bytes(slim))
    if manifest_bytes > module.MAX_MANIFEST_BYTES:
        raise ValueError(f"{path.name}: manifest {manifest_bytes}B exceeds {module.MAX_MANIFEST_BYTES}B")


def main():
    build_builtins()


if __name__ == "__main__":
    main()
