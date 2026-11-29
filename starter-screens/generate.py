#!/usr/bin/env python3
"""Builds the downloadable starter Screens from vocabulary.py.

    python3 starter-screens/generate.py            # write starter-screens/obz/*.obz
    python3 starter-screens/generate.py --resolve  # also look up missing ARASAAC ids online
    python3 starter-screens/generate.py --resolve --fallback  # retry ids without a match via DE/DA labels

Pictograms are referenced by HTTPS URL. Wingmate downloads and stores them on the
device when a starter Screen is installed, so the Screen then works offline.
ARASAAC ids are pinned in arasaac-ids.json so builds are reproducible offline. An id of 0
marks a pictogram that was reviewed and rejected; that word stays text only.
"""

import json
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import vocabulary as v

ROOT = Path(__file__).resolve().parent
OUT = ROOT / "obz"
IDS_FILE = ROOT / "arasaac-ids.json"
LANGUAGES = {"en": ("en-US", 1), "da": ("da-DK", 2), "de": ("de-DE", 3)}
SIZES = (4, 6, 8)
WARNINGS = set()
ERRORS = set()
# Words that are genuinely the same spoken word in the language; their labels tell them apart
# ("sie (Einzahl)", "sie (Mehrzahl)"). Any other spoken duplicate on a Page fails the build.
HOMOPHONES = {"de": {"sie", "ihr", "wenn", "über"}, "en": {"her"}}

FITZGERALD = {
    "pronoun": "#FFF176", "verb": "#A5D6A7", "descriptor": "#81D4FA", "noun": "#FFB74D",
    "question": "#CE93D8", "social": "#F48FB1", "other": "#E0E0E0",
}
FOLDER_BACKGROUND, FOLDER_BORDER = "#ECEFF1", "#455A64"
ARASAAC_LICENSE = {
    "type": "CC BY-NC-SA 4.0",
    "copyright_notice_url": "https://creativecommons.org/licenses/by-nc-sa/4.0/",
    "author_name": "Sergio Palao, ARASAAC (Government of Aragón)",
    "author_url": "https://arasaac.org",
}


ERROR = object()


def resolve_ids(keywords, ids, online):
    """Fills ids[keyword] with the best English ARASAAC match (None when there is none)."""
    missing = sorted(keywords - ids.keys())
    if missing and not online:
        sys.exit(f"Missing ARASAAC ids for {missing[:10]}... Run with --resolve.")

    def lookup(keyword):
        """Returns (keyword, id or None), or (keyword, ERROR) when the API kept failing."""
        url = "https://api.arasaac.org/api/pictograms/en/bestsearch/" + urllib.parse.quote(keyword)
        for attempt in range(5):
            try:
                with urllib.request.urlopen(url, timeout=30) as response:
                    results = json.load(response)
                return keyword, results[0]["_id"] if results else None
            except urllib.error.HTTPError as error:
                if error.code == 404:  # ARASAAC answers "no results" with 404
                    return keyword, None
            except Exception:
                pass
            time.sleep(2 ** attempt)
        return keyword, ERROR

    with ThreadPoolExecutor(max_workers=4) as pool:
        for keyword, pictogram in pool.map(lookup, missing):
            if pictogram is not ERROR:
                ids[keyword] = pictogram
            print(f"  {keyword!r} -> {pictogram}")


def resolve_fallbacks(ids):
    """For keywords without an English best match, tries an exact English keyword search and
    then the German and Danish labels. Pictogram ids are shared across ARASAAC languages."""
    labels = {}
    for entry in v.WORDS.values():
        labels.setdefault(keyword_of(entry, entry[1]), (entry[3], entry[2]))
    todo = [keyword for keyword, pictogram in ids.items() if pictogram is None and keyword in labels]

    def fetch(language, endpoint, text):
        url = f"https://api.arasaac.org/api/pictograms/{language}/{endpoint}/" + urllib.parse.quote(text)
        for attempt in range(4):
            try:
                with urllib.request.urlopen(url, timeout=30) as response:
                    return json.load(response)
            except urllib.error.HTTPError as error:
                if error.code == 404:
                    return []
            except Exception:
                pass
            time.sleep(2 ** attempt)
        return []

    def lookup(keyword):
        for result in fetch("en", "search", keyword):
            if any(k.get("keyword", "").lower() == keyword.lower() for k in result.get("keywords", [])):
                return keyword, result["_id"]
        german, danish = labels[keyword]
        for language, label in (("de", german), ("da", danish)):
            results = fetch(language, "bestsearch", label.split(" (")[0])
            if results:
                return keyword, results[0]["_id"]
        return keyword, None

    with ThreadPoolExecutor(max_workers=4) as pool:
        for keyword, pictogram in pool.map(lookup, todo):
            if pictogram is not None:
                ids[keyword] = pictogram
                print(f"  fallback {keyword!r} -> {pictogram}")


def keyword_of(entry, english):
    return entry[4] if len(entry) > 4 else english.lower().rstrip("?")


class ScreenBuilder:
    """Builds one Screen (one size, one language) as OBF boards."""

    def __init__(self, size, lang, ids):
        self.size, self.lang, self.ids = size, lang, ids
        self.locale, self.column = LANGUAGES[lang]
        self.boards = []

    def text(self, entry):
        """Label of a topic or navigation entry, which starts with its English text."""
        return entry[self.column - 1]

    def image(self, keyword):
        pictogram = self.ids.get(keyword)
        if not pictogram:  # None: no match; 0: a match was reviewed and rejected
            return None
        return {
            "id": f"arasaac-{pictogram}",
            "url": f"https://static.arasaac.org/pictograms/{pictogram}/{pictogram}_300.png",
            "content_type": "image/png",
            "width": 300,
            "height": 300,
            "license": {**ARASAAC_LICENSE, "source_url": f"https://arasaac.org/pictograms/en/{pictogram}"},
        }

    def word_button(self, button_id, key):
        entry = v.WORDS[key]
        button = {
            "id": button_id,
            "label": entry[self.column],
            "background_color": FITZGERALD[entry[0]],
            "border_color": FITZGERALD[entry[0]],
            "ext_wingmate_word_type": entry[0],
        }
        # A parenthetical tells homonyms apart on screen ("sie (Einzahl)") and is not spoken.
        label = entry[self.column]
        vocalization = label.split(" (")[0] if " (" in label else None
        if key.startswith("n") and key[1:].isdigit():
            vocalization = v.NUMBER_WORDS[self.lang][int(key[1:])]
        if vocalization:
            button["vocalization"] = vocalization
        return button, self.image(keyword_of(entry, entry[1]))

    def nav_button(self, button_id, entry, target_id=None, action=None):
        """A folder or link (to [target_id]) or a command ([action]), styled apart from words."""
        button = {
            "id": button_id,
            "label": self.text(entry),
            "background_color": FOLDER_BACKGROUND,
            "border_color": FOLDER_BORDER,
        }
        if target_id:
            button["load_board"] = {"id": target_id, "name": self.text(entry), "path": f"boards/{target_id}.obf"}
        if action:
            button["action"] = action
        return button, self.image(entry[3])

    def add_board(self, board_id, name, cells, page_settings):
        """cells: row-major list of (button, image) or None, exactly size*size long."""
        buttons, images, order = [], {}, []
        for row in range(self.size):
            ids = []
            for cell in cells[row * self.size:(row + 1) * self.size]:
                if cell is None:
                    ids.append(None)
                    continue
                button, image = cell
                if image:
                    button["image_id"] = image["id"]
                    images.setdefault(image["id"], image)
                buttons.append(button)
                ids.append(button["id"])
            order.append(ids)
        button_ids = [b["id"] for b in buttons]
        assert len(set(button_ids)) == len(button_ids), f"'{name}' repeats a button id"
        # Words that sound alike can't be told apart by a listener, so compare what is spoken.
        # Folders look and act differently from words, so a folder may share a word's label.
        duplicates = set()
        for kind in (True, False):
            spoken = [b.get("vocalization", b["label"]).casefold() for b in buttons if ("ext_wingmate_word_type" in b) == kind]
            duplicates |= {text for text in spoken if spoken.count(text) > 1}
        duplicates -= HOMOPHONES.get(self.lang, set())
        # Homophones may sound alike, but every Button on a Page must still read differently.
        for kind in (True, False):
            labels = [b["label"] for b in buttons if ("ext_wingmate_word_type" in b) == kind]
            duplicates |= {label for label in labels if labels.count(label) > 1}
        if duplicates:
            ERRORS.add(f"{self.lang} {self.size}x{self.size} '{name}' repeats {sorted(duplicates)}")
        pictures = [b["image_id"] for b in buttons if "image_id" in b]
        repeated = {p for p in pictures if pictures.count(p) > 1}
        if repeated and self.lang == "en":
            shared = sorted(b["label"] for b in buttons if b.get("image_id") in repeated)
            WARNINGS.add(f"{self.size}x{self.size} '{name}' shows one pictogram for {shared}")
        board = {
            "format": "open-board-0.1",
            "id": board_id,
            "locale": self.locale,
            "name": name,
            "buttons": buttons,
            "images": list(images.values()),
            "sounds": [],
            "grid": {"rows": self.size, "columns": self.size, "order": order},
        }
        if page_settings:
            board["ext_wingmate_page_settings"] = page_settings
        self.boards.append(board)

    def add_pages(self, base_id, name, builders, page_settings):
        """Adds Pages holding one cell per builder(board_id), linking on to the next when they do not fit."""
        items, capacity = builders, self.size * self.size
        pages = []
        while items:
            take = len(items) if len(items) <= capacity else capacity - 1
            pages.append(items[:take])
            items = items[take:]
        for index, page in enumerate(pages):
            board_id = base_id if index == 0 else f"{base_id}-{index + 1}"
            cells = [build(board_id) for build in page]
            if index + 1 < len(pages):
                cells.append(self.nav_button(f"{board_id}-next", v.NEXT_PAGE, f"{base_id}-{index + 2}"))
            cells += [None] * (capacity - len(cells))
            self.add_board(board_id, name if index == 0 else f"{name} {index + 1}", cells, page_settings)

    def word_pages(self, base_id, name, words, extra_settings=None, folders=()):
        """Word Pages return to Home after a word, like a jump-back Page. [folders] lead the first Page."""
        settings = {"returnBehavior": "start_page", **(extra_settings or {})}
        builders = [
            lambda board_id, sub=sub, entry=entry: self.nav_button(f"{board_id}-folder-{sub}", entry, f"{base_id}-{sub}")
            for sub, entry in folders
        ]
        builders += [lambda board_id, key=key: self.word_button(f"{board_id}-{key}", key) for key in words]
        self.add_pages(base_id, name, builders, settings)

    @property
    def large(self):
        return self.size in v.LARGE_SIZES

    def topics(self):
        return [topic for topic in v.TOPICS if self.large or topic not in v.LARGE_ONLY_TOPICS]

    def build(self):
        size = self.size
        folders = v.FOLDERS[size]
        home_words = [key for row in v.CORE[:size - 1] for key in row[:size]]
        home = [self.word_button(f"home-{key}", key) for key in home_words]
        home += [self.nav_button(f"home-folder-{topic}", v.TOPICS[topic], topic) for topic in folders]
        home.append(self.nav_button("home-folder-more", v.MORE_TOPICS, "more"))
        self.add_board("home", self.screen_name(), home, None)

        # Core words that do not fit this size's Home stay reachable from "More topics".
        more_words = [key for row in v.CORE for key in row if key not in home_words]
        more = []
        if more_words:
            more.append(lambda board_id: self.nav_button(f"{board_id}-words", v.MORE_WORDS, "more-words"))
        more.append(lambda board_id: self.nav_button(f"{board_id}-keyboard", v.KEYBOARD, action=":native-keyboard"))
        more += [
            lambda board_id, topic=topic: self.nav_button(f"{board_id}-{topic}", v.TOPICS[topic], topic)
            for topic in self.topics() if topic not in folders
        ]
        self.add_pages("more", self.text(v.MORE_TOPICS), more, None)
        if more_words:
            self.word_pages("more-words", self.text(v.MORE_WORDS), more_words)
        for topic in self.topics():
            entry, settings = v.TOPICS[topic], v.TOPIC_PAGE_SETTINGS.get(topic)
            subtopics = [(sub, sub_entry) for sub, sub_entry in v.SUBTOPICS.get(topic, {}).items()] if self.large else []
            self.word_pages(topic, self.text(entry), entry[4], settings, folders=subtopics)
            for sub, sub_entry in subtopics:
                self.word_pages(f"{topic}-{sub}", self.text(sub_entry), v.SUBTOPIC_WORDS[topic][sub], settings)
        return self.boards

    def screen_name(self):
        return v.SCREEN_NAMES[self.lang].format(size=f"{self.size}×{self.size}")


def write_obz(path, boards, screen_name):
    manifest = {
        "format": "open-board-0.1",
        "root": "boards/home.obf",
        "paths": {"boards": {b["id"]: f"boards/{b['id']}.obf" for b in boards}, "images": {}, "sounds": {}},
        "ext_wingmate_screen_name": screen_name,
    }
    entries = {"manifest.json": manifest}
    entries.update({f"boards/{b['id']}.obf": b for b in boards})
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as archive:
        for name in sorted(entries):
            info = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            archive.writestr(info, json.dumps(entries[name], ensure_ascii=False, indent=1) + "\n")


def main():
    keywords = {keyword_of(entry, entry[1]) for entry in v.WORDS.values()}
    keywords |= {entry[3] for entry in v.TOPICS.values()}
    keywords |= {entry[3] for subs in v.SUBTOPICS.values() for entry in subs.values()}
    keywords |= {entry[3] for entry in (v.MORE_TOPICS, v.MORE_WORDS, v.KEYBOARD, v.NEXT_PAGE)}
    ids = json.loads(IDS_FILE.read_text()) if IDS_FILE.exists() else {}
    resolve_ids(keywords, ids, online="--resolve" in sys.argv)
    if "--fallback" in sys.argv:
        resolve_fallbacks(ids)
    IDS_FILE.write_text(json.dumps(dict(sorted(ids.items())), ensure_ascii=False, indent=1) + "\n")

    unknown = {key for topic in v.TOPICS.values() for key in topic[4]} | {k for row in v.CORE for k in row}
    unknown |= {key for subs in v.SUBTOPIC_WORDS.values() for words in subs.values() for key in words}
    unknown -= v.WORDS.keys()
    assert not unknown, f"Unknown vocabulary keys: {unknown}"

    screens = [(size, lang, ScreenBuilder(size, lang, ids)) for size in SIZES for lang in LANGUAGES]
    built = [(size, lang, builder, builder.build()) for size, lang, builder in screens]
    if ERRORS:
        sys.exit("\n".join(sorted(ERRORS)))
    OUT.mkdir(exist_ok=True)
    for size, lang, builder, boards in built:
        if True:
            path = OUT / f"core-{size}x{size}-{lang}.obz"
            write_obz(path, boards, builder.screen_name())
            symbols = {b.get("image_id") for board in boards for b in board["buttons"]} - {None}
            words = {b["label"] for board in boards for b in board["buttons"] if "ext_wingmate_word_type" in b}
            print(f"{path.name}: {len(boards)} pages, {len(words)} words, {len(symbols)} symbols")
    for warning in sorted(WARNINGS):
        print("warning:", warning)
    missing = sorted(k for k, value in ids.items() if value is None)
    if missing:
        print("No ARASAAC match (text only):", ", ".join(missing))


if __name__ == "__main__":
    main()
