"""Offline unit tests for scripts/sync-coloros-resources.py (no device, network, or OEM artwork)."""
from contextlib import closing
import importlib.util
import io
import json
from pathlib import Path
import sqlite3
import tarfile
import tempfile
import unittest

from PIL import Image

SPEC = importlib.util.spec_from_file_location(
    "sync_coloros", Path(__file__).resolve().parents[1] / "sync-coloros-resources.py"
)
SYNC = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(SYNC)


class SyncColorOsResourcesTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        buf = io.BytesIO()
        Image.new("RGBA", (4, 4), (8, 16, 24, 255)).save(buf, format="PNG")
        self.png = buf.getvalue()

    def _create_icon_db(self, rows: list[tuple[str, int, int, str]]) -> Path:
        db_path = self.root / "icon.db"
        with closing(sqlite3.connect(db_path)) as db:
            db.execute("CREATE TABLE icon(package_name TEXT, version INTEGER, status INTEGER, aid_status TEXT)")
            db.executemany("INSERT INTO icon VALUES(?,?,?,?)", rows)
            db.commit()
        return db_path

    def _create_morph_db(self, rows: list[tuple[str, dict]]) -> Path:
        db_path = self.root / "UxMorph.db"
        with closing(sqlite3.connect(db_path)) as db:
            db.execute("CREATE TABLE ux_morph(packageName TEXT PRIMARY KEY, artifactInfo TEXT)")
            db.executemany(
                "INSERT INTO ux_morph VALUES(?,?)",
                [(pkg, json.dumps(info)) for pkg, info in rows],
            )
            db.commit()
        return db_path

    def _tar(self, members: list[tuple[str, bytes, bytes]]) -> Path:
        archive = self.root / "source.tar.gz"
        with tarfile.open(archive, "w:gz") as target:
            for name, data, kind in members:
                member = tarfile.TarInfo(name)
                member.type = kind
                member.size = len(data) if kind == tarfile.REGTYPE else 0
                member.linkname = "/not-an-icon"
                target.addfile(member, io.BytesIO(data) if member.size else None)
        return archive

    def test_build_catalog_plan_separates_uxmorph_delta_disused_and_legacy(self):
        icon_db = self._create_icon_db([
            ("com.example.uptodate", 5, 1, "published"),
            ("com.example.updated", 2, 1, "published"),
            ("com.example.missingdisk", 5, 1, "published"),
            ("com.example.legacy", 0, 0, "default"),
            ("oplus", 0, 0, "default"),
        ])
        morph_db = self._create_morph_db([
            ("com.example.uptodate", {"versionCode": 5, "status": "published", "fileInfo": {"path": "/a.zip", "size": 100}}),
            ("com.example.updated", {"versionCode": 6, "status": "published", "fileInfo": {"path": "/b.zip", "size": 250}}),
            ("com.example.missingdisk", {"versionCode": 5, "status": "published", "fileInfo": {"path": "/c.zip", "size": 300}}),
            ("com.example.brandnew", {"versionCode": 1, "status": "published", "fileInfo": {"path": "/d.zip", "size": 400}}),
            ("com.example.disused", {"versionCode": 9, "status": "disused", "fileInfo": {"path": "/e.zip", "size": 10}}),
            ("android", {"versionCode": 1, "status": "published", "fileInfo": {"path": "/sys.zip", "size": 10}}),
        ])
        whitelist = """<filter-conf><version>20261201</version>
            <package_name>com.example.whiteonly<morph>1</morph></package_name>
            <package_name>com.example.uptodate</package_name>
        </filter-conf>"""
        plan = SYNC.build_catalog_plan(
            whitelist,
            icon_db,
            morph_db,
            cached_packages={"com.example.uptodate", "com.example.updated", "com.example.disused"},
        )
        self.assertEqual(plan["needsDownload"], ["com.example.brandnew", "com.example.missingdisk", "com.example.updated"])
        self.assertEqual(plan["upToDate"], ["com.example.uptodate"])
        self.assertEqual(plan["disusedPresent"], ["com.example.disused"])
        self.assertEqual(plan["legacyOnly"], ["com.example.legacy", "com.example.whiteonly"])
        self.assertEqual(plan["estimatedDownloadBytes"], 950)
        self.assertEqual(plan["excludedInternalNames"], ["android", "oplus"])

    def test_build_catalog_plan_enforces_max_packages_cap(self):
        icon_db = self._create_icon_db([])
        morph_db = self._create_morph_db([
            (f"com.example.p{i}", {"versionCode": 1, "status": "published", "fileInfo": {"path": f"/{i}.zip", "size": 10}})
            for i in range(6)
        ])
        with self.assertRaisesRegex(ValueError, "exceeds safety cap"):
            SYNC.build_catalog_plan("<icons/>", icon_db, morph_db, set(), max_packages=5)

    def test_validate_uxmorph_sync_state_detects_truncation_and_errors(self):
        ok_prefs = (
            "<map><int name='biz_Version' value='70117'/><boolean name='is_ux_morph_data_updated' value='true'/>"
            "<long name='last_update_time' value='1796724449654'/>"
            "<string name='artifact_response_body'>{\"code\":200,\"success\":true}</string></map>"
        )
        parsed = SYNC.validate_uxmorph_sync_state(ok_prefs, 1294, "")
        self.assertEqual(parsed["rowCount"], 1294)
        self.assertEqual(parsed["bizVersion"], 70117)

        with self.assertRaisesRegex(RuntimeError, "getUxMorphInfoList error"):
            SYNC.validate_uxmorph_sync_state(ok_prefs, 500, "E UXDesign--Common: getUxMorphInfoList error\n")

        with self.assertRaisesRegex(RuntimeError, "is_ux_morph_data_updated=true"):
            SYNC.validate_uxmorph_sync_state("<map><boolean name='is_ux_morph_data_updated' value='false'/></map>", 500)

        with self.assertRaisesRegex(RuntimeError, "truncation ceiling"):
            SYNC.validate_uxmorph_sync_state(ok_prefs, 50000)

        with self.assertRaisesRegex(RuntimeError, "truncated at pageNum=100"):
            SYNC.validate_uxmorph_sync_state(ok_prefs, 1294, "requestAllUxMorphInfoList pageNum=100 size=500\n")

    def test_resolve_case_winners_and_catalog_plan_drops_stale_duplicates(self):
        icon_db = self._create_icon_db([])
        morph_db = self._create_morph_db([
            ("com.miHoYo.Yuanshen", {"versionCode": 23, "status": "published", "fileInfo": {"path": "/23.zip", "size": 200}}),
            ("com.mihoyo.yuanshen", {"versionCode": 1, "status": "published", "fileInfo": {"path": "/1.zip", "size": 100}}),
            ("com.oplus.consumerIRApp", {"versionCode": 1, "status": "published", "fileInfo": {"path": "/fw.zip", "size": 100}}),
            ("com.oplus.consumerirapp", {"versionCode": 9, "status": "published", "fileInfo": {"path": "/new.zip", "size": 100}}),
        ])
        plan = SYNC.build_catalog_plan(
            "<icons/>",
            icon_db,
            morph_db,
            cached_packages=set(),
            firmware_packages={"com.oplus.consumerIRApp"},
        )
        self.assertEqual(plan["needsDownload"], ["com.miHoYo.Yuanshen", "com.oplus.consumerIRApp"])
        self.assertEqual(
            plan["caseCollisionsSuperseded"],
            {"com.mihoyo.yuanshen": "com.miHoYo.Yuanshen", "com.oplus.consumerirapp": "com.oplus.consumerIRApp"},
        )

    def test_unpack_skips_superseded_case_variant_without_clobbering_winner(self):
        winner_buf = io.BytesIO()
        Image.new("RGBA", (4, 4), (10, 200, 30, 255)).save(winner_buf, format="PNG")
        winner_png = winner_buf.getvalue()
        members = [
            ("./com.miHoYo.Yuanshen/recfg.png", winner_png, tarfile.REGTYPE),
            ("./com.mihoyo.yuanshen/recfg.png", self.png, tarfile.REGTYPE),
        ]
        stage = self.root / "case-stage"
        files, _, case_skipped = SYNC.unpack(
            self._tar(members),
            stage,
            preferred_case_winners={"com.mihoyo.yuanshen": "com.miHoYo.Yuanshen"},
        )
        self.assertEqual(set(files), {"com.miHoYo.Yuanshen/recfg.png"})
        self.assertEqual(case_skipped, {"com.mihoyo.yuanshen": "com.miHoYo.Yuanshen"})
        self.assertEqual((stage / "com.miHoYo.Yuanshen/recfg.png").read_bytes(), winner_png)

    def test_unpack_validates_mixed_formats_ignores_staging_and_tracks_skipped(self):
        jpg_buf = io.BytesIO()
        Image.new("RGB", (4, 4), (1, 2, 3)).save(jpg_buf, format="JPEG")
        members = [
            ("./com.future.app/recfg.png", self.png, tarfile.REGTYPE),
            ("./com.future.app/recfg_1x2.png", self.png, tarfile.REGTYPE),
            ("./com.future.app/peb.png", jpg_buf.getvalue(), tarfile.REGTYPE),
            ("./com.future.app/快捷方式.png", self.png, tarfile.REGTYPE),
            ("./temp_u0/com.staging.app/recfg.png", self.png, tarfile.REGTYPE),
            ("./com.future.app/metadata.xml", b"<meta/>", tarfile.REGTYPE),
        ]
        stage = self.root / "stage"
        files, import_skipped, case_skipped = SYNC.unpack(self._tar(members), stage)
        self.assertEqual(
            set(files),
            {"com.future.app/recfg.png", "com.future.app/recfg_1x2.png", "com.future.app/peb.png", "com.future.app/快捷方式.png"},
        )
        self.assertEqual(import_skipped, ["com.future.app/recfg_1x2.png", "com.future.app/快捷方式.png"])
        self.assertEqual(case_skipped, {})
        self.assertFalse((stage / "temp_u0").exists())

    def test_unpack_rejects_traversal_links_duplicates_and_empty(self):
        good = ("./com.future.app/recfg.png", self.png, tarfile.REGTYPE)
        for members in (
            [("../outside.png", self.png, tarfile.REGTYPE)],
            [(good[0], b"", tarfile.SYMTYPE)],
            [good, good],
            [(good[0], b"bad" * 10, tarfile.REGTYPE)],
            [],
        ):
            with self.subTest(members=[m[0] for m in members]):
                with self.assertRaises((ValueError, OSError)):
                    SYNC.unpack(self._tar(members), self.root / "rejected")

    def test_publish_rotates_backups_and_restores_on_failure(self):
        dest = self.root / "runtime-uxicons"
        for i in range(3):
            stage = self.root / f"stage-{i}"
            stage.mkdir()
            (stage / f"v{i}.png").write_bytes(self.png)
            SYNC.publish(stage, dest, f"stamp{i}", keep_backups=1)
        backups = sorted(p.name for p in self.root.glob("runtime-uxicons.previous-*"))
        self.assertEqual(backups, ["runtime-uxicons.previous-stamp2"])
        self.assertTrue((dest / "v2.png").is_file())

        with self.assertRaises(FileNotFoundError):
            SYNC.publish(self.root / "nonexistent-stage", dest, "stamp3", keep_backups=1)
        self.assertTrue((dest / "v2.png").is_file())
        self.assertFalse((self.root / "runtime-uxicons.previous-stamp3").exists())

    def test_audit_detects_case_alias_sensitive_duplicates_and_allows_distinct_recbg(self):
        anchor_files = {}
        for pkg in SYNC.ANCHOR_PACKAGES:
            anchor_files[f"{pkg}/recfg.png"] = {"sha256": f"sha-{pkg}"}
        # Shared transparent recfg + distinct recbg must NOT trigger duplicate failure
        anchor_files["com.app.one/recfg.png"] = {"sha256": "transparent-fg"}
        anchor_files["com.app.one/recbg.png"] = {"sha256": "bg-one"}
        anchor_files["com.app.two/recfg.png"] = {"sha256": "transparent-fg"}
        anchor_files["com.app.two/recbg.png"] = {"sha256": "bg-two"}
        # Sensitive duplicate (com.google.android.* + another pkg sharing both recfg+recbg) MUST fail
        anchor_files["com.google.android.dup/recfg.png"] = {"sha256": "same-fg"}
        anchor_files["com.google.android.dup/recbg.png"] = {"sha256": "same-bg"}
        anchor_files["com.other.dup/recfg.png"] = {"sha256": "same-fg"}
        anchor_files["com.other.dup/recbg.png"] = {"sha256": "same-bg"}
        anchor_files["com.miui.gallery/recfg.png"] = {"sha256": "sha-gallery"}
        anchor_files["com.google.android.newapp/recfg.png"] = {"sha256": "sha-new"}
        anchor_files["com.MiHoYo.Test/recfg.png"] = {"sha256": "sha-cap"}
        anchor_files["com.mihoyo.test/recfg.png"] = {"sha256": "sha-low"}
        # Activity-only alias targeting com.android.contacts/PeopleActivity must NOT flag bare contacts
        snap = self.root / "snapshot.json"
        snap.write_text(json.dumps({
            "files": anchor_files,
            "changes": {"added": ["com.google.android.newapp/recfg.png"], "changed": []},
        }))
        aliases = self.root / "aliases.json"
        aliases.write_text(json.dumps({
            "com.miui.gallery": "com.coloros.gallery3d",
            "com.android.contacts/com.android.contacts.activities.PeopleActivity": "com.android.contacts",
        }))
        exclusions = self.root / "exclusions.json"
        exclusions.write_text(json.dumps({}))
        fb_exclusions = self.root / "fb.json"
        fb_exclusions.write_text(json.dumps({}))

        report = SYNC.audit_snapshot(snap, aliases, exclusions, fb_exclusions)
        self.assertEqual(report["aliasCollisions"], ["com.miui.gallery"])
        self.assertEqual(report["caseCollisions"], {"com.mihoyo.test": ["com.MiHoYo.Test", "com.mihoyo.test"]})
        self.assertEqual(report["anchorIssues"], [])
        self.assertEqual(
            report["sensitiveDuplicates"],
            [{"recfgSha256": "same-fg", "recbgSha256": "same-bg", "packages": ["com.google.android.dup", "com.other.dup"]}],
        )
        self.assertEqual(report["brandDuplicates"], [])
        self.assertEqual(report["newSensitivePackages"], ["com.google.android.newapp"])


if __name__ == "__main__":
    unittest.main()
