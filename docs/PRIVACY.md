# Privacy policy — Liturgia Horarum

*Effective 7 December 2026. Applies to the Liturgia Horarum app for Android and iOS
(`io.github.buliasz.liturgiahorarum`), published by Bartlomiej Uliasz.*

**The app collects no personal data.** It has no accounts, no analytics, no advertising and no
crash reporting, and it sends nothing about you or your use of the app to the author or to anyone else.

## Network connections

The app connects only to GitHub, to download text packages and check for their updates:
`api.github.com`, `github.com` and the GitHub servers that deliver release files
(`objects.githubusercontent.com`). It does this when you add or update a text source and about once a
day to look for updates of the sources you added. GitHub receives the usual data of any internet
request (such as your IP address); see the
[GitHub Privacy Statement](https://docs.github.com/site-policy/privacy-policies/github-general-privacy-statement).

## Data stored on your device

Your settings, the text packages you downloaded and the list of your text sources are stored only on
your device. If you add a private text repository with an access code, its access token is kept
encrypted on the device (Android Keystore / iOS Keychain) and sent only to the GitHub API, to download
that repository's packages. Removing the source or the app deletes it.

## Camera

The camera is used only to scan the QR code of a text source, when you choose to do so. Images are
processed on the device and are not stored or sent anywhere.
- Android: the open-source ZXing scanner, which asks for the camera permission.
- iOS: the system camera (AVFoundation), with your permission.

## Prayer reminders

If you switch on prayer reminders, their times are stored only on your device and the notifications are
made by the device itself, without any server.

## Other features

Reading aloud uses the text-to-speech engine of your device. Exported files (EPUB) and imported
packages (.zip) stay where you save or open them.

## Children

The app is suitable for all ages and collects no data from anyone, including children.

## Changes and contact

Changes to this policy are published in this file
(history: [github.com/buliasz/liturgia-horarum-app](https://github.com/buliasz/liturgia-horarum-app/commits/main/docs/PRIVACY.md)).
Questions: open an issue at
[github.com/buliasz/liturgia-horarum-app/issues](https://github.com/buliasz/liturgia-horarum-app/issues).
