#!/usr/bin/env python3
"""Unit tests for ci_scripts/app_store_notes.py."""

from __future__ import annotations

import os
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import app_store_notes as notes  # noqa: E402
from test_trigger_xcode_cloud import FakeClient  # noqa: E402
from trigger_xcode_cloud import TriggerError  # noqa: E402

VERSIONS = "/v1/apps/42/appStoreVersions?filter[platform]=IOS&limit=200"
TEXTS = {"en-US": "New voices.", "da": "Nye stemmer."}


def version(id_, number, state):
    return {"id": id_, "attributes": {"versionString": number, "appVersionState": state}}


def languages(version_id, *locales):
    path = f"/v1/appStoreVersions/{version_id}/appStoreVersionLocalizations?limit=200"
    return {("GET", path): [{"data": [{"id": f"loc-{x}", "attributes": {"locale": x}} for x in locales]}]}


def patches(*locales):
    return {("PATCH", f"/v1/appStoreVersionLocalizations/loc-{x}"): [{}] for x in locales}


class PublishNotesTest(unittest.TestCase):
    released = version("old", "2026.12.23", "READY_FOR_DISTRIBUTION")

    def publish(self, client, texts=TEXTS):
        return notes.publish_notes(client, app_id="42", version="2027.1.23", notes=texts)

    def written(self, client):
        return {path.rsplit("-", 1)[-1] if "en-US" not in path else "en-US": body["data"]["attributes"]["whatsNew"]
                for method, path, body in client.calls if method == "PATCH"}

    def assert_only_read(self, client):
        self.assertEqual({method for method, _, _ in client.calls}, {"GET"})

    def test_creates_the_version_and_writes_every_language(self):
        client = FakeClient({
            ("GET", VERSIONS): [{"data": [self.released]}],
            ("POST", "/v1/appStoreVersions"): [{"data": {"id": "new"}}],
            **languages("new", "en-US", "da"), **patches("en-US", "da"),
        })
        result = self.publish(client, {**TEXTS, "de-DE": "Neue Stimmen."})

        created = next(body for method, _, body in client.calls if method == "POST")["data"]
        self.assertEqual(created["attributes"], {"platform": "IOS", "versionString": "2027.1.23"})
        self.assertEqual(self.written(client), TEXTS)
        self.assertIn("does not have the language: de-DE", result)

    def test_uses_a_version_that_is_already_being_prepared(self):
        client = FakeClient({
            ("GET", VERSIONS): [{"data": [version("new", "2027.1.23", "PREPARE_FOR_SUBMISSION"), self.released]}],
            **languages("new", "en-US", "da"), **patches("en-US", "da"),
        })
        self.publish(client)
        self.assertEqual(self.written(client), TEXTS)

    def test_first_version_has_no_whats_new(self):
        client = FakeClient({("GET", VERSIONS): [{"data": [version("a", "2027.1.23", "PREPARE_FOR_SUBMISSION")]}]})
        self.assertIn("first version", self.publish(client, {}))
        self.assert_only_read(client)

    def test_changes_nothing_when_it_cannot_finish(self):
        in_review = version("new", "2027.1.23", "WAITING_FOR_REVIEW")
        unfinished = version("other", "2027.1.1", "PREPARE_FOR_SUBMISSION")
        editable = version("new", "2027.1.23", "PREPARE_FOR_SUBMISSION")
        cases = [
            ([self.released], {}, {}, "no App Store notes"),
            ([in_review, self.released], TEXTS, {}, "cannot be changed"),
            ([unfinished, self.released], TEXTS, {}, "Change its number to 2027.1.23"),
            ([editable, self.released], TEXTS, languages("new", "en-US", "da", "de-DE"), "needs notes in: de-DE"),
            ([editable, self.released], TEXTS, languages("new"), "no languages yet"),
        ]
        for versions, texts, responses, message in cases:
            with self.subTest(message):
                client = FakeClient({("GET", VERSIONS): [{"data": versions}], **responses})
                with self.assertRaisesRegex(TriggerError, message):
                    self.publish(client, texts)
                self.assert_only_read(client)


class LoadNotesTest(unittest.TestCase):
    def load(self, files):
        with tempfile.TemporaryDirectory() as root:
            folder = Path(root, "release-notes", "v23-01-2027", "app-store")
            folder.mkdir(parents=True)
            for name, text in files.items():
                Path(folder, name).write_text(text, encoding="utf-8")
            return notes.load_notes("v23-01-2027", Path(root))

    def test_reads_texts_and_allows_a_release_without_them(self):
        self.assertEqual(self.load({"en-US.txt": "New voices.\n", "da.txt": "Nye stemmer."}), TEXTS)
        self.assertEqual(notes.load_notes("v23-01-2027", Path("/nonexistent")), {})

    def test_rejects_texts_apple_would_refuse(self):
        for files, message in (
            ({"da.txt": "Virker nu på Android."}, "does not allow 'Android'"),
            ({"en-US.txt": "Fixed TalkBack."}, "does not allow 'TalkBack'"),
            ({"en-US.txt": "x" * 4001}, "between 1 and 4000"),
            ({"en-US.txt": " \n"}, "between 1 and 4000"),
            ({"notes_en.txt": "Hi"}, "must be an App Store language"),
            ({}, "no .txt files"),
        ):
            with self.subTest(message), self.assertRaisesRegex(TriggerError, message):
                self.load(files)


class MainTest(unittest.TestCase):
    def test_version_and_channel(self):
        self.assertEqual(notes.apple_version("v23-01-2027"), "2027.1.23")
        with self.assertRaises(TriggerError):
            notes.apple_version("v31-02-2027")
        self.assertEqual(notes.main(["--tag", "staging/v23-01-2027"]), 0)
        self.assertEqual(notes.main(["--tag", "prod/v23-01-2027", "--check"]), 0)


if __name__ == "__main__":
    unittest.main()
