"""Rebuild the offline grammar tables and audit the public starter Screens. See docs/SMART_GRAMMAR.md."""

import hashlib
import json
import sqlite3
import subprocess
import tarfile
import tempfile
import urllib.request
import zipfile
from collections import defaultdict
from contextlib import closing
from itertools import groupby
from pathlib import Path

from adjectives import danish_adjectives, english_adjectives
from nouns import DANISH_SENSES, cor_nouns, danish_nouns, english_nouns

ROOT = Path(__file__).resolve().parents[2]
CACHE = ROOT / "build/grammar"
OUTPUT = ROOT / "core/domain/src/commonMain/kotlin/io/github/jdreioe/wingmate/domain/obf"
ESDB = "7e99edab8e32f9f9ea2b15f249ca8d4d67237410"  # rel-2026.02.25

# Reviewed everyday senses and spellings where multiple forms compete.
# English order is third person, past, -ing, distinct past participle.
# Danish order is present, past, past participle.
PREFERRED = {
    "en": {
        "die": "dies died dying",
        "fly": "flies flew flying flown",
        "get": "gets got getting gotten",
        "hang": "hangs hung hanging",
        "hide": "hides hid hiding hidden",
        "lead": "leads led leading",
        "leave": "leaves left leaving",
        "pay": "pays paid paying",
        "ring": "rings rang ringing rung",
        "shave": "shaves shaved shaving",
        "shine": "shines shone shining",
        "tear": "tears tore tearing torn",
        "wake": "wakes woke waking woken",
    },
    "da": {
        "bage": "bager bagte bagt",
        "betyde": "betyder betød betydet",
        "dø": "dør døde død",
        "gabe": "gaber gabte gabt",
        "grine": "griner grinede grinet",
        "hvile": "hviler hvilede hvilet",
        "hælde": "hælder hældte hældt",
        "hænge": "hænger hængte hængt",
        "kalde": "kalder kaldte kaldt",
        "kigge": "kigger kiggede kigget",
        "lade": "lader lod ladet",
        "låse": "låser låste låst",
        "lægge": "lægger lagde lagt",
        "løbe": "løber løb løbet",
        "male": "maler malede malet",
        "nyse": "nyser nøs nyst",
        "smile": "smiler smilede smilet",
        "smække": "smækker smækkede smækket",
        "trykke": "trykker trykkede trykket",
        "vide": "ved vidste vidst",
    },
}

# These have special person / tense choices in SmartGrammar.kt.
SPECIAL = {"en": {"be", "is", "am", "are"}, "da": {"er"}}
LITERAL = {
    "en": {"can", "may", "must", "shall", "will", "could", "might", "should", "would", "bleeding"},
    "da": {"bløder", "kan", "skal", "vil", "stop"},
}


def source(filename, url, sha256):
    path = CACHE / filename
    if path.exists():
        data = path.read_bytes()
    else:
        with urllib.request.urlopen(url, timeout=60) as response:
            data = response.read()
    if hashlib.sha256(data).hexdigest() != sha256:
        raise ValueError(f"Wrong checksum for {path}")
    if not path.exists():
        path.write_bytes(data)
    return path


def english(db):
    slots = {"ms": 0, "vs": 0, "vd": 1, "vg": 2, "vn": 3}
    for lemma, entry, tag, form in db.execute("""
        SELECT lemma, lemma_id, pos, word FROM entries
        WHERE base_pos IN ('v', 'n_v', 'm') AND pos IN ('ms','vs','vd','vg','vn')
    """):
        yield lemma, entry, slots[tag], form


def danish(lines):
    slots = {"vb.præs.akt": 0, "vb.præt.akt": 1, "vb.perf.part": 2}
    for line in lines:
        code, lemma, _, tag, form, status = line.rstrip("\n").split("\t")
        if status == "N" and tag in slots:
            yield lemma, code.split(".")[1], slots[tag], form


def verbs(lang, rows):
    """Keep distinct senses until we have checked agreement and competing spellings."""
    entries = defaultdict(dict)
    inflected = set()
    for lemma, entry, slot, form in rows:
        if form != lemma:
            inflected.add(form)
        if lemma.isalpha() and lemma.islower() and len(lemma) >= 2:
            slots = entries[lemma].setdefault(entry, [set(), set(), set(), set()])
            slots[slot].add(form)

    result = {}
    competing = set()
    for lemma, senses in entries.items():
        if len(senses) > 1 or any(len(forms) > 1 for slots in senses.values() for forms in slots):
            competing.add(lemma)
        # A valid lemma can also be another verb's past tense (e.g. saw).
        if lemma in inflected or lemma in LITERAL[lang] or lemma in SPECIAL[lang]:
            continue
        if lemma in PREFERRED[lang]:
            forms = PREFERRED[lang][lemma].split()
            if not any(all(f in s for f, s in zip(forms, slots)) for slots in senses.values()):
                raise ValueError(f"Review {lemma} against the new source")
        else:
            # Only offer forms shared across senses, e.g. lie → lies, lying.
            common = [set.intersection(*slot) for slot in zip(*senses.values())]
            if len(common[0]) != 1 or not any(all(s[:3]) for s in senses.values()):
                continue
            forms = [next(iter(options)) for options in common if len(options) == 1]
        if all(word.isalpha() and word.islower() for word in forms):
            result[lemma] = " ".join(dict.fromkeys(forms))
    if missing := PREFERRED[lang].keys() - result.keys():
        raise ValueError(f"Missing reviewed verbs: {sorted(missing)}")
    if lang == "da":
        # The face painting Button uses a compound absent from COR₁.
        result["ansigtsmale"] = "ansigtsmaler ansigtsmalede ansigtsmalet"
    return result, competing


def render(language, kind, table):
    """Bucket by two letters to bound the lookup scan and stay below JVM string limits."""
    lines = [
        "// Generated by scripts/grammar/generate.py. See notices/Grammar.txt for terms.",
        "package io.github.jdreioe.wingmate.domain.obf",
        "",
        f"internal fun {language}{kind.title()}Bucket(prefix: String): String? = when (prefix) {{",
    ]
    for prefix, words in groupby(sorted(table), key=lambda word: word[:2]):
        rows = [f"{word} {table[word]}" for word in words]
        if len("\n".join(rows).encode()) > 65000:
            raise ValueError(f"Oversized bucket {prefix}")
        lines.extend([f'    "{prefix}" -> """', *rows, '"""'])
    return "\n".join([*lines, "    else -> null", "}", ""])


def starter_words(lang, kind):
    labels = set()
    for size in (4, 6, 8):
        with zipfile.ZipFile(ROOT / f"starter-screens/obz/core-{size}x{size}-{lang}.obz") as archive:
            for name in archive.namelist():
                if name.endswith(".obf"):
                    for button in json.loads(archive.read(name))["buttons"]:
                        word = button["label"].lower()
                        if button.get("ext_wingmate_word_type") == kind and word.isalpha() and len(word) > 1:
                            labels.add(word)
    return labels


def generate(lang, kind, table, competing=()):
    language = {"en": "english", "da": "danish"}[lang]
    data = render(language, kind, table)
    path = OUTPUT / f"{language.title()}{kind.title()}s.kt"
    previous = {}
    if path.exists():
        for bucket in path.read_text(encoding="utf-8").split('"""')[1::2]:
            for line in bucket.strip().splitlines():
                word, forms = line.split(" ", 1)
                previous[word] = forms
    labels = starter_words(lang, "descriptor" if kind == "adjective" else kind)
    print(f"{lang}: {len(table)} {kind}s, {len(labels & table.keys())}/{len(labels)} starter labels in table")
    for word in sorted(labels):
        if kind == "verb" and word in LITERAL[lang]:
            print(f"  {word}: literal")
        elif kind == "verb" and word in SPECIAL[lang]:
            print(f"  {word}: handled in SmartGrammar.kt")
        elif word not in table:
            if kind == "verb":
                raise ValueError(f"Review missing starter verb: {word}")
            print(f"  {word}: no unambiguous forms")
        elif previous.get(word) != table[word]:
            print(f"  {word}: {previous.get(word, '-')} → {table[word]}")
        elif word in competing:
            print(f"  {word}: {table[word]} (multiple candidates)")
    path.write_bytes(data.encode())


def main():
    CACHE.mkdir(parents=True, exist_ok=True)
    cor = source("cor.tsv", "https://ordregister.dk/files/cor1.5.1.0.tsv",
                 "1c4d1c06bd676e66be8e8c0af68615c8a892472a05af3b261ba8a9d1f2d2b82b")
    ext = source("ext.tsv", "https://ordregister.dk/files/corext1.0.tsv",
                 "b4caa89974664feb037a87e00e16ebdd6240c901e108ba03cd7fbd45f460564f")
    archive = source("esdb.tar.gz", f"https://codeload.github.com/en-wl/wordlist/tar.gz/{ESDB}",
                     "770dd3e42d20b47bb2dd87d150db4ee5472841a7f062876592f67840f5a0b902")
    with tempfile.TemporaryDirectory() as work:
        with tarfile.open(archive) as tar:
            tar.extractall(work, filter="data")
        folder = Path(work) / f"wordlist-{ESDB}"
        subprocess.run(["make"], cwd=folder, check=True)
        subprocess.run(["./scowl", "filter", "by-line", "--size", "60", "--spellings", "A",
                        "--regions", "US", "--variant-level", "1", "--target", "us.db"], cwd=folder, check=True)
        notice = (
            "Wingmate offline grammar\n\n"
            "Danish: Dansk Sprognævn, COR₁ 1.5.1.0 (CC0 1.0), https://ordregister.dk/\n"
            "Danish: Det Danske Sprog- og Litteraturselskab, COR.EXT 1.0 (CC0 1.0), https://ordregister.dk/doc/COR.EXT.html\n"
            "English: ESDB 2026.02.25 (US, size 60), https://github.com/en-wl/wordlist\n\n"
        )
        (ROOT / "notices/Grammar.txt").write_bytes(notice.encode() + (folder / "Copyright").read_bytes())
        with closing(sqlite3.connect(folder / "us.db")) as db:
            generate("en", "verb", *verbs("en", english(db)))
            generate("en", "noun", english_nouns(db))
            generate("en", "adjective", english_adjectives(db))
        with cor.open(encoding="utf-8") as lines:
            generate("da", "verb", *verbs("da", danish(lines)))
            lines.seek(0)
            generate("da", "adjective", danish_adjectives(lines))
            lines.seek(0)
            core = danish_nouns(cor_nouns(lines))
        if missing := DANISH_SENSES.keys() - core.keys():
            raise ValueError(f"Review Danish senses: {sorted(missing)}")
        with ext.open(encoding="utf-8") as lines:
            extra = danish_nouns(cor_nouns(lines, extension=True))
        generate("da", "noun", extra | core)


if __name__ == "__main__":
    main()
