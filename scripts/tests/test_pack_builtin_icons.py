"""Shared asset format: exact resource bytes, deterministic identity and seekable objects."""
import hashlib
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
import warnings
import zipfile
import zlib

spec = importlib.util.spec_from_file_location('builtin_pack', Path(__file__).parents[1] / 'pack-builtin-icons.py')
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class SharedBuiltinTests(unittest.TestCase):
    def source(self, directory, name, extra=None):
        path = directory / name
        entries = {'appfilter.xml': b'<resources/>', 'res/drawable/icon.png': b'\x89PNG\r\n\x1a\noriginal-png-bytes\0\xff',
                   'coloros-dynamic/clock/manifest.xml': b'<Icon><Image/></Icon>'}
        entries.update(extra or {})
        with zipfile.ZipFile(path, 'w') as archive:
            for key, value in entries.items():
                archive.writestr(key, value)
        return path

    def test_shared_content_and_every_original_path_roundtrip_without_transcoding(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            inputs = [self.source(root, 'one.zip'), self.source(root, 'two.zip', {'res/drawable-night/icon.png': b'night'})]
            catalog = module.pack(inputs, root / 'output')
            self.assertEqual(2, catalog['schema'])
            self.assertEqual((root / 'output/objects.kicons').stat().st_size, catalog['blobBytes'])
            self.assertEqual(4, len(catalog['objects']))
            blob = (root / 'output/objects.kicons').read_bytes()
            for pack, original in zip(catalog['packs'], inputs):
                self.assertEqual(hashlib.sha256(original.read_bytes()).hexdigest(), pack['id'])
                with zipfile.ZipFile(original) as archive:
                    for path, obj_id in pack['paths'].items():
                        offset, stored, raw, method, digest = catalog['objects'][obj_id]
                        raw_blob = blob[offset:offset + stored]
                        data = raw_blob if method == zipfile.ZIP_STORED else zlib.decompress(raw_blob, -15)
                        self.assertEqual(raw, len(data))
                        self.assertEqual(digest, hashlib.sha256(data).hexdigest())
                        if path == 'res/drawable/icon.png':
                            self.assertEqual(zipfile.ZIP_STORED, method)
                        else:
                            self.assertEqual(zipfile.ZIP_DEFLATED, method)
                        self.assertEqual(archive.read(path), data)
            self.assertEqual(catalog, json.loads((root / 'output/catalog.json').read_text()))

    def test_order_independent_deterministic_output_and_originals_unchanged(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            inputs = [self.source(root, 'one.zip'), self.source(root, 'two.zip')]
            originals = [p.read_bytes() for p in inputs]
            module.pack(inputs, root / 'a')
            module.pack(list(reversed(inputs)), root / 'b')
            for name in ('objects.kicons', 'catalog.json'):
                self.assertEqual((root / 'a' / name).read_bytes(), (root / 'b' / name).read_bytes())
            self.assertEqual(originals, [p.read_bytes() for p in inputs])

    def test_empty_optional_catalog(self):
        with tempfile.TemporaryDirectory() as temp:
            result = module.pack([], Path(temp) / 'output')
            self.assertEqual(2, result['schema'])
            self.assertEqual([], result['packs'])
            self.assertEqual([], result['objects'])

    def test_reject_unsafe_paths(self):
        for name in ('../icon', '/icon', 'res//icon', 'res/../icon', 'a\\b', 'a:b', 'a\0b'):
            with self.subTest(name=name), self.assertRaises(ValueError):
                module.validate_path(name)

    def test_duplicate_paths_fail_without_replacing_previous_output(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            source = self.source(root, 'one.zip')
            module.pack([source], root / 'output')
            previous = (root / 'output/catalog.json').read_bytes()
            with warnings.catch_warnings(), zipfile.ZipFile(source, 'a') as archive:
                warnings.simplefilter('ignore', UserWarning)
                archive.writestr('appfilter.xml', b'duplicate')
            with self.assertRaises(ValueError):
                module.pack([source], root / 'output')
            self.assertEqual(previous, (root / 'output/catalog.json').read_bytes())

    def test_reject_duplicate_keys_and_nonclassic_inputs(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            source = self.source(root, 'one.zip')
            with self.assertRaises(ValueError):
                module.pack([source, source], root / 'output')
            with zipfile.ZipFile(source, 'w') as archive:
                archive.writestr('unrelated', b'value')
            with self.assertRaises(ValueError):
                module.pack([source], root / 'output')

    def test_enforces_catalog_size_and_compression_ratio_limits(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            source = self.source(root, 'one.zip')
            original_max_catalog = module.MAX_CATALOG_BYTES
            try:
                module.MAX_CATALOG_BYTES = 16
                with self.assertRaisesRegex(ValueError, '16 MiB'):
                    module.pack([source], root / 'output')
            finally:
                module.MAX_CATALOG_BYTES = original_max_catalog

            compressible = self.source(root, 'ratio.zip', {'res/drawable/zeroes.png': b'\x00' * 4096})
            original_ratio = module.MAX_COMPRESSION_RATIO
            try:
                module.MAX_COMPRESSION_RATIO = 2
                with self.assertRaisesRegex(ValueError, 'compression ratio'):
                    module.pack([compressible], root / 'output')
            finally:
                module.MAX_COMPRESSION_RATIO = original_ratio

    def test_metadata_sidecar_and_night_only_appfilter(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            night_only = root / 'night-extra.zip'
            with zipfile.ZipFile(night_only, 'w') as archive:
                archive.writestr('res/xml-night/appfilter.xml', b'<resources/>')
                archive.writestr('res/drawable-night/icon.webp', b'RIFF\x10\x00\x00\x00WEBPVP8L\x04\x00\x00\x00')
                archive.writestr(
                    'keihome-pack-meta.json',
                    json.dumps({
                        'family': 'keihome',
                        'role': 'COMPLETION_ONLY',
                        'styleKey': 'classic',
                        'revision': '2026-12-08',
                        'legacyIds': ['a' * 64],
                    }).encode('utf-8'),
                )
            catalog = module.pack([night_only], root / 'output')
            self.assertEqual(1, len(catalog['packs']))
            entry = catalog['packs'][0]
            self.assertEqual('keihome', entry['family'])
            self.assertEqual('COMPLETION_ONLY', entry['role'])
            self.assertEqual('classic', entry['styleKey'])
            self.assertEqual('2026-12-08', entry['revision'])
            self.assertEqual(['a' * 64], entry['legacyIds'])
            self.assertIn('keihome-pack-meta.json', entry['paths'])
            self.assertIn('res/xml-night/appfilter.xml', entry['paths'])
            webp_id = entry['paths']['res/drawable-night/icon.webp']
            self.assertEqual(zipfile.ZIP_STORED, catalog['objects'][webp_id][3])


if __name__ == '__main__':
    unittest.main()
