import json
from pathlib import Path
import unittest


ROOT = Path(__file__).resolve().parents[2]
DOCS = ROOT / "docs"


class ColorOsCurationsTests(unittest.TestCase):
    def _load_json_dict(self, filename: str) -> dict:
        data = json.loads((DOCS / filename).read_text(encoding="utf-8"))
        self.assertIsInstance(data, dict, filename)
        self.assertGreater(len(data), 0, filename)
        for key, value in data.items():
            self.assertIsInstance(key, str, f"{filename}: non-str key {key!r}")
            self.assertTrue(key.strip(), f"{filename}: empty key")
            self.assertTrue(
                isinstance(value, (str, dict)) and bool(value),
                f"{filename}: invalid value for {key}: {value!r}",
            )
        return data

    def test_exclusions_and_runtime_fallback_superset_invariants(self):
        exclusions = self._load_json_dict("coloros-hyperos-exclusions.json")
        runtime_exclusions = self._load_json_dict("coloros-runtime-fallback-exclusions.json")
        aliases = self._load_json_dict("coloros-hyperos-aliases.json")

        for pkg in (
            "com.google.android.gms",
            "com.android.phone",
            "com.android.wifi.dialog",
            "com.android.clock.sd",
        ):
            self.assertIn(pkg, exclusions)
            self.assertIn(pkg, runtime_exclusions)

        self.assertTrue(
            set(exclusions).issubset(runtime_exclusions),
            "runtime-fallback exclusions must be a superset of coloros-hyperos-exclusions",
        )

        bare_alias_pkgs = {key for key in aliases if "/" not in key}
        self.assertEqual(set(), bare_alias_pkgs & set(exclusions))


if __name__ == "__main__":
    unittest.main()
