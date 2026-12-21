# Continuous integration

`Pull request checks` and `Main build` are separate entry-point workflows so the
Actions page makes review validation and main-branch packaging easy to
distinguish, while sharing the core verification pipeline through the reusable
[`.github/workflows/_verify.yml`](../.github/workflows/_verify.yml) workflow.

`Pull request checks` runs for opened, reopened, ready-for-review and updated
(`synchronize`) pull requests. A contributor can push more commits to the same
PR branch and GitHub starts a new run for that commit. The workflow also has a
manual `workflow_dispatch` entry, so a standalone feature branch can be checked
without opening a temporary PR. Both workflows run the shared `wrapper`,
`resources` (`i18n`, `release-notes-catalog`, and `scripts-stdlib` Python unit
checks), `native-host` (20 zero-fixture host C++ tests under ASan + UBSan),
`build-logic`, `jvm`, and `debug` (Debug lint, Debug APK, and AndroidTest APK)
jobs.

`Main build` runs for pushes to `main` and manual dispatches (queued via
`concurrency: cancel-in-progress: false` so main-branch packaging runs do not
cancel one another). It runs the same shared verification gates and then builds
the Release APK. Pushes to feature branches use the PR workflow once a pull
request is open. Both workflows run on a clean checkout without `.artifacts/`
OEM built-in icon inputs; `prepareBuiltinIconStore` skips Python cleanly and
`verify*BuiltinIconStore` accepts APKs without `builtin-icon-store/`.

## Documentation changes

Both workflows first check whether a push or PR changes only Markdown or static
documentation images (`.md`, `.png`, `.webp`, `.svg`, `.jpg`, `.jpeg`, `.gif`,
`.avif`) under `docs/`, or one of the top-level and directory guides listed in
the [CI classifier](../scripts/ci-build-required.py). For those runs, GitHub
reports the existing required jobs as skipped and the workflow exits without
installing the Android toolchain, running tests, or producing APK artifacts.
The PR comparison uses the proposed merge commit and its base parent, so a
push that only edits the README still runs builds if the PR also changes code.

App inputs such as `THIRD_PARTY_NOTICES.md` still trigger the build. Manual
dispatches and unavailable comparisons also run the normal jobs. Main runs
are independent so a documentation push can finish while a previous build
continues packaging.

## Build cache and artifacts

Both workflows use `gradle/actions/setup-gradle@v6` as the single owner of
the Gradle User Home cache. `actions/setup-java` only installs the requested
JDK, so downloaded dependencies are not stored by two independent cache
providers.

`setup-gradle` uses its enhanced cache provider with `cache-cleanup: on-success`.
After a successful Gradle job it removes unused entries from the restored Gradle
User Home before saving the next cache state. Pull requests and non-default
branches read the cache without writing a new entry. `main` may refresh the
shared cache after a successful job. A failed build keeps the restored state
available for diagnosis and retry.

Debug APK artifacts are retained for seven days. Their names identify whether
they came from `main`, a pull request, or a manual branch run, and include the
Actions run number instead of an opaque commit hash. When `jvm` or `debug`
fails, the workflow also uploads the JUnit HTML/XML test reports or Android Lint
HTML/XML/SARIF reports for seven days so failures can be diagnosed directly from
the run page. Release APK artifacts from `main` are retained for thirty days.
The runner workspace is disposable, so no workflow step needs to preserve
`build/` or a second local Gradle cache.

Local builds keep the project build cache enabled through `gradle.properties`.
`clean` remains an explicit opt-in for reproducing a clean-build issue. Normal
incremental and CI builds should use the wrapper without `clean` so Gradle can
reuse task outputs.
