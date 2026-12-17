# Wingmate for KDE Plasma (Breeze Studio)

Native **C++20 / Qt 6 / QML / Kirigami 6** Linux desktop client for Wingmate, statically linked to Wingmate's shared Kotlin Multiplatform core (`libwingmate_core.a`) — zero JVM at runtime.

User guide: [Wingmate for KDE Plasma](../docs/MANUAL-qt.md).

## Features

- **Breeze Studio adaptive KDE UI**: Uses Qt Quick Controls `org.kde.desktop` (Breeze), Kirigami 6, and Kirigami Addons `FormCard` so it inherits your Plasma theme, color scheme, icons, and accessibility preferences.
- **Simple by default, powerful when needed**:
  - Clean Message bar, live local Predictions, Held message & swap, and Typing Screen (All Phrases, Categories, History, experimental Likely next).
  - The Typing **Action strip** below the Phrases inserts timed pauses and offers the current voice's controls: Azure emphasis and read-as wrapping, or ElevenLabs expression tags. Insertions go at the cursor or before the selection, wrapping applies to the selection, and the offline voice never reads markup aloud. Hold and Language stay in the Message bar.
  - In **Typing → Edit**, select a Category and use the arrows to reorder it. Open a Phrase's context menu to move it earlier or later in All Phrases or within the selected Category. Both views share one saved order.
  - **Undo a deleted Phrase** from the bar above the Phrase grid. It stays until Undo, Dismiss or the next deletion and restores the latest deleted Phrase with its id, place, hidden state, vocalization, photo and recording. If its Category was deleted meanwhile, it returns uncategorized. A failed restore offers Retry. Undo lasts until Wingmate quits, needs Editing access like any other edit, and never changes the active or Held message.
  - In **Screens → Edit**, the Button inspector lists the Button's actions in run order. Add insertion text (spaces kept), space, backspace, clear, speak, starting page or prediction actions, and move or remove them with buttons. Unrecognized imported actions stay in place and are marked instead of run.
  - **Hide Phrase** keeps a Phrase editable while excluding it from the communication grid, switch scanning, and KRunner Phrase results. Spoken History remains separate.
  - **Personal recordings** in the Phrase editor and Button inspector use the default microphone for up to 60 seconds. Stop and preview locally, then Save the Phrase or choose Save recording for a Button. Closing the editor discards unsaved takes. A saved recording travels with its Message part, complete backup and (for Buttons) OBZ export. Removing a recording detaches it from the item. Existing copies stay private on disk so other items, Messages and History can still play them.
  - **Choose Photo** in the Phrase editor or Button inspector accepts local JPEG, PNG, and WebP images up to 32 MB and 64 megapixels. Wingmate saves a private PNG up to 512 pixels on its longest side, strips photo metadata and includes the copy in complete backups.
  - Single-header workspace switcher (Typing / Screens) + Focus Mode (`F11` or `Ctrl+Shift+F`, `Esc` to exit).
  - Full Screens workspace with spanning OBF grids, Blank, QWERTY, Alphabetical and Calculator Screen templates, Starter Vocabularies (preview & install), OBF/OBZ/Gridset import & export, Prepared Speech import, Word Finder (`Ctrl+F`), printable PDF export, and a right-hand Kirigami Button & Page Inspector (with non-drag Move & Span controls) revealed only in Edit Mode.
  - In **Screens → Edit**, choose a Button’s shape, border color and optional speech language (for example, `da-DK`). Select Rounded or reset the color or language independently. The whole Cell or span stays selectable. Immediate speech and Message parts prefer a matching voice from the current engine, then a voice for the same base language, then the active voice.
  - Partner Display pop-out window (`Ctrl+Shift+D`) with full-screen and 180° flip.
  - **Hold to Select** for direct presses on Phrases and Screen Buttons (with progress; releasing early or sliding off cancels) and **Ignore Repeated Selections** for rapid repeats of the same target, both in Settings → Accessibility and shared with mobile.
  - Full Dwell-to-Select (with tremor rearm latch and dwell-accessible dialogs) and 2-level Row/Group → Item switch scanning (`Space`/`Return`/`F8` to select, `F9` to step, optional local-speaker-only auditory scanning).
  - **Settings → Accessibility → Button Previews** is off by default. Choose a local output or dedicated headphones to hear a Button or Phrase after hovering or touching it for 250 ms. Leave the tile to cancel. Selection and auditory switch scanning keep their own behavior. Previews use local speech, even when Messages use a cloud voice.
  - **Select key and Rest mode** (Settings → Accessibility → Select & Rest Keys): the Select key activates the item under the pointer or with keyboard focus (Space and Enter still type in text fields; switch scanning keeps the key while it runs). The Rest key, the toolbar **Rest** button or the Focus Mode **Rest** button pause dwell, Select and scanning; a banner shows the paused state. Resume with **Resume**, the Rest key, or by holding Select for two seconds.
- **Speech & PipeWire Call Audio**:
  - Local offline `espeak-ng` speech synthesis routed through PipeWire (never interrupts Orca / `speech-dispatcher`) plus ElevenLabs (including subscription usage & voice design), Azure Speech, and Google Cloud TTS, with shared Pronunciation Dictionary support.
  - **Speak into Calls & Apps**: Creates a live PipeWire virtual microphone (`Wingmate Virtual Mic`) selectable in Discord, Zoom, Meet, and other apps while monitoring locally.
- **KDE Plasma Integration**:
  - **KRunner D-Bus plugin (`org.kde.krunner1`)**: Press `Alt+Space` anywhere and type `say <text>` to speak immediately or `wm <query>` to recall Phrases and Screen words (plus actions to Hold or open Partner Display).
  - **D-Bus API (`io.github.jdreioe.wingmate.App` at `/Wingmate`)**: `Speak(text)`, `ShowWindow()`, `ToggleCallAudio()`, `SwapHeldMessage()`, `OpenPartnerDisplay()`.
  - **System Tray (`StatusNotifierItem`)**: Privacy-safe quick controls (Open Wingmate, Partner Display, Call Virtual Microphone toggle, Quit — no phrases or history exposed in the tray; opt-in hide-to-tray on close).
- **Local-First & Protected**:
  - All communication data lives in `~/.local/share/wingmate/state.json` (active draft in lightweight `session.json`), with atomic crash-safe writes, corrupt-file quarantine, and atomic Complete Backup & Restore (`.wingmate-backup`).
  - **Usage record** (Settings → Privacy) is off by default and independent of Spoken History. Before it turns on, Wingmate explains what it stores. Once on, it appends one OBL-style JSON line per selected Phrase, Screen Button that composes or speaks, and spoken Message (time and exact words) to `~/.local/share/wingmate/usage-log/usage_log.obl`. Previews, Message part replays, voice tests, speech started from KRunner or D-Bus, and navigation or action Buttons are not recorded. Turning it off stops recording at once. The record is never sent and stays out of backups, OBZ exports and synced folders, and restoring a backup keeps this computer's choice. Settings shows the event count, opens the folder and deletes the record after confirmation. If a write fails, communication continues and a content-free error appears.
  - **Known security note**: Cloud speech API keys and the PBKDF2 Editing Access PIN hash are stored locally in an owner-only (`0600`) `secrets.json` file (excluded from backups); KWallet / Freedesktop Secret Service integration via QtKeychain is planned for a future release.

## Save Audio

Choose **Save Audio…** in the application menu to save the active Message as a mono 24 kHz WAV. Available recordings replace synthesis for their parts. Cloud voices require confirmation before sending unrecorded text. You can continue composing or choose **Cancel Audio Export** in the menu. Cancellation discards the output, but a provider request already sent may still complete. On desktops with KDE Purpose, choose **Share…** in the confirmation to share the saved file.

## Linked folder sync

In **Settings → Sync, Backup & Restore**, choose **Connect Folder** and select a local folder or one already synced by the OS. Choose the parent of the `Wingmate` subfolder on both devices. Everyone with access can read the vocabulary and media in all user Screens. Only portable OBZ packages (up to 50 MiB each) are exchanged. The Screen name travels inside the package, so renaming it leaves the filename stable.

Wingmate checks on startup, window activation and every 45 seconds in Screens. It waits 1.5 seconds after edits, pauses during editing and defers incoming changes to the open Screen until you close it. Check Settings for errors and use **Sync Now** to retry. Missing or incomplete files are left alone. Publishing requires Linux `renameat2` support for atomic creation and exchange on the chosen filesystem.

Connecting and disconnecting require Editing access. Disconnect keeps local and shared copies and remembers the last folder's sync baselines locally for reconnection. Connecting a different folder starts a new exchange of all user Screens. Restoring a backup clears the link. Concurrent edits stop sync for the affected Screen and preserve both copies.

In **Settings → Sync, Backup & Restore**, close the affected Screen and choose **Resolve conflict** with Editing access. Cancel leaves sync paused, even across restarts. Replace Local discards unsent edits but preserves the local lock. Overwrite Shared replaces the other edits for everyone and requires write access. Save Shared Copy keeps the local edits pending and creates a separate Screen. The next sync can publish both Screens.

If either version changes during review, choose again. If storage is unavailable, restore access and use **Sync Now** to retry. Cloud sign-in is tracked separately in #483.

## Desktop build dependencies

Both targets share the same controller, Kotlin C API, Typing, Screens and Message QML. Use CMake 3.22+, C++20 and matching builds of these libraries.

- Qt 6 Core, Gui, Qml, Quick, QuickControls2, Widgets, Svg and PrintSupport. Deploy Qt Quick Controls, Layouts and Dialogs. Qt Test is only required with `BUILD_TESTING=ON`.
- KF6 I18n and I18nQml, gettext tools for translations, Kirigami 6 and Kirigami Addons (formcard, settings, components and delegates). Deploy the QML plugins and an icon theme such as Breeze on both systems.
- Linux additionally uses ECM, Qt DBus and the `org.kde.desktop` controls style for Plasma. The Linux Kotlin/Native archive links curl, zlib, threads, resolv, dl and m.
- Windows uses Qt's default controls style. CMake excludes the Plasma launcher, tray, D-Bus, KRunner, Wayland activation and Linux audio backend. No Linux system libraries or KDE desktop session are required. The Windows Kotlin bridge is tracked in #491 and Windows speech in #492. Until a playback backend is present, selections compose text and speech and call controls stay hidden.

With the Windows Qt and KF6 development packages on `CMAKE_PREFIX_PATH`, configure from the repository root and compile the Qt library independently of the bridge.

```powershell
cmake -S linuxApp -B build/windows -G Ninja -DCMAKE_BUILD_TYPE=Debug
cmake --build build/windows --target wingmate_kde_lib --parallel 2
```

Linking the executable and running CTest require a Windows library exporting the functions in `src/wingmate_core_capi.h`. The default path is `linuxApp/bindings/build/bin/mingwX64/debugStatic/libwingmate_core.a`. Set `-DWINGMATE_CORE_LIB=<absolute-path>` to use another compatible archive or import library. The Windows package must supply the QML imports at runtime. ECM checks those imports at configure time on Plasma only.

To exercise the shared UI without Plasma or audio on a Linux host, first build the Linux core as below, then use a separate build directory.

```bash
cmake -S linuxApp -B linuxApp/build/portable -G Ninja -DWINGMATE_LINUX_INTEGRATIONS=OFF
cmake --build linuxApp/build/portable --parallel 2
QT_QPA_PLATFORM=offscreen ctest --test-dir linuxApp/build/portable
```

## Linux runtime dependencies

- `espeak-ng` — local offline system speech synthesis
- `pw-play` (PipeWire), `paplay` (PulseAudio/PipeWire-Pulse), or `ffplay` — audio playback
- `pactl` (PipeWire-Pulse) — for microphone selection, the optional **Wingmate Virtual Mic** call audio bridge, and Button Previews
- `pw-record` and `pw-play` (PipeWire) — for personal recording and local preview
- Button Previews also require a PipeWire session manager that honors explicit targets and disables fallback and reconnection (tested with WirePlumber). Choose an independent ALSA or Bluetooth output. Shared speaker/headphone ports are excluded because unplugging can redirect audio within the same device. If the selected device disappears, reconnect it or choose another output in Accessibility. Interrupted cues never replay.
- `ffmpeg` — required for Save Audio, and for playing MP3 cloud audio into PipeWire when `ffplay` is not preferred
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
