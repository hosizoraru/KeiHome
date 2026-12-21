"""Tests for scripts/ci-build-required.py."""

import importlib.util
from pathlib import Path
import subprocess
import unittest
from unittest import mock


MODULE_PATH = Path(__file__).resolve().parent.parent / "ci-build-required.py"
SPEC = importlib.util.spec_from_file_location("ci_build_required", MODULE_PATH)
assert SPEC is not None and SPEC.loader is not None
CI_BUILD_REQUIRED = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(CI_BUILD_REQUIRED)


class CiBuildRequiredTest(unittest.TestCase):
    def test_is_documentation_accepts_docs_markdown_and_images(self) -> None:
        doc_paths = [
            "docs/README.md",
            "docs/README.en.md",
            "docs/README.ja.md",
            "docs/extra-icons/README.md",
            "docs/extra-icons/coloros-classic-art-plus.webp",
            "docs/screenshots/status.webp",
            "docs/branding/exports/keihome-dark.svg",
            "docs/foo/bar.PNG",
            "docs/foo/diagram.avif",
            ".agents/skills/android-arm64-native-hook/SKILL.md",
            ".agents/rules/antigravity-workflow.md",
            "scripts/tests/icon-highlight/README.md",
            *sorted(CI_BUILD_REQUIRED.DOCS_ONLY_FILES),
        ]
        for path in doc_paths:
            with self.subTest(path=path):
                self.assertTrue(CI_BUILD_REQUIRED.is_documentation(path))

    def test_is_documentation_rejects_build_inputs_and_non_doc_files(self) -> None:
        non_doc_paths = [
            "THIRD_PARTY_NOTICES.md",
            "app/src/main/assets/extra-icons/coloros-classic-art-plus/scene.webp",
            "docs/script.py",
            "docs/data.json",
            ".agents/skills/keihome-device-validation/scripts/check.py",
            "scripts/tests/icon-highlight/run.py",
            "scripts/ci-build-required.py",
            ".github/workflows/build.yml",
            "app/src/main/kotlin/os/kei/hyper/home/iconpack/ExtraIcons.kt",
        ]
        for path in non_doc_paths:
            with self.subTest(path=path):
                self.assertFalse(CI_BUILD_REQUIRED.is_documentation(path))

    def test_build_required_handles_diffs_and_edge_cases(self) -> None:
        self.assertTrue(CI_BUILD_REQUIRED.build_required(""))

        cases = [
            (
                "docs_and_images_only",
                0,
                b"docs/README.md\0docs/extra-icons/coloros-classic-art-plus.webp\0",
                False,
            ),
            (
                "docs_plus_third_party_notices",
                0,
                b"docs/README.md\0THIRD_PARTY_NOTICES.md\0",
                True,
            ),
            ("empty_diff", 0, b"", True),
            ("git_failure", 1, b"", True),
        ]
        for name, returncode, stdout, expected in cases:
            with self.subTest(name=name):
                completed = subprocess.CompletedProcess(
                    args=["git"],
                    returncode=returncode,
                    stdout=stdout,
                    stderr=b"",
                )
                with mock.patch.object(subprocess, "run", return_value=completed):
                    self.assertEqual(
                        CI_BUILD_REQUIRED.build_required("base-sha"),
                        expected,
                    )


if __name__ == "__main__":
    unittest.main()
