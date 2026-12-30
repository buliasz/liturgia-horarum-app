# Liturgia Horarum — Liturgy of the Hours app

Liturgia Horarum is a free, open-source app for praying the Liturgy of the Hours on Android and iOS. It
works fully offline, without ads, tracking or an account. It bundles an example text repository and the
Latin Breviary of 1962, can use your own text repositories (public, or private shared with a QR code), and
exports the hours to EPUB.

## Download

<a href="https://play.google.com/store/apps/details?id=io.github.buliasz.liturgiahorarum"><img alt="Get it on Google Play" src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" height="71" align="middle"></a>
&nbsp;
<a href="https://apps.apple.com/app/id6844380742"><img alt="Download on the App Store" src="https://developer.apple.com/assets/elements/badges/download-on-the-app-store.svg" height="48" align="middle"></a>
&nbsp;
<a href="https://github.com/buliasz/liturgia-horarum-app/releases/latest"><img alt="Get it on GitHub" src="https://raw.githubusercontent.com/Kunzisoft/Github-badge/main/get-it-on-github.png" height="59" align="middle"></a>

The Google Play and GitHub versions have the same signature, so each can update the other. If you installed the app from
GitHub before 28 December 2026, uninstall it once first: that APK had another signature.
F-Droid: planned.

## Testing pre-release versions

Every new version goes to testers first. You are welcome to join:

- **Android (Google Play test):**
  1. Join the group [liturgia-horarum-testers](https://groups.google.com/g/liturgia-horarum-testers)
     with the Google account you use on your phone.
  2. Open [the test invitation](https://play.google.com/apps/testing/io.github.buliasz.liturgiahorarum),
     tap **Become a tester**, then install the app from Google Play.
  3. Send feedback on the app's Google Play page or in [Issues](https://github.com/buliasz/liturgia-horarum-app/issues).

  *PL: dołącz do grupy kontem Google z telefonu, otwórz link do testu, kliknij „Zostań testerem” i zainstaluj
  aplikację z Google Play.*

## About

An Android and iOS app for praying the Liturgy of the Hours. Kotlin Multiplatform: the shared
module assembles the offices; the UI is Jetpack Compose on Android and SwiftUI on iOS.

**Status: preview.** The app works; the open texts it bundles give a complete prayer for every hour (see
[liturgia-horarum-texts](https://github.com/buliasz/liturgia-horarum-texts)). The interface is in English
and Polish. Optional prayer reminders (**Settings → Prayer reminders**) notify at the time chosen for each prayer.

**This repository contains no liturgical texts.** The app reads text packages: the one bundled
in the build (official builds bundle the open texts) and text sources the user adds in
**Settings → Text source**:

- a GitHub repository with a package in its Releases (public, or private with a read-only access
  code shared as a QR code or a `liturgiahorarum://source?repo=owner/repo&token=…` link),
- a `.zip` package file.

**Publishing texts.** Publishers, conferences of bishops, dioceses and congregations can keep their texts
in a repository of their own, public or private, and give the users of the app a link or a QR code:
see [docs/TEXT_REPOSITORY.md](docs/TEXT_REPOSITORY.md). The open texts are an example of such a repository.

**The bundled texts are not the official Liturgy of the Hours.** The open texts bundled in the official
builds, the *Breviary Prayer Book (open texts)*
([liturgia-horarum-texts](https://github.com/buliasz/liturgia-horarum-texts)), are for licensing reasons a
prayer book of Catholic texts arranged like the Breviary — public-domain texts, free translations and texts
written for the project — and an example of how to prepare a repository of the official texts for the app.
Conferences of bishops and religious organizations are welcome to extend that common repository, if the
licence of their texts allows it, or to publish their texts in a private repository shared with QR codes.

## Repository layout

| Path | Contents |
|------|----------|
| `shared/` | Office assembly (`LiturgyService`), the content compiler and package manager, settings, EPUB export. SQLDelight schema in `shared/src/commonMain/sqldelight`. |
| `app/` | Android app (Compose, Material 3). |
| `iosApp/` | iOS app (SwiftUI) using the `sharedKit` framework. |
| `tools/content-tool/` | CLI: validate and build text packages, make source links and QR codes. |
| `docs/TEXT_FORMAT.md` | Text source format (Markdown + YAML); in Polish: `docs/FORMAT_TEKSTOW.md`. |
| `docs/TEXT_REPOSITORY.md` | How to start a text repository of your own and share it by a QR code. |

## Building

Requirements: JDK 17+, Android SDK; for iOS a Mac with Xcode.

```bash
./gradlew :app:assembleDebug
./gradlew :shared:testAndroidHostTest :content-tool:test
```

Android emulator: `scripts/run-android.sh` builds the app, starts an AVD if none is running, installs and
launches it (`--help` lists the options).

iOS: open `iosApp/iosApp.xcodeproj` and run the `iosApp` scheme (the build compiles the shared
framework), or use `scripts/run-ios.sh`.

### Bundled texts (optional)

A build ships one text package so the app works offline from the first start. The builds bundle the
open texts ([liturgia-horarum-texts](https://github.com/buliasz/liturgia-horarum-texts)) automatically
(Gradle task `:app:bundleOpenTexts`, run by the Android and the iOS builds) and compile them again when
the files of their checkout changed. A bundled package that names its repository (`package.repository`
in its `manifest.yaml`, as the open texts do) acts in the app as if it had been downloaded from that
repository: the app registers it as that source, at the bundled version, and updates it from the releases
of the repository. Bundle the open texts at a release tag, so that the bundled version is a released one.
A package bundled in another way is kept; to go back to the open texts, run:

```bash
tools/fetch-bundled-package.sh --open-texts
```

This compiles a checkout at `../liturgia-horarum-texts` (or `$OPEN_TEXTS`), or else downloads the
latest release. Other packages: `tools/fetch-bundled-package.sh <package.zip>`, `--source <dir>`
or `--release <owner/repo> [tag]`. The script puts the package's `content.db` into
`app/src/main/assets/databases/` (ignored by git); the iOS build copies it from there.
`scripts/upload_to_app_store.sh` bundles the open texts itself. To build without texts, run
`tools/fetch-bundled-package.sh --remove` and build with `-PnoBundledTexts`. Without a bundled package, or
while it holds no office texts, the app asks the user to add a text source.

## Text packages

```bash
./gradlew :content-tool:installDist
tools/content-tool/build/install/content-tool/bin/content-tool help
```

- `validate <dir>` — check a text source directory,
- `build <dir> <package.zip> [--version V]` — compile a package (`manifest.json` + `content.db`),
- `link <owner/repo> [--token T]` — make a source link,
- `qr <link> <file.png>` — make a QR code of a link.

For a private text repository, `tools/access-qr.sh <owner/repo> <name>` makes one person's access code
as a QR code (see [docs/TEXT_REPOSITORY.md](docs/TEXT_REPOSITORY.md)).

## Releases

Branches: `develop` takes everything (features, pull requests), `beta` holds the current beta and takes only bug
fixes, `main` holds the last public version and takes only critical fixes. A fix goes into the oldest affected
branch and is merged upward: `main` → `beta` → `develop`. When the beta becomes the public version, all branches
move one step on, with one command:

```bash
scripts/promote.sh           # checks everything and shows what would happen
scripts/promote.sh --push    # does it
```

`main` is fast-forwarded to `beta`, `beta` to `develop` (a new beta cycle starts), `develop` gets the next version
(1.3 → 1.4; another one with `--next 2.0`), and the GitHub release of the beta becomes the latest one. The script
refuses when a fix was not merged upward or when the last commit of `beta` is not a released beta.

Version: one version and one build number for Android and iOS, set together:

```bash
scripts/set-version.sh 1.2     # 1.2, build 1020001; again: 1020002
```

The build number is X·1000000 + Y·10000 + Z·100 + N for build N of the version X.Y.Z. Each beta cycle has its own
Y (public 1.1.x, beta 1.2), so a beta always has a higher number than any fix of the public version, and Google
Play never replaces the testers' beta with older code. All builds of a beta cycle keep one version (1.2); the
last one becomes the public release, without a new build.

Commit the version on the branch that is released and tag it with the release date, `vYYYY.MM.DD[.n]` (never the
app version), with a GitHub Release (notes and the APK): a *pre-release* for a beta, the *latest* release for a
public version. When a beta becomes public, its release changes from pre-release to latest; there is no new tag.
The notes in `fastlane/metadata/android/*/changelogs/` are named after the build number (`1020001.txt`).
Then merge the version commit upward; in a conflict the higher branch keeps its version.

Both release scripts bundle the latest *releases* of the open texts
and of the Breviarium Romanum 1962 (never a working checkout). When new open texts need the new app, the app is
released first: `UNRELEASED_OPEN_TEXTS=<checkout>` bundles them under the version of their latest release, with the
real commit in `PackInfo` (`package.source-revision`); release the texts when the app is in the stores.

**Android** (flavor `play`):

```bash
scripts/release-android.sh
```

It runs the tests and builds
`app/build/outputs/bundle/playRelease/app-play-release.aab` (upload to Google Play; Play App Signing)
and `build/release/liturgia-horarum-<version>.apk` (for tests only: it is signed with the upload key).

The APK for GitHub Releases is the one signed by Google Play, so that both versions can update each other: after the
upload, download the "Signed, universal APK" in Play Console (App bundle explorer → the version → Downloads) and add
it to the release as `liturgia-horarum-<version>.apk`. The upload key stays outside the repository, by
default in `~/keys/liturgia-horarum-upload.jks` (alias `upload`) with its password in the macOS keychain:

```bash
security add-generic-password -a "$USER" -s liturgia-horarum-upload -w   # asks for the password
mkdir -p ~/keys && chmod 700 ~/keys
LH_PW="$(security find-generic-password -a "$USER" -s liturgia-horarum-upload -w)" \
  keytool -genkeypair -v -keystore ~/keys/liturgia-horarum-upload.jks -alias upload \
  -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=<your name>" -storepass:env LH_PW
chmod 600 ~/keys/liturgia-horarum-upload.jks
```

The script reads the password from the keychain for each build. Elsewhere (or to override), set
`lhReleaseStoreFile`, `lhReleaseStorePassword`, `lhReleaseKeyAlias` and `lhReleaseKeyPassword` in
`~/.gradle/gradle.properties` or as `ORG_GRADLE_PROJECT_<name>` environment variables.

Without them a `play` release build stops with an error (it is never signed with the debug key).

**F-Droid** (flavor `fdroid`): the same app (QR scanner: ZXing Android Embedded); F-Droid builds and signs `assembleFdroidRelease` itself. Store texts
and the icon are in `fastlane/metadata/android/`.

**iOS** (App Store, team `8HRBY99R96`):

```bash
scripts/upload_to_app_store.sh
```

It bundles the texts, archives the app and uploads it to
App Store Connect (signing in Xcode with your Apple account).

Store listings and the answers for the store forms: [docs/store/STORE_LISTING.md](docs/store/STORE_LISTING.md).
Privacy policy: [docs/PRIVACY.md](docs/PRIVACY.md).

## Licence

GPL-3.0-or-later — see [LICENSE](LICENSE). The licence grants no rights to the app icon and name,
and forks must not present themselves as the official app — see [NOTICE](NOTICE). Texts are
distributed separately under their own licences.
