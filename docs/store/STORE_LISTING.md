# Store listings and forms

Texts and answers for Google Play Console and App Store Connect. The Google Play (and F-Droid)
descriptions are in `fastlane/metadata/android/<locale>/`; the App Store uses the same full descriptions.

| | Value |
|---|---|
| Price | Free, no in-app purchases, no ads |
| Countries | All |
| Category | Google Play: Books & Reference; App Store: Reference (secondary: Lifestyle) |
| Website | https://buliasz.github.io/liturgia-horarum-app/ |
| Privacy policy | https://buliasz.github.io/liturgia-horarum-app/PRIVACY.html |
| Support / contact | https://github.com/buliasz/liturgia-horarum-app/issues (+ the developer e-mail of the account) |
| Store icon | Play: `fastlane/metadata/android/en-US/images/icon.png` (512×512); App Store: from `AppIcon-1024.png` in the build |

## App Store (en-US / pl)

| Field (limit) | English | Polish |
|---|---|---|
| Name (30) | Liturgia Horarum – Open Source | Liturgia Godzin – Open Source |
| Subtitle (30) | Liturgy of the Hours offline | Liturgia Godzin offline |
| Keywords (100) | breviary,divine office,psalter,vespers,lauds,compline,catholic,prayer,office,latin,1962,QR | brewiarz,oficjum,psałterz,nieszpory,jutrznia,kompleta,modlitwa,katolicki,psalmy,łacina,1962,QR |
| Promotional text (170) | Offline and open source. You can use your own text repositories (public or private, via QR code). Example repository built in; also supports the Latin breviary of 1962. | Offline i open source. Możesz użyć własnych repozytoriów tekstów (publicznych lub prywatnych, kodem QR). Wbudowane przykładowe repozytorium; też łaciński brewiarz 1962. |
| Description | `fastlane/metadata/android/en-US/full_description.txt` | `fastlane/metadata/android/pl-PL/full_description.txt` |

Review notes (App Review): "The app shows the texts of the prayer of the hours from text packages.
Two packages are built in and work without an account or network. Adding a text source with a QR code
is optional; a public example: liturgiahorarum://source?repo=buliasz/liturgia-horarum-texts".

## Screenshots (prepared by the user)

- Google Play: phone, at least 2 (up to 8), PNG/JPEG, 16:9 or 9:16, sides 320–3840 px (e.g. 1080×1920);
  feature graphic 1024×500 (required).
- App Store: iPhone 6.9" (1320×2868 or 1290×2796), 3–10 images; iPad 13" (2064×2752) only if the app
  is offered on iPad.

Suggested screens: the day's hours, an hour of the open prayer book, the text source screen (QR code),
Lauds of the 1962 breviary, settings.

## Google Play forms

- **Data safety:** the app collects no data and shares no data. Data is encrypted in transit (HTTPS).
  Users cannot request deletion because nothing is collected (choose "no data collected").
- **Ads:** no ads.
- **Content rating (IARC):** category "Reference, News, or Educational"; all answers "No"
  (no violence, sexuality, language, controlled substances, gambling, user interaction or sharing of
  location/personal data) — expected rating: Everyone / PEGI 3.
- **Target audience:** 13+ (or "all ages" without targeting children; the app is not designed for children).
- **App access:** all functions available without special access.
- **Government app / financial / health:** no.
- **App signing:** Play App Signing, with the upload key from `~/.gradle/gradle.properties`.

## App Store Connect forms

- **App Privacy:** "Data Not Collected".
- **Encryption export:** uses only standard HTTPS (`ITSAppUsesNonExemptEncryption = NO` in the build).
- **Age rating:** all answers "None" / "No" — 4+.
- **Content rights:** the app shows third-party texts under open licences (CC BY-SA 4.0, MIT / public
  domain); attributions are in the app's About screen.
