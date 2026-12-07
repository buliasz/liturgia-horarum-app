# Breviarium Romanum 1962 packages

Besides packages of the Liturgy of the Hours (source format: [TEXT_FORMAT.md](TEXT_FORMAT.md)), the app reads
packages of the Roman Breviary according to the rubrics of 1960 (*Breviarium Romanum*, 1961/62). Their texts
are the data files of [Divinum Officium](https://github.com/DivinumOfficium/divinum-officium), copied without
changes; the public package is [breviarium-romanum-1962](https://github.com/buliasz/breviarium-romanum-1962).

**Status: in development.** The package format, its compiler and `content-tool validate/build` are in place;
the engine that composes the hours (`rubrics-1962`) is being written.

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
