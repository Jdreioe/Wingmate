# Wingmate for KDE Plasma (Breeze Studio)

Native **C++20 / Qt 6 / QML / Kirigami 6** Linux desktop client for Wingmate, statically linked to Wingmate's shared Kotlin Multiplatform core (`libwingmate_core.a`) — zero JVM at runtime.

## Features

- **Breeze Studio adaptive KDE UI**: Uses Qt Quick Controls `org.kde.desktop` (Breeze), Kirigami 6, and Kirigami Addons `FormCard` so it inherits your Plasma theme, color scheme, icons, and accessibility preferences.
- **Simple by default, powerful when needed**:
  - Clean Message bar, live local Predictions, Held message & swap, and Typing Screen (All Phrases, Categories, History, experimental Likely next).
  - The Typing **Action strip** below the Phrases inserts timed pauses and offers the current voice's controls: Azure emphasis and read-as wrapping, or ElevenLabs expression tags. Insertions go at the cursor or before the selection, wrapping applies to the selection, and the offline voice never reads markup aloud. Hold and Language stay in the Message bar.
  - In **Typing → Edit**, select a Category and use the arrows to reorder it. Open a Phrase's context menu to move it earlier or later in All Phrases or within the selected Category. Both views share one saved order.
  - **Hide Phrase** keeps a Phrase editable while excluding it from the communication grid, switch scanning, and KRunner Phrase results. Spoken History remains separate.
  - **Choose Photo** in the Phrase editor or Button inspector accepts local JPEG, PNG, and WebP images up to 32 MB and 64 megapixels. Wingmate saves a private PNG up to 512 pixels on its longest side, strips photo metadata and includes the copy in complete backups.
  - Single-header workspace switcher (Typing / Screens) + Focus Mode (`F11` or `Ctrl+Shift+F`, `Esc` to exit).
  - Full Screens workspace with spanning OBF grids, Blank, QWERTY, Alphabetical and Calculator Screen templates, Starter Vocabularies (preview & install), OBF/OBZ/Gridset import & export, Prepared Speech import, Word Finder (`Ctrl+F`), printable PDF export, and a right-hand Kirigami Button & Page Inspector (with non-drag Move & Span controls) revealed only in Edit Mode.
  - In **Screens → Edit**, choose a Button’s shape, border color and optional speech language (for example, `da-DK`). Select Rounded or reset the color or language independently. The whole Cell or span stays selectable. Immediate speech and Message parts prefer a matching voice from the current engine, then a voice for the same base language, then the active voice.
  - Partner Display pop-out window (`Ctrl+Shift+D`) with full-screen and 180° flip.
  - Full Dwell-to-Select (with tremor rearm latch and dwell-accessible dialogs) and 2-level Row/Group → Item switch scanning (`Space`/`Return`/`F8` to select, `F9` to step, optional local-speaker-only auditory scanning).
- **Speech & PipeWire Call Audio**:
  - Local offline `espeak-ng` speech synthesis routed through PipeWire (never interrupts Orca / `speech-dispatcher`) plus ElevenLabs (including subscription usage & voice design), Azure Speech, and Google Cloud TTS, with shared Pronunciation Dictionary support.
  - **Speak into Calls & Apps**: Creates a live PipeWire virtual microphone (`Wingmate Virtual Mic`) selectable in Discord, Zoom, Meet, and other apps while monitoring locally.
- **KDE Plasma Integration**:
  - **KRunner D-Bus plugin (`org.kde.krunner1`)**: Press `Alt+Space` anywhere and type `say <text>` to speak immediately or `wm <query>` to recall Phrases and Screen words (plus actions to Hold or open Partner Display).
  - **D-Bus API (`io.github.jdreioe.wingmate.App` at `/Wingmate`)**: `Speak(text)`, `ShowWindow()`, `ToggleCallAudio()`, `SwapHeldMessage()`, `OpenPartnerDisplay()`.
  - **System Tray (`StatusNotifierItem`)**: Privacy-safe quick controls (Open Wingmate, Partner Display, Call Virtual Microphone toggle, Quit — no phrases or history exposed in the tray; opt-in hide-to-tray on close).
- **Local-First & Protected**:
  - All communication data lives in `~/.local/share/wingmate/state.json` (active draft in lightweight `session.json`), with atomic crash-safe writes, corrupt-file quarantine, and atomic Complete Backup & Restore (`.wingmate-backup`).
  - **Known security note**: Cloud speech API keys and the PBKDF2 Editing Access PIN hash are stored locally in an owner-only (`0600`) `secrets.json` file (excluded from backups); KWallet / Freedesktop Secret Service integration via QtKeychain is planned for a future release.

## Save Audio

Choose **Save Audio…** in the application menu to save the active Message as a mono 24 kHz WAV. Available recordings replace synthesis for their parts. Cloud voices require confirmation before sending unrecorded text. You can continue composing or choose **Cancel Audio Export** in the menu. Cancellation discards the output, but a provider request already sent may still complete. On desktops with KDE Purpose, choose **Share…** in the confirmation to share the saved file.

## Runtime Dependencies

- `espeak-ng` — local offline system speech synthesis
- `pw-play` (PipeWire), `paplay` (PulseAudio/PipeWire-Pulse), or `ffplay` — audio playback
- `pactl` (PipeWire-Pulse) — optional, for the **Wingmate Virtual Mic** call audio bridge
- `ffmpeg` — required for Save Audio and optional for playing MP3 cloud audio into PipeWire
- KDE Purpose QML module (`org.kde.purpose`) — optional desktop sharing after Save Audio

## Build & Verify

```bash
bash ci_scripts/verify_linux.sh
```

Run locally after building:

```bash
./linuxApp/build/wingmate-kde
```

## Install into KDE Plasma (Launcher + KRunner + D-Bus Activation)

```bash
bash scripts/install-linux-kde.sh
```

Or click **Settings → KDE Plasma Integration → Install KRunner & Launcher** inside the app.
