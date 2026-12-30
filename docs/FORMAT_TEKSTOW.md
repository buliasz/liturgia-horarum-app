# Format źródłowy tekstów (Markdown + YAML)

Pakiet tekstów to katalog (repozytorium) z plikami tekstowymi. Kompilator (`ContentCompiler` w module `shared`)
zamienia go w bazę `content.db`, z której korzysta aplikacja. Format jest bezstratny: dzisiejsza baza
po konwersji do plików i ponownej kompilacji daje identyczne oficja. Wersja angielska tego opisu (z tabelą
reguł kalendarza): [TEXT_FORMAT.md](TEXT_FORMAT.md); jak założyć własne repozytorium tekstów:
[TEXT_REPOSITORY.md](TEXT_REPOSITORY.md).

## Struktura katalogów

```
manifest.yaml                      informacje o pakiecie (id, nazwa, język, wersja schematu)
labels.yaml                        etykiety: nazwy okresów, rang, godzin, rubryki
rules.yaml                         reguły kalendarza (np. „zastępuje dzień powszedni”); niektóre wymagają `schema.version: "3"` (lista: TEXT_FORMAT.md)
places/dioceses.yaml               diecezje do wyboru w ustawieniach (id, nazwa)
places/congregations.yaml          zgromadzenia zakonne do wyboru w ustawieniach (id, nazwa)
places/areas.yaml                  miejsca obchodów (kraj, diecezja, miejscowość, kościół, zakon) i ich diecezje/zgromadzenia
sources.yaml                       źródła tekstów (id, tytuł, autor, licencja, link, uwagi)
ordinary/texts/<klucz>.md          części stałe (Ojcze nasz, Te Deum, kantyki ewangeliczne, antyfony maryjne…)
ordinary/psalms/<rola>/<nazwa>.md  psalmy stałe (invitatory: psalmy wezwania, complementary: psalmodia uzupełniająca)
psalter/week-<n>/day-<d>.md        czterotygodniowy psałterz
seasons/<okres-tydzień>/…md        okresy liturgiczne
sanctorale/<MM>/<MM-DD>-<nazwa>.md obchody o stałej dacie — jeden plik na obchód
commons/<nazwa>.md                 teksty wspólne o świętych (męczennicy, pasterze…), opcjonalne
```

Nazwy plików w `psalter/`, `seasons/`, `sanctorale/` i `commons/` służą tylko porządkowi — o tym, czego dotyczy plik,
decyduje jego nagłówek (front matter). Pozostałe pliki (np. `README.md`, `LICENSE`) są pomijane.

## Plik oficjum

```markdown
---
date: "12-08"
order: 1
place:
  - w-polsce
  - w-zakonach-franciszkanskich
name: NIEPOKALANE POCZĘCIE NAJŚWIĘTSZEJ MARYI PANNY
rank:
  - solemnity
  - solemnity
---

# invitatory

## antiphon
Świętujmy Niepokalane Poczęcie Maryi Panny, {/} oddajmy pokłon Jej Synowi, Chrystusowi Panu.

## psalm
@psalm Psalm 95

# morning-prayer

## hymn
…
```

(Teksty w przykładach są ułożone na potrzeby przykładu.)

- **Nagłówek** (między liniami `---`):
  - `sanctorale`: `date` (MM-DD), `order`, `place`, `name`, `suffix`, `rank`,
    `commons` i `name-forms` (zob. „Teksty wspólne o świętych”).
    `order` ustala kolejność obchodów tego dnia: w tej kolejności aplikacja pokazuje je do wyboru,
    a domyślnie wybiera pierwszy, który obowiązuje. Plik bez `order` trafia na koniec;
  - `seasons`: `season-week`, `psalter-week`, `weekday`;
  - `psalter`: `psalter-week`, `weekday`.

  Lista (`- …`) zapisuje kilka wariantów jednego obchodu. Odpowiada jej kolejno lista miejsc, dopisków i rang.
  `place` podaje identyfikatory obszarów z `places/areas.yaml`; pusty element (`""`) oznacza wariant
  z kalendarza ogólnego. Obchód bez `place` obowiązuje wszystkich.
- **`# godzina`**: `invitatory`, `office-of-readings`, `morning-prayer`, `terce`, `sext`, `none`,
  `evening-prayer`, `night-prayer`. Godzina bez pól nadal oznacza, że obchód ma tę godzinę.
- **`## pole`**: nazwa pola bazy, np. `hymn`, `prayer`, `psalm_1.opening_antiphon`, `big_reading_2.text`.
  Brak pola = tekst z okresu lub psałterza (dziedziczenie). Nie dziedziczy się tego, co należy do własnego
  tekstu, bo tam dotyczy czego innego; gdy tego brakuje, nic się nie pokazuje:
  - własne `psalm_N.psalm_name`: `summary`, `verset` i `verset_address` tego psalmu; własne `verset`: `verset_address`;
  - własne `big_reading_N.text`: `title`, `address` i `summary` tego czytania; własne `responsory`:
    `responsory_address`; własne `reading`: `reading_address`;
  - jedna antyfona na kilka psalmów, podana jako początkowa pierwszego i końcowa ostatniego: antyfony pomiędzy nimi.
- `@psalm <nazwa>` wstawia tekst psalmu stałego o tej nazwie.
- `@common <id> <numer>` wstawia tekst z działu tekstów wspólnych (tylko w obchodach, zob. „Teksty wspólne o świętych”).
- Etykieta `text.missing` w `labels.yaml` (opcjonalna) to tekst pokazywany zamiast brakującego hymnu,
  czytania, responsorium, prośb, modlitwy lub antyfony do pieśni ewangelicznej. Bez niej brakujące
  części są pomijane.
- Etykiety `holy-thursday` (do Modlitwy popołudniowej), `holy-thursday-evening` (Nieszpory i Kompleta), `good-friday`,
  `holy-saturday` i `easter-vigil` (Kompleta Wielkiej Soboty) to nagłówki godzin tych dni, wszystkie opcjonalne. Godzina bez
  swojej etykiety ma etykietę okresu: `holy-week` do Modlitwy popołudniowej Wielkiego Czwartku, potem `paschal-triduum` (także
  wieczorem w Wielką Sobotę, choć teksty są pod `easter-day`).
- Etykiety `rubric.evening-prayer-holy-thursday`, `rubric.evening-prayer-good-friday`, `rubric.evening-prayer-holy-saturday`
  i `rubric.night-prayer-holy-saturday` (opcjonalne) to wskazówki, kto odmawia daną godzinę, pokazywane na czerwono pod jej tytułem.
  Nazwa to `rubric.<godzina>-<dzień>` dla godzin `evening-prayer` i `night-prayer` tych trzech dni, więc działają też
  `rubric.night-prayer-holy-thursday` i `rubric.night-prayer-good-friday`. Bez etykiety nic się nie pokazuje.
- Kilka wariantów hymnu lub antyfony wezwania rozdziela linia z `|`; użytkownik wybiera jeden, a wybór jest
  pamiętany na dany dzień.
- Antyfony maryjne po Komplecie to teksty stałe `marian-anthem.1`, `marian-anthem.2`… z tytułem (`title`) na
  listę do wyboru. `marian-anthem-easter` (Regina caeli) zastępuje je od Niedzieli Zmartwychwstania do Zesłania
  Ducha Świętego; bez niej lista jest taka sama przez cały rok.
- Responsorium krótkie i Pieśń Symeona (z nagłówkiem i antyfoną) w Komplecie to teksty stałe `compline-responsory`
  i `canticle-of-simeon`. Nieobowiązkowe `compline-responsory-easter` i `canticle-of-simeon-easter` zastępują je od
  Niedzieli Zmartwychwstania do Zesłania Ducha Świętego, a `compline-responsory-easter-octave` od Niedzieli
  Zmartwychwstania do II Niedzieli Wielkanocnej; zamiast formy, której pakiet nie ma, brana jest następna, ogólniejsza.
  Tak samo `compline-responsory-holy-thursday`, `compline-responsory-good-friday` i `compline-responsory-holy-saturday`
  to formy Wielkiego Czwartku, Wielkiego Piątku i Wielkiej Soboty; bez nich zostaje zwykła.
- Psałterz może podać psalmy i hymn Modlitwy w ciągu dnia (`terce`, `sext`, `none`: `hymn`,
  `psalm_1.psalm_name`…); psalmy i hymn z okresu (`seasons`) mają pierwszeństwo.

## Teksty wspólne o świętych

Części, których wspomnienie nie ma własnych, można wziąć z tekstów wspólnych (antyfona wezwania, hymn, krótkie
czytanie z responsorium, antyfona do pieśni Zachariasza lub Maryi, prośby). Każdy dział to plik w `commons/`,
z godzinami i polami jak w pliku oficjum:

```markdown
---
common: gardeners
name: Teksty wspólne o ogrodnikach
order: 4
---

# invitatory

## antiphon
Chwalmy Stwórcę ogrodów, wspominając dzieło [TITLE:genitive] [NAME:genitive].

# morning-prayer

## hymn
Pierwszy hymn do wyboru…
|
Drugi hymn do wyboru…
```

- `common` to identyfikator, `name` to nazwa pokazywana użytkownikowi, `order` to miejsce na liście.
- **Okres Wielkanocny**: drugi plik z tym samym `common` i z `season: easter` zawiera tylko pola, które są wtedy
  inne. Puste pole oznacza, że tekstu na ten okres brakuje. Działu bez takiego pliku aplikacja nie proponuje
  w Okresie Wielkanocnym. (Słowo „alleluja” dodaje do antyfon sama, tak jak w obchodach.)
- **Obchód** wymienia w nagłówku działy, z których wolno mu korzystać, zaczynając od najlepszego:

```yaml
name: ŚW. FLORY, OGRODNICZKI
rank: optional-memorial
commons: [gardeners, holy-women]
name-forms:
  genitive: Flory
  title-genitive: świętej
```

- **Imię świętego** w tekstach: `[NAME:<forma>]` to imię, a `[TITLE:<forma>]` to słowo przed nim („święty”,
  „błogosławiona”), w przypadku, którego wymaga zdanie: `nominative` (mianownik), `genitive` (dopełniacz),
  `dative` (celownik), `accusative` (biernik), `instrumental` (narzędnik), `locative` (miejscownik), `vocative`
  (wołacz); bez `:<forma>` mianownik. Formy podaje `name-forms`. Gdy formy brakuje, aplikacja pokazuje „N.”
  i nazwę obchodu w nawiasie.
- **Odwołanie** wstawia do godziny tekst z działu, więc obchód nie musi go powtarzać:

```markdown
# morning-prayer

## hymn
@common gardeners 2
```

  Oznacza tekst numer 2 (licząc od 1, w kolejności wariantów) z tego samego pola tej samej godziny w dziale,
  z wstawionym imieniem świętego. Gdy pole ma kilka wariantów, każdy może być odwołaniem albo tekstem. W Okresie
  Wielkanocnym odwołanie daje tekst o tym numerze z pliku z `season: easter`, a gdy ten plik nie ma pola, tekst
  całoroczny. Odwołaniami mogą być tylko pola wymienione na początku rozdziału. Walidacja zgłasza dział, którego
  nie ma lub którego obchód nie wymienia w `commons`, numer bez tekstu oraz obchód między 22 marca a 13 czerwca
  (albo ruchomy, w Okresie Wielkanocnym), gdy brakuje tekstu na ten okres. We wspomnieniu takie odwołanie jest dozwolone
  w głównym polu części (hymn, krótkie czytanie, antyfona do pieśni Zachariasza lub Maryi, prośby, antyfona Wezwania) razem
  z pozostałymi polami tej części: w Okresie Wielkanocnym aplikacja wybiera wtedy dla całej części tekst dnia.
  Nowe warianty dopisuj na końcu, bo odwołania je liczą. Pakiet z odwołaniami wymaga `schema.version: "2"`; starsze wersje aplikacji go nie otworzą.
- **Wersje dla rodzaju świętego**: gdy dział ma wersje tego samego tekstu dla różnych świętych (np. hymn o papieżu
  i o biskupie), pierwsza linia wersji może mówić, dla kogo ona jest, a nagłówek obchodu mówi, kim był święty:

```markdown
# morning-prayer

## hymn
@for gardener
Pierwszy hymn do wyboru…
|
@for florist, beekeeper
Drugi hymn do wyboru…
|
Trzeci hymn, dla wszystkich…
```

```yaml
commons: [gardeners, holy-women]
saint: [florist]
```

  Rodzaj to dowolny identyfikator, który ma w `labels.yaml` etykietę `saint.<rodzaj>`; tę etykietę widzi użytkownik przy
  wersji („o kwiaciarce”). Aplikacja proponuje tylko wersje dla rodzajów podanych w obchodzie i wersje bez `@for`. Proponuje wszystkie
  wersje tekstu z danego działu, gdy żadna nie jest dla tych rodzajów albo obchód nie ma `saint`: pomiń je, gdy nie masz pewności. Wersja,
  do której obchód się odwołuje albo którą użytkownik wybrał wcześniej, jest proponowana zawsze. Ukrycie nie zmienia
  numerów, które liczą odwołania. `@for` wolno używać tylko w `commons/`, w głównym polu części (hymn, krótkie czytanie, antyfona do
  pieśni Zachariasza lub Maryi, prośby, antyfona Wezwania). W pliku z `season: easter` pole ma własne linie `@for`; pole,
  którego tam nie ma, bierze je z pliku całorocznego. Oba zapisy są nieobowiązkowe i nie wymagają wyższej `schema.version`
  niż odwołania.
- Tekst obchodu, który nie jest kopią tekstu z jego działów, jest tekstem własnym: aplikacja nie proponuje jego
  zamiany.
- W modlitwie użytkownik wybiera dla każdej części między działami wspomnienia a dniem powszednim; wybór jest
  pamiętany na ten dzień. O tym, co jest wybrane na początku, decydują Ustawienia. Przy „Teksty wspólne o świętych”
  (wartość domyślna) jest to tekst albo odwołanie zapisane we wspomnieniu, a dla pustego pola pierwsza proponowana wersja
  z pierwszego działu w `commons` (tekst dnia, gdy odwołanie nie ma tekstu na Okres Wielkanocny); przy „Dzień powszedni” tekst dnia.
- Z tekstów wspólnych nie bierze się nic w dni, gdy wspomnienie jest tylko komemoracją (Wielki Post, od 17 grudnia
  do końca oktawy Bożego Narodzenia), ani w Modlitwie w ciągu dnia i Komplecie.

## Znaczniki w tekście

| Zapis | Znaczenie |
|---|---|
| `{tekst}` | tekst czerwony (rubryka, `*`, `†`, `R.`) |
| `**tekst**` | pogrubienie |
| `//tekst//` | kursywa |
| `\` | złamanie wiersza wewnątrz linii |
| linia z samym `\|` | oddziela warianty do wyboru (np. dwa hymny) |

Inne znaczniki HTML zostają bez zmian.

Układ zależy od pola:

- **psalmy i pieśni** (`…psalm_text`): jeden wers w linii, dwie spacje na początku = wcięcie,
  pusta linia = koniec strofy;
- **hymn**: jedna linia w linii, pusta linia = koniec zwrotki;
- **czytania** (`big_reading_N.text`): akapity oddzielone pustą linią;
- **pozostałe pola**: tekst jak jest.

Pole, którego nie da się wiernie zapisać tymi regułami, konwerter umieszcza w bloku
` ```surowy … ``` `. Wewnątrz bloku działają tylko znaczniki z tabeli, a układ linii jest dokładnie taki jak w bazie.

## Miejsca obchodów

Obchód może dotyczyć całego Kościoła, kraju, diecezji, miejscowości, kościoła albo zakonu. Aplikacja pokazuje
go według diecezji i zgromadzenia wybranych w ustawieniach, dlatego **każdy obszar mówi, do których diecezji
lub zgromadzeń należy**:

```yaml
# places/dioceses.yaml — lista do wyboru w ustawieniach
- id: diecezja-pelplinska
  name: Diecezja pelplińska

# places/areas.yaml
- id: w-brusach                    # identyfikator używany w `place` obchodu
  name: W Brusach                  # tekst pokazywany przy obchodzie
  local-in: [diecezja-pelplinska]  # obchód lokalny w tych diecezjach (do wyboru)
- id: w-diecezji-pelplinskiej
  name: W diecezji pelplińskiej
  dioceses: [diecezja-pelplinska]  # obchód całej diecezji (zastępuje dzień powszedni i niższe obchody)
- id: w-zakonach-franciszkanskich
  name: W zakonach franciszkańskich
  congregations: [franciszkanie-konwentualni, …]
```

- `dioceses` — obchód z kalendarza całych diecezji; `local-in` — obchód lokalny (miejscowość, kościół)
  leżący w tych diecezjach, pokazywany do wyboru; `congregations` — zgromadzenia i zakony.
  Obszar może mieć kilka diecezji i zgromadzeń naraz (np. „W archidiecezji krakowskiej i w zakonach
  franciszkańskich”), a w różnych diecezjach różny zasięg (`dioceses` w jednej, `local-in` w innej).
- Grupa `all` to wybór „wszystkie diecezje” (`dioceses: [all]` — obchód ogólny, `local-in: [all]` —
  lokalny w każdej diecezji); w zgromadzeniach są też `all` i `none` („bez zgromadzenia”).
- Kto wybrał inną diecezję, nie widzi obchodów obszarów spoza niej.

**Dodanie obchodu dla miejscowości:** dopisz obszar w `places/areas.yaml` z diecezją w `local-in`
(albo użyj istniejącego) i podaj jego `id` w `place` pliku obchodu. Walidacja zgłosi obszar bez diecezji,
nieznaną diecezję i nieznany identyfikator miejsca.

Identyfikator obszaru podaje się też w `manifest.yaml` w kluczu `last-sunday-of-october.feria-place`:
miejsce, w którym ostatnia niedziela października jest zwykłą niedzielą (a nie rocznicą poświęcenia kościoła),
np. `last-sunday-of-october.feria-place: w-katedrach-w-kaplicach-i-kosciolach` („W katedrach, w kaplicach
i kościołach niepoświęconych oraz w kościołach, których data poświęcenia jest znana”).

## Źródła tekstów

Plik tekstu może podać swoje źródła w nagłówku: `source: <id>` albo listę identyfikatorów
z `sources.yaml`. Gdy `manifest.yaml` zawiera `package.require-sources: "true"` (tak jest w repozytorium
tekstów otwartych), każdy plik tekstu musi mieć `source`, a walidacja odrzuca nieznane identyfikatory.
Dzięki temu pochodzenie każdego tekstu da się sprawdzić.

```yaml
# sources.yaml
- id: world-english-bible          # identyfikator używany w `source:` (opisowy, bez skrótów)
  title: World English Bible       # wymagane
  license: Public domain           # wymagane
  url: https://…                   # opcjonalne; także author, notes
```

## Narzędzia

- Kompilacja: `ContentCompiler.compile(pliki, driver)`. Błędy są zwracane z nazwą pliku i numerem linii,
  np. `psalter/week-1/day-2.md:6: unknown hour 'lauds'`.
- Kompilator sprawdza też spójność:
  - każde miejsce obchodu i reguły (`place`) musi być identyfikatorem obszaru z `places/areas.yaml`;
  - każdy obszar musi należeć do co najmniej jednej diecezji lub zgromadzenia z list grup;
  - dwa obchody tego samego dnia o tej samej nazwie, sufiksie i randze, ze wspólnym miejscem i identycznymi
    tekstami godziny są duplikatem.
  Te same błędy zgłasza `content-tool validate` (CI repozytoriów tekstów) i import pakietu źródłowego w aplikacji.
