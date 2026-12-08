#!/usr/bin/env python3
"""Byte-preserving shared ZIP objects and a versioned catalog (schema 2), built without image codecs.

The .kicons ZIP is stored uncompressed in the APK. Catalog offsets point at independent
STORED (PNG/WebP/JPEG) or raw-DEFLATE (XML/JSON/empty) payloads inside it, allowing bounded
positional reads via AssetFileDescriptor. Original ZIPs remain optional local inputs.
"""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import struct
import tempfile
import zipfile


MAX_ENTRIES = 100_000
MAX_COMPRESSION_RATIO = 512
MAX_CATALOG_BYTES = 16 * 1024 * 1024
MAX_PACKS = 32
MAX_LEGACY_IDS = 16
APPFILTER_PATHS = ('appfilter.xml', 'assets/appfilter.xml', 'res/xml/appfilter.xml', 'res/xml-night/appfilter.xml')
VALID_ROLES = ('PRIMARY', 'COMPLETION_ONLY', 'FALLBACK')


def digest_file(path):
    with path.open('rb') as source:
        return hashlib.file_digest(source, 'sha256').hexdigest()


def validate_path(path):
    parts = path.split('/')
    if (not path or len(path) > 1024 or len(parts) > 12 or
            any(x in path for x in ('\\', ':')) or any(ord(x) < 32 or ord(x) == 127 for x in path) or
            any(p in ('', '.', '..') for p in parts)):
        raise ValueError(f'Unsafe asset path: {path!r}')


def object_compression_method(data):
    if len(data) >= 12 and (
        data[:8] == b'\x89PNG\r\n\x1a\n'
        or (data[:4] == b'RIFF' and data[8:12] == b'WEBP')
        or data[:2] == b'\xff\xd8'
    ):
        return zipfile.ZIP_STORED
    return zipfile.ZIP_DEFLATED


def parse_pack_meta(stem, raw_meta):
    default_family = 'coloros' if stem.startswith('coloros-') else 'builtin'
    default_role = 'FALLBACK' if stem == 'coloros-runtime-fallback' else 'PRIMARY'
    if raw_meta is None:
        return {
            'family': default_family,
            'role': default_role,
            'styleKey': '',
            'revision': '',
            'legacyIds': [],
        }
    meta = json.loads(raw_meta.decode('utf-8'))
    if not isinstance(meta, dict):
        raise ValueError('Invalid keihome-pack-meta.json')
    family = meta.get('family', default_family)
    role = meta.get('role', default_role)
    style_key = meta.get('styleKey', '')
    revision = meta.get('revision', '')
    legacy_ids = meta.get('legacyIds', [])
    if not isinstance(family, str) or not re.fullmatch(r'[a-z0-9-]{1,64}', family):
        raise ValueError(f'Invalid pack family: {family!r}')
    if role not in VALID_ROLES:
        raise ValueError(f'Invalid pack role: {role!r}')
    if not isinstance(style_key, str) or not re.fullmatch(r'(?:[a-z0-9_-]{1,64})?', style_key):
        raise ValueError(f'Invalid pack styleKey: {style_key!r}')
    if not isinstance(revision, str) or len(revision) > 128 or any(ord(c) < 32 or ord(c) == 127 for c in revision):
        raise ValueError('Invalid pack revision')
    if (not isinstance(legacy_ids, list) or len(legacy_ids) > MAX_LEGACY_IDS or
            any(not isinstance(x, str) or not re.fullmatch(r'[0-9a-f]{64}', x) for x in legacy_ids)):
        raise ValueError('Invalid pack legacyIds')
    return {
        'family': family,
        'role': role,
        'styleKey': style_key,
        'revision': revision,
        'legacyIds': list(dict.fromkeys(legacy_ids)),
    }


def pack(inputs, output):
    output = Path(output)
    output.parent.mkdir(parents=True, exist_ok=True)
    objects, profiles = {}, []
    for source in sorted(map(Path, inputs)):
        if not re.fullmatch(r'[a-z0-9-]+\.zip', source.name):
            raise ValueError('Invalid builtin name')
        paths = {}
        raw_meta = None
        with zipfile.ZipFile(source) as archive:
            for entry in archive.infolist():
                if entry.is_dir():
                    continue
                validate_path(entry.filename)
                if entry.filename in paths or entry.file_size > 96 * 1024 * 1024:
                    raise ValueError('Duplicate or oversized builtin entry')
                data = archive.read(entry)
                if entry.filename == 'keihome-pack-meta.json':
                    raw_meta = data
                digest = hashlib.sha256(data).hexdigest()
                previous = objects.setdefault(digest, data)
                if previous != data:
                    raise ValueError('Object digest collision')
                paths[entry.filename] = digest
        if not any(p in paths for p in APPFILTER_PATHS):
            raise ValueError('Builtin must be a classic appfilter archive')
        meta = parse_pack_meta(source.stem, raw_meta)
        profiles.append({
            'key': source.stem,
            'id': digest_file(source),
            'family': meta['family'],
            'role': meta['role'],
            'styleKey': meta['styleKey'],
            'revision': meta['revision'],
            'legacyIds': meta['legacyIds'],
            'paths': paths,
        })
    if len({p['key'] for p in profiles}) != len(profiles):
        raise ValueError('Duplicate builtin key')
    sorted_objects = sorted(objects.items())
    digest_to_index = {digest: index for index, (digest, _) in enumerate(sorted_objects)}
    with tempfile.TemporaryDirectory(prefix='.builtin-', dir=output.parent) as temp:
        stage = Path(temp)
        blob = stage / 'objects.kicons'
        with zipfile.ZipFile(blob, 'w', compression=zipfile.ZIP_DEFLATED, compresslevel=6) as archive:
            for digest, data in sorted_objects:
                entry = zipfile.ZipInfo('objects/' + digest, date_time=(1980, 1, 1, 0, 0, 0))
                entry.compress_type = object_compression_method(data)
                archive.writestr(entry, data)
        table = []
        with zipfile.ZipFile(blob) as archive, blob.open('rb') as raw:
            for entry in archive.infolist():
                raw.seek(entry.header_offset)
                header = raw.read(30)
                signature, = struct.unpack_from('<I', header)
                name_len, extra_len = struct.unpack_from('<HH', header, 26)
                if signature != 0x04034B50 or entry.flag_bits & 1:
                    raise ValueError('Unexpected ZIP header')
                if entry.compress_type not in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED):
                    raise ValueError('Unexpected ZIP compression method')
                digest = entry.filename.removeprefix('objects/')
                # Verify the actual stored object before publishing either output.
                if archive.read(entry) != objects[digest]:
                    raise ValueError('Object roundtrip failed')
                table.append([
                    entry.header_offset + 30 + name_len + extra_len,
                    entry.compress_size,
                    entry.file_size,
                    entry.compress_type,
                    digest,
                ])
        if len(profiles) > MAX_PACKS:
            raise ValueError('Too many builtin packs')
        if len(table) > MAX_ENTRIES:
            raise ValueError('Builtin object count exceeds limit')
        for profile in profiles:
            if len(profile['paths']) > MAX_ENTRIES:
                raise ValueError('Builtin pack path count exceeds limit')
            profile['paths'] = {
                path: digest_to_index[digest]
                for path, digest in sorted(profile['paths'].items())
            }
        for _, compressed, raw_size, method, _ in table:
            if method == zipfile.ZIP_STORED:
                if compressed != raw_size or raw_size <= 0:
                    raise ValueError('Invalid STORED object bounds')
            elif compressed <= 0 or raw_size > compressed * MAX_COMPRESSION_RATIO:
                raise ValueError('Builtin object compression ratio exceeds limit')
        catalog = {'schema': 2, 'blobBytes': blob.stat().st_size,
                   'blobSha256': digest_file(blob),
                   'objects': table, 'packs': profiles}
        encoded = json.dumps(catalog, sort_keys=True, separators=(',', ':')).encode()
        if len(encoded) > MAX_CATALOG_BYTES:
            raise ValueError('Builtin catalog exceeds 16 MiB limit')
        (stage / 'catalog.json').write_bytes(encoded)
        # Gradle owns this output directory; never write back into original packs.
        output.mkdir(exist_ok=True)
        for name in ('objects.kicons', 'catalog.json'):
            shutil.move(str(stage / name), str(output / name))
    return catalog


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--pack', type=Path, action='append', default=[])
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    result = pack(args.pack, args.output)
    print(f"Shared builtins: {len(result['packs'])} profiles, {len(result['objects'])} objects, "
          f"{result['blobBytes']} blob bytes")
