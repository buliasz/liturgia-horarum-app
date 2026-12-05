# Starting a text repository of your own

The app contains no liturgical texts: it reads text packages. Anyone who holds texts of the Liturgy of
the Hours and the right to share them (a publisher, a conference of bishops, a diocese, a religious
congregation, a parish) can keep them in a repository of their own, public or private, and let the users
of the app add it by a link or a QR code. This guide shows how.

The open texts in [liturgia-horarum-texts](https://github.com/buliasz/liturgia-horarum-texts) are an
example of such a repository: start from them.

## 1. Create the repository

1. On GitHub open [liturgia-horarum-texts](https://github.com/buliasz/liturgia-horarum-texts) and choose
   **Use this template → Create a new repository** (or copy its files). The repository may belong to a
   personal account or to an organization, and may be public or private.
2. Remove the texts you do not need and keep the structure: `manifest.yaml`, `labels.yaml`, `places/`,
   `sources.yaml` and the workflow `.github/workflows/package.yml`.
3. Edit `manifest.yaml`: a unique `package.id`, the `package.name` users will see, `package.language`.
4. Translate the headings in `labels.yaml` into the language of your texts, and list your dioceses,
   congregations and places in `places/`.
5. Replace `README.md`, `LICENSE`, `SOURCES.md` and `sources.yaml` with your own: they must say under
   which terms your texts may be used.

The app uses one text source at a time, so a package should hold everything its users pray: the psalter,
the seasons, the celebrations of the saints of your calendar and the fixed texts. A part without texts is
left out (or marked as missing, when `labels.yaml` has the label `text.missing`).

## 2. Write the texts

The format (Markdown files with a YAML header, one file per day or celebration) is described in
[TEXT_FORMAT.md](TEXT_FORMAT.md). Check your work locally, in a checkout of the app repository:

```bash
./gradlew :content-tool:installDist
TOOL=tools/content-tool/build/install/content-tool/bin/content-tool
$TOOL validate ../my-texts
```

The workflow of the template runs the same validation on every push and pull request.

## 3. Publish a version

Push a tag `vYYYY.MM.DD` (for example `v2026.12.05`). The workflow compiles `package.zip` and publishes it in
the Releases of the repository. The app installs the latest release and checks for a new one once a day.

A repository without releases also works: the app downloads its sources and compiles them on the device,
which is slower and shows the users any errors of the sources. Releases are recommended.

## 4. Give the users access

In the app: **Settings → Text source → Scan QR code** (or **Enter a link or repository address**).

**A public repository.** The address is enough: `owner/repository`, `https://github.com/owner/repository`
or the link below. To make a QR code of the link:

```bash
$TOOL qr "$($TOOL link owner/repository)" texts-qr.png
```

**A private repository.** Each user needs an access code: a GitHub token that can only read this one
repository. The code travels inside the link and the QR code, and the app keeps it in the secure storage
of the phone (Android Keystore, iOS Keychain); it is sent only to the GitHub API.

1. Create a technical GitHub account for the access codes (not a personal one), and give it read access to
   the repository. For a repository of an organization, allow fine-grained personal access tokens in the
   organization's settings.
2. For each person (or group) create a *fine-grained personal access token* on that account: resource
   owner the owner of the repository, **Only select repositories** with this repository, permission
   **Contents: Read-only**, and an expiration date. Name it after the person.
3. Make the person's QR code locally and give it only to that person:

   ```bash
   $TOOL qr "$($TOOL link owner/repository --token "$TOKEN")" access-qr-name.png
   ```

4. Never commit tokens or QR codes to a repository.

A code passed on to others gives them the same access. Because every person has their own token, you can
revoke one person's access (delete the token) without changing the codes of the others. When a token
expires, the app can no longer update the texts: the texts already installed stay, and the person needs a
new code.

## Without GitHub

The app can also import a compiled `package.zip` (**Settings → Text source → Import .zip file**). Build it
with `$TOOL build ../my-texts package.zip --version 2026.12.05` and distribute the file as you like. Such a
package is not updated automatically.

## Responsibility for the texts

Whoever publishes a repository is responsible for having the right to share its texts. A private
repository and access codes limit who can download the texts; they are not a substitute for the permission
of the holder of the rights.
