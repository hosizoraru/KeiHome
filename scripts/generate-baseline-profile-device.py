#!/usr/bin/env python3
"""Collect and merge Baseline Profile + Startup Profile on a rooted physical Android device."""
import argparse
from datetime import datetime, timezone
import fcntl
import os
from pathlib import Path
import re
import shlex
import subprocess
import sys
import tempfile
import time


ROOT = Path(__file__).resolve().parent.parent
APP_ID = "os.kei.hyper.home"
HARNESS_ID = "os.kei.hyper.home.baselineprofile"
RUNNER = "androidx.test.runner.AndroidJUnitRunner"
GENERATOR = "os.kei.hyper.home.baselineprofile.BaselineProfileGenerator"
APP_APK = ROOT / "app/build/outputs/apk/nonMinifiedRelease/app-nonMinifiedRelease.apk"
RELEASE_APK = ROOT / "app/build/outputs/apk/release/app-release.apk"
TEST_APK = ROOT / "baselineprofile/build/outputs/apk/nonMinifiedRelease/baselineprofile-nonMinifiedRelease.apk"
OUTPUT_DIR = ROOT / "app/src/release/generated/baselineProfiles"

RELEASE_ENV_VARS = (
    "KEIHOME_RELEASE_STORE_FILE",
    "KEIHOME_RELEASE_STORE_PASSWORD",
    "KEIHOME_RELEASE_KEY_ALIAS",
    "KEIHOME_RELEASE_KEY_PASSWORD",
)
RELEASE_PROP_KEYS = ("storeFile", "storePassword", "keyAlias", "keyPassword")

HRF_TYPE = r"(?:\[*[ZBCSIFJD]|\[*L[^;\s\[\]()*?]+;)"
HRF_RULE = re.compile(
    rf"^(?P<flags>[HSP]*)(?P<class>L[^;\s\[\]()*?]+;)"
    rf"(?:->(?P<method>[^\s(;*?]+\((?:{HRF_TYPE})*\)(?:V|{HRF_TYPE})))?$"
)


def adb_cmd(serial, *args, timeout=30, retries=6):
    cmd = ["adb", "-s", serial, *args]
    last_error = ""
    for attempt in range(retries):
        proc = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout, check=False)
        if proc.returncode == 0:
            return proc.stdout
        last_error = proc.stderr.strip() or proc.stdout.strip() or f"rc={proc.returncode}"
        if attempt + 1 < retries:
            time.sleep(0.5)
    raise RuntimeError(f"Command failed ({last_error}): {' '.join(cmd)}")


def adb_shell(serial, command, timeout=25, retries=6):
    return adb_cmd(serial, "shell", command, timeout=timeout, retries=retries)


def acquire_serial_lock(serial):
    safe_serial = re.sub(r"[^A-Za-z0-9._-]", "_", serial)
    lock_path = Path(tempfile.gettempdir()) / f"keihome-bp-{safe_serial}.lock"
    handle = open(lock_path, "w", encoding="utf-8")
    fcntl.flock(handle.fileno(), fcntl.LOCK_EX)
    handle.write(f"{os.getpid()} {serial}\n")
    handle.flush()
    return handle


def wait_for_shared_device_idle(serial, max_wait_s=300):
    deadline = time.monotonic() + max_wait_s
    logged = False
    host_pattern = re.compile(rf"am instrument.*{re.escape(serial)}")
    while True:
        ps = subprocess.run(["ps", "-ax", "-o", "pid=,command="], capture_output=True, text=True, timeout=10, check=False)
        host_busy = [
            line.strip()
            for line in ps.stdout.splitlines()
            if host_pattern.search(line) and "generate-baseline-profile-device.py" not in line
        ]
        dev_out = ""
        if not host_busy:
            proc = subprocess.run(
                [
                    "adb", "-s", serial, "shell",
                    "timeout 10 sh -c \"ps -ef 2>/dev/null | grep -E 'am[[:space:]]+instrument' | grep -v grep || true\"",
                ],
                capture_output=True, text=True, timeout=15, check=False,
            )
            if proc.returncode == 0:
                dev_out = proc.stdout.strip()
        if not host_busy and not dev_out:
            return
        if time.monotonic() >= deadline:
            reason = host_busy[0] if host_busy else dev_out.splitlines()[0]
            raise TimeoutError(f"Timed out waiting for active instrumentation on {serial}: {reason}")
        if not logged:
            print(f"Waiting for existing device instrumentation on {serial} to finish...", flush=True)
            logged = True
        time.sleep(5)


def load_release_signing_env(props_path):
    if all(os.environ.get(var) for var in RELEASE_ENV_VARS):
        return os.environ.copy()

    if props_path is None:
        raise RuntimeError(
            "Release signing credentials are required: set KEIHOME_RELEASE_* environment variables "
            "or pass --release-props <path>"
        )
    if not props_path.is_file():
        raise FileNotFoundError(f"Release properties file not found: {props_path}")

    raw_props = {}
    for raw in props_path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = (part.strip() for part in line.split("=", 1))
        raw_props[k] = v

    creds = {}
    for field in RELEASE_PROP_KEYS:
        value = raw_props.get(f"keihome.release.{field}") or raw_props.get(f"keios.release.{field}")
        if value:
            creds[field] = value
    missing = [k for k in RELEASE_PROP_KEYS if not creds.get(k)]
    if missing:
        raise RuntimeError(f"Missing release signing keys in {props_path}: {missing}")

    store = Path(creds["storeFile"])
    if not store.is_absolute():
        store = (props_path.parent / store).resolve()
    if not store.is_file():
        raise FileNotFoundError(f"Keystore file not found: {store}")

    env = os.environ.copy()
    env["KEIHOME_RELEASE_STORE_FILE"] = str(store)
    env["KEIHOME_RELEASE_STORE_PASSWORD"] = creds["storePassword"]
    env["KEIHOME_RELEASE_KEY_ALIAS"] = creds["keyAlias"]
    env["KEIHOME_RELEASE_KEY_PASSWORD"] = creds["keyPassword"]
    return env


def ensure_device_ready(serial):
    state = adb_cmd(serial, "get-state", timeout=15).strip()
    if state != "device":
        raise RuntimeError(f"Device {serial} is not ready: {state!r}")
    sdk = adb_shell(serial, "timeout 10 getprop ro.build.version.sdk").strip()
    if sdk != "37":
        raise RuntimeError(f"Expected SDK 37 on {serial}, got {sdk!r}")
    su_uid = adb_shell(serial, "timeout 10 su -c 'id -u'").strip()
    if su_uid != "0":
        raise RuntimeError(f"Expected root uid 0 via su on {serial}, got {su_uid!r}")
    policy = adb_shell(serial, "timeout 10 dumpsys window policy | grep -E 'showing=|screenState' || true")
    if "SCREEN_STATE_OFF" in policy:
        adb_shell(serial, "timeout 10 input keyevent KEYCODE_WAKEUP")
    if "showing=true" in policy:
        adb_shell(serial, "timeout 10 wm dismiss-keyguard")


def merge_hrf_files(paths):
    rules = {}
    raw_count = 0
    for path in paths:
        for line_no, raw in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
            line = raw.strip()
            if not line or line.startswith("#"):
                continue
            match = HRF_RULE.fullmatch(line)
            if not match or (match["method"] is None and match["flags"]):
                raise ValueError(f"{path}:{line_no}: invalid HRF rule: {line[:120]}")
            key = match["class"] + (f"->{match['method']}" if match["method"] else "")
            rules.setdefault(key, set()).update(match["flags"])
            raw_count += 1
    if not rules:
        raise ValueError(f"Collected zero HRF rules across {[str(p) for p in paths]}")
    lines = [
        "".join(flag for flag in "HSP" if flag in rules[key]) + key + "\n"
        for key in sorted(rules)
    ]
    return "".join(lines), rules, raw_count


def verify_startup_subset(baseline_rules, startup_rules):
    missing_keys = [key for key in startup_rules if key not in baseline_rules]
    missing_flags = [
        key for key, flags in startup_rules.items()
        if key in baseline_rules and not flags.issubset(baseline_rules[key])
    ]
    if missing_keys or missing_flags:
        raise RuntimeError(
            f"startup ⊆ baseline violated: missing_keys={len(missing_keys)}, missing_flags={len(missing_flags)}"
        )


def atomic_write(path, content):
    path.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=path.parent, delete=False) as tmp:
        tmp_path = Path(tmp.name)
        try:
            tmp.write(content)
            tmp.flush()
            os.fsync(tmp.fileno())
        except BaseException:
            tmp_path.unlink(missing_ok=True)
            raise
    try:
        os.replace(tmp_path, path)
    finally:
        tmp_path.unlink(missing_ok=True)


def run_collection(serial, run_dir_device):
    instrument_args = [
        "am", "instrument", "-w", "-r",
        "-e", "class", f"{GENERATOR}#startup,{GENERATOR}#userJourneys",
        "-e", "targetAppId", APP_ID,
        "-e", "androidx.benchmark.enabledRules", "BaselineProfile",
        "-e", "androidx.benchmark.output.enable", "true",
        "-e", "androidx.benchmark.startupProfiles.enable", "true",
        "-e", "androidx.benchmark.killExistingPerfettoRecordings", "false",
        "-e", "additionalTestOutputDir", run_dir_device,
        f"{HARNESS_ID}/{RUNNER}",
    ]
    remote_cmd = (
        f"mkdir -p {shlex.quote(run_dir_device)} && "
        f"chmod 777 {shlex.quote(run_dir_device)} && "
        "timeout 290 " + " ".join(shlex.quote(arg) for arg in instrument_args)
    )
    out = adb_cmd(serial, "shell", f"su -c {shlex.quote(remote_cmd)}", timeout=310, retries=1)
    if "FAILURES!!!" in out or not re.search(r"OK \(2 tests\)", out):
        raise RuntimeError(f"Instrumentation did not complete cleanly:\n{out[-2000:]}")
    return out


def install_apk(serial, apk_path, allow_downgrade=False, test_only=False):
    args = ["install", "-r"]
    if allow_downgrade:
        args.append("-d")
    if test_only:
        args.append("-t")
    args.append(str(apk_path))
    adb_cmd(serial, *args, timeout=90, retries=3)


def build_gradle(tasks, env, timeout=360):
    subprocess.run(
        ["./gradlew", *tasks, "-Pkeihome.requireReleaseSigning=true", "--console=plain"],
        cwd=ROOT, env=env, timeout=timeout, check=True,
    )


def count_prefix(rules, prefix):
    return sum(1 for key in rules if key.startswith(prefix))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", default=os.environ.get("ANDROID_SERIAL"),
                        help="Target device adb serial (or set ANDROID_SERIAL)")
    parser.add_argument("--release-props", type=Path, default=None,
                        help="Properties file containing keihome.release.* (or keios.release.*) signing fields")
    parser.add_argument("--skip-build", action="store_true")
    parser.add_argument("--allow-downgrade", action="store_true")
    parser.add_argument("--no-restore-release", action="store_true")
    parser.add_argument("--wait-seconds", type=int, default=300)
    args = parser.parse_args()

    if not args.serial:
        raise RuntimeError("Target device --serial (or ANDROID_SERIAL) is required")

    env = None
    if not args.skip_build or not args.no_restore_release:
        env = load_release_signing_env(args.release_props)

    if not args.skip_build:
        build_gradle(
            [":app:packageNonMinifiedRelease", ":baselineprofile:packageNonMinifiedRelease"],
            env=env, timeout=300,
        )

    if not APP_APK.is_file() or not TEST_APK.is_file():
        raise FileNotFoundError("Missing nonMinifiedRelease APKs; run without --skip-build")

    stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    run_dir_device = f"/sdcard/Android/media/{HARNESS_ID}/keihome-profile-{stamp}"

    with acquire_serial_lock(args.serial):
        wait_for_shared_device_idle(args.serial, max_wait_s=args.wait_seconds)
        ensure_device_ready(args.serial)

        installed_non_minified = False
        collection_succeeded = False
        try:
            # In-place install only; never pm uninstall the target app.
            installed_non_minified = True
            install_apk(args.serial, APP_APK, allow_downgrade=args.allow_downgrade)
            install_apk(args.serial, TEST_APK, allow_downgrade=args.allow_downgrade, test_only=True)

            run_collection(args.serial, run_dir_device)
            listing = adb_shell(
                args.serial,
                f"timeout 15 ls -1 {shlex.quote(run_dir_device)}/*.txt 2>/dev/null || true",
            ).splitlines()
            remote_files = [line.strip() for line in listing if line.strip()]
            if not remote_files:
                raise RuntimeError(f"No .txt profile artifacts found in {run_dir_device}")

            with tempfile.TemporaryDirectory() as tmp_dir:
                tmp_path = Path(tmp_dir)
                baseline_files, startup_files = [], []
                for remote in remote_files:
                    local = tmp_path / Path(remote).name
                    adb_cmd(args.serial, "pull", remote, str(local), timeout=30, retries=3)
                    if "startup-prof" in local.name:
                        startup_files.append(local)
                    elif "baseline-prof" in local.name:
                        baseline_files.append(local)

                if not baseline_files or not startup_files:
                    raise RuntimeError(f"Missing baseline or startup profile files in {remote_files}")

                # AGP 9.5 compileReleaseArtProfile reads only baseline-prof.txt; merge startup into it.
                baseline_text, baseline_rules, baseline_raw = merge_hrf_files(baseline_files + startup_files)
                startup_text, startup_rules, startup_raw = merge_hrf_files(startup_files)
                verify_startup_subset(baseline_rules, startup_rules)

                for label, content in (("baseline", baseline_text), ("startup", startup_text)):
                    if "Los/kei/hyper/home/" not in content or "Ltop/yukonga/miuix/kmp/" not in content:
                        raise RuntimeError(f"Merged {label} profile is missing KeiHome or MIUIX rules")

                atomic_write(OUTPUT_DIR / "baseline-prof.txt", baseline_text)
                atomic_write(OUTPUT_DIR / "startup-prof.txt", startup_text)
                collection_succeeded = True
                print(
                    f"Wrote {OUTPUT_DIR / 'baseline-prof.txt'} ({len(baseline_rules)} unique / {baseline_raw} raw; "
                    f"os.kei.hyper.home={count_prefix(baseline_rules, 'Los/kei/hyper/home/')}, "
                    f"top.yukonga.miuix.kmp={count_prefix(baseline_rules, 'Ltop/yukonga/miuix/kmp/')})\n"
                    f"Wrote {OUTPUT_DIR / 'startup-prof.txt'} ({len(startup_rules)} unique / {startup_raw} raw; "
                    f"os.kei.hyper.home={count_prefix(startup_rules, 'Los/kei/hyper/home/')}, "
                    f"top.yukonga.miuix.kmp={count_prefix(startup_rules, 'Ltop/yukonga/miuix/kmp/')})\n"
                    "Verified startup ⊆ baseline (0 missing keys, 0 missing flags)",
                    flush=True,
                )
        finally:
            subprocess.run(
                ["adb", "-s", args.serial, "shell", f"timeout 15 rm -rf {shlex.quote(run_dir_device)}"],
                capture_output=True, text=True, timeout=20, check=False,
            )
            subprocess.run(
                ["adb", "-s", args.serial, "uninstall", HARNESS_ID],
                capture_output=True, text=True, timeout=20, check=False,
            )
            if installed_non_minified and not args.no_restore_release:
                print("Restoring minified signed Release APK on device...", flush=True)
                if collection_succeeded or not RELEASE_APK.is_file():
                    build_gradle([":app:assembleRelease"], env=env, timeout=360)
                install_apk(args.serial, RELEASE_APK, allow_downgrade=args.allow_downgrade)
                print(f"Restored {RELEASE_APK} onto {args.serial}", flush=True)


if __name__ == "__main__":
    try:
        main()
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        sys.exit(1)
