#!/usr/bin/env python3
"""Bounded, read-only ADB inspection CLI for KeiHome."""

from __future__ import annotations

import argparse
from dataclasses import dataclass
import json
from pathlib import Path
import re
import subprocess
import sys
from typing import Any, Sequence

DEFAULT_PACKAGE = "os.kei.hyper.home"
DEFAULT_HOSTS = (
    "os.kei.hyper.home",
    "com.miui.home",
    "com.android.systemui",
    "com.android.thememanager",
    "com.miui.miwallpaper",
)

PNG_MAGIC = b"\x89PNG\r\n\x1a\n"
PROP_KEYS = (
    "ro.product.model",
    "ro.build.version.release",
    "ro.build.version.sdk",
    "ro.mi.os.version.name",
    "ro.build.fingerprint",
)

SAFE_PACKAGE_RE = re.compile(r"^[A-Za-z0-9._]+$")
SAFE_HOST_RE = re.compile(r"^[A-Za-z0-9._:]+$")
SAFE_FILENAME_RE = re.compile(r"^[A-Za-z0-9._-]+$")
SAFE_BUFFER_RE = re.compile(r"^[A-Za-z0-9_,]+$")
SAFE_DISPLAY_ID_RE = re.compile(r"^[0-9]+$")
GETPROP_LINE_RE = re.compile(r"^\[([^\]]+)\]: \[(.*)\]$")
DISPLAY_ID_LINE_RE = re.compile(
    r"^Display\s+([0-9]+)\s+\(HWC display\s+([0-9]+)\):(.*)$"
)
MULTI_DISPLAY_WARNING = b"[Warning] Multiple displays were found"


class InspectError(RuntimeError):
    """Raised when an inspection command or input validation fails."""


@dataclass(frozen=True)
class AdbResult:
    stdout: str | bytes
    stderr: str | bytes
    returncode: int


def clamp_int(value: int, minimum: int, maximum: int) -> int:
    return max(minimum, min(value, maximum))


def validate_package(package: str) -> str:
    if not package or not SAFE_PACKAGE_RE.fullmatch(package):
        raise InspectError(f"Invalid Android package name: {package!r}")
    return package


def validate_host(host: str) -> str:
    if not host or not SAFE_HOST_RE.fullmatch(host):
        raise InspectError(f"Invalid process/host name: {host!r}")
    return host


def validate_filename(filename: str, *, require_xml: bool = False) -> str:
    if (
        not filename
        or "/" in filename
        or "\\" in filename
        or ".." in filename
        or not SAFE_FILENAME_RE.fullmatch(filename)
    ):
        raise InspectError(f"Invalid safe filename: {filename!r}")
    if require_xml and not filename.endswith(".xml"):
        return f"{filename}.xml"
    return filename


def validate_buffer(buffer_name: str) -> str:
    if not buffer_name or not SAFE_BUFFER_RE.fullmatch(buffer_name):
        raise InspectError(f"Invalid logcat buffer name: {buffer_name!r}")
    return buffer_name


def validate_display_id(display_id: str) -> str:
    if not display_id or not SAFE_DISPLAY_ID_RE.fullmatch(display_id):
        raise InspectError(f"Invalid display ID: {display_id!r}")
    return display_id


def parse_surfaceflinger_displays(output: str) -> list[dict[str, str]]:
    displays: list[dict[str, str]] = []
    for raw_line in output.splitlines():
        line = raw_line.strip()
        match = DISPLAY_ID_LINE_RE.match(line)
        if not match:
            continue
        displays.append(
            {
                "id": match.group(1),
                "hwc_display": match.group(2),
                "details": match.group(3).strip(),
            }
        )
    return displays


def select_display_id(displays: Sequence[dict[str, str]], selector: str) -> str:
    if not displays:
        raise InspectError("No SurfaceFlinger displays reported by device")
    if selector == "primary":
        for item in displays:
            if item["hwc_display"] == "0":
                return item["id"]
        return displays[0]["id"]
    if selector in ("secondary", "rear"):
        for item in displays:
            if item["hwc_display"] != "0":
                return item["id"]
        if len(displays) >= 2:
            return displays[1]["id"]
        raise InspectError(f"No {selector} display found (device reported 1 display)")
    return validate_display_id(selector)


def extract_png_payload(raw: bytes) -> tuple[bytes, str]:
    if raw.startswith(PNG_MAGIC):
        return raw, ""
    index = raw.find(PNG_MAGIC)
    if index > 0:
        prefix = raw[:index]
        # Only strip leading text/warning lines that end before the PNG signature.
        if prefix.endswith((b"\n", b"\r")) and all(
            b in (9, 10, 13) or 32 <= b <= 126 for b in prefix
        ):
            return raw[index:], prefix.decode("ascii", errors="replace").strip()
    raise InspectError(
        f"screencap did not return valid PNG data (got {len(raw)} bytes)"
    )


def compile_pattern(pattern: str | None, ignore_case: bool) -> re.Pattern[str] | None:
    if pattern is None:
        return None
    flags = re.IGNORECASE if ignore_case else 0
    try:
        return re.compile(pattern, flags)
    except re.error as exc:
        raise InspectError(f"Invalid regex pattern {pattern!r}: {exc}") from exc


def filter_lines(
    lines: Sequence[str],
    regex: re.Pattern[str] | None,
    max_matches: int,
) -> dict[str, Any]:
    cap = max(1, max_matches)
    if regex is None:
        matched = list(lines)
    else:
        matched = [line for line in lines if regex.search(line)]
    truncated = len(matched) > cap
    return {
        "total_lines": len(lines),
        "matched_lines": len(matched),
        "truncated": truncated,
        "lines": matched[:cap],
    }


def run_adb(
    adb_args: Sequence[str],
    *,
    serial: str | None = None,
    timeout: int = 15,
    text: bool = True,
    check: bool = True,
) -> AdbResult:
    cmd = ["adb"]
    if serial:
        cmd.extend(["-s", serial])
    cmd.extend(adb_args)

    kwargs: dict[str, Any] = {
        "capture_output": True,
        "text": text,
        "timeout": timeout,
    }
    if text:
        kwargs["errors"] = "replace"

    try:
        proc = subprocess.run(cmd, **kwargs)
    except FileNotFoundError as exc:
        raise InspectError("adb binary not found in PATH") from exc
    except subprocess.TimeoutExpired as exc:
        raise InspectError(
            f"adb command timed out after {timeout}s: {' '.join(cmd)}"
        ) from exc

    if check and proc.returncode != 0:
        err = (
            proc.stderr.strip()
            if isinstance(proc.stderr, str)
            else proc.stderr.decode("utf-8", errors="replace").strip()
        )
        out = (
            proc.stdout.strip()
            if isinstance(proc.stdout, str)
            else proc.stdout.decode("utf-8", errors="replace").strip()
        )
        detail = err or out or f"exit code {proc.returncode}"
        raise InspectError(f"adb command failed ({proc.returncode}): {detail}")

    return AdbResult(stdout=proc.stdout, stderr=proc.stderr, returncode=proc.returncode)


def parse_devices_output(output: str) -> list[dict[str, str]]:
    devices: list[dict[str, str]] = []
    for raw_line in output.splitlines():
        line = raw_line.strip()
        if not line or line.startswith("List of devices attached") or line.startswith("*"):
            continue
        parts = line.split(None, 2)
        if len(parts) < 2:
            continue
        devices.append(
            {
                "serial": parts[0],
                "state": parts[1],
                "details": parts[2] if len(parts) > 2 else "",
            }
        )
    return devices


def parse_getprop_output(output: str, keys: Sequence[str] = PROP_KEYS) -> dict[str, str]:
    all_props: dict[str, str] = {}
    for line in output.splitlines():
        match = GETPROP_LINE_RE.match(line.strip())
        if match:
            all_props[match.group(1)] = match.group(2)
    return {key: all_props.get(key, "") for key in keys}


def parse_pidof_summary(output: str, hosts: Sequence[str]) -> dict[str, list[str]]:
    pids: dict[str, list[str]] = {host: [] for host in hosts}
    for line in output.splitlines():
        if ":" not in line:
            continue
        host, raw_pids = line.split(":", 1)
        host = host.strip()
        if host in pids:
            pids[host] = [p for p in raw_pids.strip().split() if p]
    return pids


def parse_dumpsys_package(output: str) -> dict[str, str]:
    info: dict[str, str] = {
        "installed": "false",
        "versionCode": "",
        "versionName": "",
        "firstInstallTime": "",
        "lastUpdateTime": "",
        "codePath": "",
    }
    if "Unable to find package:" in output or not output.strip():
        return info

    for raw_line in output.splitlines():
        line = raw_line.strip()
        if line.startswith("versionCode="):
            info["installed"] = "true"
            m = re.search(r"versionCode=([^\s]+)", line)
            if m:
                info["versionCode"] = m.group(1)
        elif line.startswith("versionName="):
            info["versionName"] = line.split("=", 1)[1].strip()
        elif line.startswith("firstInstallTime="):
            info["firstInstallTime"] = line.split("=", 1)[1].strip()
        elif line.startswith("lastUpdateTime="):
            info["lastUpdateTime"] = line.split("=", 1)[1].strip()
        elif line.startswith("codePath="):
            info["codePath"] = line.split("=", 1)[1].strip()
    return info


def parse_focused_windows(output: str) -> dict[str, list[str]]:
    current_focus: list[str] = []
    focused_app: list[str] = []
    for raw_line in output.splitlines():
        line = raw_line.strip()
        if "mCurrentFocus=" in line:
            current_focus.append(line)
        elif "mFocusedApp=" in line:
            focused_app.append(line)
    return {
        "mCurrentFocus": current_focus,
        "mFocusedApp": focused_app,
    }


def cmd_devices(_args: argparse.Namespace) -> dict[str, Any]:
    res = run_adb(["devices", "-l"], timeout=10)
    assert isinstance(res.stdout, str)
    return {"devices": parse_devices_output(res.stdout)}


def cmd_status(args: argparse.Namespace) -> dict[str, Any]:
    package = validate_package(args.package)
    hosts_raw = args.hosts.split(",") if args.hosts else list(DEFAULT_HOSTS)
    hosts = [validate_host(h.strip()) for h in hosts_raw if h.strip()]

    props_res = run_adb(["shell", "timeout", "10", "getprop"], serial=args.serial, timeout=15)
    assert isinstance(props_res.stdout, str)
    props = parse_getprop_output(props_res.stdout)

    pid_map: dict[str, list[str]] = {}
    if hosts:
        loop_cmd = "; ".join(f'echo "{h}:$(pidof {h} 2>/dev/null)"' for h in hosts)
        pid_res = run_adb(
            ["shell", "timeout", "10", "sh", "-c", loop_cmd],
            serial=args.serial,
            timeout=15,
            check=False,
        )
        assert isinstance(pid_res.stdout, str)
        pid_map = parse_pidof_summary(pid_res.stdout, hosts)

    pkg_res = run_adb(
        ["shell", "timeout", "10", "dumpsys", "package", package],
        serial=args.serial,
        timeout=15,
        check=False,
    )
    assert isinstance(pkg_res.stdout, str)
    pkg_info = parse_dumpsys_package(pkg_res.stdout)

    win_res = run_adb(
        ["shell", "timeout", "10", "dumpsys", "window", "displays"],
        serial=args.serial,
        timeout=15,
        check=False,
    )
    assert isinstance(win_res.stdout, str)
    focus = parse_focused_windows(win_res.stdout)

    return {
        "package": package,
        "props": props,
        "pids": pid_map,
        "package_info": pkg_info,
        "focus": focus,
    }


def cmd_logcat(args: argparse.Namespace) -> dict[str, Any]:
    buf = validate_buffer(args.buffer)
    regex = compile_pattern(args.pattern, args.ignore_case)
    lines_count = clamp_int(args.lines, 1, 5000)

    adb_args = ["logcat", "-d", "-b", buf]
    if args.since:
        adb_args.extend(["-T", args.since])
    else:
        adb_args.extend(["-t", str(lines_count)])

    res = run_adb(adb_args, serial=args.serial, timeout=20)
    assert isinstance(res.stdout, str)
    filtered = filter_lines(res.stdout.splitlines(), regex, args.max_matches)
    return {
        "buffer": buf,
        "since": args.since,
        "requested_lines": None if args.since else lines_count,
        **filtered,
    }


def cmd_lspd_log(args: argparse.Namespace) -> dict[str, Any]:
    kind = getattr(args, "kind", "verbose") or "verbose"
    if kind not in ("verbose", "modules"):
        raise InspectError(f"Invalid lspd-log kind: {kind!r}")
    glob_pattern = f"/data/adb/lspd/log/{kind}_*.log"

    if args.list:
        shell_cmd = f"ls -1t {glob_pattern} 2>/dev/null | head -n 20"
        res = run_adb(
            ["shell", "timeout", "15", "su", "-c", shell_cmd],
            serial=args.serial,
            timeout=20,
            check=False,
        )
        assert isinstance(res.stdout, str)
        paths = [line.strip() for line in res.stdout.splitlines() if line.strip()]
        return {
            "kind": kind,
            "files": [
                {"name": Path(p).name, "path": p} for p in paths
            ]
        }

    scan_lines = clamp_int(args.scan_lines, 1, 20000)
    regex = compile_pattern(args.pattern, args.ignore_case)

    if args.file:
        safe_name = validate_filename(args.file)
        target = f"/data/adb/lspd/log/{safe_name}"
        shell_cmd = f"echo __FILE__:{target}; tail -n {scan_lines} {target}"
    else:
        shell_cmd = (
            f"f=$(ls -1t {glob_pattern} 2>/dev/null | head -n 1); "
            '[ -n "$f" ] || exit 3; '
            'echo "__FILE__:$f"; '
            f'tail -n {scan_lines} "$f"'
        )

    res = run_adb(
        ["shell", "timeout", "15", "su", "-c", shell_cmd],
        serial=args.serial,
        timeout=20,
    )
    assert isinstance(res.stdout, str)

    raw_lines = res.stdout.splitlines()
    selected_file = ""
    content_lines = raw_lines
    if raw_lines and raw_lines[0].startswith("__FILE__:"):
        selected_file = raw_lines[0].split(":", 1)[1].strip()
        content_lines = raw_lines[1:]

    filtered = filter_lines(content_lines, regex, args.max_matches)
    return {
        "kind": kind,
        "file": selected_file,
        "scan_lines": scan_lines,
        **filtered,
    }


def resolve_prefs_dir(package: str, storage: str) -> str:
    if storage == "de":
        return f"/data/user_de/0/{package}/shared_prefs"
    if storage == "ce":
        return f"/data/data/{package}/shared_prefs"
    raise InspectError(f"Invalid prefs storage: {storage!r} (expected 'ce' or 'de')")


def cmd_prefs(args: argparse.Namespace) -> dict[str, Any]:
    package = validate_package(args.package)
    storage = getattr(args, "storage", "ce") or "ce"
    prefs_dir = resolve_prefs_dir(package, storage)

    if not args.name:
        shell_cmd = f"ls -1 {prefs_dir}/ 2>/dev/null | head -n 200"
        res = run_adb(
            ["shell", "timeout", "10", "su", "-c", shell_cmd],
            serial=args.serial,
            timeout=15,
            check=False,
        )
        assert isinstance(res.stdout, str)
        files = [line.strip() for line in res.stdout.splitlines() if line.strip()]
        return {
            "package": package,
            "storage": storage,
            "dir": prefs_dir,
            "files": files,
        }

    safe_name = validate_filename(args.name, require_xml=True)
    regex = compile_pattern(args.pattern, args.ignore_case)
    target = f"{prefs_dir}/{safe_name}"
    shell_cmd = f"head -n 2000 {target}"
    res = run_adb(
        ["shell", "timeout", "10", "su", "-c", shell_cmd],
        serial=args.serial,
        timeout=15,
    )
    assert isinstance(res.stdout, str)
    filtered = filter_lines(res.stdout.splitlines(), regex, args.max_matches)
    return {
        "package": package,
        "storage": storage,
        "file": target,
        **filtered,
    }


def cmd_app_logs(args: argparse.Namespace) -> dict[str, Any]:
    package = validate_package(args.package)
    logs_dir = f"/data/data/{package}/files/app-logs"

    if args.list:
        shell_cmd = f"ls -1t {logs_dir}/ 2>/dev/null | head -n 50"
        res = run_adb(
            ["shell", "timeout", "10", "su", "-c", shell_cmd],
            serial=args.serial,
            timeout=15,
            check=False,
        )
        assert isinstance(res.stdout, str)
        files = [line.strip() for line in res.stdout.splitlines() if line.strip()]
        return {
            "package": package,
            "dir": logs_dir,
            "files": [{"name": name, "path": f"{logs_dir}/{name}"} for name in files],
        }

    scan_lines = clamp_int(args.scan_lines, 1, 20000)
    regex = compile_pattern(args.pattern, args.ignore_case)

    if args.file:
        safe_name = validate_filename(args.file)
        target = f"{logs_dir}/{safe_name}"
        shell_cmd = f"echo __FILE__:{target}; tail -n {scan_lines} {target}"
    else:
        shell_cmd = (
            f"f=$(ls -1t {logs_dir}/*.log 2>/dev/null | head -n 1); "
            '[ -n "$f" ] || exit 3; '
            'echo "__FILE__:$f"; '
            f'tail -n {scan_lines} "$f"'
        )

    res = run_adb(
        ["shell", "timeout", "15", "su", "-c", shell_cmd],
        serial=args.serial,
        timeout=20,
    )
    assert isinstance(res.stdout, str)

    raw_lines = res.stdout.splitlines()
    selected_file = ""
    content_lines = raw_lines
    if raw_lines and raw_lines[0].startswith("__FILE__:"):
        selected_file = raw_lines[0].split(":", 1)[1].strip()
        content_lines = raw_lines[1:]

    filtered = filter_lines(content_lines, regex, args.max_matches)
    return {
        "package": package,
        "file": selected_file,
        "scan_lines": scan_lines,
        **filtered,
    }


def parse_tombstones_output(output: str) -> list[dict[str, Any]]:
    entries: list[dict[str, Any]] = []
    for raw_line in output.splitlines():
        line = raw_line.strip()
        if not line:
            continue
        parts = line.rsplit(None, 2)
        if len(parts) != 3:
            continue
        path, mtime_raw, size_raw = parts
        try:
            mtime = int(mtime_raw)
            size = int(size_raw)
        except ValueError:
            continue
        entries.append(
            {
                "name": Path(path).name,
                "path": path,
                "mtime": mtime,
                "size": size,
            }
        )
    entries.sort(key=lambda item: (item["mtime"], item["name"]), reverse=True)
    return entries


def cmd_tombstones(args: argparse.Namespace) -> dict[str, Any]:
    limit = clamp_int(args.limit, 1, 100)
    crash_lines = clamp_int(args.crash_lines, 1, 2000)
    regex = compile_pattern(args.pattern, args.ignore_case)

    shell_cmd = (
        f"ls -1t /data/tombstones/tombstone_* 2>/dev/null | head -n {limit} "
        "| while IFS= read -r f; do stat -c '%n %Y %s' \"$f\" 2>/dev/null; done"
    )
    res = run_adb(
        ["shell", "timeout", "15", "su", "-c", shell_cmd],
        serial=args.serial,
        timeout=20,
        check=False,
    )
    assert isinstance(res.stdout, str)
    files = parse_tombstones_output(res.stdout)

    crash_adb = ["logcat", "-d", "-b", "crash"]
    if args.since:
        crash_adb.extend(["-T", args.since])
    else:
        crash_adb.extend(["-t", str(crash_lines)])
    crash_res = run_adb(crash_adb, serial=args.serial, timeout=20, check=False)
    assert isinstance(crash_res.stdout, str)
    crash_filtered = filter_lines(crash_res.stdout.splitlines(), regex, args.max_matches)
    return {
        "files": files,
        "crash_buffer": crash_filtered,
    }


def query_displays(serial: str | None) -> list[dict[str, str]]:
    res = run_adb(
        ["shell", "timeout", "10", "dumpsys", "SurfaceFlinger", "--display-id"],
        serial=serial,
        timeout=15,
    )
    assert isinstance(res.stdout, str)
    return parse_surfaceflinger_displays(res.stdout)


def cmd_screenshot(args: argparse.Namespace) -> dict[str, Any]:
    if args.list_displays:
        return {"displays": query_displays(args.serial)}

    if not args.out:
        raise InspectError("--out is required unless --list-displays is set")

    out_path = Path(args.out).expanduser()
    display_id: str | None = None
    warning = ""

    if args.display:
        selector = args.display.strip().lower()
        if selector in ("primary", "secondary", "rear"):
            displays = query_displays(args.serial)
            display_id = select_display_id(displays, selector)
        else:
            display_id = validate_display_id(args.display.strip())

    def capture(target_display: str | None) -> bytes:
        adb_args = ["exec-out", "screencap"]
        if target_display is not None:
            adb_args.extend(["-d", target_display])
        adb_args.append("-p")
        res = run_adb(adb_args, serial=args.serial, timeout=20, text=False)
        assert isinstance(res.stdout, (bytes, bytearray))
        return bytes(res.stdout)

    raw = capture(display_id)
    if display_id is None and MULTI_DISPLAY_WARNING in raw[:256]:
        # Re-capture deterministically against the primary display (HWC display 0)
        # so multi-display devices such as rear-screen phones do not return a
        # warning-prefixed or arbitrary display buffer.
        try:
            primary_id = select_display_id(query_displays(args.serial), "primary")
            raw = capture(primary_id)
            display_id = primary_id
        except InspectError:
            pass

    data, warning = extract_png_payload(raw)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_bytes(data)
    resolved = str(out_path.resolve())
    result: dict[str, Any] = {"path": resolved, "bytes": len(data)}
    if display_id is not None:
        result["display_id"] = display_id
    if warning:
        result["warning"] = warning
    return result


def format_text(subcommand: str, data: dict[str, Any]) -> str:
    if subcommand == "devices":
        devices = data["devices"]
        if not devices:
            return "No attached ADB devices."
        return "\n".join(
            f"{d['serial']}\t{d['state']}\t{d['details']}".rstrip() for d in devices
        )

    if subcommand == "status":
        lines = [f"Package: {data['package']}"]
        lines.append("Props:")
        for k, v in data["props"].items():
            lines.append(f"  {k}: {v or '<unset>'}")
        lines.append("Package Info:")
        for k, v in data["package_info"].items():
            lines.append(f"  {k}: {v or '<unset>'}")
        lines.append("PIDs:")
        for host, pids in data["pids"].items():
            lines.append(f"  {host}: {' '.join(pids) if pids else '<not running>'}")
        lines.append("Focus:")
        for item in data["focus"]["mCurrentFocus"] or ["<none>"]:
            lines.append(f"  {item}")
        for item in data["focus"]["mFocusedApp"]:
            lines.append(f"  {item}")
        return "\n".join(lines)

    if subcommand in ("logcat", "lspd-log", "prefs", "app-logs"):
        if subcommand in ("lspd-log", "app-logs") and "files" in data:
            if not data["files"]:
                return (
                    f"No LSPosed {data.get('kind', 'verbose')} logs found."
                    if subcommand == "lspd-log"
                    else f"No app logs found in {data['dir']}."
                )
            return "\n".join(f"{f['name']}\t{f['path']}" for f in data["files"])
        if subcommand == "prefs" and "files" in data:
            if not data["files"]:
                return f"No shared_prefs files found in {data['dir']}."
            return "\n".join(data["files"])

        header_parts = []
        if data.get("file"):
            header_parts.append(f"file={data['file']}")
        header_parts.append(f"matched={data['matched_lines']}/{data['total_lines']}")
        if data["truncated"]:
            header_parts.append(f"showing_first={len(data['lines'])}")
        header = "# " + " ".join(header_parts)
        return "\n".join([header, *data["lines"]])

    if subcommand == "tombstones":
        lines = [f"Tombstones ({len(data['files'])}):"]
        if not data["files"]:
            lines.append("  <none>")
        else:
            for item in data["files"]:
                lines.append(f"  {item['name']}\tmtime={item['mtime']}\tsize={item['size']}")
        crash = data["crash_buffer"]
        lines.append(f"Crash buffer (matched={crash['matched_lines']}/{crash['total_lines']}):")
        if not crash["lines"]:
            lines.append("  <no matching lines>")
        else:
            lines.extend(crash["lines"])
        return "\n".join(lines)

    if subcommand == "screenshot":
        if "displays" in data:
            displays = data["displays"]
            if not displays:
                return "No SurfaceFlinger displays found."
            return "\n".join(
                f"{d['id']}\thwc={d['hwc_display']}\t{d['details']}".rstrip()
                for d in displays
            )
        suffix = f", display={data['display_id']}" if data.get("display_id") else ""
        return f"Saved screenshot: {data['path']} ({data['bytes']} bytes{suffix})"

    return json.dumps(data, ensure_ascii=False, indent=2)


def build_parser() -> argparse.ArgumentParser:
    common = argparse.ArgumentParser(add_help=False)
    common.add_argument("--serial", default=argparse.SUPPRESS, help="Target ADB device serial")
    common.add_argument(
        "--json",
        action="store_true",
        default=argparse.SUPPRESS,
        help="Emit JSON output",
    )

    parser = argparse.ArgumentParser(
        prog="device-inspect.py",
        description="Bounded, read-only ADB inspection CLI for KeiHome.",
    )
    parser.add_argument("--serial", default=None, help="Target ADB device serial")
    parser.add_argument("--json", action="store_true", default=False, help="Emit JSON output")

    subparsers = parser.add_subparsers(dest="subcommand", required=True)

    p_devices = subparsers.add_parser("devices", parents=[common], help="List ADB devices")
    p_devices.set_defaults(handler=cmd_devices)

    p_status = subparsers.add_parser(
        "status", parents=[common], help="Non-root snapshot of props, PIDs, package, and focus"
    )
    p_status.add_argument("--package", default=DEFAULT_PACKAGE, help="Target package name")
    p_status.add_argument("--hosts", default=None, help="Comma-separated host process names")
    p_status.set_defaults(handler=cmd_status)

    p_logcat = subparsers.add_parser(
        "logcat", parents=[common], help="Bounded non-streaming adb logcat -d inspection"
    )
    p_logcat.add_argument("--lines", type=int, default=300, help="Recent lines (1..5000)")
    p_logcat.add_argument("--since", default=None, help="Timestamp passed to logcat -T")
    p_logcat.add_argument("--buffer", default="main", help="Logcat ring buffer (default: main)")
    p_logcat.add_argument("--pattern", default=None, help="Python regex filter")
    p_logcat.add_argument("-i", "--ignore-case", action="store_true", help="Case-insensitive regex")
    p_logcat.add_argument("--max-matches", type=int, default=80, help="Max returned lines")
    p_logcat.set_defaults(handler=cmd_logcat)

    p_lspd = subparsers.add_parser(
        "lspd-log", parents=[common], help="Bounded LSPosed verbose/modules log reader (root)"
    )
    p_lspd.add_argument("--kind", choices=("verbose", "modules"), default="verbose", help="Log prefix (default: verbose)")
    p_lspd.add_argument("--list", action="store_true", help="List recent verbose_*.log or modules_*.log files")
    p_lspd.add_argument("--file", default=None, help="Basename inside /data/adb/lspd/log/")
    p_lspd.add_argument("--scan-lines", type=int, default=4000, help="Tail lines to scan (1..20000)")
    p_lspd.add_argument("--pattern", default=None, help="Python regex filter")
    p_lspd.add_argument("-i", "--ignore-case", action="store_true", help="Case-insensitive regex")
    p_lspd.add_argument("--max-matches", type=int, default=80, help="Max returned lines")
    p_lspd.set_defaults(handler=cmd_lspd_log)

    p_prefs = subparsers.add_parser(
        "prefs", parents=[common], help="Bounded SharedPreferences reader (root, ce or de storage)"
    )
    p_prefs.add_argument("--package", default=DEFAULT_PACKAGE, help="Target package name")
    p_prefs.add_argument("--storage", choices=("ce", "de"), default="ce", help="Storage area: ce (/data/data) or de (/data/user_de/0)")
    p_prefs.add_argument("--name", default=None, help="SharedPreferences XML basename")
    p_prefs.add_argument("--pattern", default=None, help="Python regex filter")
    p_prefs.add_argument("-i", "--ignore-case", action="store_true", help="Case-insensitive regex")
    p_prefs.add_argument("--max-matches", type=int, default=120, help="Max returned lines")
    p_prefs.set_defaults(handler=cmd_prefs)

    p_applogs = subparsers.add_parser(
        "app-logs", parents=[common], help="Bounded app-logs reader under /data/data/<pkg>/files/app-logs (root)"
    )
    p_applogs.add_argument("--package", default=DEFAULT_PACKAGE, help="Target package name")
    p_applogs.add_argument("--list", action="store_true", help="List recent files inside app-logs/")
    p_applogs.add_argument("--file", default=None, help="Basename inside app-logs/")
    p_applogs.add_argument("--scan-lines", type=int, default=4000, help="Tail lines to scan (1..20000)")
    p_applogs.add_argument("--pattern", default=None, help="Python regex filter")
    p_applogs.add_argument("-i", "--ignore-case", action="store_true", help="Case-insensitive regex")
    p_applogs.add_argument("--max-matches", type=int, default=120, help="Max returned lines")
    p_applogs.set_defaults(handler=cmd_app_logs)

    p_tombstones = subparsers.add_parser(
        "tombstones",
        parents=[common],
        help="Bounded /data/tombstones/ inventory (root) and crash logcat buffer snapshot",
    )
    p_tombstones.add_argument("--limit", type=int, default=20, help="Max tombstone files to list (1..100)")
    p_tombstones.add_argument("--crash-lines", type=int, default=200, help="Recent crash buffer lines (1..2000)")
    p_tombstones.add_argument("--since", default=None, help="Timestamp passed to logcat -b crash -T")
    p_tombstones.add_argument("--pattern", default=None, help="Python regex filter for crash buffer")
    p_tombstones.add_argument("-i", "--ignore-case", action="store_true", help="Case-insensitive regex")
    p_tombstones.add_argument("--max-matches", type=int, default=80, help="Max returned crash lines")
    p_tombstones.set_defaults(handler=cmd_tombstones)

    p_shot = subparsers.add_parser(
        "screenshot", parents=[common], help="Capture PNG screenshot via adb exec-out"
    )
    p_shot.add_argument("--out", default=None, help="Output PNG path")
    p_shot.add_argument(
        "--display",
        default=None,
        help="Target display ID, or 'primary' / 'secondary' / 'rear' for multi-display devices",
    )
    p_shot.add_argument(
        "--list-displays",
        action="store_true",
        help="List physical SurfaceFlinger display IDs instead of capturing",
    )
    p_shot.set_defaults(handler=cmd_screenshot)

    return parser


def main(argv: Sequence[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    try:
        result = args.handler(args)
    except InspectError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1

    if getattr(args, "json", False):
        print(json.dumps(result, ensure_ascii=False, indent=2))
    else:
        print(format_text(args.subcommand, result))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
