# Text source format (Markdown + YAML)

A text package is a directory (a repository) of text files. The compiler (`ContentCompiler` in the
`shared` module) turns it into the `content.db` database that the app reads. The app can install a
package compiled in advance (`package.zip` in the Releases of a repository) or compile the sources of a
repository on the device. A Polish version of this document: [FORMAT_TEKSTOW.md](FORMAT_TEKSTOW.md).
How to start a text repository of your own: [TEXT_REPOSITORY.md](TEXT_REPOSITORY.md).

## Directory layout

```
manifest.yaml                      package information (id, name, language, schema version)
labels.yaml                        labels: names of seasons, ranks and hours, rubrics
rules.yaml                         calendar rules (for example "replaces the weekday")
places/dioceses.yaml               dioceses offered in the settings (id, name)
places/congregations.yaml          religious congregations offered in the settings (id, name)
places/areas.yaml                  places of celebrations (country, diocese, town, church, order) and their dioceses/congregations
sources.yaml                       sources of the texts (id, title, author, licence, link, notes)
ordinary/texts/<key>.md            fixed texts (Our Father, Te Deum, gospel canticles, Marian anthems…)
ordinary/psalms/<role>/<name>.md   fixed psalms (invitatory: invitatory psalms, complementary: complementary psalmody)
psalter/week-<n>/day-<d>.md        four-week psalter
seasons/<season-week>/…md          liturgical seasons
sanctorale/<MM>/<MM-DD>-<name>.md  celebrations of a fixed date, one file per celebration
commons/<name>.md                  Commons of the saints (martyrs, pastors…), optional
```

The names of the files in `psalter/`, `seasons/`, `sanctorale/` and `commons/` only keep them in order: what a file is
about is said by its header (front matter). Other files (for example `README.md`, `LICENSE`) are ignored.

## manifest.yaml

```yaml
package.id: my-texts                 # short, unique id of the package
package.name: Liturgy of the Hours — my texts
package.language: en                 # language of the texts (ISO 639-1)
schema.version: "2"                  # version of this format the package is written for (1; 2 with `@common`; 3 with the newer calendar rules)
package.require-sources: "true"      # optional: every text file must name its source
package.repository: owner/name       # optional: the GitHub repository whose releases update the package
last-sunday-of-october.feria-place: <area id>   # optional, see "Places of celebrations"
```

## Office file

```markdown
---
date: "12-08"
order: 1
place:
  - in-my-country
  - in-the-franciscan-orders
name: THE IMMACULATE CONCEPTION OF THE BLESSED VIRGIN MARY
rank:
  - solemnity
  - solemnity
source: my-translation
---

# invitatory

## antiphon
Let us celebrate the Immaculate Conception of the Virgin Mary; {/} let us worship her Son, Christ the Lord.

## psalm
@psalm Psalm 95

# morning-prayer

## hymn
…
```

(The texts in the examples of this document are made up for the example.)

- **Header** (between the `---` lines):
  - `sanctorale`: `date` (MM-DD), `order`, `place`, `name`, `suffix`, `rank`,
    `commons` and `name-forms` (see "Commons of the saints").
    `order` sets the order of the celebrations of the day: the app offers them in this order and by
    default chooses the first one that applies. A file without `order` goes last;
  - `seasons`: `season-week`, `psalter-week`, `weekday`;
  - `psalter`: `psalter-week`, `weekday`;
  - any text file: `source` (see "Sources of the texts").

  A list (`- …`) writes several variants of one celebration; the lists of places, suffixes and ranks
  correspond to it item by item. `place` gives ids of areas from `places/areas.yaml`; an empty item (`""`)
  stands for the variant of the general calendar. A celebration without `place` applies to everyone.
  Ranks: `solemnity`, `feast`, `obligatory-memorial`, `optional-memorial`, `additional-memorial`,
  `optional-commemoration` (used by some orders). Give a memorial its ordinary rank, also when its date always falls in Lent.
  On a weekday of Lent, on 17–24 and 29–31 December a memorial is only commemorated: it is offered after the weekday (as
  `additional-memorial`), and when it is chosen the office is that of the weekday, with the second reading
  of the Office of Readings and its responsory, the antiphon of the Canticle of Zechariah or of Mary and the
  prayer of the celebration added (the label `rubric.commemoration` heads them). In Eastertide `alleluia`
  (the label `rubric.alleluia` without its full stop) is added to the texts of a celebration that do not have it: at the
  end of an antiphon, after both parts of a versicle (`verset`), after the repeated part of the responsory of a reading, and as
  the response of a short responsory ("The Word was made flesh and dwelt among us. {*} Alleluia, alleluia."). There the two halves of
  the verse become one sentence: the optional label `rubric.capital-words` (`Lord, God, Mary`) lists the words that keep their
  capital letter at the beginning of the second half; without it every word keeps it. Write these texts as they are outside Eastertide.
- **`# hour`**: `invitatory`, `office-of-readings`, `morning-prayer`, `terce`, `sext`, `none`,
  `evening-prayer`, `night-prayer`. An hour without fields still says that the celebration has this hour.
- **`## field`**: the name of a database field, for example `hymn`, `prayer`, `psalm_1.opening_antiphon`,
  `big_reading_2.text` (the columns of the tables in `shared/src/commonMain/sqldelight`, with `.` in place
  of `__`). A missing field means the text of the season or of the psalter (inheritance). Not inherited is what
  belongs to an own text, because there it is about something else; when it is missing, nothing is shown:
  - own `psalm_N.psalm_name`: `summary`, `verset` and `verset_address` of that psalm; own `verset`: `verset_address`;
  - own `big_reading_N.text`: `title`, `address` and `summary` of that reading; own `responsory`:
    `responsory_address`; own `reading`: `reading_address`;
  - one antiphon for several psalms, given as the opening one of the first psalm and the closing one of the last:
    the antiphons in between.
- `@psalm <name>` inserts the text of the fixed psalm of that name.
- `@common <id> <number>` inserts a text of a Common (celebrations only, see "Commons of the saints").
- The label `text.missing` in `labels.yaml` (optional) is the text shown in place of a missing hymn,
  reading, responsory, intercessions, prayer or antiphon of the gospel canticle. Without it the missing
  parts are left out.
- The labels `holy-thursday` (until None), `holy-thursday-evening` (Evening Prayer and Night Prayer), `good-friday`,
  `holy-saturday` and `easter-vigil` (Night Prayer of Holy Saturday) are the headings of the hours of these days, all
  optional. An hour without its label has that of its season: `holy-week` until None of Holy Thursday, then
  `paschal-triduum` (also on the evening of Holy Saturday, whose texts are under `easter-day`).
- The labels `rubric.evening-prayer-holy-thursday`, `rubric.evening-prayer-good-friday`, `rubric.evening-prayer-holy-saturday`
  and `rubric.night-prayer-holy-saturday` (optional) are rubrics on who prays that hour, shown in red under its title. The
  name is `rubric.<hour>-<day>` for the hours `evening-prayer` and `night-prayer` of these three days, so
  `rubric.night-prayer-holy-thursday` and `rubric.night-prayer-good-friday` work too. Nothing is shown without the label.
- The days whose texts go partly by the date and partly by the weekday:
  - 17–24 December: the named weekdays (`sanctorale`, with the rule `replaces-feria`) hold only the texts of the date; without
    psalms in them, the psalms are those of the psalter and the weekday. The season `late-advent` (`psalter-week: ""`, `weekday` 1–6)
    gives the antiphons of the psalms of `morning-prayer` and `evening-prayer`, which are proper to the weekday; the antiphons in the
    file of 24 December come before them. A Sunday of these days takes from the named weekday the hymn, the invitatory antiphon, the verset and the
    long readings, and the antiphon of the Canticle of Mary (also on the evening before); on 17, 21 and 23 December also the antiphon of the Canticle of
    Zechariah, on the 17th the intercessions, on the 24th everything but the psalms;
  - the weekdays from the Epiphany (6 January) to the Baptism of the Lord: the season `after-epiphany` (`psalter-week: ""`) gives the texts by
    the day after the Epiphany, written as `weekday` 1 (7 January) to 6 (12 January). They take precedence over `christmas-season`, which
    gives the psalms and their antiphons by the weekday.

  Both seasons are optional.
- Several variants of a hymn or of the invitatory antiphon are separated by a line with `|`; the user chooses one,
  and the choice is kept for that day.
- The Marian anthems after Night Prayer are the fixed texts `marian-anthem.1`, `marian-anthem.2`…, with a `title`
  for the list to choose from. `marian-anthem-easter` (Regina caeli) is shown in their place from Easter Sunday to
  Pentecost; without it the list stays the same all year.
- The short responsory and the Canticle of Simeon (with its heading and antiphon) of Night Prayer are the fixed texts
  `compline-responsory` and `canticle-of-simeon`. The optional `compline-responsory-easter` and
  `canticle-of-simeon-easter` take their place from Easter Sunday to Pentecost, and `compline-responsory-easter-octave`
  from Easter Sunday to the Second Sunday of Easter; a form the package does not have is replaced by the next more
  general one. In the same way `compline-responsory-holy-thursday`, `compline-responsory-good-friday` and
  `compline-responsory-holy-saturday` are the forms of these three days; without them the ordinary one stays.
- The psalter may give the psalms and the hymn of the Daytime Prayer (`terce`, `sext`, `none`: `hymn`,
  `psalm_1.psalm_name`…); the psalms and the hymn of the season (`seasons`) take precedence.

## Commons of the saints

A memorial may take the parts it has no text of its own for from the Commons (the invitatory antiphon, the
hymn, the short reading with its responsory, the antiphon of the Canticle of Zechariah or of Mary and the
intercessions). Each Common is a file in `commons/`, with the hours and fields of an office file:

```markdown
---
common: gardeners
name: Common of gardeners
order: 4
---

# invitatory

## antiphon
Praise the Maker of gardens, who gave us [TITLE:nominative] [NAME:nominative].

# morning-prayer

## hymn
First hymn to choose from…
|
Second hymn to choose from…
```

- `common` is the id, `name` the name shown to the user, `order` the place in the list.
- **Eastertide**: a second file with the same `common` and `season: easter` holds only the fields that differ
  then. An empty field there means that the text is not available in Eastertide. A Common without such a file
  is not offered in Eastertide. (`alleluia` is added to the antiphons as in the celebrations.)
- **Celebrations** name the Commons they may use in their header, the preferred one first:

```yaml
name: SAINT FLORA, GARDENER
rank: optional-memorial
commons: [gardeners, holy-women]
name-forms:
  nominative: Flora
  title-nominative: Saint
```

- **The saint's name** in the texts: `[NAME:<form>]` is the name and `[TITLE:<form>]` the word before it
  ("Saint", "Blessed"), in the grammatical form the sentence needs: `nominative`, `genitive`, `dative`,
  `accusative`, `instrumental`, `locative`, `vocative` (without `:<form>`: `nominative`). `name-forms` gives
  them; a language without declension needs only `nominative`. When a form is missing the app shows
  "N." and the name of the celebration in brackets.
- **A reference** takes a text of a Common into the hour, so that the celebration does not repeat it:

```markdown
# morning-prayer

## hymn
@common gardeners 2
```

  It stands for text number 2 (counted from 1, in the order of the variants) of the same field of the same hour
  of the Common, with the saint's name filled in. When a field has several variants, each may be a reference or
  a text. In Eastertide the reference gives the text with that number from the file with `season: easter`, or
  the text of the whole year when that file does not have the field. Only the fields listed at the beginning of
  this chapter may be references. The validation reports a Common that does not exist or is not in `commons` of
  the celebration, a number without a text, and a celebration between 22 March and 13 June (or moveable, in
  Eastertide) whose reference has no text for Eastertide. A memorial may have such a reference in the main field of a part
  (hymn, short reading, antiphon of the Gospel canticle, intercessions, antiphon of the invitatory), together with the other
  fields of that part: in Eastertide the app then chooses the text of the weekday for the whole part.
  Add new variants at the end: references count them.
  A package with references needs `schema.version: "2"`; older versions of the app do not open it.
- **Versions for a kind of saint**: when a Common has versions of the same text for different saints (a hymn for a pope,
  for a bishop…), the first line of a version may say for whom it is, and the celebration says in its header what the
  saint was:

```markdown
# morning-prayer

## hymn
@for gardener
First hymn to choose from…
|
@for florist, beekeeper
Second hymn to choose from…
|
Third hymn, for everybody…
```

```yaml
commons: [gardeners, holy-women]
saint: [florist]
```

  A kind is any id that has a label `saint.<kind>` in `labels.yaml`; the label is what the user sees next to the version
  ("for a florist"). The app offers only the versions for the kinds of the celebration and those without `@for`. It offers all versions of the
  text in that Common when none is for these kinds or the celebration has no `saint`: leave it out when you are not certain. A version that
  the celebration refers to, or that the user chose earlier, is always offered. Hiding does not change the numbers that
  references count. `@for` is allowed only in `commons/`, in the main field of a part (hymn, short reading, antiphon of
  the Gospel canticle, intercessions, antiphon of the invitatory). In the file with `season: easter` a field has its own `@for` lines;
  a field missing there takes them from the file of the whole year. Both are optional and need no newer
  `schema.version` than references.
- A text of the celebration that is not a copy of a text of its Commons is a proper text: the app does not
  offer to replace it.
- In the prayer the user chooses, for each part, between the Commons of the memorial and the weekday; the choice is
  kept for that day. The settings decide what is chosen first. With "Commons of the saints" (the default) it is the text
  or the reference written in the memorial, and for an empty field the first version offered from the first Common in `commons` (the weekday where
  the reference has no text for Eastertide); with "Weekday" the text of the weekday.
- Nothing is taken from the Commons on days when a memorial is only commemorated (Lent, from 17 December to
  the end of the octave of Christmas) and in the Daytime Prayer and Compline.

## Marks in the text

| Mark | Meaning |
|---|---|
| `{text}` | red text (rubric, `*`, `†`, `R.`) |
| `**text**` | bold |
| `//text//` | italics |
| `\` | line break inside a line |
| a line with only `\|` | separates variants to choose from (for example two hymns) |

Other HTML marks are kept as they are.

The layout depends on the field:

- **psalms and canticles** (`…psalm_text`): one verse per line, two spaces at the start = indent,
  an empty line = end of a strophe;
- **hymn**: one line per line, an empty line = end of a stanza;
- **readings** (`big_reading_N.text`): paragraphs separated by an empty line;
- **other fields**: the text as it is.

A field that these rules cannot write faithfully is put by the converter in a
` ```surowy … ``` ` block ("raw"). Inside the block only the marks of the table work, and the lines are
exactly as in the database.

## Places of celebrations

A celebration may concern the whole Church, a country, a diocese, a town, a church or an order. The app
shows it according to the diocese and the congregation chosen in the settings, therefore **every area says
which dioceses or congregations it belongs to**:

```yaml
# places/dioceses.yaml — the list offered in the settings
- id: diocese-of-example
  name: Diocese of Example

# places/areas.yaml
- id: in-example-town                # the id used in `place` of a celebration
  name: In Example Town              # the text shown with the celebration
  local-in: [diocese-of-example]     # a local celebration in these dioceses (offered as an option)
- id: in-the-diocese-of-example
  name: In the Diocese of Example
  dioceses: [diocese-of-example]     # a celebration of the whole diocese (replaces the weekday and lower celebrations)
- id: in-the-franciscan-orders
  name: In the Franciscan orders
  congregations: [friars-minor-conventual, …]
```

- `dioceses`: a celebration of the calendar of whole dioceses; `local-in`: a local celebration (a town, a
  church) in these dioceses, offered as an option; `congregations`: congregations and orders.
  An area may have several dioceses and congregations at once (for example "In the archdiocese of X and in
  the Franciscan orders"), and a different scope in different dioceses (`dioceses` in one, `local-in` in
  another).
- The group `all` is the choice "all dioceses" (`dioceses: [all]`: a general celebration,
  `local-in: [all]`: local in every diocese); among the congregations there are also `all` and `none`
  ("no congregation").
- Whoever chose another diocese does not see the celebrations of areas outside it.

**Adding a celebration of a town:** add an area to `places/areas.yaml` with its diocese in `local-in` (or
use an existing one) and give its `id` in `place` of the celebration file. The validation reports an area
without a diocese, an unknown diocese and an unknown place id.

An area id is also given in `manifest.yaml`, in the key `last-sunday-of-october.feria-place`: the place where
the last Sunday of October is an ordinary Sunday (and not the anniversary of the dedication of a church).

## Calendar rules (rules.yaml)

```yaml
- name: THE IMMACULATE CONCEPTION OF THE BLESSED VIRGIN MARY   # the celebration (name, and optionally
  date: "12-08"                                                 # date, place, suffix, rank) the rule is for
  rule: not-impeded
- name: "17 December"
  rule: replaces-feria
```

| Rule | Meaning | `arg` |
|---|---|---|
| `replaces-feria` | a named weekday (for example 17–24 December) replaces the plain weekday | — |
| `adds-feria-option` | an obligatory memorial that also offers the weekday in the place given | place |
| `not-impeded` | a celebration that privileged days do not impede | — |
| `weekday-elsewhere` | in the place given the celebration is not kept on this day: the weekday, or the memorial of the day, is offered there next to it | place |
| `active-if-sunday` | the celebration applies only when a date given falls on a Sunday | `MM-DD`, comma-separated |
| `active-on-easter-offset` | the celebration applies on its date only when that is Easter Sunday plus the days given (for example a feast moved to the next day because of another one) | days, comma-separated |
| `last-sunday-of-october` | a celebration kept on the last Sunday of October | — |
| `saturday-memorial` | the optional memorial of Our Lady on Saturday (only in the daytime of Saturdays in Ordinary Time) | — |
| `compline-as-saturday` | Night Prayer takes the Saturday texts | — |
| `minor-hours-sunday-psalms` | a solemnity whose minor hours take the Sunday psalmody | — |
| `terce-psalm-3` | the third complementary psalm of Terce is replaced by the psalm given | psalm name |
| `skip-in-years` | the celebration is not offered in the years given | years, comma-separated |
| `replaces-default-option-in-years` | in the years given the celebration is the default instead of the weekday | years |
| `easter-offset` | a moveable celebration kept on Easter Sunday plus the days given; the `date` of its file and of the rule is only a key | days (may be negative) |
| `first-weekday-from` | a moveable celebration kept on the first weekday given from a date on (`07-15 sunday`: the third Sunday of July); the `date` is only a key | `MM-DD weekday` |

A moveable celebration (for example Trinity Sunday, 56 days after Easter) is a file under any date that
serves as its key, with a rule `easter-offset` for that date and name. Its first Evening Prayer, kept the
evening before, is a second file (with only `evening-prayer` and `night-prayer`) under another key date
and its own rule with one day less. Among celebrations of the same rank on one day the moveable one is offered first.
A celebration kept on a Sunday of Advent, Lent or Easter (the Ascension on Sunday) also needs the rule `not-impeded`:

```yaml
- date: "05-31"
  name: THE MOST HOLY TRINITY
  rule: easter-offset
  arg: "56"
- date: "05-30"
  name: THE MOST HOLY TRINITY
  rule: easter-offset
  arg: "55"
```

A solemnity that falls on a day of higher rank (a Sunday of Advent, Lent or Easter, Ash Wednesday, Holy Week, the octave of
Easter, or a moveable solemnity kept by everyone) needs no rule: the app offers it, with its first Evening Prayer, on the
closest following day that is not a Sunday, a solemnity or a feast, and Saint Joseph in Holy Week on the Saturday before Palm
Sunday. Where another day is kept, give that day its own file with `active-if-sunday` or `active-on-easter-offset`: in the
years of that rule the app moves nothing.

A celebration kept on a weekday of a month uses `first-weekday-from` in the same way; its eve has the day before
(`07-14 saturday`). When a celebration of the same name has another date or place, name the `place` in the rule.
A package with `weekday-elsewhere`, `first-weekday-from`, `active-on-easter-offset`, or `active-if-sunday` with a `place` or with several dates needs
`schema.version: "3"`. The app 1.1 and older do not know these rules and would show such celebrations on wrong days; they do not
open a package of version 3 and keep the texts they have. They also transfer no solemnities, whatever the version of the package.

## Sources of the texts

A text file may name its sources in the header: `source: <id>` or a list of ids from `sources.yaml`.
When `manifest.yaml` contains `package.require-sources: "true"`, every text file must have `source`, and
the validation rejects unknown ids. So the origin of every text can be checked.

```yaml
# sources.yaml
- id: world-english-bible          # the id used in `source:` (descriptive, no abbreviations)
  title: World English Bible       # required
  license: Public domain           # required
  url: https://…                   # optional; also author, notes
```

## Tools

- `content-tool validate <dir>` checks a source directory; `content-tool build <dir> <package.zip>`
  compiles a package (see the [README](../README.md)). Errors come with the file name and the line
  number, for example `psalter/week-1/day-2.md:6: unknown hour 'lauds'`.
- The compiler also checks the consistency:
  - every place of a celebration and of a rule (`place`) must be an area id from `places/areas.yaml`;
  - every area must belong to at least one diocese or congregation of the group lists;
  - two celebrations of the same day with the same name, suffix and rank, a common place and identical
    texts of an hour are a duplicate.

  The same errors are reported by `content-tool validate` (the CI of the text repositories) and by the
  import of a source package in the app.
