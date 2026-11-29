# Starter Screens

Ready-made core vocabulary Screens that Wingmate downloads from this folder on GitHub
(`obz/core-<size>-<language>.obz`). They are not bundled with the apps. Choose
**New Screen → Starter vocabulary**, then a size and a language.

| Size | Words | Pages | For |
| --- | --- | --- | --- |
| 4×4 | about 450 | 39 | Large targets and first core words |
| 6×6 | about 2,700 | 135 | Everyday use with a full fringe vocabulary |
| 8×8 | about 2,700 | 107 | The same vocabulary with fewer page turns |

Each size exists in Danish, English (US), and German.

## How the Screens are built

- **Core Home Page.** The 8×8 core is the master layout. The 6×6 core is its top-left
  5×6 corner and the 4×4 core its top-left 3×4 corner, so a word keeps its row and column
  when a Communicator moves up a size.
- **Folders in the bottom row.** Chat is always first and More topics always last. Each
  folder keeps its column across sizes. Topics that don't fit are on More topics, along
  with Keyboard (Wingmate's typing workspace) and, on smaller sizes, More words: the
  8×8 core words that the smaller Home Page has no room for.
- **Topic Pages jump back.** After a word on a topic Page, Wingmate returns Home
  (`returnBehavior: start_page`). Chat speaks its phrases at once (`speak_only`), and
  Numbers stays put so several digits can be chosen in a row.
- **Subcategories on 6×6 and 8×8.** Each topic Page starts with folders such as
  Food → Fruit, followed by its most common words. Topics that do not fit one Page
  continue on further Pages through a "next page" link.
- **Colors.** Word Buttons use Wingmate's Modified Fitzgerald Key word-type colors, so they
  also show in other OBF apps. Folders are gray with a dark border.

The layout follows principles common to commercial core-word systems (stable motor
plans, core plus fringe, jump-back topic Pages, quick social phrases). The word lists and
layouts are original to Wingmate.

## Files

- `vocabulary.py`: the core layout, topics, folders, and the core and topic words.
- `words/<topic>.txt`: subcategory words for 6×6 and 8×8, one per line:
  `subtopic | key | type | English | Danish | German [| ARASAAC keyword]`.
  `type` is P pronoun, V verb, D descriptor, N noun, Q question, S social, or O other.
  A line with only `subtopic | key` reuses a word defined elsewhere.
- `arasaac-ids.json`: the pinned pictogram for each keyword. `null` means ARASAAC has no
  match. `0` means a match was reviewed and rejected, so that word stays text only.
- `generate.py`: builds `obz/`.

## Regenerating

```sh
python3 starter-screens/generate.py                       # offline, from pinned ids
python3 starter-screens/generate.py --resolve --fallback  # look up ids for new keywords
```

`--resolve` looks up new keywords with ARASAAC's English best match. `--fallback` retries
keywords without a match through an exact English keyword search and then the German and
Danish labels. Check new pictograms by eye before committing; homonyms such as German
*Bank* (bench or bank) can pick the wrong sense. The generator fails when a Page shows the
same label twice and warns when a Page shows one pictogram for several words.
`SampleBoardsImportTest` imports every file in `obz/` through Wingmate's OBZ pipeline.

## Symbols and licensing

Pictograms are by Sergio Palao, from [ARASAAC](https://arasaac.org) (Government of
Aragón), licensed [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/).
Each image in the OBZ files carries that license. The Screens reference pictograms by
HTTPS URL; Wingmate downloads and stores them on the device during installation, so an
installed Screen works offline and stays fully editable.
