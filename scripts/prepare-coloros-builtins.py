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
                args = module.argument_parser().parse_args([
                    "--styles", style, "--art", art, "--aliases", str(ROOT / "docs/coloros-hyperos-aliases.json"),
                    "--exclude-packages", str(ROOT / "docs/coloros-hyperos-exclusions.json"),
                    "--mask", str(mask), "--mask-provenance", str(proof), "--resource-dump", str(dump),
                    "--output", str(stage),
                ])
                path, manifest = module.export_pack(tree, args, style, art)
                _verify_pack_invariants(path, manifest, require_live=(style == "classic"))
                staged_outputs.append((path, generated / path.name, manifest))
                if style == "classic" and art == "on" and runtime.is_dir():
                    # A hidden, cache-only layer for opt-in fallback of external packs.
                    # Firmware redraws retain their higher priority in normal ColorOS packs.
                    runtime_stage = stage / "runtime-fallback"
                    args.runtime_only = True
                    args.output = runtime_stage
                    args.aliases = None
                    args.exclude_packages = ROOT / "docs/coloros-runtime-fallback-exclusions.json"
                    fallback, fallback_manifest = module.export_pack(tree, args, style, art)
                    _verify_pack_invariants(fallback, fallback_manifest, require_live=False)
                    if len(fallback_manifest["entries"]) > MAX_RUNTIME_FALLBACK_ENTRIES:
                        raise ValueError(
                            f"coloros-runtime-fallback entries ({len(fallback_manifest['entries'])}) "
                            f"exceed budget ({MAX_RUNTIME_FALLBACK_ENTRIES}) below NativeDefaultAliasCompletion limit"
                        )
                    staged_outputs.append((fallback, generated / "coloros-runtime-fallback.zip", fallback_manifest))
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
            print(dest_path.name, manifest["exported_counts"], f"manifest={manifest_size}B", flush=True)
    return results


def _verify_pack_invariants(path: Path, manifest: dict, require_live: bool) -> None:
    if not isinstance(manifest.get("fallback"), dict):
        raise ValueError(f"{path.name}: missing fallback metadata (would fail ColorOsPackProfile.parse)")
    if require_live:
        templates = manifest.get("dynamic_templates", {})
        for tpl in ("ic_launcher_calender", "ic_launcher_clock"):
            if templates.get(tpl, {}).get("status") != "exported":
                raise ValueError(f"{path.name}: dynamic template {tpl} not exported")
    manifest_bytes = len(module.json_bytes(manifest))
    if manifest_bytes > module.MAX_MANIFEST_BYTES:
        raise ValueError(f"{path.name}: manifest {manifest_bytes}B exceeds {module.MAX_MANIFEST_BYTES}B")


def main():
    build_builtins()


if __name__ == "__main__":
    main()
