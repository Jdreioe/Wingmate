# Wingmate capabilities

This document describes capabilities present in the current Wingmate worktree.
It is not a roadmap. Planned work belongs in GitHub issues.

## Typing

Typing supports free-text Messages, saved Phrases, and flat Categories. A Phrase
may have a separate vocalization, symbol or photo, color, personal recording,
and hidden state. Communicators can reorder Phrases and Categories, hold a
Message while composing another, review speech History, and copy or share text
and generated audio where the platform provides a share action.

Typing on Android and iOS relies on the on-screen keyboard for word suggestions.
Prediction Buttons in Screens use the shared local predictor. Both clients
observe model updates, including dictionary loading, language changes, and
persisted History changes. Word and letter suggestions use the same contextual
ranking; see [Local predictions](PREDICTIONS.md).

## Screens

A Screen is a named set of linked Pages. Wingmate can create, duplicate, rename,
lock, edit, import, export, and delete Screens. It reads OBF and OBZ and exports
Screens as OBZ.

**Import speech** accepts pasted text on Android and iOS from the Screens library.
Blank lines separate paragraphs into
Buttons; Markdown headings name sections without being spoken. A preview lets
you edit paragraph breaks and choose 1–8 paragraphs per Page before saving.
The resulting Screen stays editable, with full-paragraph speech, short labels,
and Previous/Next navigation. It uses immediate speech without adding to the
Message or changing the app-wide speech preference. Parsing works locally;
playback uses the selected speech engine as usual.

Pages support grid resizing, Buttons spanning several Cells, linked navigation,
hidden Buttons, symbols and personal images, recordings, separate
vocalizations, colors, shapes, language overrides, and optional Fitzgerald
word-type colors. Button behavior can speak, add to the Message, or do both.
Navigation can stay on the current Page, return to the previous Page, or return
to the starting Page. Special Buttons support insertion, spacing, backspace,
clear, speak, home, Typing navigation, and prediction.

App, Screen, and Page settings control labels, symbols, label placement, the
Message bar, activation behavior, return behavior, and Page background color.
Blank, calculator, and keyboard templates exist, although the choices currently
differ by platform.

## Speech and language

Wingmate supports operating-system voices and, on Android and iOS,
user-configured Azure Neural Voices and
[Google Cloud Text-to-Speech](google-cloud-tts.md) voices. Communicators can
select a voice, primary language, optional secondary language, and speech
rate; use a pronunciation dictionary; and choose immediate speech or silent
composition until the complete Message is activated.

Generated speech may be cached locally. On Android, Screen and Page settings offer
opt-in speech preloading for all Buttons. It is off by default and uses the selected
cloud voice, provider credits, and device storage. Pages inherit the Screen setting
unless overridden. Existing audio remains cached when preloading is turned off.
Cloud synthesis requires a network for
uncached text. If a cloud voice is unavailable or fails, the device voice speaks
the Message instead and Wingmate shows a notice. Communicators can choose this
backup voice for each language they use, on Android, iOS and the KDE desktop app.
Azure, Google Cloud and ElevenLabs speech starts before the whole Message has been
generated. If it breaks off, the backup voice speaks the text again from the start.
A network failure must not discard the active Message.

## Access

Communication targets support touch, mouse, trackpad, keyboard focus, adaptive
switches, and operating-system pointer devices. Wingmate provides configurable
hold and dwell activation, repeated-selection suppression, timed highlighting,
an optional selection sound, auditory exploration, a Select key, Rest mode, and
switch scanning where the native client exposes it.

Operating-system eye and head tracking work as pointer input. See
[Pointer input and Rest mode](HEAD_EYE_TRACKING.md).

Editing access can protect vocabulary changes while leaving communication
available. Individual Screens can also be frozen against editing. Coverage and
unlock behavior currently differ between clients and are part of the active
stability work.

## Data and privacy

Communication data stays on the device unless a selected speech or symbol
service requires a network request. Speech History visibility, speech caching,
local usage logging, and anonymous feature reporting are separate choices.
Android feature reporting is optional and disabled by default; it excludes
communication content and credentials.

Wingmate can create and restore an unencrypted `.wingmate-backup` containing
Screens, Pages, Phrases, Categories, referenced media, settings, History, voice
selection, and pronunciation entries. It excludes speech-service credentials,
Editing access verifiers, analytics identifiers, derived downloads, and caches.
See [the backup format](BACKUP_FORMAT.md) and
[credential boundaries](SECRET_BOUNDARIES.md).

OBF and OBZ provide explicit Screens vocabulary transfer. Android and iOS can
link individual Screens to storage the Communicator or a Supporter already has
(Google Drive, OneDrive, or an OS/cloud-synced linked file) for automatic
zero-input sync across devices while keeping every local Screen usable offline. iOS can also share a Screen with other
iPhones and iPads through iCloud (CloudKit sharing), inviting people with edit or
view-only access. Google Drive and OneDrive appear only in builds configured with
their public OAuth client IDs. There is no browser editor yet for Supporters on a PC.
[Remote Screens](REMOTE_SCREENS.md)

## Native clients

| Client | Native UI | Notable platform-specific behavior |
| --- | --- | --- |
| Android | Jetpack Compose | Bulk ARASAAC symbol download, native sharing, and external or supported rear displays. |
| iPhone and iPad | SwiftUI | Native Photos and recording flows, VoiceOver, configurable scanning areas, and OS Eye Tracking, Head Tracking, Switch Control, and Voice Control. Hardware secondary display is not exposed. |

Both clients offer the same opt-in, anonymous Aptabase feature usage reporting.

See [supported platforms](PLATFORM_SUPPORT.md).

The paused desktop client is preserved at the [`desktop-archive`](https://github.com/Jdreioe/Wingmate/tree/desktop-archive) tag.

## Current parity limits

Editing access coverage, Screen unlock behavior, visible templates, and
prediction availability differ between clients.
These are known gaps, not intentional parity exceptions.
