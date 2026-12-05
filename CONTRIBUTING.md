# Contributing

- Open an issue before a larger change.
- Keep Android and iOS in step: a feature or fix in one UI should get the same behaviour in the
  other. Shared logic belongs in `shared/`.
- UI strings: English in `app/src/main/res/values` and `iosApp/iosApp/en.lproj`, Polish in
  `values-pl` and `pl.lproj`. Add both.
- New files in `iosApp/iosApp/` must be added to `iosApp.xcodeproj/project.pbxproj`.
- Run `./gradlew :shared:testAndroidHostTest :content-tool:test :app:assembleDebug` before a
  pull request. CI runs them too.
- Do not add liturgical texts to this repository. Texts live in text source repositories;
  only add texts there if their licence allows it.
- By contributing you agree that your contribution is licensed under GPL-3.0-or-later. New source files start with the SPDX header
  (`SPDX-FileCopyrightText` and `SPDX-License-Identifier: GPL-3.0-or-later`).
