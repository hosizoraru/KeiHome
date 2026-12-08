#!/usr/bin/env python3
"""Unified ColorOS runtime artwork sync, capture, audit, and built-in regeneration CLI.

Replaces the legacy fetch/capture two-script flow using ColorOS UXDesign's
UxMorphCheckService (JobId 103999) + UxMorph.db delta resolution, WAL-safe
SQLite snapshots, bounded serialized download batches, safe temp-file adb pull,
and automatic collision/curation audits.

Examples:
  uv run --with pillow python scripts/sync-coloros-resources.py fetch --serial emulator-5574 --audit-only
  uv run --with pillow python scripts/sync-coloros-resources.py fetch --serial emulator-5574 --catalog-only
  uv run --with pillow --with resvg-py python scripts/sync-coloros-resources.py sync --serial emulator-5574
  uv run --with pillow python scripts/sync-coloros-resources.py audit
"""
from __future__ import annotations

import argparse
from contextlib import closing
from datetime import datetime, timezone
import hashlib
import importlib.util
import io
import json
import os
from pathlib import Path, PurePosixPath
import random
import re
import shlex
import shutil
import sqlite3
import subprocess
import sys
import tarfile
import tempfile
import time
import xml.etree.ElementTree as ET

from PIL import Image

ROOT = Path(__file__).resolve().parents[1]


def _load_importer():
    spec = importlib.util.spec_from_file_location("coloros_import", ROOT / "scripts/import-coloros-icons.py")
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


IMPORTER = _load_importer()
FRAMEWORK_SHA256 = IMPORTER.FRAMEWORK_SHA256
DOWNLOADER_SHA256 = "30f540a0facbec13fee28ad896e7516d58cb4be9149f63e14f4a8182224e9dc1"

UXDESIGN_PKG = "com.oplus.uxdesign"
UXMORPH_JOB_ID = 103999
ICON_SERVICE = f"{UXDESIGN_PKG}/.icon.service.LaunchIconService"
RUNTIME_DIR = "/data/oplus/uxicons"
WHITELIST_PATH = f"{RUNTIME_DIR}/morph_icons_whitelist.xml"
ICON_DB_PATH = f"/data/user/0/{UXDESIGN_PKG}/databases/icon.db"
UXMORPH_DB_PATH = f"/data/user/0/{UXDESIGN_PKG}/databases/UxMorph.db"
UXMORPH_PREFS_PATH = f"/data/user/0/{UXDESIGN_PKG}/shared_prefs/UxMorph.xml"
STATEMENT_PREFS_PATH = f"/data/user/0/{UXDESIGN_PKG}/shared_prefs/personalise_app_sp.xml"
DOWNLOAD_CACHE_DIR = f"/sdcard/Android/data/{UXDESIGN_PKG}/cache/uxicons"

PACKAGE_RE = re.compile(r"[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+")
ICON_FILE_RE = re.compile(r"[^/\\\x00-\x1f\x7f]{1,200}\.png")
IMPORT_STEM_RE = re.compile(r"[A-Za-z][A-Za-z0-9_.]*")
SENSITIVE_PREFIXES = (
    "com.android.",
    "com.google.android.",
    "com.miui.",
    "com.xiaomi.",
    "com.oplus.",
    "com.heytap.",
    "com.coloros.",
)
ANCHOR_PACKAGES = (
    "com.heytap.themestore",
    "com.coolapk.market",
    "com.xiaomi.smarthome",
    "com.taobao.taobao",
    "tv.danmaku.bili",
    "com.android.contacts",
    "com.android.mms",
    "com.android.settings",
    "com.coloros.filemanager",
)
STRICT_DUPLICATE_PREFIXES = ("com.android.", "com.google.android.", "com.miui.", "com.xiaomi.")
ALLOWED_SENSITIVE_DUPLICATES = (
    frozenset({"com.android.fmradio", "com.caf.fmradio"}),
)

MAX_FILES = 50_000
MAX_FILE_BYTES = 4 * 1024 * 1024
MAX_TOTAL_BYTES = 512 * 1024 * 1024
MIN_DATA_FREE_KIB = 1024 * 1024
DEFAULT_MAX_PACKAGES = 1500
DEFAULT_MAX_BLOB_MIB = 128.0


def digest_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def digest_file(path: Path) -> str:
    with path.open("rb") as handle:
        return hashlib.file_digest(handle, "sha256").hexdigest()


def atomic_write_text(path: Path, text: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(
        mode="w", encoding="utf-8", dir=path.parent, prefix=path.name + ".", delete=False
    ) as tmp:
        tmp.write(text)
        tmp_path = Path(tmp.name)
    try:
        os.replace(tmp_path, path)
    finally:
        tmp_path.unlink(missing_ok=True)


class AdbClient:
    """Bounded ADB + KernelSU root command wrapper targeting an explicit ColorOS AVD."""

    def __init__(self, serial: str, allow_non_emulator: bool = False):
        if not serial or not serial.strip():
            raise ValueError("--serial is required")
        if not allow_non_emulator and not serial.startswith("emulator-"):
            raise ValueError(
                f"Refusing non-emulator target {serial!r}; pass --allow-non-emulator only for an inspected ColorOS source"
            )
        self.serial = serial
        self.allow_non_emulator = allow_non_emulator
        self._su_prefix: list[str] | None = None
        self.fingerprint: str = ""

    def run_adb(self, *args: str, timeout: int = 30, check: bool = True, text: bool = True) -> subprocess.CompletedProcess:
        return subprocess.run(
            ["adb", "-s", self.serial, *args],
            capture_output=True,
            text=text,
            timeout=timeout,
            check=check,
        )

    def shell(self, command: str, timeout: int = 30, check: bool = True, text: bool = True) -> subprocess.CompletedProcess:
        return self.run_adb("shell", "-T", f"timeout {max(5, timeout - 5)} sh -c {shlex.quote(command)}",
                            timeout=timeout, check=check, text=text)

    def root(self, command: str, timeout: int = 30, check: bool = True, text: bool = True) -> subprocess.CompletedProcess:
        prefix = self._su_prefix or ["su", "-W", "-c"]
        wrapped = " ".join([*prefix, shlex.quote(f"timeout {max(5, timeout - 5)} sh -c {shlex.quote(command)}")])
        return self.run_adb("shell", "-T", wrapped, timeout=timeout, check=check, text=text)

    def root_stdout(self, command: str, timeout: int = 30) -> str:
        return self.root(command, timeout=timeout, check=True, text=True).stdout

    def verify_source_device(self, require_downloader: bool = False) -> None:
        state_proc = self.run_adb("get-state", timeout=15, check=False)
        if state_proc.returncode != 0 or state_proc.stdout.strip() != "device":
            detail = (state_proc.stderr or state_proc.stdout).strip() or "offline"
            raise RuntimeError(
                f"Target {self.serial} is not ready ({detail}). Start ColorOS-AVD first via "
                f"/Users/voyager/ColorOS-AVD/Start.command"
            )
        if not self.allow_non_emulator:
            qemu = self.shell("getprop ro.kernel.qemu", timeout=15).stdout.strip()
            if qemu != "1":
                raise RuntimeError(f"Refusing physical/non-QEMU device {self.serial} (ro.kernel.qemu={qemu!r})")
        self.fingerprint = self.shell("getprop ro.build.fingerprint", timeout=15).stdout.strip()
        for candidate in (["su", "-W", "-c"], ["su", "-c"]):
            probe = self.run_adb("shell", "-T", " ".join([*candidate, shlex.quote("id")]), timeout=15, check=False)
            if probe.returncode == 0 and "uid=0(" in probe.stdout:
                self._su_prefix = candidate
                break
        if self._su_prefix is None:
            raise RuntimeError(f"Root shell (su) unavailable on {self.serial}")
        framework = self.root_stdout("sha256sum /system/framework/oplus-framework.jar", timeout=25).split()[0]
        if framework != FRAMEWORK_SHA256:
            raise ValueError(f"Source framework differs from inspected contract: {framework} != {FRAMEWORK_SHA256}")
        if require_downloader:
            downloader = self.root_stdout(
                "sha256sum /system_ext/app/UXDesign/UXDesign.apk", timeout=25
            ).split()[0]
            if downloader != DOWNLOADER_SHA256:
                raise ValueError(f"Source UXDesign differs from inspected contract: {downloader} != {DOWNLOADER_SHA256}")


def parse_shared_prefs_xml(xml_text: str) -> dict[str, object]:
    root = ET.fromstring(xml_text)
    result: dict[str, object] = {}
    for child in root:
        name = child.get("name")
        if not name:
            continue
        tag = child.tag
        if tag == "boolean":
            result[name] = child.get("value", "").lower() == "true"
        elif tag in ("int", "long"):
            result[name] = int(child.get("value", "0"))
        elif tag == "string":
            result[name] = child.text or ""
    return result


def build_reset_uxmorph_prefs_xml(existing_xml: str | None) -> str:
    if existing_xml and existing_xml.strip():
        try:
            root = ET.fromstring(existing_xml)
        except ET.ParseError:
            root = ET.Element("map")
    else:
        root = ET.Element("map")
    for child in list(root):
        if child.get("name") in ("biz_Version", "is_ux_morph_data_updated", "artifact_response_body"):
            root.remove(child)
    ET.SubElement(root, "int", {"name": "biz_Version", "value": "0"})
    ET.SubElement(root, "boolean", {"name": "is_ux_morph_data_updated", "value": "false"})
    ET.indent(root)
    return '<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n' + ET.tostring(root, encoding="unicode") + "\n"


def pull_sqlite_db(client: AdbClient, remote_db: str, local_dir: Path) -> Path:
    """Copy a SQLite DB along with any -wal/-shm sidecars cleanly and verify PRAGMA quick_check."""
    local_dir.mkdir(parents=True, exist_ok=True)
    name = PurePosixPath(remote_db).name
    stage = f"/data/local/tmp/keihome-db-{os.getpid()}-{random.randint(1000, 9999)}"
    copy_script = (
        f"rm -rf {shlex.quote(stage)} && mkdir -p {shlex.quote(stage)} && "
        f"for suffix in '' '-wal' '-shm' '-journal'; do "
        f"  src={shlex.quote(remote_db)}${{suffix}}; "
        f"  if [ -f \"$src\" ]; then cp \"$src\" {shlex.quote(stage)}/{shlex.quote(name)}${{suffix}}; fi; "
        f"done && chmod 0755 {shlex.quote(stage)} && chmod 0644 {shlex.quote(stage)}/*"
    )
    try:
        client.root(copy_script, timeout=30)
        for suffix in ("", "-wal", "-shm", "-journal"):
            remote_file = f"{stage}/{name}{suffix}"
            exists = client.shell(f"[ -f {shlex.quote(remote_file)} ] && echo yes || true", timeout=15).stdout.strip()
            if exists == "yes":
                client.run_adb("pull", remote_file, str(local_dir / f"{name}{suffix}"), timeout=45)
    finally:
        client.root(f"rm -rf {shlex.quote(stage)}", timeout=20, check=False)
    local_db = local_dir / name
    if not local_db.is_file():
        raise FileNotFoundError(f"Failed to pull {remote_db}")
    with closing(sqlite3.connect(local_db)) as db:
        check_row = db.execute("PRAGMA quick_check").fetchone()
        if not check_row or check_row[0] != "ok":
            raise RuntimeError(f"SQLite integrity check failed for {name}: {check_row}")
    return local_db


def validate_uxmorph_sync_state(
    prefs_xml: str,
    morph_row_count: int,
    log_text: str = "",
) -> dict:
    """Validate UxMorphCheckService completion using UxMorph.xml state, row count, and error logs."""
    if "getUxMorphInfoList error" in log_text:
        raise RuntimeError("UxMorphCheckService hit RetrofitUtils.getUxMorphInfoList error")
    for line in log_text.splitlines():
        if "CheckTask::doInBackground  error:" in line:
            raise RuntimeError(f"UxMorphCheckService failed: {line.strip()}")
    if not prefs_xml.strip():
        raise RuntimeError("UxMorphCheckService did not create UxMorph.xml")
    prefs = parse_shared_prefs_xml(prefs_xml)
    if prefs.get("is_ux_morph_data_updated") is not True:
        raise RuntimeError(f"UxMorphCheckService finished without marking is_ux_morph_data_updated=true: {prefs}")
    body_raw = str(prefs.get("artifact_response_body") or "")
    body = json.loads(body_raw) if body_raw else {}
    if body.get("code") != 200 or body.get("success") is not True:
        raise RuntimeError(f"UxMorphCheckService recorded non-200 artifact_response_body: {body_raw[:256]}")
    if morph_row_count <= 0:
        raise RuntimeError("UxMorph.db contains zero rows after UxMorphCheckService run")
    if morph_row_count >= 50_000:
        raise RuntimeError(f"UxMorph.db row count ({morph_row_count}) reached 100x500 page truncation ceiling")
    pages = [(int(m.group(1)), int(m.group(2)))
             for m in re.finditer(r"requestAllUxMorphInfoList pageNum=(\d+)\s+size=(\d+)", log_text)]
    if pages and pages[-1][0] >= 100 and pages[-1][1] >= 500:
        raise RuntimeError(
            f"UxMorphCheckService truncated at pageNum={pages[-1][0]} size={pages[-1][1]} (100-page hard cap)"
        )
    return {
        "bizVersion": prefs.get("biz_Version"),
        "lastUpdateTime": prefs.get("last_update_time"),
        "rowCount": morph_row_count,
        "pages": pages,
    }


def _firmware_package_set(firmware_dir: Path | None = None) -> set[str]:
    source = firmware_dir or (ROOT / ".artifacts/inputs/coloros/uxicons/hdpi")
    if not source.is_dir():
        return set()
    return {
        entry.name
        for entry in source.iterdir()
        if entry.is_dir() and not entry.is_symlink() and PACKAGE_RE.fullmatch(entry.name)
    }


def resolve_case_winners(
    uxmorph_published: dict[str, dict],
    firmware_packages: set[str] | None = None,
) -> tuple[dict[str, str], dict[str, str]]:
    """Choose one canonical package per lowercase key so case-insensitive filesystems never clobber."""
    fw = firmware_packages or set()
    by_lower: dict[str, list[str]] = {}
    for pkg in uxmorph_published:
        by_lower.setdefault(pkg.lower(), []).append(pkg)
    winners_by_lower: dict[str, str] = {}
    superseded_to_winner: dict[str, str] = {}
    for lower, variants in by_lower.items():
        if len(variants) == 1:
            winners_by_lower[lower] = variants[0]
            continue
        winner = max(
            variants,
            key=lambda pkg: (
                pkg in fw,
                int(uxmorph_published[pkg].get("versionCode") or 0),
                any(ch.isupper() for ch in pkg),
                pkg,
            ),
        )
        winners_by_lower[lower] = winner
        for variant in variants:
            if variant != winner:
                superseded_to_winner[variant] = winner
    return winners_by_lower, dict(sorted(superseded_to_winner.items()))


def build_catalog_plan(
    whitelist_xml: str | bytes,
    icon_db_path: Path,
    morph_db_path: Path | None,
    cached_packages: set[str],
    max_packages: int = DEFAULT_MAX_PACKAGES,
    firmware_packages: set[str] | None = None,
) -> dict:
    """Resolve authoritative UXDesign catalog & exact delta without hitting /v1/queryUpdate mixed-batch bugs."""
    if isinstance(whitelist_xml, bytes):
        whitelist_xml = whitelist_xml.decode("utf-8-sig")
    wl_root = ET.fromstring(whitelist_xml)
    white = {(row.text or "").strip() for row in wl_root.findall("package_name")} - {""}

    with closing(sqlite3.connect(icon_db_path)) as db:
        cols = {row[1] for row in db.execute("PRAGMA table_info(icon)").fetchall()}
        if "version" in cols:
            icon_rows = db.execute("SELECT package_name,version,status,aid_status FROM icon").fetchall()
        else:
            icon_rows = [(r[0], 0, r[1], r[2]) for r in db.execute("SELECT package_name,status,aid_status FROM icon").fetchall()]

    known_icon_states = {
        pkg: {"version": ver or 0, "status": status, "state": aid_status or "default"}
        for pkg, ver, status, aid_status in icon_rows
        if PACKAGE_RE.fullmatch(pkg or "")
    }
    excluded_internal = sorted((white | {r[0] for r in icon_rows if r[0]}) - {p for p in white | set(known_icon_states) if PACKAGE_RE.fullmatch(p)})

    uxmorph_published: dict[str, dict] = {}
    uxmorph_disused: set[str] = set()
    uxmorph_all: set[str] = set()
    if morph_db_path is not None and morph_db_path.is_file():
        with closing(sqlite3.connect(morph_db_path)) as db:
            morph_rows = db.execute("SELECT packageName, artifactInfo FROM ux_morph").fetchall()
        for pkg, raw_info in morph_rows:
            if not pkg or not PACKAGE_RE.fullmatch(pkg):
                if pkg:
                    excluded_internal.append(pkg)
                continue
            uxmorph_all.add(pkg)
            info = json.loads(raw_info) if raw_info else {}
            status = info.get("status") or "default"
            version_code = int(info.get("versionCode") or 0)
            file_info = info.get("fileInfo") or {}
            path = file_info.get("path") or ""
            if status == "disused":
                uxmorph_disused.add(pkg)
            elif path:
                uxmorph_published[pkg] = {
                    "versionCode": version_code,
                    "status": status,
                    "path": path,
                    "md5": file_info.get("md5"),
                    "size": int(file_info.get("size") or 0),
                }

    _, case_superseded = resolve_case_winners(uxmorph_published, firmware_packages)
    for loser in case_superseded:
        uxmorph_published.pop(loser, None)

    excluded_internal = sorted(set(excluded_internal))
    if not uxmorph_all and not known_icon_states and not white:
        raise ValueError("Empty native icon catalog")
    if len(uxmorph_published) > max_packages:
        raise ValueError(
            f"UxMorph published catalog ({len(uxmorph_published)} packages) exceeds safety cap {max_packages}; "
            f"re-evaluate APK budget/tiering or raise --max-packages"
        )

    needs_download: list[str] = []
    up_to_date: list[str] = []
    for pkg in sorted(uxmorph_published):
        cloud_ver = uxmorph_published[pkg]["versionCode"]
        local_ver = known_icon_states.get(pkg, {}).get("version", 0)
        if pkg not in cached_packages or local_ver < cloud_ver:
            needs_download.append(pkg)
        else:
            up_to_date.append(pkg)

    disused_present = sorted(uxmorph_disused & cached_packages)
    valid_legacy = {p for p in (white | set(known_icon_states)) if PACKAGE_RE.fullmatch(p)}
    legacy_only = sorted(valid_legacy - uxmorph_all)
    estimated_download_bytes = sum(uxmorph_published[pkg]["size"] for pkg in needs_download)

    return {
        "whitelistVersion": wl_root.findtext("version"),
        "whitelistCount": len(white),
        "iconDbCount": len(known_icon_states),
        "uxMorphTotalCount": len(uxmorph_all),
        "uxMorphPublishedCount": len(uxmorph_published),
        "uxMorphDisusedCount": len(uxmorph_disused),
        "caseCollisionsSuperseded": case_superseded,
        "needsDownload": needs_download,
        "upToDate": up_to_date,
        "disusedPresent": disused_present,
        "legacyOnly": legacy_only,
        "excludedInternalNames": excluded_internal,
        "estimatedDownloadBytes": estimated_download_bytes,
        "uxMorphPublished": uxmorph_published,
        "nativeStates": known_icon_states,
    }


def _backup_uxmorph_state(client: AdbClient, backup_dir: str) -> None:
    cmd = (
        f"rm -rf {shlex.quote(backup_dir)} && mkdir -p {shlex.quote(backup_dir)} && "
        f"for p in {shlex.quote(UXMORPH_DB_PATH)}* {shlex.quote(UXMORPH_PREFS_PATH)}; do "
        f"  if [ -e \"$p\" ]; then cp -a \"$p\" {shlex.quote(backup_dir)}/; fi; "
        f"done"
    )
    client.root(cmd, timeout=30)


def _restore_uxmorph_state(client: AdbClient, backup_dir: str) -> None:
    cmd = (
        f"am force-stop {UXDESIGN_PKG} && "
        f"rm -f {shlex.quote(UXMORPH_DB_PATH)}* {shlex.quote(UXMORPH_PREFS_PATH)} && "
        f"uid_gid=$(stat -c '%u:%g' /data/user/0/{UXDESIGN_PKG}) && "
        f"for p in {shlex.quote(backup_dir)}/UxMorph.db*; do "
        f"  if [ -e \"$p\" ]; then cp -a \"$p\" /data/user/0/{UXDESIGN_PKG}/databases/ && "
        f"    chown \"$uid_gid\" \"/data/user/0/{UXDESIGN_PKG}/databases/$(basename \"$p\")\"; fi; "
        f"done && "
        f"if [ -e {shlex.quote(backup_dir)}/UxMorph.xml ]; then "
        f"  cp -a {shlex.quote(backup_dir)}/UxMorph.xml {shlex.quote(UXMORPH_PREFS_PATH)} && "
        f"  chown \"$uid_gid\" {shlex.quote(UXMORPH_PREFS_PATH)}; fi"
    )
    client.root(cmd, timeout=30, check=False)


def refresh_uxmorph_catalog(client: AdbClient, timeout_seconds: int = 120) -> dict:
    """Cleanly rebuild UxMorph.db via UxMorphCheckService (JobId 103999) with full backup & rollback."""
    client.root(f"am force-stop {UXDESIGN_PKG}", timeout=20)
    tag = f"{os.getpid()}-{random.randint(1000, 9999)}"
    backup_dir = f"/data/local/tmp/keihome-uxmorph-bak-{tag}"
    remote_tmp = f"/data/local/tmp/keihome-uxmorph-reset-{tag}.xml"
    _backup_uxmorph_state(client, backup_dir)
    try:
        old_prefs_proc = client.root(f"cat {shlex.quote(UXMORPH_PREFS_PATH)} 2>/dev/null || true", timeout=20)
        reset_xml = build_reset_uxmorph_prefs_xml(old_prefs_proc.stdout)
        with tempfile.TemporaryDirectory(prefix="keihome-uxmorph-reset-") as scratch:
            local_reset = Path(scratch) / "UxMorph.xml"
            local_reset.write_text(reset_xml, encoding="utf-8")
            client.run_adb("push", str(local_reset), remote_tmp, timeout=20)
        client.root(
            f"uid_gid=$(stat -c '%u:%g' /data/user/0/{UXDESIGN_PKG}) && "
            f"mkdir -p /data/user/0/{UXDESIGN_PKG}/shared_prefs && "
            f"chown \"$uid_gid\" /data/user/0/{UXDESIGN_PKG}/shared_prefs && "
            f"cp {shlex.quote(remote_tmp)} {shlex.quote(UXMORPH_PREFS_PATH)} && "
            f"chown \"$uid_gid\" {shlex.quote(UXMORPH_PREFS_PATH)} && "
            f"chmod 0660 {shlex.quote(UXMORPH_PREFS_PATH)} && "
            f"rm -f {shlex.quote(UXMORPH_DB_PATH)}*",
            timeout=25,
        )
        since = client.shell("date '+%m-%d %H:%M:%S.000'", timeout=15).stdout.strip()
        client.root(
            f"am startservice -n {ICON_SERVICE} --ez com.oplus.uxdesign.icon.extra.CheckIcon true",
            timeout=25,
        )
        job_deadline = time.monotonic() + 25.0
        while time.monotonic() < job_deadline:
            state = client.root(
                f"cmd jobscheduler get-job-state {UXDESIGN_PKG} {UXMORPH_JOB_ID} 2>&1 || true", timeout=15
            ).stdout
            if "unknown" not in state.lower() and "no such job" not in state.lower() and state.strip():
                break
            time.sleep(1.0)
        else:
            raise RuntimeError(f"JobScheduler never registered {UXDESIGN_PKG}/{UXMORPH_JOB_ID}")

        client.root(f"cmd jobscheduler run -f -u 0 {UXDESIGN_PKG} {UXMORPH_JOB_ID}", timeout=25)
        sync_deadline = time.monotonic() + timeout_seconds
        prefs_text = ""
        last_log = ""
        while time.monotonic() < sync_deadline:
            last_log = client.root_stdout(
                f"logcat -d -T {shlex.quote(since)} -t 500 -s UXDesign--Icons:V UXDesign--Common:V *:S || true",
                timeout=20,
            )
            if "getUxMorphInfoList error" in last_log or "CheckTask::doInBackground  error:" in last_log:
                break
            prefs_text = client.root_stdout(
                f"cat {shlex.quote(UXMORPH_PREFS_PATH)} 2>/dev/null || true", timeout=15
            )
            job_state = client.root(
                f"cmd jobscheduler get-job-state {UXDESIGN_PKG} {UXMORPH_JOB_ID} 2>&1 || true", timeout=15
            ).stdout.strip().lower()
            if prefs_text.strip():
                try:
                    parsed = parse_shared_prefs_xml(prefs_text)
                    if parsed.get("is_ux_morph_data_updated") is True and "active" not in job_state:
                        break
                except ET.ParseError:
                    pass
            time.sleep(2.0)
        client.root(f"am force-stop {UXDESIGN_PKG}", timeout=20)
        with tempfile.TemporaryDirectory(prefix="keihome-uxmorph-check-") as scratch:
            morph_db = pull_sqlite_db(client, UXMORPH_DB_PATH, Path(scratch))
            with closing(sqlite3.connect(morph_db)) as db:
                row_count = int(db.execute("SELECT count(*) FROM ux_morph").fetchone()[0])
        return validate_uxmorph_sync_state(prefs_text, row_count, last_log)
    except Exception:
        _restore_uxmorph_state(client, backup_dir)
        raise
    finally:
        client.root(f"rm -rf {shlex.quote(backup_dir)} {shlex.quote(remote_tmp)}", timeout=20, check=False)


def _cached_package_set(client: AdbClient) -> set[str]:
    lines = client.root_stdout(
        f"find {RUNTIME_DIR} -mindepth 2 -maxdepth 2 -type f -name '*.png' 2>/dev/null || true", timeout=35
    ).splitlines()
    pkgs: set[str] = set()
    for line in lines:
        try:
            rel = Path(line.strip()).relative_to(RUNTIME_DIR)
        except ValueError:
            continue
        if len(rel.parts) == 2 and PACKAGE_RE.fullmatch(rel.parts[0]):
            pkgs.add(rel.parts[0])
    return pkgs


def _list_cached_files(client: AdbClient) -> dict[str, list[str]]:
    lines = client.root_stdout(
        f"find {RUNTIME_DIR} -mindepth 2 -maxdepth 2 -type f -name '*.png' 2>/dev/null || true", timeout=35
    ).splitlines()
    cached: dict[str, list[str]] = {}
    for line in lines:
        try:
            rel = Path(line.strip()).relative_to(RUNTIME_DIR)
        except ValueError:
            continue
        if len(rel.parts) == 2 and PACKAGE_RE.fullmatch(rel.parts[0]):
            cached.setdefault(rel.parts[0], []).append(rel.parts[1])
    return {pkg: sorted(names) for pkg, names in sorted(cached.items())}


def _verify_live_download_prereqs(client: AdbClient) -> None:
    df_out = client.shell("df -k /data | tail -n 1", timeout=15).stdout.split()
    if len(df_out) >= 4:
        avail_kib = int(df_out[3])
        if avail_kib < MIN_DATA_FREE_KIB:
            raise RuntimeError(f"Insufficient /data free space on {client.serial}: {avail_kib} KiB < {MIN_DATA_FREE_KIB} KiB")
    conn = client.shell("dumpsys connectivity | head -n 80", timeout=20).stdout
    if "WIFI" not in conn and "CELLULAR" not in conn:
        raise RuntimeError(
            f"ColorOS UXDesign requires active TRANSPORT_WIFI or TRANSPORT_CELLULAR; connectivity output lacked both"
        )
    stmt_xml = client.root_stdout(f"cat {shlex.quote(STATEMENT_PREFS_PATH)} 2>/dev/null || true", timeout=15)
    if not stmt_xml.strip():
        raise RuntimeError(f"Missing {STATEMENT_PREFS_PATH}; open ColorOS Icon settings once to accept UXDesign agreement")
    prefs = parse_shared_prefs_xml(stmt_xml)
    if prefs.get("key_app_statement_agree") is not True:
        raise RuntimeError(
            "UXDesign key_app_statement_agree is false (UxMorphCheckService & LaunchIconService will silently no-op or pop permission dialog)"
        )


def _check_no_permission_dialog(client: AdbClient) -> None:
    focus = client.shell("dumpsys window windows | grep -E 'mCurrentFocus|mFocusedApp' || true", timeout=15).stdout
    if "UxIconPermissionActivity" in focus:
        raise RuntimeError(f"Blocking UxIconPermissionActivity appeared in foreground: {focus.strip()}")


def _batch_converged(
    client: AdbClient,
    batch: list[str],
    expected_versions: dict[str, int],
    expect_disused: bool = False,
) -> tuple[list[str], list[str]]:
    with tempfile.TemporaryDirectory(prefix="keihome-poll-db-") as tmp:
        icon_db = pull_sqlite_db(client, ICON_DB_PATH, Path(tmp))
        with closing(sqlite3.connect(icon_db)) as db:
            placeholders = ",".join("?" for _ in batch)
            rows = db.execute(
                f"SELECT package_name, version, aid_status FROM icon WHERE package_name IN ({placeholders})",
                batch,
            ).fetchall()
    versions = {pkg: (ver or 0, st or "default") for pkg, ver, st in rows}
    cached = _cached_package_set(client)
    done: list[str] = []
    pending: list[str] = []
    for pkg in batch:
        ver, aid_status = versions.get(pkg, (0, "default"))
        if expect_disused:
            if pkg not in cached or aid_status == "disused":
                done.append(pkg)
            else:
                pending.append(pkg)
        else:
            if pkg in cached and ver >= expected_versions.get(pkg, 0):
                done.append(pkg)
            else:
                pending.append(pkg)
    return done, pending


def _send_download_batch(
    client: AdbClient,
    batch: list[str],
    expected_versions: dict[str, int],
    batch_timeout: int,
    expect_disused: bool = False,
) -> tuple[list[str], list[str], str]:
    since = client.shell("date '+%m-%d %H:%M:%S.000'", timeout=15).stdout.strip()
    cmd = (
        f"am startservice -n {ICON_SERVICE} "
        f"--esal android.intent.extra.PACKAGES {shlex.quote(','.join(batch))} "
        f"--ei icon_theme 2 "
        f"--es android.intent.extra.REFERRER_NAME morphicon/check_update"
    )
    out = client.root_stdout(cmd, timeout=30)
    if "Error:" in out or "Exception" in out:
        raise RuntimeError(out[:512])
    deadline = time.monotonic() + batch_timeout
    pending = list(batch)
    done: list[str] = []
    while time.monotonic() < deadline:
        time.sleep(2.0)
        _check_no_permission_dialog(client)
        log = client.root_stdout(
            f"logcat -d -T {shlex.quote(since)} -t 200 -s UXDesign--Icons:V UXDesign--Common:V *:S || true",
            timeout=20,
        )
        done, pending = _batch_converged(client, batch, expected_versions, expect_disused=expect_disused)
        if not pending:
            return done, pending, log
        if "all package is newest" in log and all(p in _cached_package_set(client) for p in batch):
            return batch, [], log
    log = client.root_stdout(
        f"logcat -d -T {shlex.quote(since)} -t 200 -s UXDesign--Icons:V UXDesign--Common:V *:S || true",
        timeout=20,
    )
    return done, pending, log


def cmd_fetch(args: argparse.Namespace) -> dict:
    client = AdbClient(args.serial, allow_non_emulator=args.allow_non_emulator)
    client.verify_source_device(require_downloader=True)
    if not args.audit_only:
        _verify_live_download_prereqs(client)

    catalog_telemetry = None
    if not args.audit_only and not args.skip_catalog_sync:
        print("Refreshing UxMorph catalog via UxMorphCheckService (JobId 103999)...", flush=True)
        catalog_telemetry = refresh_uxmorph_catalog(client, timeout_seconds=args.catalog_timeout)
        print(
            f"Catalog synced cleanly: uxMorph rows={catalog_telemetry['rowCount']} "
            f"bizVersion={catalog_telemetry['bizVersion']}",
            flush=True,
        )

    whitelist = client.root_stdout(f"cat {shlex.quote(WHITELIST_PATH)}", timeout=25)
    with tempfile.TemporaryDirectory(prefix="keihome-fetch-dbs-") as scratch:
        scratch_dir = Path(scratch)
        icon_db = pull_sqlite_db(client, ICON_DB_PATH, scratch_dir / "icon")
        morph_exists = client.root(
            f"[ -f {shlex.quote(UXMORPH_DB_PATH)} ] && echo yes || true", timeout=15
        ).stdout.strip() == "yes"
        morph_db = pull_sqlite_db(client, UXMORPH_DB_PATH, scratch_dir / "morph") if morph_exists else None
        cached_before = _cached_package_set(client)
        plan = build_catalog_plan(
            whitelist,
            icon_db,
            morph_db,
            cached_before,
            max_packages=args.max_packages,
            firmware_packages=_firmware_package_set(),
        )

    print(
        f"Catalog plan: uxMorphPublished={plan['uxMorphPublishedCount']} "
        f"(disused={plan['uxMorphDisusedCount']}, legacyOnly={len(plan['legacyOnly'])}), "
        f"upToDate={len(plan['upToDate'])}, needsDownload={len(plan['needsDownload'])} "
        f"(~{plan['estimatedDownloadBytes'] / 1024 / 1024:.2f} MiB), "
        f"disusedPresent={len(plan['disusedPresent'])}",
        flush=True,
    )

    errors: list[dict] = []
    failed_packages: list[str] = []
    downloaded_packages: list[str] = []
    if not args.audit_only and not args.catalog_only:
        client.root(
            f"rm -f {shlex.quote(DOWNLOAD_CACHE_DIR)}/*.zip && rm -rf {shlex.quote(RUNTIME_DIR)}/temp_u*",
            timeout=25,
            check=False,
        )
        expected_versions = {pkg: info["versionCode"] for pkg, info in plan["uxMorphPublished"].items()}
        remaining = list(plan["needsDownload"])
        for attempt in range(args.max_retries + 1):
            if not remaining:
                break
            if attempt > 0:
                print(f"Retry round {attempt}/{args.max_retries} for {len(remaining)} unresolved packages...", flush=True)
                client.root(
                    f"am force-stop {UXDESIGN_PKG} && rm -f {shlex.quote(DOWNLOAD_CACHE_DIR)}/*.zip && rm -rf {shlex.quote(RUNTIME_DIR)}/temp_u*",
                    timeout=25,
                    check=False,
                )
            next_remaining: list[str] = []
            for offset in range(0, len(remaining), args.batch_size):
                batch = remaining[offset:offset + args.batch_size]
                try:
                    done, pending, _ = _send_download_batch(
                        client, batch, expected_versions, batch_timeout=args.batch_timeout, expect_disused=False
                    )
                    downloaded_packages.extend(done)
                    next_remaining.extend(pending)
                    print(
                        f"[attempt {attempt + 1}] batch {offset + len(batch)}/{len(remaining)}: "
                        f"done={len(done)} pending={len(pending)}",
                        flush=True,
                    )
                except (subprocess.SubprocessError, RuntimeError) as exc:
                    errors.append({"attempt": attempt + 1, "packages": batch, "error": str(exc)[:512]})
                    next_remaining.extend(batch)
                    client.root(f"am force-stop {UXDESIGN_PKG}", timeout=20, check=False)
            remaining = next_remaining
        failed_packages = sorted(set(remaining))

        for offset in range(0, len(plan["disusedPresent"]), args.batch_size):
            batch = plan["disusedPresent"][offset:offset + args.batch_size]
            try:
                _send_download_batch(client, batch, expected_versions, batch_timeout=args.batch_timeout, expect_disused=True)
            except (subprocess.SubprocessError, RuntimeError) as exc:
                errors.append({"phase": "disused", "packages": batch, "error": str(exc)[:512]})

        client.root(
            f"am force-stop {UXDESIGN_PKG} && rm -f {shlex.quote(DOWNLOAD_CACHE_DIR)}/*.zip && rm -rf {shlex.quote(RUNTIME_DIR)}/temp_u*",
            timeout=25,
            check=False,
        )

    cached_files = _list_cached_files(client)
    report = {
        "schema": 2,
        "capturedAt": datetime.now(timezone.utc).isoformat(),
        "serial": client.serial,
        "fingerprint": client.fingerprint,
        "frameworkSha256": FRAMEWORK_SHA256,
        "downloaderSha256": DOWNLOADER_SHA256,
        "auditOnly": args.audit_only,
        "catalogOnly": args.catalog_only,
        "catalogTelemetry": catalog_telemetry,
        "whitelistVersion": plan["whitelistVersion"],
        "counts": {
            "whitelist": plan["whitelistCount"],
            "iconDb": plan["iconDbCount"],
            "uxMorphTotal": plan["uxMorphTotalCount"],
            "uxMorphPublished": plan["uxMorphPublishedCount"],
            "uxMorphDisused": plan["uxMorphDisusedCount"],
            "legacyOnly": len(plan["legacyOnly"]),
            "needsDownloadInitial": len(plan["needsDownload"]),
            "downloaded": len(set(downloaded_packages)),
            "failedDownloads": len(failed_packages),
            "cachedPackagesAfter": len(cached_files),
        },
        "failedPackages": failed_packages,
        "caseCollisionsSuperseded": plan["caseCollisionsSuperseded"],
        "legacyOnlyPackages": plan["legacyOnly"],
        "excludedInternalNames": plan["excludedInternalNames"],
        "requestErrors": errors,
        "uxMorphPublished": plan["uxMorphPublished"],
        "cachedFiles": cached_files,
    }
    atomic_write_text(args.report, json.dumps(report, ensure_ascii=False, indent=2) + "\n")
    print(f"Report written: {args.report}", flush=True)
    if failed_packages:
        raise RuntimeError(f"Download failed to converge for {len(failed_packages)} package(s): {failed_packages[:10]}")
    return report


def unpack(
    archive: Path,
    destination: Path,
    preferred_case_winners: dict[str, str] | None = None,
) -> tuple[dict[str, dict], list[str], dict[str, str]]:
    """Copy only validated package/PNG pairs, deduplicating case collisions cleanly before extraction."""
    files: dict[str, dict] = {}
    import_skipped: list[str] = []
    case_skipped: dict[str, str] = {}
    total = 0

    with tarfile.open(archive, "r:gz") as source:
        members = list(source)
        by_lower: dict[str, set[str]] = {}
        for member in members:
            path = PurePosixPath(member.name)
            if path.is_absolute() or ".." in path.parts:
                raise ValueError("Unsafe runtime archive path: " + member.name)
            if len(path.parts) == 2 and PACKAGE_RE.fullmatch(path.parts[0]) and ICON_FILE_RE.fullmatch(path.name):
                by_lower.setdefault(path.parts[0].lower(), set()).add(path.parts[0])

        winners_by_lower: dict[str, str] = {}
        for lower, variants in by_lower.items():
            if len(variants) == 1:
                winners_by_lower[lower] = next(iter(variants))
                continue
            preferred = (preferred_case_winners or {}).get(lower)
            if preferred and preferred in variants:
                winner = preferred
            else:
                winner = max(variants, key=lambda pkg: (any(ch.isupper() for ch in pkg), pkg))
            winners_by_lower[lower] = winner
            for variant in sorted(variants):
                if variant != winner:
                    case_skipped[variant] = winner

        for member in members:
            path = PurePosixPath(member.name)
            if len(path.parts) != 2 or not PACKAGE_RE.fullmatch(path.parts[0]) or not ICON_FILE_RE.fullmatch(path.name):
                continue
            if path.parts[0] != winners_by_lower.get(path.parts[0].lower()):
                continue
            if not member.isfile() or not 24 <= member.size <= MAX_FILE_BYTES:
                raise ValueError("Unsupported runtime icon: " + member.name)
            total += member.size
            key = path.as_posix()
            if key in files or len(files) >= MAX_FILES or total > MAX_TOTAL_BYTES:
                raise ValueError("Duplicate icon or runtime snapshot limit exceeded")
            with source.extractfile(member) as stream:
                data = stream.read(MAX_FILE_BYTES + 1)
            if len(data) != member.size:
                raise ValueError("Incomplete runtime icon: " + key)
            with Image.open(io.BytesIO(data)) as image:
                if image.format not in {"PNG", "JPEG", "WEBP"} or getattr(image, "is_animated", False) or max(image.size) > 4096:
                    raise ValueError("Unsupported runtime image: " + key)
                size, image_format = list(image.size), image.format
                image.verify()
            target = destination / key
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(data)
            stem = path.stem
            if not IMPORT_STEM_RE.fullmatch(stem) or IMPORTER.MULTI_CELL_RUNTIME_RE.search(stem):
                import_skipped.append(key)
            files[key] = {"sha256": digest_bytes(data), "bytes": len(data), "size": size, "format": image_format}
    if not files:
        raise ValueError("Empty runtime snapshot; previous artwork was preserved")
    return dict(sorted(files.items())), sorted(import_skipped), dict(sorted(case_skipped.items()))


def publish(stage: Path, destination: Path, stamp: str, keep_backups: int = 1) -> Path | None:
    """Atomically publish a validated snapshot, keeping only the latest `keep_backups` previous dirs."""
    if destination.is_symlink() or (destination.exists() and not destination.is_dir()):
        raise ValueError("Runtime destination must be a real directory")
    backup = destination.with_name(destination.name + ".previous-" + stamp)
    if backup.exists():
        raise ValueError("Snapshot backup already exists: " + str(backup))
    previous = destination.exists()
    if previous:
        destination.rename(backup)
    try:
        stage.rename(destination)
    except BaseException:
        if previous:
            backup.rename(destination)
        raise
    if keep_backups >= 0:
        old_backups = sorted(
            p for p in destination.parent.glob(destination.name + ".previous-*")
            if p.is_dir() and not p.is_symlink()
        )
        for obsolete in old_backups[:-keep_backups] if keep_backups > 0 else old_backups:
            shutil.rmtree(obsolete)
    return backup if previous else None


def _load_preferred_case_winners(fetch_report_path: Path | None = None) -> dict[str, str]:
    report_path = fetch_report_path or (ROOT / ".artifacts/inputs/coloros/cloud-fetch.json")
    if not report_path.is_file():
        return {}
    report = json.loads(report_path.read_text(encoding="utf-8"))
    uxmorph_published = report.get("uxMorphPublished") or {}
    if not isinstance(uxmorph_published, dict):
        return {}
    winners, _ = resolve_case_winners(uxmorph_published, _firmware_package_set())
    return winners


def cmd_capture(args: argparse.Namespace) -> dict:
    client = AdbClient(args.serial, allow_non_emulator=args.allow_non_emulator)
    client.verify_source_device(require_downloader=False)
    destination = args.output.absolute()
    destination.parent.mkdir(parents=True, exist_ok=True)
    preferred_winners = _load_preferred_case_winners()

    client.root(f"am force-stop {UXDESIGN_PKG}", timeout=20)
    remote_tar = f"/data/local/tmp/keihome-coloros-runtime-{os.getpid()}-{random.randint(1000, 9999)}.tar.gz"
    now = datetime.now(timezone.utc)
    stamp = now.strftime("%Y%m%dT%H%M%S%fZ")
    try:
        client.root(
            f"tar --exclude='./temp_u*' -czf {shlex.quote(remote_tar)} -C {RUNTIME_DIR} . && "
            f"chmod 0644 {shlex.quote(remote_tar)}",
            timeout=180,
        )
        remote_bytes = int(client.shell(f"stat -c %s {shlex.quote(remote_tar)}", timeout=15).stdout.strip())
        if remote_bytes <= 0 or remote_bytes > MAX_TOTAL_BYTES:
            raise ValueError(f"Runtime archive size {remote_bytes} out of bounds (limit {MAX_TOTAL_BYTES})")
        with tempfile.TemporaryDirectory(prefix=".runtime-capture-", dir=destination.parent) as scratch_dir:
            scratch = Path(scratch_dir)
            archive = scratch / "runtime.tar.gz"
            client.run_adb("pull", remote_tar, str(archive), timeout=180)
            archive_sha = digest_file(archive)
            stage = scratch / "validated"
            stage.mkdir()
            files, import_skipped, case_skipped = unpack(archive, stage, preferred_case_winners=preferred_winners)
            previous = {
                p.relative_to(destination).as_posix(): digest_bytes(p.read_bytes())
                for p in destination.glob("*/*.png")
                if p.is_file() and not p.is_symlink()
            } if destination.is_dir() else {}
            prev_pkgs = {k.split("/")[0] for k in previous}
            new_pkgs = {k.split("/")[0] for k in files}
            if not args.allow_shrink and prev_pkgs and len(new_pkgs) < int(len(prev_pkgs) * 0.9):
                raise ValueError(
                    f"Runtime package count shrank from {len(prev_pkgs)} to {len(new_pkgs)} (>10%); "
                    f"refusing overwrite without --allow-shrink"
                )
            changes = {
                "added": sorted(set(files) - set(previous)),
                "changed": sorted(key for key in files.keys() & previous.keys() if files[key]["sha256"] != previous[key]),
                "removed": sorted(set(previous) - set(files)),
            }
            report = {
                "schema": 1,
                "capturedAt": now.isoformat(),
                "serial": client.serial,
                "fingerprint": client.fingerprint,
                "frameworkSha256": FRAMEWORK_SHA256,
                "source": RUNTIME_DIR,
                "archiveSha256": archive_sha,
                "packageCount": len(new_pkgs),
                "fileCount": len(files),
                "importSkippedFiles": import_skipped,
                "caseCollisionsSuperseded": case_skipped,
                "files": files,
                "changes": changes,
            }
            backup = publish(stage, destination, stamp, keep_backups=args.keep_backups)
            report["previousSnapshot"] = str(backup) if backup else None
            report_path = destination.with_name(destination.name + ".snapshot.json")
            atomic_write_text(report_path, json.dumps(report, ensure_ascii=False, indent=2) + "\n")
    finally:
        client.root(f"rm -f {shlex.quote(remote_tar)}", timeout=20, check=False)

    print(
        f"Captured {len(files)} images across {len(new_pkgs)} packages "
        f"(added={len(changes['added'])}, changed={len(changes['changed'])}, removed={len(changes['removed'])})",
        flush=True,
    )
    return report


def audit_snapshot(
    snapshot_path: Path,
    aliases_path: Path,
    exclusions_path: Path,
    fallback_exclusions_path: Path,
) -> dict:
    """Run offline collision, alias conflict, sensitive namespace, and anchor checks on captured snapshot."""
    snapshot = json.loads(snapshot_path.read_text(encoding="utf-8"))
    files: dict[str, dict] = snapshot.get("files", {})
    aliases: dict = json.loads(aliases_path.read_text(encoding="utf-8"))
    exclusions: dict[str, str] = json.loads(exclusions_path.read_text(encoding="utf-8"))
    fallback_exclusions: dict[str, str] = json.loads(fallback_exclusions_path.read_text(encoding="utf-8"))

    by_pkg: dict[str, dict[str, dict]] = {}
    for rel, meta in files.items():
        if "/" not in rel:
            continue
        pkg, leaf = rel.split("/", 1)
        by_pkg.setdefault(pkg, {})[leaf] = meta

    alias_sources = {
        (val.split("/", 1)[0] if isinstance(val, str) else val["package"])
        for val in aliases.values()
    }
    alias_collisions: list[str] = []
    for target in sorted(aliases):
        if "/" not in target:
            if target in by_pkg and target not in exclusions:
                alias_collisions.append(target)
        else:
            t_pkg, t_act = target.split("/", 1)
            leaves = by_pkg.get(t_pkg, {})
            if f"{t_pkg}/ux_component.png" in files and any(k.startswith(f"{t_act}_") for k in leaves):
                if t_pkg not in exclusions:
                    alias_collisions.append(target)
    for reserved in ("com.android.thememanager", "com.miui.themestore"):
        if reserved in by_pkg and reserved not in exclusions:
            alias_collisions.append(reserved)
    alias_collisions = sorted(set(alias_collisions))

    case_groups: dict[str, list[str]] = {}
    for pkg in sorted(by_pkg):
        case_groups.setdefault(pkg.lower(), []).append(pkg)
    case_collisions = {k: v for k, v in sorted(case_groups.items()) if len(v) > 1}

    added_set = {k.split("/")[0] for k in snapshot.get("changes", {}).get("added", [])}
    sensitive_unreviewed = sorted(
        pkg for pkg in by_pkg
        if pkg.startswith(SENSITIVE_PREFIXES)
        and pkg not in exclusions
        and pkg not in fallback_exclusions
        and pkg not in alias_sources
    )
    new_sensitive_packages = sorted(set(sensitive_unreviewed) & added_set)

    pair_hashes: dict[tuple[str, str | None], list[str]] = {}
    for pkg, leaves in by_pkg.items():
        if pkg in exclusions:
            continue
        recfg = leaves.get("recfg.png")
        if recfg and "sha256" in recfg:
            recbg_sha = (leaves.get("recbg.png") or {}).get("sha256")
            pair_hashes.setdefault((recfg["sha256"], recbg_sha), []).append(pkg)
    sensitive_duplicates = []
    brand_duplicates = []
    for (fg_sha, bg_sha), pkgs in sorted(pair_hashes.items()):
        if len(pkgs) <= 1:
            continue
        sorted_pkgs = sorted(pkgs)
        entry = {"recfgSha256": fg_sha, "recbgSha256": bg_sha, "packages": sorted_pkgs}
        is_allowed = any(set(sorted_pkgs).issubset(group) for group in ALLOWED_SENSITIVE_DUPLICATES)
        has_strict = any(p.startswith(STRICT_DUPLICATE_PREFIXES) for p in sorted_pkgs)
        if has_strict and not is_allowed:
            sensitive_duplicates.append(entry)
        else:
            brand_duplicates.append(entry)

    anchor_issues: list[str] = []
    for pkg in ANCHOR_PACKAGES:
        leaves = by_pkg.get(pkg)
        if not leaves:
            anchor_issues.append(f"missing_package:{pkg}")
            continue
        has_day = any(k == "recfg.png" or k.endswith("_recfg.png") for k in leaves)
        if not has_day:
            anchor_issues.append(f"missing_day_recfg:{pkg}")

    changed_set = {k.split("/")[0] for k in snapshot.get("changes", {}).get("changed", [])}
    excluded_changed = sorted(changed_set & (set(exclusions) | set(fallback_exclusions)))

    return {
        "packageCount": len(by_pkg),
        "fileCount": len(files),
        "caseCollisions": case_collisions,
        "aliasCollisions": alias_collisions,
        "sensitiveUnreviewed": sensitive_unreviewed,
        "newSensitivePackages": new_sensitive_packages,
        "sensitiveDuplicates": sensitive_duplicates,
        "brandDuplicates": brand_duplicates,
        "anchorIssues": anchor_issues,
        "excludedChanged": excluded_changed,
    }


def cmd_audit(args: argparse.Namespace) -> dict:
    report = audit_snapshot(
        args.snapshot,
        args.aliases,
        args.exclusions,
        args.fallback_exclusions,
    )
    print(json.dumps(report, ensure_ascii=False, indent=2))
    failures = []
    if report["caseCollisions"]:
        failures.append(f"case collisions: {report['caseCollisions']}")
    if report["aliasCollisions"]:
        failures.append(f"alias collisions: {report['aliasCollisions']}")
    if report["anchorIssues"]:
        failures.append(f"anchor issues: {report['anchorIssues']}")
    if report["sensitiveDuplicates"] and not args.acknowledge_risks:
        failures.append(f"sensitive duplicate (recfg+recbg) hashes: {report['sensitiveDuplicates']}")
    if failures:
        raise RuntimeError("Audit failed: " + "; ".join(failures))
    return report


def _run_prepare_builtins(max_blob_mib: float) -> dict:
    uv = shutil.which("uv")
    if not uv:
        raise RuntimeError("uv executable is required to run prepare-coloros-builtins.py (resvg-py)")
    proc = subprocess.run(
        [uv, "run", "--with", "pillow", "--with", "resvg-py", "python", str(ROOT / "scripts/prepare-coloros-builtins.py")],
        cwd=ROOT,
        timeout=300,
        check=True,
    )
    if proc.returncode != 0:
        raise RuntimeError("prepare-coloros-builtins.py failed")
    pack_spec = importlib.util.spec_from_file_location("pack_builtins", ROOT / "scripts/pack-builtin-icons.py")
    pack_mod = importlib.util.module_from_spec(pack_spec)
    pack_spec.loader.exec_module(pack_mod)
    generated_dir = ROOT / ".artifacts/generated/assets/builtin-icon-packs"
    packs = sorted(generated_dir.glob("*.zip"))
    with tempfile.TemporaryDirectory(prefix="keihome-pack-dryrun-") as tmp:
        catalog = pack_mod.pack(packs, Path(tmp))
    blob_mib = catalog["blobBytes"] / (1024 * 1024)
    print(
        f"Packed dry-run: {len(catalog['packs'])} profiles, {len(catalog['objects'])} objects, "
        f"objects.kicons={blob_mib:.2f} MiB",
        flush=True,
    )
    if blob_mib > max_blob_mib:
        raise RuntimeError(f"objects.kicons size {blob_mib:.2f} MiB exceeds budget {max_blob_mib:.2f} MiB")
    return {"packs": len(catalog["packs"]), "objects": len(catalog["objects"]), "blobBytes": catalog["blobBytes"]}


def cmd_sync(args: argparse.Namespace) -> dict:
    fetch_report = cmd_fetch(args)
    if args.audit_only or args.catalog_only:
        return {"fetch": fetch_report}
    capture_report = cmd_capture(args)
    audit_report = cmd_audit(args)
    pack_report = _run_prepare_builtins(args.max_blob_mib)
    return {"fetch": fetch_report, "capture": capture_report, "audit": audit_report, "pack": pack_report}


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="command")

    def add_device_args(p: argparse.ArgumentParser) -> None:
        p.add_argument("--serial", required=True, help="Explicit ColorOS ADB serial (e.g. emulator-5574)")
        p.add_argument("--allow-non-emulator", action="store_true", help="Allow physical ColorOS device after explicit review")

    def add_fetch_args(p: argparse.ArgumentParser) -> None:
        p.add_argument("--report", type=Path, default=ROOT / ".artifacts/inputs/coloros/cloud-fetch.json")
        p.add_argument("--audit-only", action="store_true", help="Strictly read-only probe without modifying device state")
        p.add_argument("--catalog-only", action="store_true", help="Sync UxMorph catalog and report delta without downloading icons")
        p.add_argument("--skip-catalog-sync", action="store_true", help="Use current UxMorph.db without re-running Job 103999")
        p.add_argument("--batch-size", type=int, default=20, help="Packages per LaunchIconService batch (1..25)")
        p.add_argument("--batch-timeout", type=int, default=60, help="Seconds to wait for each batch to converge")
        p.add_argument("--catalog-timeout", type=int, default=120, help="Seconds to wait for UxMorphCheckService")
        p.add_argument("--max-retries", type=int, default=2)
        p.add_argument("--max-packages", type=int, default=DEFAULT_MAX_PACKAGES)

    def add_capture_args(p: argparse.ArgumentParser) -> None:
        p.add_argument("--output", type=Path, default=ROOT / ".artifacts/inputs/coloros/runtime-uxicons")
        p.add_argument("--keep-backups", type=int, default=1, help="Number of .previous-* snapshots to retain")
        p.add_argument("--allow-shrink", action="store_true", help="Allow >10%% drop in captured package count")

    def add_audit_args(p: argparse.ArgumentParser) -> None:
        p.add_argument("--snapshot", type=Path, default=ROOT / ".artifacts/inputs/coloros/runtime-uxicons.snapshot.json")
        p.add_argument("--aliases", type=Path, default=ROOT / "docs/coloros-hyperos-aliases.json")
        p.add_argument("--exclusions", type=Path, default=ROOT / "docs/coloros-hyperos-exclusions.json")
        p.add_argument("--fallback-exclusions", type=Path, default=ROOT / "docs/coloros-runtime-fallback-exclusions.json")
        p.add_argument("--acknowledge-risks", action="store_true", help="Do not fail audit on duplicate recfg hashes")

    p_fetch = sub.add_parser("fetch", help="Sync cloud catalog via Job 103999 and download missing/updated runtime icons")
    add_device_args(p_fetch)
    add_fetch_args(p_fetch)

    p_capture = sub.add_parser("capture", help="Safely pull and validate /data/oplus/uxicons into local snapshot")
    add_device_args(p_capture)
    add_capture_args(p_capture)

    p_audit = sub.add_parser("audit", help="Audit local runtime-uxicons snapshot against aliases, exclusions, and anchors")
    add_audit_args(p_audit)

    p_sync = sub.add_parser("sync", help="Run full fetch -> capture -> audit -> prepare-coloros-builtins pipeline")
    add_device_args(p_sync)
    add_fetch_args(p_sync)
    add_capture_args(p_sync)
    add_audit_args(p_sync)
    p_sync.add_argument("--max-blob-mib", type=float, default=DEFAULT_MAX_BLOB_MIB)

    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    if args.command is None:
        parser.print_help()
        return 2
    if hasattr(args, "batch_size") and not 1 <= args.batch_size <= 25:
        parser.error("--batch-size must be between 1 and 25")
    try:
        if args.command == "fetch":
            cmd_fetch(args)
        elif args.command == "capture":
            cmd_capture(args)
        elif args.command == "audit":
            cmd_audit(args)
        elif args.command == "sync":
            cmd_sync(args)
    except (OSError, ValueError, RuntimeError, ET.ParseError, sqlite3.Error, subprocess.SubprocessError) as failure:
        print(f"ColorOS sync failed: {failure}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
