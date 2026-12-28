from __future__ import annotations

import importlib.util
import io
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest import mock

SCRIPT_PATH = Path(__file__).resolve().parents[1] / "device-inspect.py"
SPEC = importlib.util.spec_from_file_location("keihome_device_inspect", SCRIPT_PATH)
assert SPEC is not None and SPEC.loader is not None
device_inspect = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(device_inspect)


def _completed(stdout: str | bytes = "", stderr: str | bytes = "", returncode: int = 0) -> subprocess.CompletedProcess:
    return subprocess.CompletedProcess(
        args=["adb"], returncode=returncode, stdout=stdout, stderr=stderr
    )


class DeviceInspectTests(unittest.TestCase):
    def test_devices_parsing(self) -> None:
        raw = (
            "List of devices attached\n"
            "192.168.1.50:5555      device product:aurora model:Xiaomi_14_Ultra transport_id:4\n"
            "emulator-5554          offline transport_id:2\n\n"
        )
        with mock.patch.object(device_inspect.subprocess, "run", return_value=_completed(raw)) as run_mock:
            buf = io.StringIO()
            with mock.patch("sys.stdout", buf):
                rc = device_inspect.main(["devices", "--json"])
        self.assertEqual(rc, 0)
        payload = json.loads(buf.getvalue())
        self.assertEqual(len(payload["devices"]), 2)
        self.assertEqual(payload["devices"][0]["serial"], "192.168.1.50:5555")
        self.assertEqual(payload["devices"][1]["state"], "offline")
        self.assertEqual(run_mock.call_args.kwargs["timeout"], 10)

    def test_status_parses_props_pids_package_and_focus(self) -> None:
        responses = [
            _completed(
                "[ro.product.model]: [24031PN60C]\n"
                "[ro.build.version.release]: [16]\n"
                "[ro.build.version.sdk]: [36]\n"
                "[ro.mi.os.version.name]: [OS3.0]\n"
                "[ro.build.fingerprint]: [Xiaomi/aurora/aurora:16]\n"
            ),
            _completed("os.kei.hyper.home:1234\ncom.miui.home:5678 5679\n"),
            _completed(
                "Packages:\n"
                "  Package [os.kei.hyper.home]\n"
                "    versionCode=10200 minSdk=34 targetSdk=36\n"
                "    versionName=1.2.0\n"
                "    codePath=/data/app/~~abc/os.kei.hyper.home\n"
                "    firstInstallTime=2026-11-01 10:00:00\n"
                "    lastUpdateTime=2026-12-01 12:00:00\n"
            ),
            _completed(
                "  mCurrentFocus=Window{123 u0 com.miui.home/com.miui.home.launcher.Launcher}\n"
                "  mFocusedApp=ActivityRecord{456 u0 com.miui.home/.launcher.Launcher t1}\n"
            ),
        ]
        with mock.patch.object(device_inspect.subprocess, "run", side_effect=responses) as run_mock:
            buf = io.StringIO()
            with mock.patch("sys.stdout", buf):
                rc = device_inspect.main(["--serial", "dev1", "status", "--json"])
        self.assertEqual(rc, 0)
        payload = json.loads(buf.getvalue())
        self.assertEqual(payload["package"], "os.kei.hyper.home")
        self.assertEqual(payload["props"]["ro.mi.os.version.name"], "OS3.0")
        self.assertEqual(payload["pids"]["com.miui.home"], ["5678", "5679"])
        self.assertEqual(payload["package_info"]["versionCode"], "10200")
        self.assertEqual(payload["package_info"]["versionName"], "1.2.0")
        self.assertEqual(len(payload["focus"]["mCurrentFocus"]), 1)
        for call in run_mock.call_args_list:
            self.assertEqual(call.kwargs["timeout"], 15)
            self.assertNotIn("su", call.args[0])

    def test_logcat_clamping_and_filtering(self) -> None:
        raw_log = "\n".join(
            [
                "12-02 10:00:00.001 I/KeiHome: init",
                "12-02 10:00:01.001 E/KeiHome: fail-1",
                "12-02 10:00:02.001 e/keihome: fail-2",
                "12-02 10:00:03.001 E/KeiHome: fail-3",
            ]
        )
        with mock.patch.object(device_inspect.subprocess, "run", return_value=_completed(raw_log)) as run_mock:
            buf = io.StringIO()
            with mock.patch("sys.stdout", buf):
                rc = device_inspect.main(
                    ["logcat", "--lines", "99999", "--pattern", "fail", "-i", "--max-matches", "2", "--json"]
                )
        self.assertEqual(rc, 0)
        cmd = run_mock.call_args.args[0]
        self.assertEqual(cmd, ["adb", "logcat", "-d", "-b", "main", "-t", "5000"])
        payload = json.loads(buf.getvalue())
        self.assertEqual(payload["requested_lines"], 5000)
        self.assertEqual(payload["matched_lines"], 3)
        self.assertTrue(payload["truncated"])
        self.assertEqual(len(payload["lines"]), 2)

    def test_logcat_since_uses_T_flag(self) -> None:
        with mock.patch.object(device_inspect.subprocess, "run", return_value=_completed("line1\n")) as run_mock:
            buf = io.StringIO()
            with mock.patch("sys.stdout", buf):
                rc = device_inspect.main(["logcat", "--since", "12-02 10:00:00.000", "--json"])
        self.assertEqual(rc, 0)
        self.assertEqual(
            run_mock.call_args.args[0],
            ["adb", "logcat", "-d", "-b", "main", "-T", "12-02 10:00:00.000"],
        )

    def test_lspd_log_rejects_traversal_and_bounds_su(self) -> None:
        err = io.StringIO()
        with mock.patch("sys.stderr", err):
            rc = device_inspect.main(["lspd-log", "--file", "../etc/passwd"])
        self.assertEqual(rc, 1)
        self.assertIn("Invalid safe filename", err.getvalue())

        stdout_data = "__FILE__:/data/adb/lspd/log/verbose_1.log\nmatch A\nskip B\n"
        with mock.patch.object(device_inspect.subprocess, "run", return_value=_completed(stdout_data)) as run_mock:
            buf = io.StringIO()
            with mock.patch("sys.stdout", buf):
                rc = device_inspect.main(["lspd-log", "--scan-lines", "50000", "--pattern", "match", "--json"])
        self.assertEqual(rc, 0)
        cmd = run_mock.call_args.args[0]
        self.assertEqual(cmd[:5], ["adb", "shell", "timeout", "15", "su"])
        self.assertIn("tail -n 20000", cmd[-1])
        payload = json.loads(buf.getvalue())
        self.assertEqual(payload["file"], "/data/adb/lspd/log/verbose_1.log")
        self.assertEqual(payload["lines"], ["match A"])

    def test_prefs_validation_and_xml_suffix(self) -> None:
        err = io.StringIO()
        with mock.patch("sys.stderr", err):
            rc = device_inspect.main(["prefs", "--package", "os.kei;rm -rf /"])
        self.assertEqual(rc, 1)

        with mock.patch.object(
            device_inspect.subprocess, "run", return_value=_completed('<map><string name="k">v</string></map>\n')
        ) as run_mock:
            buf = io.StringIO()
            with mock.patch("sys.stdout", buf):
                rc = device_inspect.main(["prefs", "--name", "keihome_prefs", "--json"])
        self.assertEqual(rc, 0)
        cmd = run_mock.call_args.args[0]
        self.assertEqual(cmd[:5], ["adb", "shell", "timeout", "10", "su"])
        self.assertIn("/data/data/os.kei.hyper.home/shared_prefs/keihome_prefs.xml", cmd[-1])

    def test_lspd_log_supports_modules_kind(self) -> None:
        stdout_data = "__FILE__:/data/adb/lspd/log/modules_20261228.log\nKeiHome ready\nother\n"
        with mock.patch.object(device_inspect.subprocess, "run", return_value=_completed(stdout_data)) as run_mock:
            buf = io.StringIO()
            with mock.patch("sys.stdout", buf):
                rc = device_inspect.main(["lspd-log", "--kind", "modules", "--pattern", "KeiHome", "--json"])
        self.assertEqual(rc, 0)
        self.assertIn("/data/adb/lspd/log/modules_*.log", run_mock.call_args.args[0][-1])
        payload = json.loads(buf.getvalue())
        self.assertEqual(payload["kind"], "modules")
        self.assertEqual(payload["file"], "/data/adb/lspd/log/modules_20261228.log")
        self.assertEqual(payload["lines"], ["KeiHome ready"])

    def test_prefs_supports_de_storage(self) -> None:
        with mock.patch.object(
            device_inspect.subprocess, "run", return_value=_completed('<map><boolean name="ok" value="true"/></map>\n')
        ) as run_mock:
            buf = io.StringIO()
            with mock.patch("sys.stdout", buf):
                rc = device_inspect.main(["prefs", "--storage", "de", "--name", "remote_prefs", "--json"])
        self.assertEqual(rc, 0)
        self.assertIn("/data/user_de/0/os.kei.hyper.home/shared_prefs/remote_prefs.xml", run_mock.call_args.args[0][-1])
        payload = json.loads(buf.getvalue())
        self.assertEqual(payload["storage"], "de")
        self.assertEqual(payload["file"], "/data/user_de/0/os.kei.hyper.home/shared_prefs/remote_prefs.xml")

    def test_app_logs_lists_reads_and_rejects_traversal(self) -> None:
        err = io.StringIO()
        with mock.patch("sys.stderr", err):
            rc_bad = device_inspect.main(["app-logs", "--file", "../secret.log"])
        self.assertEqual(rc_bad, 1)
        self.assertIn("Invalid safe filename", err.getvalue())

        with mock.patch.object(device_inspect.subprocess, "run", return_value=_completed("20261228.log\n20261227.log\n")) as run_mock:
            buf = io.StringIO()
            with mock.patch("sys.stdout", buf):
                rc_list = device_inspect.main(["app-logs", "--list", "--json"])
        self.assertEqual(rc_list, 0)
        self.assertIn("/data/data/os.kei.hyper.home/files/app-logs/", run_mock.call_args.args[0][-1])
        listed = json.loads(buf.getvalue())
        self.assertEqual([item["name"] for item in listed["files"]], ["20261228.log", "20261227.log"])

        stdout_data = "__FILE__:/data/data/os.kei.hyper.home/files/app-logs/20261228.log\nwarn: slow\ninfo: ok\n"
        with mock.patch.object(device_inspect.subprocess, "run", return_value=_completed(stdout_data)) as run_mock:
            buf = io.StringIO()
            with mock.patch("sys.stdout", buf):
                rc_read = device_inspect.main(["app-logs", "--pattern", "warn", "--json"])
        self.assertEqual(rc_read, 0)
        self.assertEqual(run_mock.call_args.args[0][:5], ["adb", "shell", "timeout", "15", "su"])
        payload = json.loads(buf.getvalue())
        self.assertEqual(payload["file"], "/data/data/os.kei.hyper.home/files/app-logs/20261228.log")
        self.assertEqual(payload["lines"], ["warn: slow"])

    def test_screenshot_validates_png_header(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            out_file = Path(tmp) / "nested" / "shot.png"
            png_bytes = b"\x89PNG\r\n\x1a\nfake-png-body"
            with mock.patch.object(device_inspect.subprocess, "run", return_value=_completed(png_bytes)):
                buf = io.StringIO()
                with mock.patch("sys.stdout", buf):
                    rc = device_inspect.main(["screenshot", "--out", str(out_file), "--json"])
            self.assertEqual(rc, 0)
            self.assertTrue(out_file.is_file())
            self.assertEqual(out_file.read_bytes(), png_bytes)

            bad_file = Path(tmp) / "bad.png"
            with mock.patch.object(device_inspect.subprocess, "run", return_value=_completed(b"not-a-png")):
                err = io.StringIO()
                with mock.patch("sys.stderr", err):
                    rc_bad = device_inspect.main(["screenshot", "--out", str(bad_file)])
            self.assertEqual(rc_bad, 1)
            self.assertFalse(bad_file.exists())

    def test_screenshot_multi_display_auto_selects_primary_and_supports_rear(self) -> None:
        display_output = (
            'Display 4630946949513469331 (HWC display 0): port=147 pnpId=QCM displayName=""\n'
            'Display 4630946949513469332 (HWC display 3): port=148 pnpId=QCM displayName=""\n'
        )
        png_primary = b"\x89PNG\r\n\x1a\nprimary-body"
        png_rear = b"\x89PNG\r\n\x1a\nrear-body"
        warning_prefixed = (
            b"[Warning] Multiple displays were found, but no display id was specified!\n"
            + png_primary
        )
        with tempfile.TemporaryDirectory() as tmp:
            primary_out = Path(tmp) / "primary.png"
            with mock.patch.object(
                device_inspect.subprocess,
                "run",
                side_effect=[
                    _completed(warning_prefixed),
                    _completed(display_output),
                    _completed(png_primary),
                ],
            ) as run_mock:
                buf = io.StringIO()
                with mock.patch("sys.stdout", buf):
                    rc = device_inspect.main(["screenshot", "--out", str(primary_out), "--json"])
            self.assertEqual(rc, 0)
            payload = json.loads(buf.getvalue())
            self.assertEqual(payload["display_id"], "4630946949513469331")
            self.assertEqual(primary_out.read_bytes(), png_primary)
            self.assertEqual(
                run_mock.call_args_list[2].args[0],
                ["adb", "exec-out", "screencap", "-d", "4630946949513469331", "-p"],
            )

            rear_out = Path(tmp) / "rear.png"
            with mock.patch.object(
                device_inspect.subprocess,
                "run",
                side_effect=[
                    _completed(display_output),
                    _completed(png_rear),
                ],
            ) as run_mock:
                buf = io.StringIO()
                with mock.patch("sys.stdout", buf):
                    rc = device_inspect.main(
                        ["screenshot", "--display", "rear", "--out", str(rear_out), "--json"]
                    )
            self.assertEqual(rc, 0)
            payload = json.loads(buf.getvalue())
            self.assertEqual(payload["display_id"], "4630946949513469332")
            self.assertEqual(rear_out.read_bytes(), png_rear)
            self.assertEqual(
                run_mock.call_args_list[1].args[0],
                ["adb", "exec-out", "screencap", "-d", "4630946949513469332", "-p"],
            )

            with mock.patch.object(
                device_inspect.subprocess, "run", return_value=_completed(display_output)
            ):
                buf = io.StringIO()
                with mock.patch("sys.stdout", buf):
                    rc = device_inspect.main(["screenshot", "--list-displays", "--json"])
            self.assertEqual(rc, 0)
            listed = json.loads(buf.getvalue())
            self.assertEqual(len(listed["displays"]), 2)
            self.assertEqual(listed["displays"][1]["hwc_display"], "3")

            err = io.StringIO()
            with mock.patch("sys.stderr", err):
                rc_invalid = device_inspect.main(
                    ["screenshot", "--display", "0;id", "--out", str(rear_out)]
                )
            self.assertEqual(rc_invalid, 1)
            self.assertIn("Invalid display ID", err.getvalue())

    def test_tombstones_lists_files_and_filters_crash_buffer(self) -> None:
        stat_out = (
            "/data/tombstones/tombstone_01 1700000100 4096\n"
            "/data/tombstones/tombstone_02 1700000200 8192\n"
        )
        crash_out = (
            "12-15 10:00:00.000 F/DEBUG: pid: 100, tid: 101 >>> com.miui.home <<<\n"
            "12-15 10:00:01.000 I/other: benign\n"
        )
        with mock.patch.object(
            device_inspect.subprocess,
            "run",
            side_effect=[_completed(stat_out), _completed(crash_out)],
        ) as run_mock:
            buf = io.StringIO()
            with mock.patch("sys.stdout", buf):
                rc = device_inspect.main(
                    ["tombstones", "--limit", "500", "--crash-lines", "5000", "--pattern", "com\\.miui\\.home", "--json"]
                )
        self.assertEqual(rc, 0)
        self.assertEqual(run_mock.call_args_list[0].args[0][:5], ["adb", "shell", "timeout", "15", "su"])
        self.assertIn("head -n 100", run_mock.call_args_list[0].args[0][-1])
        self.assertEqual(
            run_mock.call_args_list[1].args[0],
            ["adb", "logcat", "-d", "-b", "crash", "-t", "2000"],
        )
        payload = json.loads(buf.getvalue())
        self.assertEqual([item["name"] for item in payload["files"]], ["tombstone_02", "tombstone_01"])
        self.assertEqual(payload["crash_buffer"]["matched_lines"], 1)

    def test_timeout_error_returns_nonzero(self) -> None:
        with mock.patch.object(
            device_inspect.subprocess,
            "run",
            side_effect=subprocess.TimeoutExpired(cmd=["adb", "devices"], timeout=10),
        ):
            err = io.StringIO()
            with mock.patch("sys.stderr", err):
                rc = device_inspect.main(["devices"])
        self.assertEqual(rc, 1)
        self.assertIn("timed out after 10s", err.getvalue())


if __name__ == "__main__":
    unittest.main()
