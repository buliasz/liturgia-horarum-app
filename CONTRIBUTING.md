# Contributing

- Open an issue before a larger change.
- Send pull requests to `develop`; `beta` and `main` take only fixes (see README, "Releases").
- Keep Android and iOS in step: a feature or fix in one UI should get the same behaviour in the
  other. Shared logic belongs in `shared/`.
- UI strings: English in `app/src/main/res/values` and `iosApp/iosApp/en.lproj`, Polish in
  `values-pl` and `pl.lproj`. Add both.
- New files in `iosApp/iosApp/` must be added to `iosApp.xcodeproj/project.pbxproj`.
- Run `./gradlew :shared:testAndroidHostTest :content-tool:test :app:assembleDebug` before a
  pull request. CI runs them too.
- Do not add liturgical texts to this repository. Texts live in text source repositories;
  only add texts there if their licence allows it.
- By contributing you agree that your contribution is licensed under GPL-3.0-or-later, with the
  [App Store permission](#app-store-permission) below. Use `git commit --signoff` to acknowledge both.
- New source files start with the SPDX header
  (`SPDX-FileCopyrightText` and `SPDX-License-Identifier: GPL-3.0-or-later`).

## App Store permission

The app is also published in Apple's App Store, whose terms may add restrictions that the GPL does
not allow. That is why every contribution comes with this permission:

> As an additional permission under section 7 of the GNU General Public License, version 3 or later,
> I allow my contributions to Liturgia Horarum to be distributed in compiled form through the Apple
> App Store, including TestFlight, even if the store's terms add restrictions that the GPL does not
> allow. The complete source code of the distributed version must be publicly available under the GPL.

You keep the copyright to your work. If your contribution includes code written by someone else, say
so in the pull request: only its author can give this permission.
