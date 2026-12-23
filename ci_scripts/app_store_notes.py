#!/usr/bin/env python3
"""Fill in "What's New" on the App Store for a prod/vDD-MM-YYYY release.

Reads release-notes/vDD-MM-YYYY/app-store/<locale>.txt, creates the App Store version if it
does not exist yet, and writes the text in every language. It never submits anything for review.

With --check it only validates the files, without contacting Apple.
"""

from __future__ import annotations

import argparse
import os
import re
import subprocess
import sys
import urllib.parse
from pathlib import Path

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import trigger_xcode_cloud as txc  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parent.parent
MAX_CHARACTERS = 4000
LOCALE_RE = re.compile(r"^[a-z]{2,3}(-[A-Za-z]{2,4})?$")
# App Review Guideline 2.3.10: no other platforms or app stores in the App Store listing.
FORBIDDEN_RE = re.compile(
    r"\b(android|google play|play store|talkback|cross-?platform|windows|linux)\b", re.IGNORECASE
)
RELEASED_STATES = {"READY_FOR_DISTRIBUTION", "REPLACED_WITH_NEW_VERSION"}
EDITABLE_STATES = {
    "PREPARE_FOR_SUBMISSION",
    "DEVELOPER_REJECTED",
    "REJECTED",
    "METADATA_REJECTED",
    "INVALID_BINARY",
}


def load_notes(release_name: str, root: Path = REPO_ROOT) -> dict[str, str]:
    """Return the validated text per App Store locale, or nothing if there is no folder."""
    folder = root / "release-notes" / release_name / "app-store"
    if not folder.is_dir():
        return {}
    notes: dict[str, str] = {}
    problems: list[str] = []
    for path in sorted(folder.glob("*.txt")):
        text = path.read_text(encoding="utf-8").strip()
        if not LOCALE_RE.match(path.stem):
            problems.append(f"{path.name}: the name must be an App Store language such as en-US or da")
        if not 1 <= len(text) <= MAX_CHARACTERS:
            problems.append(f"{path.name}: must have between 1 and {MAX_CHARACTERS} characters")
        forbidden = FORBIDDEN_RE.search(text)
        if forbidden:
            problems.append(f"{path.name}: Apple does not allow {forbidden.group(0)!r} in the App Store")
        notes[path.stem] = text
    if not notes:
        problems.append("the folder has no .txt files")
    if problems:
        raise txc.TriggerError(f"App Store notes for {release_name}: " + "; ".join(problems))
    return notes


def apple_version(release_name: str) -> str:
    result = subprocess.run(
        ["bash", str(REPO_ROOT / "ci_scripts" / "release_version.sh"), release_name],
        capture_output=True,
        text=True,
        check=False,
    )
    match = re.search(r"^APPLE_VERSION=(.+)$", result.stdout, re.MULTILINE)
    if result.returncode != 0 or not match:
        raise txc.TriggerError(result.stderr.strip() or f"Invalid release name {release_name!r}")
    return match.group(1)


def _attributes(item: dict) -> dict:
    return item.get("attributes") or {}


def _find_or_create_version(client, *, app_id: str, version: str, versions: list[dict]) -> str:
    for item in versions:
        if _attributes(item).get("versionString") != version:
            continue
        state = _attributes(item).get("appVersionState")
        if state not in EDITABLE_STATES:
            raise txc.TriggerError(f"App Store version {version} is {state} and cannot be changed now.")
        return item["id"]

    for item in versions:
        if _attributes(item).get("appVersionState") in EDITABLE_STATES:
            raise txc.TriggerError(
                f"App Store version {_attributes(item).get('versionString')} is still being prepared. "
                f"Change its number to {version} in App Store Connect, and run this again."
            )
    created = client.request_json(
        "POST",
        "/v1/appStoreVersions",
        payload={
            "data": {
                "type": "appStoreVersions",
                "attributes": {"platform": "IOS", "versionString": version},
                "relationships": {"app": {"data": {"type": "apps", "id": app_id}}},
            }
        },
    )
    print(f"Created App Store version {version}.")
    return created["data"]["id"]


def publish_notes(client, *, app_id: str, version: str, notes: dict[str, str]) -> str:
    """Write the notes and return a sentence that says what happened."""
    safe_app_id = urllib.parse.quote(app_id, safe="")
    versions = client.paginate(f"/v1/apps/{safe_app_id}/appStoreVersions?filter[platform]=IOS&limit=200")
    if not any(_attributes(item).get("appVersionState") in RELEASED_STATES for item in versions):
        return "Nothing to fill in: the App Store has no What's New for an app's first version."
    if not notes:
        raise txc.TriggerError(
            "There are no App Store notes for this release. The build is not affected. "
            "Write What's New in App Store Connect."
        )

    version_id = urllib.parse.quote(
        _find_or_create_version(client, app_id=app_id, version=version, versions=versions), safe=""
    )
    localizations = client.paginate(
        f"/v1/appStoreVersions/{version_id}/appStoreVersionLocalizations?limit=200"
    )
    by_locale = {_attributes(item).get("locale"): item for item in localizations}
    missing = sorted(set(by_locale) - set(notes))
    if missing or not by_locale:
        raise txc.TriggerError(
            f"The App Store listing also needs notes in: {', '.join(missing)}. Nothing was filled in."
            if missing
            else f"App Store version {version} has no languages yet. Add them in App Store Connect."
        )
    for locale, item in sorted(by_locale.items()):
        client.request_json(
            "PATCH",
            f"/v1/appStoreVersionLocalizations/{urllib.parse.quote(item['id'], safe='')}",
            payload={
                "data": {
                    "type": "appStoreVersionLocalizations",
                    "id": item["id"],
                    "attributes": {"whatsNew": notes[locale]},
                }
            },
        )
    unused = sorted(set(notes) - set(by_locale))
    return (
        f"Filled in What's New for {version} in {', '.join(sorted(by_locale))}."
        + (f" Not used, because the listing does not have the language: {', '.join(unused)}." if unused else "")
        + " Choose the build and submit it in App Store Connect."
    )


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--tag", required=True, help="Release tag, for example prod/v23-12-2026")
    parser.add_argument("--check", action="store_true", help="Only validate the files.")
    args = parser.parse_args(argv)

    channel, release_name = txc.parse_release_tag(args.tag)
    if channel != "prod":
        print("Only prod/ releases go to the App Store; nothing to do.")
        return 0
    version = apple_version(release_name)
    notes = load_notes(release_name)
    if args.check:
        print(
            f"App Store notes for {release_name}: {', '.join(notes)}."
            if notes
            else f"No App Store notes in release-notes/{release_name}/app-store."
        )
        return 0

    env = {name: (os.environ.get(name) or "").strip() for name in
           ("ASC_KEY_ID", "ASC_ISSUER_ID", "ASC_PRIVATE_KEY", "ASC_APP_ID")}
    missing = [name for name, value in env.items() if not value]
    if missing:
        raise txc.TriggerError("Missing App Store Connect setting(s): " + ", ".join(missing))
    client = txc.AppStoreConnectClient(
        txc.generate_asc_jwt(
            key_id=env["ASC_KEY_ID"],
            issuer_id=env["ASC_ISSUER_ID"],
            private_key_pem=txc.normalize_private_key(env["ASC_PRIVATE_KEY"]),
        )
    )
    result = publish_notes(client, app_id=env["ASC_APP_ID"], version=version, notes=notes)
    print(result)
    txc._write_step_summary([f"### App Store ({release_name})", f"- {result}"])
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except txc.TriggerError as exc:
        print(f"error: {exc}", file=sys.stderr)
        sys.exit(1)
