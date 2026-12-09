# KeiHome Android app

The `:app` module contains the Compose settings app, icon-pack tooling, and the Kotlin and native integrations loaded by LSPosed.

| Area | Entry point |
| --- | --- |
| App navigation and feature UI | [`ui/`](src/main/kotlin/os/kei/hyper/home/ui/) |
| Icon import, preview, and generation | [Icon-pack integration](src/main/kotlin/os/kei/hyper/home/iconpack/README.md) |
| Host integration and scope | [`xposed/`](src/main/kotlin/os/kei/hyper/home/xposed/) · [Module metadata](src/main/resources/META-INF/xposed/) |
| JNI and native runtime | [`src/main/cpp/`](src/main/cpp/) |
| JVM and Android tests | [`src/test/`](src/test/) · [`src/androidTest/`](src/androidTest/) |

## Build locally

Use **JDK 25** to run Gradle and JVM tests (JGit 8 requires Java 25). Android sources target Java 21. Install **Python 3** (3.11+ when packing optional local built-in icon assets) and the Android SDK packages below. `:build-logic` compiles against a **JDK 17** toolchain (auto-provisioned by Gradle Foojay if absent locally). Set `ANDROID_HOME` to the SDK directory or set `sdk.dir` in the repository's root `local.properties` (`gradle.properties` enables Gradle build cache and keeps configuration cache off so `versionCode` updates accurately).

```sh
sdkmanager "platform-tools" "platforms;android-37.2" "build-tools;38.0.0-rc1" \
  "ndk;30.0.16248370" "cmake;4.1.2"
```

### GitHub Packages authentication (MIUIX snapshots)

`settings.gradle.kts` resolves `top.yukonga.miuix.kmp` from the GitHub Packages Maven repository (`https://maven.pkg.github.com/compose-miuix-ui/miuix`), which requires a GitHub token (`read:packages` scope) even for public packages. Add credentials in `~/.gradle/gradle.properties` (or export `GITHUB_ACTOR` and `GITHUB_TOKEN`):

```properties
gpr.user=<github-username>
gpr.key=<github-token-with-read-packages>
```

### Clean checkouts vs. optional local built-in icon packs

- **Default clean checkout (CI behavior)**: Builds without `.artifacts/` skip Python packaging (`prepareBuiltinIconStore`) and omit `assets/builtin-icon-store/`. All unit tests, lint, Debug/Release builds, and non-ColorOS features work cleanly; the ColorOS settings page shows the missing-resource notice.
- **Including ColorOS built-ins locally**: Populate `.artifacts/generated/assets/builtin-icon-packs/*.zip` using `scripts/sync-coloros-resources.py` and `scripts/prepare-coloros-builtins.py` (see [package refresh](../docs/package-icon-refresh.md) and [built-in storage](../docs/builtin-icon-storage.md)).
- **Git worktrees**: Reuse the main checkout's generated assets via `-Pkeihome.generatedAssetsDir=/absolute/path/to/.artifacts/generated/assets` (setting this property requires `builtin-icon-packs/*.zip` to exist).

### Build, verify, and deploy

From the repository root, run:

```sh
./gradlew :build-logic:check :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest
python3 scripts/checks.py i18n --run
python3 scripts/checks.py scripts-stdlib --run
python3 scripts/checks.py coloros-tools --run   # requires Pillow; run after ColorOS tool edits
python3 scripts/checks.py --list                # browse focused check groups
```

The Debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`. Official packages are available in [GitHub Releases](https://github.com/hosizoraru/KeiHome/releases). For signed Release builds (`keihome.release.*` / `KEIHOME_RELEASE_*`, `-Pkeihome.requireReleaseSigning=true`, `-Pkeihome.versionCode=...`), see [versioning and signing](../docs/versioning.md). For deployment, use [`scripts/deploy-hyperos-avd.py`](../scripts/deploy-hyperos-avd.py) on managed HyperOS AVDs, or install in place on a physical device with `adb -s <SERIAL> install -r` (increasing `versionCode` and compatible signing; never uninstall or clear data) and bounded checks via [`scripts/device-inspect.py`](../scripts/device-inspect.py).

[Project overview](../docs/README.md) · [Project structure](../docs/project-structure.md) · [Testing guide](../docs/testing.md) · [CI workflow](../docs/ci.md)
