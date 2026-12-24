# Breviarium Romanum 1962 packages

Besides packages of the Liturgy of the Hours (source format: [TEXT_FORMAT.md](TEXT_FORMAT.md)), the app reads
packages of the Roman Breviary according to the rubrics of 1960 (*Breviarium Romanum*, 1961/62). Their texts
are the data files of [Divinum Officium](https://github.com/DivinumOfficium/divinum-officium), copied without
changes; the public package is [breviarium-romanum-1962](https://github.com/buliasz/breviarium-romanum-1962).

**Status:** complete in Latin. The calendar and all eight hours give the same result as Divinum Officium for every
day of 2025–2027 (calendar: 2020–2045). The app bundles the package and updates it from the releases of
breviarium-romanum-1962. There are no translations.

## Package

```
manifest.yaml        package.engine: rubrics-1962 (required), package.language, package.languages: [la, …]
sources.yaml         sources of the texts: id, title, author, license, url, notes
files.yaml           directories copied from Divinum Officium ({from, to, sources: [ids]})
divinum-officium/
  UPSTREAM           repository and commit the files come from
  horas/<Language>/{Tempora,Sancti,Commune,Psalterium}/…   texts of one language (Latin, English, Polski, …)
  horas/Ordinarium/<hour>.txt                             order of each hour
  Tabulae/…          calendars (Kalendaria/1960.txt), transfer tables
```

The manifest key `package.engine` selects the compiler and, in the app, the engine. A package without the key
is a package of the Liturgy of the Hours. Compiled packages (`manifest.json` + `content.db`) carry
`"engine"` in `manifest.json` and `package.engine` in their `PackInfo` table.

## Compilation

`Breviary1962Compiler` (shared, so that a package of sources also installs on the device) stores:

- `DoSection(lang, path, ordinal, name, condition, body)`: every `[name] (condition)` section of a data file,
  in the order of the file. `path` is relative to the language directory and has no `.txt` (as in the
  `@Sancti/12-08:Oratio` inclusions of Divinum Officium); text before the first section is the section
  `__preamble` (whole-file inclusions). `lang` is the directory name (`Latin`), empty for `Ordinarium`.
  Conditions, conditional lines (`(sed rubrica 1960)`) and inclusions are kept as written: they depend on
  the day, the hour and the rubrics, and the engine resolves them.
- `DoTable(path, body)`: files of `Tabulae/`, as written.

Checks: every file under `divinum-officium/` is covered by an entry of `files.yaml`, and its sources are listed
in `sources.yaml`. Inclusions are not checked statically: many of them belong to other rubrics (monastic,
Cistercian, Dominican) or to the Mass and are never resolved for 1960. The comparison of the composed hours
with the output of Divinum Officium checks the result.

```bash
./gradlew :content-tool:installDist
tools/content-tool/build/install/content-tool/bin/content-tool validate ../breviarium-romanum-1962
tools/content-tool/build/install/content-tool/bin/content-tool build ../breviarium-romanum-1962 package.zip --version 2026.12.07
```

`content-tool coverage` is available for the Liturgy of the Hours only.

## Engine

`shared/…/rubrics1962/` ports the Perl code of Divinum Officium for the version "Rubrics 1960 - 1960" and the
general calendar, keeping its structure and the order of its conditions so that the results stay identical:

- `DoDate`: names of the liturgical weeks (`Adv1`, `Quadp2`, `Pent12`, …), Easter, keys of the sanctoral (Date.pm).
- `Directorium`: kalendaria (with the versions they are based on), yearly transfers, permanent transfers
  (Directorium.pm).
- `SetupString`: sections, conditions (`(sed rubrica 1960)`, scopes such as `dicitur`, `omittitur`), inclusions
  and whole-file inclusions, the monthly scripture of August to November (SetupString.pl). A new instance serves
  one day and hour, as one page of Divinum Officium does: the conditions depend on that state.
- `Ordo1962` (`Breviary1962Calendar` outside the module): the office of the day, its commemorations, the
  concurrence at Vespers and the headline (`occurrence`, `concurrence`, `climit1960`, `rankname` of
  horascommon.pl). Branches of other versions are left out.
- `Hours1962`: the composition of the hours Matutinum, Laudes, Prima, Tertia, Sexta, Nona, Vesperae and
  Completorium from the `Ordinarium` (specials.pl, specmatins.pl, psalmi.pl, capitulis.pl, preces.pl, …),
  including the Martyrologium at Prime.
- `Breviary1962Service`: the office of a day (headline and commemorations) and one hour as HTML for the app.

## In the app

The 1962 package (`br1962.db`, built by `tools/fetch-bundled-package.sh --breviary-1962`, from a checkout next to
the app or from the latest release; `-PnoBundled1962` leaves it out) is bundled beside the open edition. It is
registered as installed from its repository, like the bundled open edition, but it does not become active on its
own. The welcome screen offers it after the open edition. On Android, going back from that screen
without a choice selects the open edition, or the 1962 breviary in a build without it. When the active package has
`package.engine: rubrics-1962`, the main screen shows the office of the day with its commemorations and the eight
hours with their Latin names; EPUB export and the choice of feasts are not offered.

## Conformance with Divinum Officium

`tools/do-reference/ordo.pl` of breviarium-romanum-1962 runs the Perl code of a Divinum Officium checkout and
writes the reference ordo (`reference/ordo-<years>.tsv`, not committed). `Rubrics1962ConformanceTest`
(content-tool) compiles the repository found next to the app (or in `BREVIARY_1962_DIR`) and compares every day:
office, rank, commemorations at Lauds and Vespers, concurrence and headline. Known differences, if any, are listed
in `reference/ordo-differences.txt` (`date<TAB>field`). Without the repository or the reference the test is
skipped. State: 0 differences for 2020–2045.

`Rubrics1962HoursConformanceTest` compares the text of the hours, line by line, with the reference texts of
`tools/do-reference/hours.pl` (`reference/hours/<year>/<date>.txt`). `BREVIARY_1962_HOURS` chooses the hours
(default `Laudes,Vespera,Completorium`); `BREVIARY_1962_DUMP` writes one hour to `reference/hours-actual.txt`.
Known differences go into `reference/hours-differences.txt` (`date<TAB>hour`). State: 0 differences for all eight
hours on every day of 2025–2027.
