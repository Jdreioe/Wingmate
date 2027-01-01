"""Select attested noun forms for the opt-in grammar strip."""

from collections import defaultdict


def noun_row(word, forms):
    """Store a suffix when the entire base is unchanged, and the full spelling otherwise."""
    return " ".join(
        "+" + form[len(word):] if form.startswith(word) else form
        for form in dict.fromkeys(forms) if form and form != word
    )


# A dictionary may also list types, portions or a verb with the same spelling.
NO_PLURAL = set("""
    air beef bread cheese clothing cod deer fish food furniture goldfish grass hair homework
    honey ice jellyfish milk money music pasta police rain rice salmon sheep shrimp snow
    starfish sugar tuna water weather
""".split())
PLURAL_ONLY = set("""
    clothes glasses headphones jeans oats overalls pajamas pants scissors shorts spectacles
    sunglasses sweatpants tights trousers
""".split())


def english_nouns(db):
    plurals = {}
    for lemma, tag, form in db.execute("""
        SELECT lemma, pos, word FROM entries
        WHERE base_pos IN ('n', 'n_v', 'm') AND pos IN ('n0', 'm0', 'ns', 'ms')
    """):
        if not lemma.isalpha() or not lemma.islower() or len(lemma) < 2:
            continue
        choices = plurals.setdefault(lemma, set())
        if tag in ("ns", "ms") and form.isalpha() and form.islower() and form != lemma:
            choices.add(form)

    preferred = {"person": "people", "brother": "brothers"}
    for word, plural in preferred.items():
        if plural not in plurals[word]:
            raise ValueError(f"Review the plural of {word}")

    already_plural = PLURAL_ONLY.union(*plurals.values())
    result = {}
    for word in plurals.keys() | already_plural:
        if word in already_plural:
            result[word] = "+'" if word.endswith("s") else "+'s"
            continue
        choices = plurals[word]
        plural = next(iter(choices)) if len(choices) == 1 else preferred.get(word)
        if word in NO_PLURAL:
            plural = None
        result[word] = noun_row(word, [plural, word + "'s"])
    return result


# COR entry IDs disambiguate everyday meanings, e.g. a book rather than a beech nut.
# A label used for competing meanings on starter Screens (e.g. frø) stays ambiguous.
DANISH_SENSES = {
    "bank": "50687", "bi": "75073", "bog": "41274", "bord": "44636",
    "drage": "88591", "fod": "43577", "hummer": "83212", "kat": "40150", "kiks": "98910",
    "koral": "77444", "kost": "77837", "kvarter": "44867", "mad": "50460",
    "mor": "42076", "mos": "96502", "nøgle": "66357", "ost": "86280", "plan": "48806",
    "prik": "85035", "ring": "95232", "ris": "76591", "skab": "86391",
    "skål": "82511", "slik": "97435", "sodavand": "81915", "sol": "86275",
    "spand": "97929", "søm": "88641", "træ": "44241", "tænder": "42830",
    "ting": "44442", "ur": "67975", "vand": "41032", "æg": "40625",
    "øre": "41277", "ører": "41277",
}


def cor_nouns(lines, *, extension=False):
    """Keep number, gender and dictionary sense together, including spelling variants."""
    entries = defaultdict(lambda: defaultdict(list))
    for line in lines:
        fields = line.rstrip("\n").split("\t")
        if extension:
            tag, form = fields[6:]
        else:
            tag, form, status = fields[3:]
            if status != "N":
                continue
        if not tag.startswith("sb.") or not tag.endswith((".best", ".ubest")):
            continue
        if not form.isalpha() or not form.islower():
            continue
        entry = fields[0].split(".")[-3]
        gender, number, definite = tag.split(".")[-3:]
        entries[entry, gender][number, definite].append(form)
    return entries


def matching_forms(bases, index, forms):
    # COR may list parallel spellings, e.g. broder / bror and broderen / broren.
    if len(bases) == len(forms):
        return {forms[index]}
    return set(forms)


def danish_nouns(entries):
    singular = defaultdict(list)
    plural = defaultdict(list)
    for (entry, _), forms in entries.items():
        for number, target in [("sg", singular), ("pl", plural)]:
            bases = forms[number, "ubest"]
            for i, word in enumerate(bases):
                if len(word) < 2 or DANISH_SENSES.get(word, entry) != entry:
                    continue
                definite = matching_forms(bases, i, forms[number, "best"])
                other = matching_forms(bases, i, forms["pl", "ubest"]) if number == "sg" else set()
                # If the Button already spells both numbers, offer both definite forms
                # (skoen, skoene). Keep the plural within this same dictionary sense.
                definite_plural = set()
                if word in other:
                    plurals = forms["pl", "ubest"]
                    definite_plural = matching_forms(plurals, plurals.index(word), forms["pl", "best"])
                target[word].append((definite, other, definite_plural))

    result = {}
    # Prefer the singular entry over unrelated plurals with the same spelling.
    preferred = {"øje": "øjne", "øre": "ører", "mennesker": "menneskene"}
    for word, senses in (plural | singular).items():
        choices = []
        for index, slot in enumerate(zip(*senses)):
            if index > 0 and word in ("broccoli", "kaffe", "medicin", "selleri", "spaghetti"):
                continue
            shared = set.intersection(*slot)
            if len(shared) == 1:
                form = next(iter(shared))
                # Distinguish skoene (definite) from an ordinary counting plural like æbler.
                if index == 2:
                    if form != word:
                        choices.append("=" + noun_row(word, [form]))
                else:
                    choices.append(form)
            elif preferred.get(word) in shared:
                choices.append(preferred[word])
            elif index == 0:
                # Prefer the spelling that keeps the stem (e.g. bedstemor → bedstemoren).
                regular = {form for form in shared if form.startswith(word)}
                if len(regular) == 1:
                    choices.append(regular.pop())
        if row := noun_row(word, choices):
            result[word] = row
    return result
