# Offline Smart Grammar

[Smart Grammar](https://github.com/Jdreioe/Wingmate/issues/413) is opt-in. The shared [inflector](../core/domain/src/commonMain/kotlin/io/github/jdreioe/wingmate/domain/obf/SmartGrammar.kt) reads generated noun, verb and adjective forms for starter and custom Screens.

## Fix it

With Smart Grammar on, Typing and Screens show **Fix it** alongside a proposed correction when one is available. The original Message stays visible and ready to speak. Review the suggestion and tap **Fix it** to apply it without speaking. **Undo fix** restores the exact original, including Button references. The preview and undo are held only in memory and expire on the next Message edit, swap or restore.

| Original | Preview |
| --- | --- |
| cn u hlp me pls? | Can you help me please? |
| iwnttogohme | I want to go home |
| me · hungry | I am hungry |
| yesterday · I · park · friend | Yesterday I went to the park with my friend |
| mom · come · when | When is mom coming? |
| I · not · want · go · school | I do not want to go to school |
| vi · sulten | Vi er sultne |
| i går · jeg · park · ven | I går var jeg i parken med min ven |
| hvornår · vi · hjem | Hvornår skal vi hjem? |
| jeg · vil · to · rød · æble | Jeg vil have to røde æbler |

For a single typed part, [typing repair](../core/data/src/commonMain/kotlin/io/github/jdreioe/wingmate/infrastructure/TypingRepair.kt) checks a short list of abbreviations and compares the letters with runs of up to eight words from bundled examples. It can recover missing spaces and vowels together. Nearby words help distinguish alternatives such as Danish *hjælp* and *hjælpe*. Button labels never go through spelling repair.

### My wording

The pencil beside **Fix it** opens **My wording**, where the Communicator writes how the current selection should be said. Saving applies it and remembers it. The next time the same words are chosen, Wingmate offers that wording instead of its own. On Screens the pencil appears once two Buttons are selected, even without a suggestion, so *mom · hospital* can become *I want mom to come to the hospital*. After **Fix it**, the pencil still saves against the original selection.

- **Exact matches only.** The whole Message must match, ignoring case and extra spaces. Word order, word forms and punctuation count. Wingmate doesn't guess at similar Messages.
- **Any language.** Matching doesn't use the grammar tables. Smart Grammar must be on.
- **Saving the selection unchanged** turns off the suggestion for it.
- **Symbols stay** where a Button's word, or another form of it, is in the wording.
- **Nothing is learned silently.** Only **Save** stores a wording. **Settings → Display and layout → My wording** lists them all to edit or forget.

[Wordings](../core/domain/src/commonMain/kotlin/io/github/jdreioe/wingmate/domain/PersonalWording.kt) are part of `Settings`, so they stay on the device and are included in a Backup. Never log them.

### Rebuilding a sentence

Wingmate has no language model that writes text. It reads each clause as a time, question, subject, negation and predicate, then writes that clause using the grammar tables. [English](../core/domain/src/commonMain/kotlin/io/github/jdreioe/wingmate/domain/EnglishSentence.kt) and [Danish](../core/domain/src/commonMain/kotlin/io/github/jdreioe/wingmate/domain/DanishSentence.kt) have separate rules. Danish puts the finite verb second and inflects plural adjectives.

- **All or nothing.** If a word has no clear place in the clause, the [reader](../core/domain/src/commonMain/kotlin/io/github/jdreioe/wingmate/domain/SentenceReconstruction.kt) gives up. A result that loses or repeats a selection is discarded.
- **Button word types come first.** A Button's word type settles words such as *help* or *open*. Typed words need an unambiguous dictionary match.
- **Unclear meaning stays as selected.** *Mom · hospital* could be a statement, a wish or a question, so there is no preview. *I · park* needs a time word before it becomes a trip.
- **Negation is only read right after the subject** or after a Danish finite verb. *no*, *nej* and every other negative word stop the preview.
- **Reviewed lists** hold what the dictionaries cannot say, such as *to school* but *to the park*, *i skole* but *på biblioteket*, and which verbs take an infinitive. *friend* becomes *my friend* because the Message is the Communicator's own.

If the full clause cannot be read, [local repairs](../core/domain/src/commonMain/kotlin/io/github/jdreioe/wingmate/domain/SentenceGrammar.kt) can still offer agreement, a leading *yesterday* and counted nouns. The [bundled examples](../core/data/src/commonMain/kotlin/io/github/jdreioe/wingmate/infrastructure/OfflineSentenceGrammar.kt) supply evidence for some articles, as in *need a break*. Analysis runs separately from playback, reads no History, starts no downloads and never trains on drafts.

A preview covers up to 120 input characters, 24 Message parts and 20 words. It skips marked language changes, recordings, saved Phrases, math, alternate spoken text, pending edit provenance and punctuation other than a final period, question mark or exclamation mark.

### Measuring changes

The [corpus](../core/data/src/commonTest/kotlin/io/github/jdreioe/wingmate/infrastructure/TelegraphicCorpus.kt) lists selections with the exact wording expected, including those that must produce no preview. Add a case before changing a rule. A second test runs 2,352 generated selections and checks that each suggestion keeps every Button and any negation, and that running it again changes nothing. The cases were written by the project, not collected from people who use AAC, so passing them does not show how often the wording matches what someone meant.

## Updating the grammar tables

Run `python3 -B scripts/grammar/generate.py` from the repository root with Python 3.12+, SQLite and Make on a Unix-like system. This maintainer command downloads three pinned inputs into `build/grammar`, checks their SHA-256 hashes and runs the ESDB build in a temporary directory. Normal builds and the apps use only checked-in data.

1. For a dictionary upgrade, verify the upstream release, license and inputs before updating the pins in the [generator](../scripts/grammar/generate.py). Move the old input out of the cache when changing a pin. Check the [bundled notices](../notices/Grammar.txt).
2. Review the printed changes for starter nouns, verbs and Descriptors, competing verb forms and deliberate exclusions, then inspect the full table diff for custom vocabulary. A missing starter verb or a preferred spelling absent from the source fails generation. Keep preferences tied to an attested sense. Both *lie down* and *tell a lie* have a Button labelled *lie*, so only *lies* and *lying* are safe across both.
3. Run `./gradlew :core:domain:jvmTest :core:data:jvmTest :shared:jvmTest`. Regenerate and verify the tables and notices are byte-identical.

The generated Kotlin files group words by their first two letters. Each verb line contains the exact base word, present form for agreement and remaining choices in selection order. Lookup scans one group without parsing the full dictionary or reading files on a tap. English uses US forms for all English locales in this version. Input spelling stays available. A word like *saw* that could already be another verb's past tense stays literal.

The initial tables contain 6,934 English and 6,941 Danish verbs. Of the starter labels below, 305 English and 267 Danish labels are in the tables. The special cases *is* and *er* have their own choices. Eight labels stay literal by design — *bleeding*, *can*, *must*, *bløder*, *kan*, *skal*, *stop* and *vil*. This measures available choices, not accuracy in every sentence.

## Noun choices

The [noun generator](../scripts/grammar/nouns.py) stores a suffix such as `+en` if the spelling simply extends the Button word. Otherwise it keeps the full form, as in *cykel → cyklen / cykler*. A suffix is valid only on its recorded word. An `=` prefix marks a definite plural, so counting never turns *to sko* into *to skoene*. Unknown words stay literal.

- **English** uses recorded plurals, with reviewed exceptions for everyday meanings such as *person → people* and mass nouns such as *milk*. Plural Buttons keep their number. Possessives distinguish *bus’s*, *shoes’* and *children’s*. The app uses straight apostrophes.
- **Danish** groups definite and plural forms by dictionary entry, gender and number. Plural Buttons such as *børn* offer *børnene*. If the same entry lists the Button word in both numbers, offer both definite forms, as in *sko → skoen / skoene*. When senses disagree, keep only the forms they share. For example, *jordbær* can mean a plant or its fruit. Both have the definite plural *jordbærrene*. Reviewed senses keep *vand* as the liquid and *tænder* as teeth. When the starter Screens use *frø* for both seeds and a frog, the conflicting forms are omitted. Known nouns take a possessive *s* or an apostrophe after *s*, *x* or *z*.

The noun tables cover 1,197 of 1,257 English and 1,364 of 1,512 Danish single-word starter noun labels. This counts any available choice, including possessive-only entries. The remaining labels include names, compounds missing from the sources and words with no clear choice. The generator reports them for review.

## Adjective choices

The [adjective generator](../scripts/grammar/adjectives.py) requires a comparative and superlative from the same dictionary entry. It keeps reviewed exceptions, including *bad → worse / worst* and *lille → mindre / mindst*. Danish uses standard-marked pairs and a reviewed set of unstandardized candidates. The latter includes *hurtig → hurtigere / hurtigst*. Neuter forms such as *dyrt* are explicit aliases.

Each row separates the two choices with `|` so that *more tired* and *mere bange* each replace one Button selection. The original remains available. The first import offers comparisons for 200 of 340 English and 120 of 327 Danish single-word starter Descriptors. The denominators include labels such as *again*, *venstre* and *første* that should remain literal.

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

Keep the entry ID during generation. Both meanings of *bog* have definite singular *bogen*, but the book (`COR.41274`) has plural *bøger* and the beech nut (`COR.44359`) has plural *bog*. Use the book sense for the starter vocabulary. Read gender and definite forms directly from the data. [COR.EXT 1.0](https://ordregister.dk/doc/COR.EXT.html) is also CC0. The generator reads the extension separately and gives the core table precedence. Including already inflected labels, the extension adds 49 starter noun matches, including *dagsplan* and *fødselsdagskage*.

**English** — Use the [English Speller Database release 2026.02.25](https://github.com/en-wl/wordlist/tree/rel-2026.02.25). Build with `make`, then run `./scowl filter by-line --size 60 --spellings A --regions US --variant-level 1 --target us.db`. Read the `entries` view grouped by lemma ID, including combined noun/verb entries. This matches the starter Screens' US spelling. Avoid silently normalizing other English spellings to US forms.

The [ESDB terms](https://github.com/en-wl/wordlist/blob/rel-2026.02.25/Copyright) allow modification and redistribution with notices. The generator copies the complete upstream notice, including the WordNet terms. Android, iOS and Qt package it with the app.

**UniMorph** — Keep as a cross-check. The [English sample](https://github.com/unimorph/eng/tree/66e0e9e8e2dcd196da081a25a48e5c1fe3d8b49b) lacks *child → children*. The [Danish sample](https://github.com/unimorph/dan/tree/a14f95effb01e2fb81a252d36ee332d86f24d28b) matched only 15 starter verb lemmas and lacks *gå* and *spise*. Both list [CC BY-SA 3.0](https://creativecommons.org/licenses/by-sa/3.0/). Keep their data out of the bundle.

## Verify the complete interaction

Keep the [existing Message guards](../core/domain/src/commonMain/kotlin/io/github/jdreioe/wingmate/domain/Message.kt) and [selection checks](../shared/src/commonMain/kotlin/io/github/jdreioe/wingmate/application/CommunicationSessionFacade.kt). Test both platforms offline from a clean install. Confirm one tap below the Message bar updates only the intended insertion and spoken text, the original is recoverable, and stale taps cannot edit a later word. Check grammar off, spelling, math, recordings, alternate vocalizations, unsupported locales, phrases and unknown words. No vocabulary or Message logging.

## When to close the issue

- Every eligible starter label has reviewed choices or a reason to remain literal. Report missed forms separately from deliberate exclusions. Test high-frequency irregulars and unseen regular words on custom Screens. Run domain and session tests plus Android and iOS verification.
- Benchmark release builds on representative devices with grammar off and on. Compare cold first tap, warm p95 lookup, memory and installed size with the current app. Keep disk reads and full dictionary parsing off the tap path. Measure the packaged resources on each platform.
- Regenerating from pinned inputs produces identical bytes. Future updates require review of changed forms and notices. No runtime network, account, prediction model or paid service is required. A Supporter editor for private vocabulary can be considered separately if real cases warrant it.
