# Offline Smart Grammar

[Smart Grammar](https://github.com/Jdreioe/Wingmate/issues/413) is opt-in. The shared [inflector](../core/domain/src/commonMain/kotlin/io/github/jdreioe/wingmate/domain/obf/SmartGrammar.kt) reads generated verb forms for starter and custom Screens. Nouns and Descriptors still use separate rules and reviewed lists.

## Updating the verb tables

Run `python3 scripts/grammar/generate.py` from the repository root with Python 3.12+, SQLite and Make on a Unix-like system. This maintainer command downloads two pinned archives or files into `build/grammar`, checks their SHA-256 hashes and runs the ESDB build in a temporary directory. Normal builds and the apps use only checked-in data.

1. For a dictionary upgrade, verify the upstream release, license and inputs before updating the pins in the [generator](../scripts/grammar/generate.py). Move the old input out of the cache when changing a pin. Check the [bundled notices](../notices/Grammar.txt).
2. Review the printed changes for starter verbs, competing forms and deliberate exclusions, then inspect the full table diff for custom vocabulary. A missing starter verb or a preferred spelling absent from the source fails generation. Keep preferences tied to an attested sense. Both *lie down* and *tell a lie* have a Button labelled *lie*, so only *lies* and *lying* are safe across both.
3. Run `./gradlew :core:domain:jvmTest :shared:jvmTest`. Regenerate and verify the tables and notices are byte-identical.

The generated Kotlin files group words by their first two letters. Each line contains the exact base word, present form for agreement and remaining choices in selection order. Lookup scans one group without parsing the full dictionary or reading files on a tap. English uses US forms for all English locales in this version. Input spelling stays available. A word like *saw* that could already be another verb's past tense stays literal.

The initial tables contain 6,934 English and 6,941 Danish verbs. Of the starter labels below, 305 English and 267 Danish labels are in the tables. The special cases *is* and *er* have their own choices. Eight labels stay literal by design — *bleeding*, *can*, *must*, *bløder*, *kan*, *skal*, *stop* and *vil*. This measures available choices, not accuracy in every sentence.

## What the starter Screens tell us

The initial source audit covered all six [English and Danish starter packages](../starter-screens/obz) at `c17dcd58`. Each sample is a unique lowercased label and explicit Button word type within a language, using letters only and at least two characters. This measures vocabulary, not how often someone uses a word. It excludes phrases and doesn't simulate all the runtime checks.

| Verb labels | English (US) | Danish |
| --- | ---: | ---: |
| Total | 309 | 273 |
| One matching entry with one spelling per required form and no competing verb forms | 293 | 247 |
| Matched, with multiple entries or variants to review | 13 | 19 |
| No matching base word with the required forms | 3 | 7 |

An exact verb match requires third-person singular, past and *-ing* in English or active present, active past and past participle in Danish, all under the same dictionary entry. This is a candidate count. It doesn't establish the intended meaning, correctness of every form or English irregular past participle coverage.

As a separate baseline, running [PR #580's inflector](https://github.com/Jdreioe/Wingmate/blob/c17dcd5873b868cb28a1b87691c0f87a4e363a21/core/domain/src/commonMain/kotlin/io/github/jdreioe/wingmate/domain/obf/SmartGrammar.kt) on those labels produced **at least one** alternative for 131 English and 94 Danish verbs. Keep its useful choices as regression cases.

- The ten remaining labels are *bleeding, is, must* and *ansigtsmale, bløder, er, kan, skal, stop, vil*. Most are already inflected, imperatives or modals. Preserve the chosen tense or mood. The generator supplies the face painting compound *ansigtsmale* explicitly.
- A verb tag alone does not distinguish *can* meaning ability from *can* meaning preserve food. Likewise, *lie* can have past *lay* or *lied*. Allow a shared form if all plausible senses agree. Otherwise require a reviewed choice or omit the conflicting form.
- For nouns, ESDB had an exact noun entry for 1,100 of 1,257 labels. COR₁ had 1,274 of 1,512. Already-plural labels such as *shoes* and *børn* need separate handling. A noun entry alone doesn't justify a plural. ESDB has *milks* even though the starter Button usually means the drink.
- For Descriptors, ESDB supplied a distinct comparative or superlative for 168 of 340 labels. COR₁ supplied **both** standard-marked comparison forms for only 6 of 327. Including unstandardized candidates raises the latter to 173. Even *hurtigere* and *gladere* are marked `U`. Preserve reviewed forms, including *more difficult* and *lille → mindre / mindst*. Don't infer that every Descriptor is gradable.

## Sources and distribution

**Danish** — Use Dansk Sprognævn’s [COR₁ 1.5.1.0](https://ordregister.dk/files/cor1.5.1.0.tsv). The [official catalogue](https://www.sprogteknologi.dk/dataset/cor) lists CC0 1.0. Follow the [current release's status codes](https://ordregister.dk/) over the [older numeric examples](https://ordregister.dk/doc/COR-README.html). Start with `N` for standard forms. Review `K` genitives and `U` adjective candidates before inclusion.

Keep the entry ID during generation. Both meanings of *bog* have definite singular *bogen*, but the book (`COR.41274`) has plural *bøger* and the beech nut (`COR.44359`) has plural *bog*. Use the book sense for the starter vocabulary. Read gender and definite forms directly from the data. [COR.EXT 1.0](https://ordregister.dk/doc/COR.EXT.html) is also CC0. It added 45 exact noun matches and zero verb matches in this sample. Review those nouns after the core import, keeping the extension's separate format and provenance.

**English** — Use the [English Speller Database release 2026.02.25](https://github.com/en-wl/wordlist/tree/rel-2026.02.25). Build with `make`, then run `./scowl filter by-line --size 60 --spellings A --regions US --variant-level 1 --target us.db`. Read the `entries` view grouped by lemma ID, including combined noun/verb entries. This matches the starter Screens' US spelling. Avoid silently normalizing other English spellings to US forms.

The [ESDB terms](https://github.com/en-wl/wordlist/blob/rel-2026.02.25/Copyright) allow modification and redistribution with notices. The generator copies the complete upstream notice, including the WordNet terms. Android, iOS and Qt package it with the app.

**UniMorph** — Keep as a cross-check. The [English sample](https://github.com/unimorph/eng/tree/66e0e9e8e2dcd196da081a25a48e5c1fe3d8b49b) lacks *child → children*. The [Danish sample](https://github.com/unimorph/dan/tree/a14f95effb01e2fb81a252d36ee332d86f24d28b) matched only 15 starter verb lemmas and lacks *gå* and *spise*. Both list [CC BY-SA 3.0](https://creativecommons.org/licenses/by-sa/3.0/). Keep their data out of the bundle.

## Remaining work

1. **Replace noun guesses and extend comparisons.** Use attested plural and definite forms, with small tested possessive rules for known nouns. Cover *child / children / child's*, *shoes*, *milk*, *bog / bogen / bøger*, *hus / huset*, *barn / børn* and *glas*. Review adjective comparison pairs and periphrastic choices such as *more difficult*. Keep *again* and *nu* literal. Retire handwritten entries only after checking equivalent behavior or documenting a correction.
2. **Verify the complete interaction.** Keep the [existing Message guards](../core/domain/src/commonMain/kotlin/io/github/jdreioe/wingmate/domain/Message.kt) and [selection checks](../shared/src/commonMain/kotlin/io/github/jdreioe/wingmate/application/CommunicationSessionFacade.kt). Test both platforms offline from a clean install. Confirm one tap below the Message bar updates only the intended insertion and spoken text, the original is recoverable, and stale taps cannot edit a later word. Check grammar off, spelling, math, recordings, alternate vocalizations, unsupported locales, phrases and unknown words. No vocabulary or Message logging.

## When to close the issue

- Every eligible starter label has reviewed choices or a reason to remain literal. Report missed forms separately from deliberate exclusions. Test high-frequency irregulars and unseen regular words on custom Screens. Run domain and session tests plus Android and iOS verification.
- Benchmark release builds on representative devices with grammar off and on. Compare cold first tap, warm p95 lookup, memory and installed size with the current app. Keep disk reads and full dictionary parsing off the tap path. Measure the packaged resources on each platform.
- Regenerating from pinned inputs produces identical bytes. Future updates require review of changed forms and notices. No runtime network, account, prediction model or paid service is required. A Supporter editor for private vocabulary can be considered separately if real cases warrant it.
