# Shared Rust MAML ZIP directory

Run from the repository root (Android NDK required for `llvm-objcopy`/`llvm-nm`):

```sh
python3 scripts/tests/maml-zip-share/run.py --output .artifacts/research/maml-zip-share
```

`--ownership-only` skips the SDK fixtures and runs only the ownership tests
below, so it needs no private inputs.

For each framework `librust_maml_sdk.so` in `fixtures.json`, the runner takes
`Arc<zip::read::zip_archive::Shared>::drop_slow` and
`ZipArchive<BufReader<File>>::new` from the independent `.gnu_debugdata`
symbols. It finds every `bl` to the constructor in the mapped code and runs
`maml_zip_share_profile_test`, which:

- requires the production release resolver, when it knows the SDK, to name the
  same `drop_slow`;
- requires `ResolveMamlZipShare`, both with that root and with the root derived
  from the drop glue, to name the constructor and `drop_slow` and to count every
  call site;
- rejects a release root whose entry an inline hook already rewrote, which is
  why `InstallMamlZipRelease` resolves both hooks before patching either;
- rejects mutations of the reader layout, the `Option<ZipArchive>` drop glue,
  the release root, the constructor frame, the result/reader slots and an
  ambiguous site, in both modes.

SDKs under `rejected_sdks` use another `ZipArchive` layout and must fail closed
(`--reject`).

It then runs the ownership test (`maml_zip_share_test`) under ASan+UBSan and
TSan. The test covers:

- a hit, a miss and a bypass;
- `Err` pass-through and a file replaced at the same path;
- LRU capacity and a file changed during parsing;
- 16,000 concurrent opens with exactly-once release.

Fixtures (`.artifacts/inputs` is not tracked):

- `dada-OS4.0.5`: pulled from the Xiaomi 15 (OS4.0.5.0.XOCCNXM, `7b545965…`);
- `avd-hyperos4-r6.2`: `system_ext` of the HyperOS 4 AVD r6.2 image (`a428c566…`);
- `standalone-9a483d6c`: a standalone copy that the release resolver does not know;
- `avd-hyperos4-r2` (rejected): the HyperOS 4 AVD r2 image (`98380636…`).

See [SDK coverage](../../../docs/perfect-hyperos4-mtz-lag-20261202.md#sdk-coverage).
