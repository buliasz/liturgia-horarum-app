# Liturgia Horarum — Liturgy of the Hours app

An Android and iOS app for praying the Liturgy of the Hours. Kotlin Multiplatform: the shared
module assembles the offices; the UI is Jetpack Compose on Android and SwiftUI on iOS.

**Status: preview.** The app works; the open texts it bundles give a complete prayer for every hour (see
[liturgia-horarum-texts](https://github.com/buliasz/liturgia-horarum-texts)). The interface is in English
and Polish.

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
prayer book of Catholic texts arranged like the breviary — public-domain texts, free translations and texts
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

## Licence

GPL-3.0-or-later — see [LICENSE](LICENSE). The licence grants no rights to the app icon and name,
and forks must not present themselves as the official app — see [NOTICE](NOTICE). Texts are
distributed separately under their own licences.

The Android QR scanner uses Google Play services (code scanner), which is not free software;
[NOTICE](NOTICE) grants an additional permission (GPL section 7) to combine the app with it.
