"""Generate complete comparison pairs. A Descriptor need not be a gradable adjective."""

from collections import defaultdict


def comparison_pairs(rows):
    # Never join a comparative from one dictionary sense to another sense's superlative.
    entries = defaultdict(lambda: [set(), set()])
    for word, entry, degree, form in rows:
        if word.isalpha() and word.islower() and form.isalpha() and form.islower():
            entries[word, entry][degree].add(form)
    candidates = defaultdict(set)
    for (word, _), (comparatives, superlatives) in entries.items():
        if len(comparatives) == len(superlatives) == 1:
            comparative, superlative = next(iter(comparatives)), next(iter(superlatives))
            if len({word, comparative, superlative}) == 3:
                candidates[word].add(f"{comparative}|{superlative}")
    return {word: next(iter(pairs)) for word, pairs in candidates.items() if len(pairs) == 1}


def english_adjectives(db):
    rows = db.execute("""
        SELECT lemma, lemma_id, pos IN ('aj2', 'a2'), word FROM entries
        WHERE base_pos IN ('aj', 'aj_av', 'a') AND pos IN ('aj1', 'a1', 'aj2', 'a2')
    """)
    result = comparison_pairs(rows)
    # ESDB includes rare senses of direction words and adverbs (e.g. very → verier).
    for word in """
        august blind chief complete darned dead deaf doggone exact forward just left live
        perfect right still unique very wrong
    """.split():
        result.pop(word, None)
    result.update({
        "bad": "worse|worst", "little": "less|least", "many": "more|most",
        "much": "more|most", "few": "fewer|fewest",
    })
    for word in """
        abrupt absurd accurate acrid acute afraid ancient anxious ashamed austere awake aware
        awful awkward barren beautiful bored boring callow careful cheerful colorful comfortable
        common compact concise confident confused content correct corrupt crooked crowded cunning
        curious dangerous demure devout difficult direct discreet distinct eager embarrassed excited
        expensive extreme famous fragile frequent frustrated fun grateful gruesome handsome helpful
        honest hopeful humane important intense interesting jagged jealous joyful lavish loyal
        mature naive nervous obscure open overwhelmed painful patient peaceful playful pleasant
        polite popular precise private profound proper purple ragged rapid real recent relaxed
        relieved remote restful robust rugged scared secure sedate sensitive serene serious severe
        silent slippery solid spiteful splendid stressful stressed stubborn surprised thorough
        timid tired tranquil uncomfortable upset useful visible vivid worried wretched
    """.split():
        result[word] = f"more {word}|most {word}"
    return result


# COR₁ marks even common productive forms like hurtigere as U. Only accept reviewed
# words in this group. Comparisons like førstere and flestest also occur in the data.
REVIEWED_DANISH = set("""
    billig bitter blid blå blød bred brun dejlig doven dyb dyr fed fin flad frisk fræk fuld
    glad glat grim grå grøn gul hurtig hvid hård høflig høj klar klog kold kort kvik kølig
    lav lun lys lækker lykkelig modig mørk nem ny rar rask ren rolig rund rød sikker sjov
    skarp smal smuk sort stille stolt stærk sur svag svær syg sød tidlig tom travl tryg
    træt tung tydelig tyk tynd tør tørstig varm venlig vigtig vild vred våd ærlig øm
""".split())


def danish_comparisons(lines):
    for line in lines:
        code, lemma, _, tag, form, status = line.rstrip("\n").split("\t")
        if tag not in ("adj.kompar", "adj.superl.sg.ubest"):
            continue
        if status == "N" or (status == "U" and lemma in REVIEWED_DANISH):
            yield lemma, code.split(".")[1], int(tag == "adj.superl.sg.ubest"), form


def danish_adjectives(lines):
    result = comparison_pairs(danish_comparisons(lines))
    if missing := REVIEWED_DANISH - result.keys():
        raise ValueError(f"Review Danish comparisons: {sorted(missing)}")
    result.update({
        "dårlig": "værre|værst", "lang": "længere|længst", "let": "lettere|lettest",
        "lille": "mindre|mindst", "mange": "flere|flest", "ung": "yngre|yngst",
        "nær": "nærmere|nærmest",
    })
    # Starter Buttons sometimes use the neuter form. Avoid guessing by stripping t.
    for word in "billig dyr dårlig god høj lang sikker sjov tidlig vigtig".split():
        result[word + "t"] = result[word]
    for word in """
        afslappet bange begejstret bekymret berømt beskidt forvirret frustreret genert
        interessant interesseret jaloux kedelig kedeligt nervøs nysgerrig overrasket populær
        rastløs rodet spændende stresset sulten tilfreds tålmodig urolig utilpas vågen åben
    """.split():
        result[word] = f"mere {word}|mest {word}"
    return result
