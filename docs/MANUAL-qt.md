# Wingmate for KDE Plasma

This is the user guide for **Wingmate for KDE Plasma** (`wingmate-kde` 1.12.0), the Qt desktop app in `linuxApp/`. It is for the person who communicates with Wingmate and for family, supporters, teachers, and therapists who set it up.

The guide matches the app on the `t3/linux-desktop-kde-app` branch: QML labels, the Danish catalog `linuxApp/po/da/wingmate-kde.po`, and the C++/Kotlin behavior behind those labels. It does not describe the Android or iOS apps. Those guides are [MANUAL-android.md](MANUAL-android.md) and [MANUAL-ios.md](MANUAL-ios.md).

Danish names are shown in parentheses the first time a label is used, and only when that exact English string is in the Danish catalog. Labels with no parenthesis are not in that catalog yet, so a Danish interface still shows the English text. The catalog is behind some newer screens, especially sync, Screen settings, recordings, and several accessibility controls.

## Contents

- [About this version](#about-this-version)
- [Install and first start](#install-and-first-start)
- [Getting around](#getting-around)
- [The Message bar](#the-message-bar)
- [Typing](#typing)
- [Screens](#screens)
- [Editing Screens and Buttons](#editing-screens-and-buttons)
- [Speech and voices](#speech-and-voices)
- [Accessibility](#accessibility)
- [Editing Access PIN](#editing-access-pin)
- [Partner Display](#partner-display)
- [Import, export and starter vocabularies](#import-export-and-starter-vocabularies)
- [Backup, restore and folder sync](#backup-restore-and-folder-sync)
- [KDE Plasma integration](#kde-plasma-integration)
- [Keyboard shortcuts, settings reference, and where data is stored](#keyboard-shortcuts-settings-reference-and-where-data-is-stored)
- [Troubleshooting and current limitations](#troubleshooting-and-current-limitations)

## About this version

Wingmate is a local-first augmentative and alternative communication (AAC) app. This desktop edition is a native **C++20 / Qt 6 / QML / Kirigami 6** client. On KDE Plasma it uses the Breeze style (`org.kde.desktop`) and Kirigami Addons, so it follows the Plasma theme, colors, icons, and accessibility settings. It is statically linked to Wingmate's shared Kotlin core. There is no JVM at runtime.

The window title is **Wingmate** (the same word in Danish). **About Wingmate** (Om Wingmate) and **About KDE** (Om KDE) are pages inside **Configure Wingmate** (Indstil Wingmate). The about page names the app `wingmate-kde`, version 1.12.0, and credits ARASAAC pictographic symbols under CC BY-NC-SA 3.0.

Two workspaces share one Message bar:

- **Typing** (Skrivning) is free text, word predictions, saved Phrases, categories, spoken history, and an optional Likely next page.
- **Screens** (Skærme) are symbol boards made of Pages and Buttons. They can be imported and exported as OBF, OBZ, and Grid 3 gridset packages.

Phrases, Screens, history, and settings stay on this computer. Cloud voices, symbol search, and starter-vocabulary downloads use the network only when you turn them on or ask for them.

### Windows

The same `linuxApp/` tree can be configured on Windows, but that build is not the Plasma app. CMake turns off the Plasma launcher, system tray, D-Bus, KRunner, Wayland activation, and the Linux audio backend. Windows uses Qt's default controls style. The Windows Kotlin bridge and Windows speech playback are not in this tree yet. Until a playback backend exists, selections only compose text, and speech and call controls stay hidden. There is no Wingmate virtual microphone on Windows in this version.

The older Rust desktop client, including its gaze work, is not this app. It remains at the `desktop-archive` tag.

## Install and first start

### What the Linux app needs

Build tools: CMake 3.22 or newer, a C++20 compiler, Ninja, and the JDK/Gradle setup the repository already uses for Kotlin/Native.

Qt 6 modules: Core, Gui, Qml, Quick, QuickControls2, Widgets, Svg, and PrintSupport, plus the Qt Quick Controls, Layouts, and Dialogs plugins. Qt Test is only needed when tests are enabled.

KDE Frameworks 6: I18n and I18nQml, gettext, Extra CMake Modules, Kirigami 6, and Kirigami Addons (formcard, settings, components, and delegates). Deploy an icon theme such as Breeze. The Linux build also needs Qt DBus, curl, zlib, and the usual system math and thread libraries that the Kotlin/Native archive links.

To speak and record on Linux:

- `espeak-ng` for offline system speech. The engine can fall back to `espeak` if `espeak-ng` is not on `PATH`.
- `pw-play` (PipeWire), `paplay` (PulseAudio or PipeWire-Pulse), or `ffplay` for playback.
- `pactl` for microphone choice, the optional **Wingmate Virtual Mic**, and Button Previews.
- `pw-record` and `pw-play` for personal recordings and local preview.
- `ffmpeg` is optional, for playing MP3 cloud audio into PipeWire when `ffplay` is not preferred.

Button Previews need a PipeWire session that can send audio to an explicit target. The in-app warning if that fails is **Previews paused. Check PipeWire and pactl, then refresh outputs in Accessibility.** Shared speaker and headphone ports are excluded. If the chosen output disappears, the warning is **Previews paused. Reconnect your output or choose another in Accessibility.**

### Build, run, and install

From the repository root:

```bash
bash ci_scripts/verify_linux.sh
./linuxApp/build/wingmate-kde
```

`verify_linux.sh` checks the module graph, tests and links the Kotlin/Native core, lints QML, configures `linuxApp/build` with CMake and Ninja, and runs the headless Qt tests. The binary is `linuxApp/build/wingmate-kde`.

To install a release build into the user account, including the launcher, KRunner plugin, and D-Bus activation service:

```bash
bash scripts/install-linux-kde.sh
```

That script installs the binary as `~/.local/bin/wingmate-kde` and writes the desktop entry, icon, KRunner plugin, and D-Bus service under `${XDG_DATA_HOME:-~/.local/share}`. You can do the same integration later from **Settings → Desktop Integration → Install KRunner & Launcher** (Installér KRunner og programstarter). See [KDE Plasma integration](#kde-plasma-integration).

Useful command-line options:

| Option | What it does |
| --- | --- |
| `--background` | Start hidden, for KRunner and D-Bus activation. |
| `--data-dir <path>` | Use this folder instead of the default data directory. |
| `--help`, `--version` | Show help or `wingmate-kde` 1.12.0. |

A portable Linux build without Plasma services or the Linux audio backend is `cmake -S linuxApp -B linuxApp/build/portable -G Ninja -DWINGMATE_LINUX_INTEGRATIONS=OFF`. That target is for tests and for sharing the QML with the Windows build. It is not the full Plasma app.

### Welcome guide

The first time the window is shown, **Welcome to Wingmate** (Velkommen til Wingmate) opens. It cannot be dismissed by clicking outside it. The heading is **Simple by default, powerful when needed.** (Enkel som standard, stærk når det kræves.) The text explains that Phrases, Screens, and history stay on this computer.

- **Test Voice** (Test stemme) speaks “Welcome to Wingmate.” It is hidden when speech is unavailable.
- On Plasma, if KRunner is not installed yet, an unchecked box offers **Also install the KDE KRunner plugin** (Installér også KDE KRunner-udvidelsen). The label mentions Alt+Space and typing `say hello`.
- **Skip** (Spring over) closes the guide without installing KRunner.
- **Start Communicating** (Start kommunikation) closes the guide and, if the box is checked, installs the KRunner plugin.

You can open the guide again from **Configure Wingmate → Desktop Integration → Re-open Welcome Guide** (Åbn velkomstguide igen).

After the welcome guide is finished, Wingmate applies **Open at startup** once per launch. The choices are **Typing** or **Screens**. If Screens is selected, **Screen to open** can be **Screen library** or a named Screen. Typing Screens are not offered. If the saved Screen is gone, a notice says **The Screen chosen for startup is no longer available.** The **Change** action opens Desktop Integration. These startup labels are not in the Danish catalog yet.

## Getting around

The title bar is a workspace switcher: **Typing** (Skrivning) and **Screens** (Skærme). **Ctrl+1** opens Typing. **Ctrl+2** opens the Screens library. Each page then adds its own toolbar actions. A back button appears when you have opened a Screen from the library.

The **Menu** (Menu) button is the application menu. Its entries are:

- **Partner Display** (Partnervisning), a check mark
- **Enable Call Virtual Mic** (Aktivér virtuel opkaldsmikrofon) or **Disable Call Virtual Mic** (Deaktivér virtuel opkaldsmikrofon), only when call audio is available
- **Focus Mode (Full Screen)** (Fokustilstand (Fuld skærm))
- **Editing Access Lock…** (Redigeringslås…)
- **Configure Wingmate…** (Indstil Wingmate…)
- **About Wingmate** (Om Wingmate)
- **Quit** (Afslut)

**Ctrl+,** and **Ctrl+Shift+,** open settings. If speech is available they open **Speech** (Tale). If it is not, they open **Display** (Visning).

Settings are grouped as:

| Category | Pages |
| --- | --- |
| **Communication** (Kommunikation) | **Speech** (Tale), **Display** (Visning), **Pronunciation** (Udtale). Speech and Pronunciation are hidden when speech is unavailable. |
| **Access & Data** (Adgang og data) | **Accessibility** (Tilgængelighed), **Sync, Backup & Restore**, **Privacy** (Privatliv) |
| **Desktop** (Skrivebord) | **Desktop Integration** (Skrivebordsintegration) |
| **About** (Om) | **About Wingmate** (Om Wingmate), **About KDE** (Om KDE) |

**Sync, Backup & Restore** is not in the Danish catalog yet.

Less common page actions sit in that page's extra-actions menu: search, categories, import details, and Screen editing commands. The sections below name them.

### Focus Mode

**Focus Mode (Full Screen)** (Fokustilstand (Fuld skærm)), **F11**, or **Ctrl+Shift+F** makes the window full screen and hides the normal toolbar. A thin bar remains with the page title, **Rest** or **Resume** (Genoptag), **Exit Focus Mode** (Afslut fokustilstand), and **Screens** (Skærme) when you can go back. If the virtual microphone is on, the bar also shows **Call Mic Active** (Opkaldsmikrofon aktiv), which can turn it off or open speech settings.

Wingmate announces **Focus mode active — press Esc or F11 to restore** (Fokustilstand aktiv — tryk Esc eller F11 for at gendanne). **Esc** leaves Focus Mode unless a dialog or the settings window is open, a page search field is open, or switch scanning is inside a group. Leaving Focus Mode returns the window to the normal or maximized state it had before. Add Phrase, Edit, and New Screen are hidden in Focus Mode. Word Finder stays available on an open Screen, including a **Word Finder** (Ordfinder) button on the Screen navigation row.

### Rest

**Rest** pauses dwell and the Select key so you can look around. **Resume** (Genoptag) continues. The toolbar button, the Focus Mode button, and the optional Rest key all do this. A banner says dwell and Select are paused, and **Resume** (Genoptag) stays available for dwell. You can also press the Rest key again, or hold the Select key for two seconds. A progress bar is labeled **Keep holding to resume**. While resting, Wingmate announces **Resting: dwell and Select are paused** and, when you continue, **Input resumed**. The word **Rest** itself is not in the Danish catalog; **Resume** is.

Communication is not blocked by Rest or by the Editing Access PIN. Rest only pauses selection methods.

## The Message bar

The Message bar sits at the top of Typing and, unless a Screen hides it, at the top of a Screen. The composer placeholder is **Type a message, or select phrases and buttons…** (Skriv en besked, eller vælg fraser og knapper…). Its accessible name is **Message composer** (Beskedfelt).

**Enter** speaks the message when speech is available and the Speak control is on the bar. **Shift+Enter** inserts a new line. **Ctrl+Enter** does the same speak action from anywhere on the page, as long as no dialog or settings window is open.

Typing always shows these controls, from left to right after the composer: **Back** (Tilbage), **Clear** (Ryd) or **Undo** (Fortryd), **Hold** (Hold) or **Swap** (Byt), **Pause** (Pause) or **Resume** (Genoptag), and **Speak** (Tal). **Back** and **Pause** are icon buttons. **Back**'s accessible name is **Remove last part** (Fjern sidste del). Pause is enabled only while speech is playing or paused.

On a Screen the controls are chosen per Screen. Until a Screen sets its own list, the bar shows **Speak** (Tal) when **Show Speak Button in Screen Message Bar** (Vis Oplæs-knap i Skærmens beskedlinje) is on, and no controls when that setting is off. The Screen editor can choose up to four of **Speak**, **Hold**, **Delete Last**, and **Clear**, in any order. Pause is not one of those Screen controls. See [Message bar controls](#message-bar-controls).

What the buttons do:

| Control | Action |
| --- | --- |
| **Speak** (Tal) | Speaks the message with the selected voice. The tooltip names the voice and **Ctrl+Enter**. While audio is being prepared the button is **Cancel…** (Annullér…). While speaking it is **Stop** (Stop). It is disabled when the message is empty and nothing is playing. |
| **Back** (Tilbage) | Removes the last part of the message. |
| **Clear** (Ryd) | Clears the message (**Ctrl+L**). For 12 seconds the button becomes **Undo** (Fortryd) and restores that text. A notice also offers **Undo** (Fortryd) and says **Message cleared** (Besked ryddet). |
| **Hold** (Hold) | Sets the current message aside (**Ctrl+H**). The banner is **Held message: "…"** (Besked på hold: "…"). Only one message can be held. |
| **Swap** (Byt) | Shown instead of Hold when a message is already held. Swaps the composer and the held message (**Ctrl+H**). The banner has its own **Swap** (Byt) button. |
| **Pause** / **Resume** (Genoptag) | Pauses or resumes playback. This is not Rest mode. |

If more than one part is in the message, each part is a chip. Activating a chip replays that part (**Replay this part** / Afspil denne del igen). Chips are shown only when speech is available.

Word predictions appear as buttons under the composer when the core has suggestions. Activating one inserts that word.

If a secondary language is set in Display, a button with that language code sits beside the composer. Its tooltip is **Mark selected text in secondary language** (Markér markeret tekst på sekundært sprog). With a selection, it tags that range. With no selection, it tags the whole message. In Typing, switch scanning reaches it first in the Message Bar group.

Notices on the bar:

- **Cloud voice unavailable — spoke using the system voice instead.**
- **Speech playback failed. Your message was kept.** (Afspilning af tale mislykkedes. Din besked blev beholdt.)
- **Your message could not be saved locally.** (Din besked kunne ikke gemmes lokalt.) **Retry** (Prøv igen) tries the save again.
- **A communication error occurred.** (Der opstod en kommunikationsfejl.)

**Dismiss** (Afvis) closes the notice. The cloud-voice sentence above is the current text. An older Danish translation mentions “Linux-systemstemmen” and does not match this string, so the Danish interface shows the English sentence.

## Typing

Open **Typing** (Skrivning) from the switcher or with **Ctrl+1**. The composer is focused unless switch scanning is on.

Under the Message bar, a row of chips selects what the grid shows:

- **All Phrases** (Alle fraser)
- One chip per category you create
- **History** (Historik), when **Show Spoken History Page** (Vis siden Oplæst historik) is on, which is the default
- **Likely next** (Sandsynligvis næste), only when History is on and **Experimental Likely Next Page** (Eksperimentel side for Sandsynlige næste) is on

**Ctrl+F** or **Search Phrases** (Søg i fraser) opens **Filter phrases…** (Filtrer fraser…). **Close search** (Luk søgning) hides it. **Esc** closes the filter before it will exit Focus Mode. The filter matches the Phrase text.

Click a Phrase to activate it. With speech available, the tile's context menu calls this **Speak or Insert** (Tal eller indsæt). The Menu key on a highlighted Phrase opens that menu. What “speak or insert” does follows **Speech Policy** (Talepolitik): **Speak Immediately** (Tal med det samme) or **Compose Until Speak** (Skriv færdig før tale). Without speech, the menu item is **Insert**.

Empty states:

- **No saved phrases here yet** (Ingen gemte fraser her endnu), with **Add Phrase** (Tilføj frase)
- **No matching phrases** (Ingen matchende fraser)
- **No spoken history yet** (Ingen talehistorik endnu)
- **Speak a few messages to see likely next suggestions** (Oplæs nogle beskeder for at se forslag til sandsynlige næste)

History and Likely next are read-only. You can activate their tiles. You cannot edit, reorder, or delete them as Phrases. **Clear Spoken History…** (Ryd talehistorik…) appears in the extra-actions menu only while History is selected and it is not empty. Confirming says **This removes all locally stored spoken history entries.** The same clear action is in **Privacy**.

Likely next ranks messages often spoken after the last spoken message. It is computed on this computer from history that is still visible, and the page shows up to eight suggestions. It is off until you enable it. Turning off History hides both chips.

### Phrases and categories

**Add Phrase** (Tilføj frase) opens **Add Phrase** (Tilføj frase). The same dialog is **Edit Phrase** (Rediger frase) later. Fields:

- **Phrase text** (Sætningstekst). The hint is **What appears on the tile and gets spoken** (Det der vises på feltet og læses op). Empty text is refused: **Please enter phrase text** (Indtast venligst sætningstekst).
- **Spoken override (optional)** (Oplæst tekst (valgfrit)). Empty means the display text is spoken.
- **Category** (Kategori), or **All Phrases (none)** (Alle sætninger (ingen)).
- **Choose Symbol…** (Vælg symbol…) or **Change Symbol…** (Skift symbol…), then **Remove symbol** (Fjern symbol). Symbol search is described under Screens.
- **Hide Phrase** (Skjul frase). A hidden Phrase stays editable but leaves the communication grid, switch scanning, and KRunner Phrase results. On Plasma the description says it is also excluded from KRunner. Spoken History is separate and is not hidden by this switch.
- **AAC Color Presets** (ASK-farveforvalg): **Default** (Standard), **Pronoun** (Stedord), **Verb** (Udsagnsord), **Noun** (Navneord), **Adjective** (Tillægsord), **Social** (Social), **Preposition** (Forholdsord).
- **Custom Tile Color** (Brugerdefineret feltfarve).
- A photo and a personal recording. See below.
- **Cancel** (Annullér) and **Save** (Gem).

The Phrase context menu also has **Edit Phrase…** (Rediger frase…), **Move Earlier** (Flyt frem), **Move Later** (Flyt tilbage), and **Delete Phrase…** (Slet frase…). Move is available in All Phrases and inside a category, and it is hidden while a filter is active or on History and Likely next. All Phrases and a category share one saved order. Deleting asks **Remove "…" from your saved phrases?**

**Edit** (Rediger) turns on phrase editing and becomes **Done Editing** (Færdig med redigering). While editing, a selected category can be moved with **Move Category Earlier** (Flyt kategori frem) and **Move Category Later** (Flyt kategori tilbage). **New Category** (Ny kategori) and the menu item **New Category…** (Ny kategori…) ask for **Category name**. The dialog title is **New Category** (Ny kategori). The placeholder is **e.g. Meetings, Daily, Dining**. **Rename Category…** and **Delete Category…** appear only while editing a selected category. Deleting a category asks **Delete Category?** and explains **Phrases inside "…" will remain in All Phrases.** Those Phrases stay in All Phrases; they are not deleted.

If Editing Access is locked, Add, Edit, rename, delete, reorder, and Undo of a deleted Phrase open the PIN dialog first. History can still be spoken.

### Undo a deleted Phrase

After a delete, a bar above the grid says **Deleted "…".** **Undo** (Fortryd) restores the latest deleted Phrase, including its place, hidden state, spoken override, photo, and recording. **Dismiss** (Afvis) drops the offer. Another deletion replaces it. The offer stays until Undo, Dismiss, or quit. It is not written into the backup as a separate undo stack. If the Phrase's category was deleted in the meantime, it comes back with no category. A failed restore says **Could not restore "…". Try again.** and the button becomes **Retry** (Prøv igen). Undo does not change the active or held message.

### Photos and recordings on a Phrase

**Choose Photo…** (Vælg foto…) accepts a local JPEG, PNG, or WebP file up to 32 MB and 64 megapixels. Wingmate stores a private PNG whose longest side is at most 512 pixels and strips photo metadata. The button shows **Preparing photo…** while it works. If the file cannot be used: **Could not open this photo. Try a PNG, JPEG or WebP under 32 MB and 64 megapixels.**

The recording block uses the default microphone for up to 60 seconds. Its labels (**Record**, **Stop**, **Preview**, **Replace**, **Remove**, **Cancel recording**, **Personal recording**, **No recording**) are not in the Danish catalog yet. While the microphone is open the text is **Microphone on — recording (up to 60 seconds)**. Stop, then preview locally. For a Phrase, the take is kept when you **Save** (Gem) the Phrase. Closing the editor discards an unsaved take. **Remove** detaches the recording from this Phrase the next time you save. The audio file can remain on disk so a message, another item, or history that already uses that take can still play it. A failed take says **Recording failed. Check microphone access, the input device and PipeWire.** A failed preview says **Could not preview this recording.**

### Display options that affect Typing

In **Display** (Visning):

- **Text Size** (Tekststørrelse), 75% to 200%, default 100%
- **Button Size** (Knapstørrelse), 75% to 150%, default 100%
- **Typing Grid Columns** (Kolonner i skrivegitter), 2 to 6, default 4
- **Show Labels** (Vis etiketter), **Show Symbols** (Vis symboler), **Place Labels Above Symbols** (Placer etiketter over symboler)
- **High Contrast Mode** (Høj kontrast-tilstand)
- **Word-Type Color Scheme** (Farveskema for ordklasser): **None** (Ingen) or **Fitzgerald Key** (Fitzgerald-nøgle)

Fitzgerald Key tints a tile by word type when the tile has no color of its own. See [docs/word-type-colors.md](word-type-colors.md). Explicit colors win.

## Screens

**Screens** (Skærme), or **Ctrl+2**, opens the library. Each card shows the Screen name and a page count: **1 page** (1 side) or **%1 pages** (%1 sider). A locked Screen uses **1 page · Locked** (1 side · Låst) or **%1 pages · Locked** (%1 sider · Låst). A sync conflict adds **Sync conflict. Both copies kept.**

**Open** (Åbn) shows the Screen. The navigation row under the Message bar can include:

- **All Screens** (Alle Skærme), back to the library
- **Starting Page** (Startside), when there is more than one Page, or while editing
- **Previous Page** (Forrige side), when you have opened a linked Page
- **Stay Here** (Bliv her) / **Staying Here** (Bliver her), only when a selection would otherwise leave this Page. On means **On: selections keep this Page until you leave it**. Off means **Off: selections return as usual**. This lasts for the visit. It is not the saved return setting.
- The current Page name
- While **Dwell-to-Select** (Dvæl for at vælge) is on, icon buttons for **Partner Display** (Partnervisning) and, when call audio exists, the virtual microphone

**Word Finder** (Ordfinder), or **Ctrl+F**, searches Buttons in this Screen. The field placeholder is **Find any word or button in this Screen…**. Results show **Path: …**. Choosing a result jumps to that Button's Page. **No matching buttons** and **Search this Screen** are the empty states. **Close** (Luk) leaves it. While switch scanning is on, the finder itself can be scanned: the scan select key activates the highlighted result, and **F9** moves.

An empty Page says **This page has no buttons yet** (Denne side har endnu ingen knapper) and offers **Edit Page** (Redigér side).

Arrow keys move between cells. **Enter** activates the focused Button. Empty cells are announced as **Empty cell** (Tom celle). A Button that opens a Page is described as **Opens Page** (Åbner side).

What a Button does depends on the Screen's **When a Button is selected** setting (see editing) and on any actions stored on the Button. The app-wide default, before a Screen overrides it, is to speak and add to the message. Buttons with no action list use their label, spoken text, and Page link.

### Library actions

**New Screen…** (Ny skærm…) opens **Create New Screen** (Opret ny skærm). Choose **Blank Grid** (Tomt gitter) or **QWERTY Keyboard** (QWERTY-tastatur). **Screen name** (Skærmnavn) defaults to the typed name, or **My Screen** / **QWERTY Keyboard** (QWERTY-tastatur) if you leave it blank. A blank grid asks for **Grid rows** (Gitterrækker) and **Grid columns** (Gitterkolonner). The first Page is named **Home** (Start).

**Import** (Importer) contains **Import OBF / OBZ File…** (Importer OBF / OBZ-fil…) and **Import Prepared Speech…** (Importer forberedt tale…). **Starter Vocabularies…** (Startordforråd…) is beside Import. Details are in [Import, export and starter vocabularies](#import-export-and-starter-vocabularies).

Each Screen card's menu:

- **Open** (Åbn), including when the Screen is locked
- **Rename…** (Omdøb…), disabled while locked
- **Lock Screen** (Lås skærm) or **Unlock Screen** (Lås skærm op)
- **Duplicate Screen** (Dupliker skærm)
- **Export OBZ Package (.obz)…** (Eksportér OBZ-pakke (.obz)…)
- **Export Grid 3 Gridset (.gridset)…** (Eksportér Grid 3 Gridset (.gridset)…)
- **Export Printable PDF (.pdf)…** (Eksportér udskrivbar PDF (.pdf)…)
- **Delete Screen…** (Slet skærm…), disabled while locked. The question is **Delete Screen?** and **Permanently delete "…" and all of its pages?**

An empty library says **No Screens yet** (Ingen Skærme endnu) and **Browse Starter Vocabularies** (Gennemse startordforråd). The explanation is **Download a Starter Vocabulary with ARASAAC symbols, import an OBF/OBZ file, or create a new Screen.**

A locked Screen can be opened, copied, and exported. It cannot be renamed, deleted, or edited until **Unlock Screen** (Lås skærm op). The editor then says **This Screen is locked. Unlock it from the Screens library to edit.** Locking is separate from the Editing Access PIN. Both can be on at once. Changing the lock requires Editing access when a PIN is set.

## Editing Screens and Buttons

**Edit** (Rediger) on an open Screen unlocks editing and opens the inspector. The button becomes **Done Editing** (Færdig med redigering). Editing access and an unlocked Screen are both required. Leaving edit mode hides the inspector.

While editing, the toolbar's extra actions are:

- **Add Page…** (Tilføj side…). Dialog title **Add Page to Screen**. **Page name** (Sidenavn), placeholder **e.g. Food & Drink**, plus **Grid rows** and **Grid columns**. A blank name becomes **New Page**.
- **Rename Page…** (Omdøb side…)
- **Page Settings…** and **Screen Settings…**
- **Set as Starting Page** (Angiv som startside)
- **Delete Page…** (Slet side…). **Delete Page?** asks **Remove page "…" from this Screen?**
- **Message Bar Controls…**
- **Show Inspector** (Vis inspektør) or **Hide Inspector** (Skjul inspektør)

A Page picker appears in the navigation row while editing. In the grid, **+ Button** (+ Knap) fills an empty cell. Click a cell to select it. The inspector title is **Button (row, column)** using 1-based positions, or **Page & Button Inspector** (Side- og knapinspektør) when nothing is selected. **Hide Inspector** (Skjul inspektør) closes the panel. Button fields save as you change them: **Selected Button (auto-saves)** (Valgt knap (gemmer automatisk)).

### Inspector

With no cell selected: **No button selected** (Ingen knap valgt) and **Select any position in the grid to create, move, span, link, or style a button.**

**Page Grid** (Sidegitter) changes **Rows** (Rækker) and **Columns** (Kolonner). Shrinking asks **Shrink Grid?** (Formindsk gitter?) and **Resize Grid** (Ændr gitterstørrelse), because Buttons outside the new size are hidden.

For the selected Button:

- **Label** (Etiket), placeholder **Text shown on the button**
- **Spoken text (optional)** (Talt tekst (valgfrit)), placeholder **Override spoken pronunciation**
- Photo and recording, with the same rules as Phrases. On a Button, a new take has its own **Save recording** button. Closing without that save discards the take.
- **Choose Symbol…** (Vælg symbol…) / **Change Symbol…** (Skift symbol…) / **Remove symbol** (Fjern symbol)
- **Background Color** (Baggrundsfarve) and **Reset Background Color**
- **Word Type** (Ordtype): **(None)** ((Ingen)), **Noun** (Navneord), **Verb** (Udsagnsord), **Adjective** (Tillægsord), **Pronoun** (Stedord), **Social** (Social), **Question** (Spørgsmål), **Preposition** (Forholdsord), **Important** (Vigtigt)
- **Link to Page** (Link til side), or **(None)** ((Ingen)). A link Wingmate cannot show in the list is kept until you replace it.
- **Row Span** (Rækkespænd) and **Column Span** (Kolonnespænd)
- **Hide button in use mode** (Skjul knap i brugstilstand)
- **Move Button** (Flyt knap): left, up, down, and right. This is the non-drag move control.
- **Remove Button…** (Fjern knap…). **Remove Button?** asks **Remove the button at position (row, column)?**

### Button actions

**Actions (run in order)** lists what the Button does, top to bottom. If the list is empty the description is **No actions** and **The button uses its label and page link.** If editing is locked: **Actions are locked** and **Unlock Editing Access and the Screen to change actions.**

**Add Action…** can add:

- **Insert text…** opens **Insert Text**. The hint is **Text to add to the message. Leading and trailing spaces are kept.** The field's accessible name is **Text to insert**.
- **Insert space** (Indsæt mellemrum)
- **Backspace** (Slet tegn)
- **Clear message** (Ryd besked)
- **Speak message** (Oplæs besked)
- **Go to starting page** (Gå til startside)
- **Insert prediction**

Each row can be edited (for inserted text), moved earlier, moved later, or removed. Those row buttons are icon-only. Their names are **Edit inserted text**, **Move action earlier**, **Move action later**, and **Remove action**.

Imported actions Wingmate recognizes but does not offer in the add menu stay in the list and are marked **Imported action, kept unchanged**. They are not run. An action the parser does not recognize is **Unrecognized action**, with **Kept unchanged and not run: …**. Recognized imported kinds you may see, and that stay unchanged, include **Wrap selection**, **Open keyboard**, **Pause speech**, **Resume speech**, **Stop speech** (Stop oplæsning), **Switch language**, and **Swap held message**.

### Page settings and Screen settings

**Page Settings** and **Screen Settings** open one dialog. The title is **Page Settings** or **Screen Settings**. Neither title is in the Danish catalog yet.

A Page editor says changes apply to this Page only, and inherited choices follow the Screen. A Screen editor says changes apply to every Page that does not have its own choice, and inherited choices follow Display settings. Pages that already have their own choice keep it.

Each choice can be **Inherited** or **Set on this Page** / **Set on this Screen**. The inherited value is shown as **Same as Screen (…)** or **Same as app settings (…)**.

| Setting | Choices |
| --- | --- |
| **Button labels** | **Show**, **Hide** |
| **Button symbols** | **Show**, **Hide** |
| **Label position** | **Above the symbol**, **Below the symbol** |
| **Message bar** | **Show**, **Hide** |
| **Typing in the Message bar** | **Allowed**, **Not allowed** |
| **When a Button is selected** | **Speak and add to the message**, **Add to the message only**, **Speak only** |
| **After a selection** | **Stay on this Page**, **Go back to the previous Page**, **Go to the Starting Page** |

**Buttons need labels or symbols. Show at least one of them.** Wingmate will not save a Page with both hidden. If an imported file has both off, labels are turned back on when the Page is shown.

**Page background** is only in Page settings. It is behind the Buttons. Buttons keep their own colors. You can set **Background color**, **Remove Background Color**, **Choose Photo…** (Vælg foto…) or **Replace Photo…**, and **Remove Photo**. **Photo size** is **Fill the Page** or **Fit the whole photo**. Fill covers the Page and may crop. Fit shows the whole photo with the background color around it. If a photo cannot be loaded: **The photo for this Page can't be loaded, so the Page shows only its color.**

**Keyguard spacing** is **Cell gap (px)** (space between Buttons, at most 48) and **Outer margin (px)** (space at the edge of the Page, at most 64). The description says small windows shrink the spacing while they are small, and the saved sizes return when the window grows. Nothing is saved until you press **Save** (Gem). **Reset Page to Screen** or **Reset Screen to App Settings** marks every choice as inherited. **Cancel** (Annullér) discards the draft.

App-wide defaults for new Screens live under **Display → Screens Defaults** (Standarder for Skærme): **Show Message Bar on Screens** (Vis beskedlinje på Skærme) and **Show Speak Button in Screen Message Bar** (Vis Oplæs-knap i Skærmens beskedlinje). Both default to on. Label, symbol, and contrast defaults are the Display switches above.

### Message bar controls

**Message Bar Controls** edits one Screen. **Choose which controls appear beside the Message, in order. Switch scanning and keyboard focus follow the same order. Typing and other Screens are not affected.**

The four controls are **Speak** (Tal), **Hold** (Hold), **Delete Last**, and **Clear** (Ryd). Their descriptions:

- Speak: **Speaks the Message, or stops speech while it plays**
- Hold: **Sets the Message aside, or swaps it with the held one**
- Delete Last: **Removes the last part of the Message (shown as Back)**
- Clear: **Clears the Message, with Undo**

**Earlier**, **Later**, and **Remove** reorder the list. **Add …** puts a control back. **Remove All** leaves **No controls. The Message bar shows only the Message.** **Restore Defaults** follows the app speak setting again. Nothing is stored until **Save** (Gem).

If some Pages already have their own control list, the dialog names them: **These Pages keep their own Message bar controls: …**. A locked Screen cannot be changed: **This Screen is locked. Unlock it from the Screens library to change its Message bar controls.**

## Speech and voices

**Speech** (Tale) is hidden when the build has no speech backend. That is the current Windows build. On Linux, **Speech Engine** (Talemotor) is:

- **System (espeak-ng)** (System (espeak-ng)), local and offline
- **ElevenLabs**
- **Azure Speech**
- **Google Cloud TTS**

**Voice** lists voices for the active engine. **Refresh Voices** (Opdater stemmer) reloads them. **Test Voice** (Test stemme) speaks “Hello, this is my Wingmate voice.” A successful load announces **Loaded … voices.**

System speech is synthesized with `espeak-ng` (or `espeak`) into a short audio file and played with `pw-play`, `paplay`, or `ffplay`. The text is sent to the synthesizer on its standard input, not as a command-line argument. Playback does not go through `speech-dispatcher`, which is the channel Orca uses. If nothing can play audio, the error is **Could not play speech audio. Check that espeak-ng and pw-play/ffplay are installed.**

**Speech Rate** (Talehastighed) runs from 50% to 200% in steps of 5%. The default is 100%.

**Speech Policy** (Talepolitik):

- **Speak Immediately** (Tal med det samme) speaks a selection as you make it.
- **Compose Until Speak** (Skriv færdig før tale) adds text and waits for **Speak** (Tal).

There is no separate pitch control in Settings.

**Cloud Speech Providers** (Udbydere af cloud-tale) opens a dialog with tabs **ElevenLabs**, **Azure Speech**, and **Google Cloud** (Google Cloud). Credentials are checked before they are stored. The success text is **Connected — credentials stay private on this device and are excluded from backups.** (Forbundet — legitimationsoplysninger forbliver private på denne enhed og udelades fra sikkerhedskopier.) **Clear** (Ryd) removes that provider's credentials.

- ElevenLabs: **ElevenLabs API key** (ElevenLabs API-nøgle) and **Verify & Save** (Bekræft og gem). When connected, usage can show **Usage: … / … credits (~… min left)**. **Design a Custom Voice** (Design en brugerdefineret stemme) takes **Describe voice (e.g. warm calm conversational pace)**, then **Generate Previews** (Generér forhåndsvisninger), **Play #…**, a **Voice name**, and **Save** (Gem). An empty name is saved as **Custom Voice**.
- Azure: endpoint, for example `https://westeurope.api.cognitive.microsoft.com/`, and **Azure Speech subscription key**, then **Save & Load Voices**.
- Google Cloud: **Google Cloud Text-to-Speech API key** and **Verify & Save** (Bekræft og gem).

Failed checks use the provider's own message, for example **ElevenLabs rejected this API key**, **Azure Speech rejected these credentials**, or **Google Cloud rejected this API key**. If a cloud voice cannot be reached at speak time, Wingmate speaks with the system voice and shows the notice in the Message bar.

**Backup Voice** (Reservestemme) appears while a cloud engine is selected. Choose which system voice takes over for your primary language and your secondary language, and use **Test backup voice for …** (Test reservestemme til …) to hear it. **System default** (Systemets standard) leaves the choice to the system. A chosen voice that has been uninstalled counts as **System default**.

While a cloud engine is selected, Privacy shows **A cloud speech engine is currently active. Spoken text is sent to your configured speech provider for audio synthesis.**

### Pronunciation

**Pronunciation** (Udtale), also linked as **Pronunciation Dictionary** (Udtaleordbog) from Speech, applies to system, Azure, Google Cloud, and ElevenLabs voices. The heading is **Customize how words sound** (Tilpas hvordan ord lyder). The description is **Applies across System, Azure Speech, Google Cloud, and ElevenLabs voices.** (Gælder på tværs af System-, Azure Speech-, Google Cloud- og ElevenLabs-stemmer.)

Add a rule with **Word (e.g. KDE)** (Ord (f.eks. KDE)) and **Sounds like (e.g. Kay Dee Ee)** (Lyder som (f.eks. Kå De E)). The type is **Spoken as (plain text)** (Udtales som (almindelig tekst)) or **Phonetic (IPA)** (Fonetisk (IPA)). **Test** (Test) previews it. **Add Rule** (Tilføj regel) saves it. Each saved rule can **Preview pronunciation** (Forhåndsafspil udtale) or **Remove rule** (Fjern regel). An empty list says **No pronunciation rules yet** (Ingen udtaleregler endnu) and **Add a word above to override how Wingmate pronounces it.** (Tilføj et ord ovenfor for at tilsidesætte, hvordan Wingmate udtaler det.)

### Calls and the virtual microphone

On Linux, **Speak into Calls & Apps (PipeWire)** creates a source other programs can select. The switch is **Enable Wingmate Virtual Microphone** (Aktivér Wingmate Virtuel Mikrofon). The status line tells you the state:

- **Off — speaking to default speakers**
- **Active (Wingmate speech only) — select "Wingmate Virtual Mic" in Discord, Zoom, Meet, or calls**
- **Active (Wingmate + …)** when your microphone is mixed in, naming that microphone
- **Unavailable — PipeWire / PulseAudio control tool (pactl) not found**

**Include my real microphone** (Medtag min rigtige mikrofon) mixes the chosen **Physical Microphone** (Fysisk mikrofon) with Wingmate speech. The default entry is **Default system microphone** (Systemets standardmikrofon). The mix is intended to avoid sending Wingmate's own speaker output back into the call. Button Preview cues and auditory scanning stay on the local speakers. They are not sent to the virtual microphone.

The same switch is in the application menu, on **Call Mic Active** (Opkaldsmikrofon aktiv) while it is on, and in the system tray. Turning it off from the active-mic menu is **Turn Off Call Virtual Mic** (Sluk virtuel opkaldsmikrofon). **Speech & Call Audio Settings…** (Indstillinger for tale og opkaldslyd…) opens Speech settings.

**Call Introduction Details** (Detaljer til opkaldsintroduktion) stores **Your name** (Dit navn), described as **Optional name used for call introductions**.

## Accessibility

**Accessibility** (Tilgængelighed) holds timing, previews, keys, switch scanning, and a shortcut to the Editing Access PIN.

### Selection timing

**Dwell-to-Select** (Dvæl for at vælge) activates a Phrase, Button, or other dwell target after the pointer rests on it. The slider is **Off** (Fra) through 5000 ms, in steps of 100 ms. The default is off. Dialogs, including the PIN keypad, are dwell targets. When dwell is on, tooltips that would pop up under a steady pointer are suppressed, and the PIN dialog opens its on-screen keypad.

**Hold to Select** requires a press to stay on a Phrase or Screen Button before it activates. Releasing early, or sliding off, cancels. The slider is off through 2000 ms, in steps of 100 ms. The default is off. A progress indicator shows while you hold.

**Ignore Repeated Selections** ignores the same Phrase or Button if it is chosen again inside the interval. A different target is accepted immediately. The slider is off through 1000 ms, in steps of 50 ms. The default is off. The same rule applies to pointer, dwell, and switch selections of that item.

**Advanced Timing & Feedback** contains:

- **Dwell Tremor Filter / Rearm Delay**, 0 to 500 ms, steps of 20 ms, default 120 ms. After a dwell activation the target must be rearmed before it can dwell again, which filters tremor.
- **Selection Highlight Duration**, off through 2000 ms, steps of 100 ms, default off.
- **Selection Sound Feedback** (Lydfeedback ved valg). **Play a subtle audio click when activating a phrase or button.**

Hold to Select, Ignore Repeated Selections, and the tremor and highlight labels are not in the Danish catalog yet.

### Button Previews

**Button Previews** is off by default. **Preview output** lists **Off** (Fra) and the outputs Wingmate can target. The description is **Hear a Button or Phrase on hover or touch before selecting it. Choose dedicated headphones for privacy. Shared speaker and headphone ports are excluded.** The cue starts after 250 ms. Leaving the tile cancels it. **Refresh outputs** reloads the list. If the saved output is gone, the combo can show **Output disconnected**.

Previews use local speech even when messages use a cloud voice. They do not follow the virtual microphone, and they are not the same as selection or as auditory switch scanning. A failed cue says **Preview failed. Check espeak-ng, pw-play and your output in Accessibility.** Interrupted cues are not replayed. The section title **Button Previews** is not in the Danish catalog yet. **Off** is.

### Select and Rest keys

**Select Key** choices are **Not set**, **Space** (Mellemrum), **Enter / Return** (Enter / Retur), and **F8**. When a key is set, it activates the item under the pointer or the item with keyboard focus. In a text field, Space and Enter still type. Switch scanning uses this key. If it is not set, scanning uses Space.

**Rest Key** choices are **Not set**, **F7**, **F8**, **F10**, and **F12**. It pauses and resumes dwell and Select. Resume is that key again, **Resume** (Genoptag), or holding Select for two seconds. Space, Enter, F9, and F11 are not Rest keys: those are typing, scan step, and Focus Mode.

If both combos use the same key, Wingmate warns **Select and Rest use the same key** and **That key only pauses and resumes. Choose different keys to keep Select working.** The Select and Rest labels, and F7, F10, and F12, are not in the Danish catalog yet.

### Switch scanning

**Enable Switch Scanning** (Aktivér kontaktscanning) steps through the Message bar, predictions, navigation, Phrases, and Screen Buttons. The description names **F9** to step and the current select key to choose. **Scan Auto-Advance Interval** runs from 0.4 s to 5.0 s in steps of 0.1 s. The default is 1.2 s. The manual step restarts that timer.

Scanning is two levels. The first level highlights a group, such as the Message bar, a navigation row, or a row of Buttons. The select key enters the group. **Esc** leaves the group without leaving Focus Mode. **F9** moves to the next group or, inside a group, the next item. A banner on the page says **Switch scanning active — press … to select the highlighted item.**

On a Screen, groups include the Message bar, navigation (**All Screens**, **Starting Page**, **Previous Page**, **Stay Here**), and each grid row (**Row …**). The library scans the workspace switcher and the Screen cards.

**Auditory Scanning (Local Speaker Only)** (Auditiv scanning (kun lokale højttalere)) speaks the highlighted row or Button name through the local speakers. It is never routed to the call virtual microphone. It is available only when speech and scanning are both on.

Turning scanning on moves focus to the grid and out of the composer, so the select key is not swallowed by typing.

## Editing Access PIN

The PIN is optional. It protects Phrases and Screens from accidental edits. The dialog states **Communication is never blocked.** Speaking, choosing Phrases, and using Screens keep working while editing is locked.

Open it from **Menu → Editing Access Lock…** (Redigeringslås…) or from **Accessibility → Editing Access PIN** (PIN-kode til redigeringsadgang). The dialog title is **Editing Access Protection** (Beskyttelse af redigeringsadgang).

Status lines:

- **Editing PIN not set** (Redigerings-PIN ikke angivet)
- **PIN enabled — editing locked** (PIN aktiveret — redigering låst)
- **PIN enabled — editing unlocked** (PIN aktiveret — redigering låst op)

The PIN is 4 to 8 digits. To turn it on, enter it twice (**Enter 4–8 digit PIN** / Indtast 4–8-cifret PIN-kode, and **Confirm PIN** / Bekræft PIN-kode) and press **Enable PIN** (Aktivér PIN-kode). **PIN entries do not match.** (PIN-koderne stemmer ikke overens.) if they differ. While it is unlocked, **New PIN (4–8 digits)** (Ny PIN-kode (4–8 cifre)) and **Save New PIN** (Gem ny PIN-kode) replace it. **Lock Editing Now** (Lås redigering nu) locks immediately. **Remove PIN** (Fjern PIN-kode) asks for **Current PIN to remove protection** (Nuværende PIN-kode for at fjerne beskyttelse).

**Unlock Editing** (Lås redigering op) is **Enter PIN to unlock editing**. A wrong code says **Incorrect PIN. Please try again.** (Forkert PIN-kode. Prøv igen.) After five wrong codes, Wingmate waits 5 seconds, then 10, 20, 40, and at most 60 seconds. The message is **Too many incorrect attempts. Try again in … seconds.** A successful unlock lasts 10 minutes, then editing locks again. Saving a new PIN also starts that 10-minute window.

**Show On-Screen Keypad** (Vis skærmtastatur) and **Hide On-Screen Keypad** (Skjul skærmtastatur) toggle a 0–9 keypad with **Clear PIN** and **Backspace**. The keypad is shown automatically when dwell is on. While you are setting a new PIN, **Switch to Confirm PIN** moves the keypad between the two fields.

Wingmate stores only a PBKDF2 hash of the PIN, in `secrets.json`. It does not store the digits. The hash is left out of backups. See [Where data is stored](#where-data-is-stored).

Screen **Lock Screen** (Lås skærm) is a separate switch on one Screen. The PIN applies to every edit.

## Partner Display

**Partner Display** (Partnervisning), or **Ctrl+Shift+D**, opens a second window titled **Partner Display — Wingmate** (Partnervisning — Wingmate). It shows the current message in large type, or **Waiting for message…** (Venter på besked…) when the message is empty. Opening it does not take keyboard focus from the composer. KRunner and D-Bus can also open it, and can place one Phrase or history line on it without replacing the composer. Closing the window clears that override.

The window starts in a dark high-contrast theme (`#111417`). Move the pointer to wake the toolbar. In full screen it hides again after about 2.5 seconds, or when you tap. The controls are:

- **Partner Display** (Partnervisning)
- **Display** (Visning), only when more than one screen is connected. Each item is that screen's name and resolution. A screen with no name is **Display 1**, **Display 2**, and so on. Choosing one moves this window to that screen.
- **High-Contrast Dark** (Høj kontrast mørk) or **System Theme** (Systemtema)
- **Flip 180°** (Vend 180°) or **Unflip 180°** (Vend tilbage), for a partner sitting opposite you
- **Full Screen** (Fuld skærm) or **Windowed** (Vinduestilstand). **F11** in this window does the same.
- **Speak** (Tal), only when speech is available
- **Close** (Luk)

**Esc** in this window leaves full screen, or closes the window if it is already windowed.

The main window's high-contrast setting does not force this window's theme. They are separate switches.

## Import, export and starter vocabularies

### Starter vocabularies

**Starter Vocabularies…** (Startordforråd…) previews a core vocabulary with ARASAAC symbols before download. **Language:** offers **English**, **Dansk**, and **Deutsch** (those three labels are the words shown in the menu, including in an English interface). **Grid:** offers **4×4**, **6×6**, and **8×8**. The default preview is 6×6. The summary line is **Home Page Preview** (until a preview loads) or **name — … pages · … core words**.

**Download & Install** (Hent og installér) copies the Screen onto this computer, then opens it. Installed Screens work offline and stay editable. Preview needs a network connection. If it fails: **Preview could not be loaded** and **Retry Preview**. A failed install says **Could not install starter vocabulary.**

### Symbol search

**Symbol Search** (Symbolsøgning) is opened from **Choose Symbol…** (Vælg symbol…) on a Phrase or Button. Search with **Search symbols (e.g. coffee, happy, help)…** and **Search** (the button). Libraries are **All libraries** (Alle biblioteker), **ARASAAC**, **OpenSymbols**, and **Mulberry**.

Symbol search needs the internet. Failures say **Symbol search requires an internet connection.**, **Too many symbol searches — please wait a moment and try again.**, or **Could not load symbol search results. Please try again.** The dialog states that ARASAAC pictograms are licensed under CC BY-NC-SA 3.0.

### OBF, OBZ, and Gridset

**Import OBF / OBZ File…** (Importer OBF / OBZ-fil…) uses the dialog **Import Screen (OBF, OBZ, or Gridset)** (Importér Skærm (OBF, OBZ eller Gridset)). The file filter accepts `.obz`, `.obf`, `.gridset`, and `.json`. A successful import announces **Imported Screen: …** and opens it. A package Wingmate cannot read produces **Could not import the selected Screen package.**

From a Screen card:

- **Export OBZ Package (.obz)…** writes an Open Board Format archive. The save dialog title is **Export OBZ Vocabulary Package — …**. Success is **Exported OBZ package to …**.
- **Export Grid 3 Gridset (.gridset)…** uses the shared Grid 3 exporter. The dialog title is **Export Grid 3 Gridset — …**. In Grid Explorer, add it with **Add Grid Set → Grid set file**. The exporter carries linked Pages, grid positions and spans, labels, vocalizations, colors including word-type colors, common message controls, effective speech and return settings, and PNG, JPEG, GIF, BMP, WebP, WAV, MP3, M4A, and WMA media it supports. When the Message bar is on, it adds a Grid chat row. Grid plays supported recordings on selection and uses text for composed messages. Wingmate prediction, Page elements, background pictures, and per-button voice settings are not in the gridset. Success is **Exported Gridset package to …**.

OBZ and gridset exports are vocabulary packages. They do not include spoken history, the usage record, settings, or credentials. Backups are the full copy. See the next section.

### Prepared speech

**Import Prepared Speech…** (Importer forberedt tale…) opens **Import Prepared Speech as Screen**. Paste a talk. The hint is **Paste a prepared speech or talk. Blank lines separate buttons and # Headings start new pages. Parsing stays completely local.** **Speech title (e.g. Conference Talk)** names the Screen. An empty title becomes **Speech**. **Buttons per page:** is 1 to 8, default 4. **Create Screen** (Opret Skærm) builds the Screen. Success is **Created speech Screen: …**. Nothing in the paste is sent to a server.

To revise a speech later, open its card menu in the Screens library and choose **Edit Speech…** (Rediger tale…). The Screen opens as text again, including Screens imported before this existed. **Save** updates the same Screen. A paragraph you leave unchanged keeps its Button with its colors, symbol and recording, also when it moves to another Page. If a customized Button no longer matches any paragraph, Wingmate says so before it saves. **Edit Speech…** is unavailable while the Screen is locked, and a Screen with extra Pages that are not part of the speech has to be edited Button by Button.

### Printable PDF

**Export Printable PDF (.pdf)…** (Eksportér udskrivbar PDF (.pdf)…) writes one landscape A4 page per Screen Page, with 12 mm margins. The header is the Screen name, a dash, and the Page title. Cells use their labels, colors, spans, and local pictures. Image URLs that are `http` or `https` are left out. Success is **Exported printable PDF to …**. Failure is **Could not write PDF file.** (Kunne ikke skrive PDF-fil.)

## Backup, restore and folder sync

Open **Sync, Backup & Restore**. The page title is not in the Danish catalog yet, and neither are most of the buttons in this section. English labels below are what a Danish interface shows today.

There is no Wingmate cloud account and no OAuth sign-in. Sharing is a folder you pick. Cloud sign-in is not part of this app.

### Complete backup

**Export Backup…** (Eksporter sikkerhedskopi…) writes a `.wingmate-backup` file. The dialog title is **Save Complete Wingmate Backup**. The filter is **Wingmate Backup (*.wingmate-backup)**. The description says it is a portable archive for Android, iOS, or Linux. Success is **Complete backup saved to …**.

**Restore Backup…** (Gendan sikkerhedskopi…) accepts `.wingmate-backup` and `.zip`. **Replace All Local Data?** (Erstat alle lokale data?) warns that restore replaces Phrases, Screens, spoken history, pronunciation rules, and settings on this computer. **Export Current Backup First…** (Eksportér nuværende sikkerhedskopi først…) saves a copy before you continue. **Restore Backup** (Gendan sikkerhedskopi) performs it. Success is **Backup restored safely.** A bad file says **The selected file is not a valid Wingmate backup archive.** or **Could not restore the selected backup file.**

**What Is Included** states that complete backups contain messages, Phrases, Screens, history, the pronunciation dictionary, and settings. They never contain cloud API keys or the editing PIN. Vocabulary packages are the separate Import and Export menus in Screens.

Restoring a backup also drops the linked sync folder. It does not change this computer's usage-record on/off choice, and it does not import a usage record. The usage record is not inside the backup.

If `state.json` cannot be read, Wingmate keeps the unreadable file and shows **Local data could not be read and was preserved at …**. **Restore a backup or start fresh before saving changes.** **Restore Backup…** opens this settings page. **Start Fresh…** asks **Start With a Fresh Workspace?** (Start med et tomt arbejdsområde?). **Start Fresh** (Start forfra) clears the temporary draft so you can save again and leaves the unreadable file where the banner names it. Cancel stays on the banner.

### Linked folder

**Screen Sync** exchanges user Screens with a folder, not with a Wingmate account. **Connect Folder…** opens **Choose a local or OS-synced folder**. Pick the parent of a `Wingmate` subfolder, and pick that same parent on every device. The folder can be local, or a directory the operating system already syncs. Wingmate does not sign in to a cloud drive.

Everyone with access to the folder can read the vocabulary and media. Only OBZ packages are exchanged, up to 50 MiB each. The Screen name is inside the package, so renaming the Screen does not rename the file. Messages, history, backups, credentials, and the usage record stay on this computer. Disconnecting keeps both the local Screens and the shared files.

Wingmate checks the folder when it starts, when the window becomes active, and every 45 seconds while the Screens workspace is showing and a folder is connected. After an edit it waits 1.5 seconds, then publishes. It pauses while you are editing a Screen or a Screen dialog is open. An incoming change for the Screen you have open waits until you leave it: **Close the open Screen to receive its update.** **Finish editing to sync Screens.** is shown during that pause. **Sync Now** retries. Publishing uses Linux `renameat2`. A filesystem without it cannot complete the exchange.

Status lines include **Checking folder…**, **Screens synced**, **Folder disconnected**, **Read-only access. Some changes stay on this computer.**, **Sync failed. Check Editing and storage access, then try again. Local Screens are still available.**, and **Conflicting edits. Both copies are kept. Sync has stopped for affected Screens.**

Connecting and disconnecting require Editing access. **Disconnect Folder** remembers the last folder's baselines on this computer so the same folder can be connected again. Connecting a different folder starts a new exchange of all user Screens.

### Conflicts

When both sides edited one Screen, sync stops for that Screen and keeps both copies. The library card says **Sync conflict. Both copies kept.** In settings, **Resolve conflict for …** opens **Resolve edits to …**. **Cancel keeps both copies unchanged and leaves sync paused for this Screen.** Cancel still applies after a restart.

- **Save Shared Copy as Another Screen** keeps your edits here and saves the shared version as a second Screen. The next sync can publish both.
- **Replace Local Screen** discards unsent local edits and uses the shared version. The local lock stays.
- **Overwrite Shared Screen** replaces the shared edits with your version for everyone. It needs write access. If the share is read-only, the dialog says **The shared copy is read-only.**
- If either copy changes while you are looking, the status becomes **The Screen changed again. Review the latest copies before choosing.**
- If the shared file is missing: **The shared copy is unavailable. Use Sync Now to retry.**
- After a choice: **Conflict resolved. Pending changes will sync on the next check.**

Close the affected Screen before resolving. The button explains **Close this Screen before resolving the conflict.**

## KDE Plasma integration

These controls exist when the Linux Plasma integrations are compiled in. The portable and Windows builds hide the whole **KDE Plasma Integration** (KDE Plasma-integration) card. Shortcuts, the welcome guide, and **Open at startup** stay.

### Install the launcher and KRunner

**KRunner Plugin & Desktop Launcher** reports either **Not yet installed into ~/.local/share/krunner/dbusplugins/.** or **Installed — press Alt+Space anywhere and type 'say <text>' or 'wm <phrase>'.**

**Install KRunner & Launcher** (Installér KRunner og programstarter), or **Reinstall KRunner & Launcher**, writes the KDE launcher, the KRunner D-Bus plugin, and the session D-Bus service. Success is **KDE KRunner plugin, D-Bus service, and app launcher installed. Press Alt+Space and type 'say hello'.** **Uninstall KDE Integration** (Afinstallér KDE-integration) removes the local plugin and D-Bus autostart. The banner is **Removed local KDE KRunner plugin and D-Bus service.**

Alt+Space is the shortcut Plasma normally uses for KRunner. Wingmate does not register that key itself. The in-app text tells you to use it.

### What KRunner will search

KRunner returns nothing for an ordinary query. Phrases and history are not mixed into unrelated searches.

| You type | Result |
| --- | --- |
| `say …` or `speak …` | **Speak: "…"** (Oplæs: "…"). Speaks that text only. It does not search Phrases or history. The category is **Wingmate Speech** (Wingmate-tale). |
| `wm`, `wm …`, `wm:…`, `wingmate`, or `wingmate …` | Wingmate results. A blank `wm` offers call-audio and Partner Display actions. |

With at least two characters after `wm` or `wingmate`:

- Up to five visible Phrases, category **Wingmate Phrases** (Wingmate-sætninger). Hidden Phrases are omitted. A result that was hidden or deleted after it was shown will not speak.
- Up to three history lines, only if **Include Spoken History in KRunner** (Medtag oplæst historik i KRunner) is on and History itself is on. The default is off. Category **Wingmate History** (Wingmate-historik).
- Screen Buttons from up to three Screens, and up to two Buttons in each, category **Wingmate Screens** (Wingmate-Skærme), with **Screen path: …** (Skærmsti: …). Hidden Buttons are omitted.

Phrase, speech, and history results can **Hold in Wingmate** (Sæt på hold i Wingmate) or **Show on Partner Display** (Vis på Partnervisning). Other `wm` actions, when the query is empty or mentions them:

- **Toggle Wingmate Call Audio (PipeWire Virtual Mic)** (Slå Wingmate-opkaldslyd til/fra (PipeWire Virtuel Mikrofon)), category **Wingmate Actions** (Wingmate-handlinger), only if call audio is available. The subtitle is **Route Wingmate speech into calls and apps** (Send Wingmate-tale ind i opkald og apps).
- **Open Wingmate Partner Display** (Åbn Wingmate Partnervisning). The subtitle is **Full-screen high-contrast Message view** (Fuldskærms højkontrast-beskedvisning).

A direct `say` result's subtitle is **Wingmate · Speak aloud right away** (Wingmate · Oplæs med det samme). A Phrase with no category is subtitled **Wingmate Phrase · All Phrases** (Wingmate-sætning · Alle sætninger). History results are subtitled **Wingmate History · Replay** (Wingmate-historik · Afspil igen).

KRunner shows at most ten Wingmate matches. Plasma can still remember what you typed in KRunner if KRunner history is enabled in System Settings. The Privacy page says so. Wingmate's own speak-match ids do not store the sentence as the match id.

Speaking from KRunner or D-Bus shows **Spoken via KRunner / D-Bus** (Oplæst via KRunner / D-Bus) when **Allow KRunner & D-Bus external speech** (Tillad ekstern tale fra KRunner og D-Bus) is on. That switch defaults to on. When it is off, those callers cannot speak, toggle call audio, swap the held message, or open Partner Display. The description says a visible notice is shown when they do trigger speech.

### System tray

**Keep running in system tray when closed** (Fortsæt i systembakken ved lukning) is off by default. The description is **Closing the window minimizes Wingmate to the Plasma tray so KRunner and shortcuts stay instant.** With it on, closing the window hides it. The notification title is **Wingmate is still running** (Wingmate kører stadig). The body is **Wingmate stays available in the system tray for quick access and KRunner. Choose Quit to exit.** (Wingmate forbliver tilgængelig i systembakken for hurtig adgang og KRunner. Vælg Afslut for at lukke.)

The tray menu is **Open Wingmate** (Åbn Wingmate), **Partner Display** (Partnervisning), **Call Virtual Microphone** (Virtuel mikrofon til opkald) when call audio exists, and **Quit Wingmate** (Afslut Wingmate). The tooltip is **Wingmate — AAC Communication** (Wingmate — ASK-kommunikation). The tray does not list Phrases or history.

The tray item is a StatusNotifierItem. It is omitted when the session has no system tray.

### D-Bus

The settings page **D-Bus Service & Technical Endpoints** documents:

- App interface `io.github.jdreioe.wingmate.App` at `/Wingmate`: `Speak`, `ShowWindow`, `ToggleCallAudio`, `SwapHeldMessage`, `OpenPartnerDisplay`. The same interface also has `ShowWindowWithToken` for startup activation.
- KRunner interface `org.kde.krunner1` at `/KRunner`: `Match`, `Actions`, `Run`, `Teardown`.

The session service name is `io.github.jdreioe.wingmate`. The installed activation service starts `wingmate-kde --background`. External methods honor **Allow KRunner & D-Bus external speech**. `Speak` does not write the text into spoken history.

## Keyboard shortcuts, settings reference, and where data is stored

Shortcuts do nothing while a dialog or the settings window is open, except **Ctrl+Q**, which always quits. On a Screen or in Typing, **Esc** during switch scanning leaves the current scan group before it will exit Focus Mode. **Esc** also closes the Typing filter when that filter is open.

| Shortcut | Action |
| --- | --- |
| **Enter** | Speak from the composer when Speak is available. **Shift+Enter** inserts a line break. On a focused Phrase or Button, Enter activates it. |
| **Ctrl+Enter** | Speak. The settings list calls this **Speak message**. |
| **Ctrl+H** | Hold or swap. **Hold or swap message**. |
| **Ctrl+L** | Clear. **Clear message**. |
| **Ctrl+1** | Typing workspace. |
| **Ctrl+2** | Screens library. |
| **Ctrl+,** and **Ctrl+Shift+,** | **Configure Wingmate** (Indstil Wingmate). Speech, or Display when speech is unavailable. |
| **Ctrl+Shift+D** | Show or hide Partner Display. |
| **Ctrl+F** | Phrase filter in Typing. **Word Finder** (Ordfinder) on an open Screen. |
| **F11** or **Ctrl+Shift+F** | Focus Mode. **Esc** exits, with the exceptions above. In the Partner Display window, **F11** full-screens that window and **Esc** leaves full screen or closes it. |
| **Ctrl+Q** | Quit. |
| **F9** | Step switch scanning. Restarts the auto-advance timer. |
| Select key | Space, Enter, or F8, as set. Space when unset. Selects the scan highlight, or the item under the pointer or keyboard focus. |
| Rest key | F7, F8, F10, or F12, if set. |
| Arrow keys | Move between Phrase tiles or Screen cells. |
| Menu key | Open the context menu of the current Phrase. |

The same list is summarized in **Desktop Integration → Keyboard Shortcuts** (Tastaturgenveje). The in-app line for views is **Ctrl + 1 (Typing) · Ctrl + 2 (Screens) · Ctrl + , (Configure Wingmate)**. Focus Mode, Partner Display, and Find are **F11 or Ctrl + Shift + F (Esc to exit) · Ctrl + Shift + D · Ctrl + F**.

### Settings reference

| Page | Item | Default and range |
| --- | --- | --- |
| Speech | Engine | System (espeak-ng), or a configured cloud engine |
| Speech | Speech Rate | 100% (50%–200%, step 5%) |
| Speech | Speech Policy | Speak Immediately, or Compose Until Speak |
| Speech | Virtual microphone | Off. Linux only |
| Speech | Include my real microphone | Off until you enable it |
| Speech | Your name | Empty |
| Display | Primary Language | English (US), English (UK), Danish (da-DK), German (de-DE), Swedish (sv-SE), Norwegian (nb-NO), Dutch (nl-NL), French (fr-FR), Spanish (es-ES). Catalog names: **English (US)** is Engelsk (US), **Danish (da-DK)** is Dansk (da-DK). |
| Display | Secondary Language | **None (disabled)** (Ingen (deaktiveret)), or the same language list |
| Display | Text Size | 100% (75%–200%) |
| Display | Button Size | 100% (75%–150%) |
| Display | High Contrast Mode | Off |
| Display | Typing Grid Columns | 4 (2–6) |
| Display | Show Labels / Show Symbols | On |
| Display | Place Labels Above Symbols | Off |
| Display | Word-Type Color Scheme | None |
| Display | Show Message Bar on Screens | On |
| Display | Show Speak Button in Screen Message Bar | On. A Screen that has chosen its own controls no longer follows this switch. |
| Pronunciation | Rules | None until you add them |
| Accessibility | Dwell-to-Select | Off (0–5000 ms, step 100) |
| Accessibility | Hold to Select | Off (0–2000 ms, step 100) |
| Accessibility | Ignore Repeated Selections | Off (0–1000 ms, step 50) |
| Accessibility | Dwell tremor rearm | 120 ms (0–500, step 20) |
| Accessibility | Selection Highlight Duration | Off (0–2000 ms, step 100) |
| Accessibility | Selection Sound Feedback | Off |
| Accessibility | Preview output | Off |
| Accessibility | Select Key / Rest Key | Not set |
| Accessibility | Switch scanning | Off. Interval 1.2 s (0.4–5.0, step 0.1) when on |
| Accessibility | Auditory scanning | Off. Requires scanning and speech |
| Accessibility | Editing Access PIN | Not set. Unlock lasts 10 minutes |
| Privacy | Show Spoken History Page | On |
| Privacy | Experimental Likely Next Page | Off. Requires History |
| Privacy | Include Spoken History in KRunner | Off |
| Privacy | Keep a Local Usage Record | Off. Confirm with **Turn On** or leave it **Keep Off** |
| Desktop | Open at startup | Typing. Or Screens, then the library or one Screen |
| Desktop | Hide to tray | Off. Plasma only |
| Desktop | Allow KRunner & D-Bus external speech | On. Plasma only |

**Privacy** (Privatliv) also has **Clear Spoken History…** (Ryd talehistorik…) and **Delete Usage Record…**. Clearing history asks **Clear Spoken History?** and then **Clear History** (Ryd historik). The usage-record confirmation explains that Wingmate will save the time and exact words of each Phrase and Screen Button you select and each Message you speak. Hover and touch previews, voice tests, passwords, and diagnostic logs are not recorded. KRunner and D-Bus speech and Message-part replays are not recorded either. Every Button counts, including keyboard keys and Buttons that only navigate or run an action. The file is separate from Spoken History, is never sent, and is left out of backups, OBZ exports, and synced folders. Turning the switch off stops new lines immediately. If a write fails, communication continues and Privacy says **The last event could not be saved.** **Show Usage Record Folder** opens the folder. **Delete Record** removes it after **Delete Usage Record?**.

**Stored privately on this computer** (Gemmes privat på denne computer) summarizes the local-first rule: Phrases, Screens, history, and settings are not synced to a Wingmate server.

### Where data is stored

The default directory is `~/.local/share/wingmate` (`$XDG_DATA_HOME/wingmate` when that variable is set). `--data-dir` replaces it. Files:

| Path | Contents |
| --- | --- |
| `state.json` | Phrases, Screens, history, pronunciation, and settings. Writes are atomic. A corrupt file is kept aside and named in the banner. New saves wait until you restore or start fresh. |
| `session.json` | The active draft and held message. This file is small and is updated while you type. |
| `secrets.json` | Cloud speech API keys and the PBKDF2 editing-PIN hash. Mode `0600` (owner read/write only). Excluded from backups. |
| `usage-log/usage_log.obl` | Optional usage record, one JSON line per recorded event. Created only after you turn the record on. |
| `previews.ini` | The Button Preview output you selected. |
| Media files under the data directory | Private WAV recordings (`voice-….wav`) and PNG photos (`photo-….png`), owner-only. |

**Local Credential Storage** (Lokal lagring af legitimationsoplysninger) states the caveat in the app: keys and the PIN hash live in that owner-only `secrets.json`, and they are excluded from backups. KWallet and the Freedesktop Secret Service, via QtKeychain, are not wired up. Anyone who can read your user account can read `secrets.json`. Do not treat it as a system keyring.

KRunner and launcher files, when you install integration, live under `~/.local/share/krunner/dbusplugins/`, `~/.local/share/applications/`, `~/.local/share/icons/`, and `~/.local/share/dbus-1/services/`. The binary from `scripts/install-linux-kde.sh` is `~/.local/bin/wingmate-kde`. Those paths follow `XDG_DATA_HOME` the same way the data directory does.

## Troubleshooting and current limitations

| What you see | What to check |
| --- | --- |
| No **Speak** button, and no Speech page | This build has no playback backend. That is expected on the current Windows build. On Linux, install `espeak-ng` and `pw-play`, `paplay`, or `ffplay`, then restart. |
| **Could not play speech audio. Check that espeak-ng and pw-play/ffplay are installed.** | Those programs are missing from `PATH`. |
| Cloud voice notice, then system speech | The cloud engine failed. The message is kept. Check the provider in **Cloud Speech Providers**, and the network. Credentials stay in `secrets.json`. |
| **Your message could not be saved locally.** | Press **Retry** (Prøv igen). If the corrupt-data banner is up, restore a backup or start fresh before expecting saves to succeed. |
| **Could not initialize Wingmate local storage at …** | The data directory is not writable. Speech may still work. Fix the folder or start with `--data-dir`. |
| Editing does nothing, or a PIN dialog appears | Editing Access is on. **Unlock Editing** (Lås redigering op). After five failures, wait out the timer. Unlock expires after 10 minutes. |
| **This Screen is locked** | **Unlock Screen** (Lås skærm op) on the library card. The PIN, if set, is also required. |
| Virtual microphone missing or **pactl not found** | Install `pactl` (PipeWire-Pulse). The control is Linux-only. In the other app, choose the source named **Wingmate Virtual Mic**. |
| Previews silent or **Previews paused** | **Refresh outputs** in Accessibility. Pick a dedicated output. Shared speaker and headphone ports are not listed. Reconnect the device if it disappeared. |
| **Recording failed** | Check the default microphone, PipeWire, and `pw-record` / `pw-play`. The limit is 60 seconds. |
| KRunner does not list Phrases | Type `wm` and at least two characters. Ordinary KRunner queries are ignored on purpose. Hidden Phrases are skipped. Install the plugin if the Desktop Integration page says it is not installed, then allow external speech if the switch was turned off. |
| KRunner remembers `say …` | That is Plasma's KRunner history, not Wingmate's history. Turn it off in System Settings if you do not want the sentences kept there. |
| Startup does not open your Screen | Finish the welcome guide first. Startup is applied once each launch. If the Screen was deleted, use **Change** on the notice. |
| Sync never publishes | Use the parent of the `Wingmate` folder. Leave edit mode. **Sync Now**. The filesystem must support `renameat2`. Packages larger than 50 MiB are not exchanged. A read-only folder keeps local edits only. |
| Sync stopped on one Screen | **Resolve conflict for …** after you close that Screen. **Cancel** leaves it paused. |
| Danish UI still shows English | The string is not in `linuxApp/po/da/wingmate-kde.po` yet. This guide only adds a Danish parenthesis when the catalog has that exact string. |
| **Failed to install KDE integration.** | The banner includes the file error when there is one (**Could not create directory**, **Could not write file**, or the bundled KRunner metadata could not be read). Check that `~/.local/share` is writable. |

Current limits, so they are not a surprise:

- No Wingmate account, and no cloud OAuth. Folder sync is the sharing tool.
- `secrets.json` is an owner-only file, not KWallet or Secret Service.
- Windows has no Plasma integration, no speech playback, and no virtual microphone in this tree. Selections compose text only.
- Gaze and head tracking are not in this Qt app.
- One held message. The Message bar button swaps when one is already held. KRunner's **Hold in Wingmate** (Sæt på hold i Wingmate) will not replace it. It reports **A held message already exists. Swap or clear it before holding another.** (Der findes allerede en besked på hold. Byt eller ryd den, før du sætter en anden på hold.)
- Screen Message bars have at most four controls, chosen from Speak, Hold, Delete Last, and Clear. Typing's Pause button is not available on Screens.
- Unrecognized imported Button actions are kept and skipped, not run.
- Button Previews and auditory scanning stay on local speakers.
- PDF export omits remote pictures.
- The usage record, API keys, and editing PIN never travel in a backup, an OBZ, a gridset, or the sync folder.
- Starter download, symbol search, and cloud voices are the features that use the network.
