# Wingmate for iPhone, iPad, and Mac – User Manual

This manual covers Wingmate **2026.12.23** on iPhone, iPad, and Mac (Apple Silicon). Using Android? Read the [Android manual](MANUAL-android-en.md) instead.

## How to use this manual

This guide is written for people using Wingmate every day, as well as family, supporters, teachers, and therapists helping set it up.

- New to Wingmate? Start with [First setup](#first-setup) and [The two workspaces](#the-two-workspaces).
- Button and menu names are shown in **bold**, matching the English interface.
- Screenshots are from the Danish iPhone and iPad interface; the layout and controls are the same in English.

## Contents

- [What is Wingmate](#what-is-wingmate)
- [Installation](#installation)
- [First setup](#first-setup)
- [The two workspaces](#the-two-workspaces)
- [Typing](#typing)
- [Screens](#screens)
  - [Create a screen](#create-a-screen)
  - [Communicate with a screen](#communicate-with-a-screen)
  - [Find word](#find-word)
  - [Edit pages and buttons](#edit-pages-and-buttons)
  - [Hide buttons](#hide-buttons)
  - [Symbols, photos, colors, and grammar](#symbols-photos-colors-and-grammar)
  - [Pages, navigation, and alternate actions](#pages-navigation-and-alternate-actions)
  - [Screen and page settings](#screen-and-page-settings)
  - [Share screens](#share-screens)
- [Editing locks and parental controls](#editing-locks-and-parental-controls)
  - [App-wide editing code](#app-wide-editing-code)
  - [Lock a single screen](#lock-a-single-screen)
  - [Parental controls](#parental-controls)
- [Voices](#voices)
- [Speak into calls and apps](#speak-into-calls-and-apps)
- [Export and printing](#export-and-printing)
- [Backups](#backups)
- [Settings](#settings)
- [Accessibility and input](#accessibility-and-input)
  - [Scanning](#scanning)
  - [Eye, head, and switch control](#eye-head-and-switch-control)
- [Troubleshooting](#troubleshooting)
- [Send feedback](#send-feedback)
- [About this manual](#about-this-manual)

## What is Wingmate

Wingmate is a free app for augmentative and alternative communication (AAC) that speaks for you when you cannot rely on natural speech.

Wingmate is developed by Jonas Dreiøe, who has cerebral palsy and uses communication tools every day.

You can communicate in two ways and switch between them at any time:

- **Typing** (in the app: **Keyboard and phrases**) – type your own text or tap saved phrases, and Wingmate reads them aloud.
- **Screens** – tap symbols and buttons arranged across linked pages.

Your active message stays put across workspace switches, app restarts, and device reboots until you clear it yourself.

### What you can use Wingmate for

- **Symbol screens** – build **Screens** with symbols, photos, and text, from early core words to a full everyday vocabulary. Family, supporters, and teachers can update screens from their own devices (see [Share screens](#share-screens)).
- **School and support** – teachers can create screens for students and share them via Google Drive, OneDrive, or iCloud (see [Share screens](#share-screens)), or export them as files (see [Export and printing](#export-and-printing)).
- **Typing with a keyboard** – use **Typing** on its own or alongside symbol screens (see [The two workspaces](#the-two-workspaces)).
- **Talks and presentations** – bring in a prepared speech from Word, Google Docs, or the clipboard as a **Speech screen** where each paragraph becomes its own speak button (see [Create a screen](#create-a-screen)).

### Your data

Wingmate saves your messages, phrases, and screens on your device. You can use it without a Wingmate account.

- **Screen sync** is off by default. You can connect a drive or folder, or link a single screen. Anyone with access to a synced file can see the screen’s words and images and hear its recordings. Wingmate doesn’t sync your messages or speech history. You can still use the local copy offline. See [Share screens](#share-screens).
- **Online voices** send text to your chosen speech provider. If you turn on **Preload speech**, Wingmate can send button text before you press a button.
- **Backups** can include private messages and speech history. Choose where to save the unencrypted file and who can open it. Your device may also back up app data automatically. See [Backups](#backups).
- **Online symbol searches** send your search terms to the symbol service. Downloading starter vocabularies and importing Google Docs also use the internet.
- **Usage reports** are optional and never include your messages.

## Installation

Wingmate is currently distributed through Apple’s TestFlight beta program:

1. Install [TestFlight](https://apps.apple.com/app/testflight/id899247664) from the App Store.
2. Open [testflight.apple.com/join/A3gQrMvE](https://testflight.apple.com/join/A3gQrMvE).
3. Follow the prompts in TestFlight to install **Wingmate AAC**.

Wingmate requires iOS 18, iPadOS 18, or a Mac with Apple Silicon (macOS 15 or newer). TestFlight builds stay active for up to 90 days and usually update automatically when a new build arrives.

## First setup

The first time you open Wingmate, a short setup guides you through the basics. Everything can be changed later in **Settings**.

If you already use Wingmate on another device, tap **Restore backup** on the first screen to bring your data over right away (see [Backups](#backups)).

1. Tap **Next** on the welcome screen.
2. Choose **Keyboard and phrases** (Typing) or **Screens**, or tap **A quick tour** first to see both.
3. Choose **System Text-to-Speech** for built-in voices, or an online provider (**Microsoft Azure**, **Google Cloud**, or **ElevenLabs**) if you have your own API key (see [Voices](#voices)).

   <img src="images/ios/iphone-welcome-stemmemotor.png" alt="Choosing a speech engine during setup on iPhone" width="300">

4. Pick your voice:
   - With **System Text-to-Speech**, preview the current voice with the speaker icon, or tap **Choose voice** (or **Change voice**) to pick from built-in voices, including **Enhanced**, **Premium**, and **Personal Voice** (tap **Allow Personal Voice** if shown). You can download additional system voices in the iOS **Settings** app under **Accessibility → Spoken Content → Voices**, then select them here in Wingmate.
   - With an online voice, tap **Choose voice**, pick a voice and language, and tap **Next**.
5. Test your voice with **Play** and tap **Next**.
6. Choose whether to enable **Share anonymous analytics** (off by default) and tap **Next**.
7. Tap **Get started**.

> [!NOTE]
> **Skip for now** finishes setup immediately so you can choose a voice later under **Settings → Speech & Language**. Speech history can be turned on under **Settings → Privacy**.

## The two workspaces

Once setup finishes, Wingmate opens the workspace you picked. You can switch anytime:

- **From Typing**: tap the grid icon in the top right (**Switch to Screens** in VoiceOver; on iPhone with the keyboard open, tap the **+** button to the left of the text box first).
- **From the Screens library**: tap the speech-bubble icon in the top right (**Switch to Typing**).
- **From an open screen**: tap **Menu** in the top left and choose **Switch to Typing**, or **Screens** to return to the library.

Under **Settings → General → Open at Startup**, choose whether Wingmate launches into **Keyboard** or **Screens** (a specific screen or **Screen Library**).

<img src="images/ios/iphone-skrivning-oversigt.png" alt="Typing workspace on iPhone" width="300">

![Typing workspace on iPad with controls in the right column](images/ios/ipad-skrivning-oversigt.png)

On foldable Duo layouts, action buttons sit below the phrases on the outer display and along the right column when unfolded in landscape.

<img src="images/ios/iphone-duo-skrivning-yderdisplay.png" alt="Typing on outer display" width="300">

![Typing unfolded in landscape](images/ios/iphone-duo-skrivning-inderskaerm.png)

## Typing

In Typing you can write free text or tap saved phrases, which are words and sentences you use often.

### Type and speak

- Enter text in the message box (iPad’s keyboard also provides standard word suggestions while typing).
- Tap the round play button (▶) on iPhone, or **Play** in the right column on iPad, to speak your message. While speaking, use **Pause**, **Resume**, and **Stop**.
- Hold the play button for about a second to open **Sound Output** and choose where Wingmate speaks: **Automatic** or **Built-in Speaker**. **Other Devices…** opens the system’s own list of headphones and speakers. The same choices are in the speech settings.
- On iPhone, switch between the keyboard and phrases using the button to the left of the text box.
- On iPad, use **Show keyboard** and **Hide keyboard** in the right column.

### Pages on the typing screen

- **All** shows all of your saved phrases.
- Each category you create gets its own page.
- When speech history is enabled, a **History** page appears.
- **Likely next** suggests whole messages based on what you have previously spoken on this device. Turn on **Show speech history** first, then **Likely next messages (experimental)** under **Settings → Privacy**.

Pages in Typing are built automatically from your phrases and categories and cannot be rearranged or deleted. To design custom page layouts, use **Screens**.

### Save a phrase

Tap the **+** tile (**Add**) at the bottom of your phrases (the round **+** at the end of the category strip creates a new category).

You can choose a **Symbol** from **OpenSymbols** or a photo from **My Photos**, add a **Recording**, set the button text and optional separate vocalization, and tap **Save**.

<img src="images/ios/iphone-skrivning-frase-rediger.png" alt="Editing a phrase on iPhone" width="300">

### Organize phrases

- Press and hold a phrase and choose **Edit** to change it, or drag it to reorder (VoiceOver also offers **Move earlier** and **Move later** actions).
- Tap the round **+** at the end of the category row to create a new category. Categories stay flat and do not nest.

> [!TIP]
> If **Select on touch** is enabled or **Hold to select** is above `0`, press-and-hold gestures on phrases are disabled. Turn those off temporarily under **Settings → Accessibility** while organizing phrases.

### Hold a message for later

Tap **Hold** (below phrases on iPhone, in the right column on iPad) to set your draft aside as **Held:** while you say something else. Tap **Swap** to switch back and forth between the two messages.

### Voice expression controls

In Typing (below phrases on iPhone, in the right column on iPad), Wingmate shows controls for pauses, language, and vocal expression supported by your active voice engine:

- **Hold**, **Language**, and pauses (**0.5 s**, **1.0 s**, **2.0 s**) are always available.
- **ElevenLabs** adds tone tags such as whisper, laugh, sigh, happy, sad, excited, angry, and sarcastic.
- **Azure** adds emphasis and formatting controls (weak, moderate, strong, spell out, number, date, time, phone, currency).

Device voices and Google Cloud do not support expression tags, so those buttons are hidden automatically.

## Screens

A **Screen** is a named set of linked pages containing buttons, with one starting page. All of your screens live in the **Screens** library.

### Create a screen

Tap **New screen** in the **Screens** library. The sheet brings together **From a speech** at the top and **Templates** below:

- **Starter vocabulary** – ready-made core word vocabularies (described below).
- **Blank board** – start from scratch and choose **Rows** and **Columns** (1–12).
- **Keyboard** – **QWERTY keyboard** or **Alphabetical keyboard**.

#### Start with a starter vocabulary

1. Tap **New screen** and choose **Starter vocabulary**.
2. Pick a **Size**:
   - **4×4** has about 450 words with large buttons (~5 MB).
   - **6×6** and **8×8** have about 2,700 words (~30 MB), with **8×8** placing the same words across fewer pages.
3. Choose a **Language**: **Dansk**, **English**, or **Deutsch**.
4. Wingmate previews the home page along with the page and word count before downloading.
5. Tap **Download**. All symbols are saved locally so the screen works offline and can be edited like any other screen.

#### Turn a talk into a Speech screen

Under **From a speech** in **New screen**, you can turn written text into a **Speech screen** where every paragraph gets its own speak button:

- Tap **Word** to pick a `.docx` file from Files.
- Tap **Link** to pull in a Google Doc via its share link (set General access to *“Anyone with the link”* in Google Docs).
- Tap **Paste** to paste or type your text directly.

Give it a **Speech name**, review or adjust breaks with **Edit text** (blank lines start a new button; headings like `# Welcome` start a new page without being spoken), set **Paragraphs per Page** (1–8) with **−** and **+**, and tap **Create Screen**.

Tapping a button on a Speech screen speaks the entire paragraph immediately without adding it to the message bar, and displays the full paragraph on the button so it is easy to follow along. To revise the text later without editing button by button, tap the three-dot menu on the screen card in the **Screens** library and choose **Edit speech**. Unchanged paragraphs keep any custom styling or recordings, and Wingmate asks before replacing customized buttons.

To add a screen from an `.obf` or `.obz` file, tap the **Import Screen** button (arrow pointing down) in the library and pick the file. It becomes a new screen on this device, with its pictures and recordings, and the original file is not changed. To keep a screen in sync with a file instead, see [Share screens](#share-screens).

In the **Screens** library, tap a card to open it, **Edit** to customize it, or the three-dot menu for **Edit speech** (on speech screens), **Duplicate**, **Lock screen** / **Unlock screen**, **Export**, **Export screen as PDF**, **Remote storage**, and **Delete**.

> [!WARNING]
> Deleting a screen cannot be undone.

### Communicate with a screen

Open a screen and tap buttons to speak, add words to the message bar, or open linked pages.

- When the message bar is shown, its icon buttons match your screen settings (VoiceOver announces each name): **Play** / **Stop**, **Delete last**, **Clear all**, and **Hold message** / **Swap**.
- Multi-page screens show **Previous page** and **Start page** in the top right.
- With **Swipe between pages** turned on under **Accessibility**, swipe left or right to flip pages (disabled while **Select on touch**, **Touch Exit**, or **Hold to select** is active).
- To peek at hidden buttons briefly, tap **Menu → Show hidden buttons temporarily**.

<img src="images/ios/iphone-skaerm-kommunikation.png" alt="An open screen on iPhone with the message bar at the top" width="300">

![An open screen on iPad](images/ios/ipad-skaerm-kommunikation.png)

### Find word

**Find word** highlights the step-by-step path to any word on the currently open screen.

1. Open a screen, tap **Menu**, and choose **Find word** (also available via the magnifying glass icon in edit mode).
2. Type the word in **Search for a word…** and tap a result.

Each result lists its path through the pages. Selecting a result opens a guidance bar (**Finding …**) at the top and highlights each button along the way until you reach and activate the target word. Use **Go to step** if you are on another page, or **Stop** to cancel. Hidden words only appear in edit mode or while **Show hidden buttons temporarily** is enabled.

### Edit pages and buttons

> [!TIP]
> Want a safety copy before making big changes? Open the three-dot menu on the screen card in the library and tap **Duplicate** first. Saved edits on iOS cannot be undone.

Tap **Edit** in the library or **Menu → Edit** inside an open screen (if the screen is locked, unlock it from the library menu first).

Buttons:

- Tap **+** in an empty cell to add a new button.
- Tap a button to open the button editor, where you can change it, remove it with **Clear cell**, nudge it cell-by-cell under **Move**, or change **Width** and **Height** under **Size**.
- You can also press and hold a button to drag it to another cell.

Pages and screen:

- Tap **Add page** at the top to create a new page.
- Tap the current page’s name (for example **Home**) for **Rename page**, **Resize page**, **Page background**, **Page background image**, and **Page settings**. Other pages also have **Set as start page** and **Delete page**.
- Tap the **Editing …** title at the top for **Rename screen** and **Screen settings**.
- Tap **Done** when finished.

<img src="images/ios/iphone-skaerm-redigering.png" alt="Screen in edit mode on iPhone" width="300">

![Screen in edit mode on iPad](images/ios/ipad-skaerm-redigering.png)

### Hide buttons

Tap **Mask** at the top of edit mode to hide buttons during normal use while keeping their grid positions intact, making it easy to introduce vocabulary over time.

Tap individual buttons to hide or show them, or use **Hide all on page**, **Show all on page**, **Hide all in screen**, and **Show all in screen**. Tap **Mask** again to finish.

### Symbols, photos, colors, and grammar

In the button editor you can configure:

- **Label** – the text shown on the button.
- **Vocalization** – custom spoken text if different from the label.
- **Symbol** – search **OpenSymbols** (including ARASAAC and Mulberry) or pick a photo from **My Photos**.
- **Colors** – custom background and border colors.
- **Shape** (rounded, square, pill, speech bubble, thought bubble) and **Word type** (automatic or manual).
- **Hidden in run mode** – hides the button outside edit mode.
- **Language** – speak a single button in a different language.

**Automatic Fitzgerald word-type colors** (under **Settings → Display & Layout**) color buttons automatically by part of speech whenever a button does not have its own color.

**Smart grammar** (off by default under **Settings → Display & Layout**) shows English and Danish word forms right beneath the message bar offline and adapts verbs after pronouns. Buttons with personal recordings and spelling pages are left untouched. With two or more buttons selected, tap the pencil to save **My wording** for them. Wingmate suggests it the next time you choose the same words. Edit or forget saved wordings under **Settings → Display & Layout → My wording**.

### Pages, navigation, and alternate actions

In the button editor, choose whether a button adds/speaks text or opens another page (**Open page**).

You can also assign **Special actions** (such as spell label, space, backspace, clear sentence, go home, speak sentence, word prediction, hold message, pause/resume/stop speech, and open keyboard) and reorder multiple actions.

Under **Alternate actions** in the button editor, you can assign extra actions to **Double tap or double-click**, **Triple tap or triple-click**, **Hold**, or **Right-click** without changing the primary tap. All alternate actions also stay accessible through VoiceOver and Switch Control.

With **After selection**, decide whether a page stays put, returns to the previous page, or jumps back to the start page (for the whole screen in **Screen settings** or per page in **Page settings**). On self-returning pages, a **Stay here** button appears at the top so you can select several buttons in a row.

### Screen and page settings

In edit mode, tap **Editing …** for **Screen settings** or the page name for **Page settings**. You can adjust:

- **Show labels**, **Show symbols**, and label placement (top or bottom)
- **Message bar**, speak button in the message bar, and editable message bar
- button activation (speak and add, add silently, or speak without adding)
- **After selection** navigation behavior
- **Keyguard spacing** (cell gaps and outer margins) to align buttons with a physical keyguard
- **Preload speech** (off by default) to generate and cache audio for all buttons ahead of time using your online voice; note that this uses quota from your speech provider and storage on your device.

**Page background** and **Page background image** (fill or fit) live in the menu under the page name. Screens and pages can inherit defaults or reset local overrides. Tap **Save** at the top when done.

### Share screens

Family, supporters, or teachers can edit your screens from their own iPhone, iPad, Mac, or Android device. Wingmate always keeps a local copy on your device so screens stay usable offline and sync updates when you reconnect.

#### Sync a whole folder (Google Drive, OneDrive, or iCloud Drive)

1. Go to **Settings → Sync**.
2. Tap **Google Drive** or **OneDrive** under **Add connection** (entering your editing code if set) and sign in. Wingmate creates a *Wingmate* folder and keeps screens in it synced.
3. To use an existing synced folder instead (such as one in iCloud Drive), tap **Choose sync folder**.

Use **Disconnect** to stop syncing a connected account.

<img src="images/ios/iphone-indstillinger-synkronisering.png" alt="Sync settings on iPhone" width="300">

#### Share a single screen (iCloud, Google Drive, or OneDrive)

1. Open the three-dot menu on a screen card in the **Screens** library and choose **Remote storage**.
2. To share with another Apple account, choose **iCloud sharing (iPhone / iPad) → Share with iCloud** and invite the person (view-only or edit access). They simply tap the link to open the screen in Wingmate.
3. To share across iOS and Android, pick **Google Drive** or **OneDrive**, save the screen there, and share the file in Drive or OneDrive. On the other device, open it via the cloud-download icon (**Open remote screen**) in the **Screens** library.

<img src="images/ios/iphone-fjernlagring-icloud.png" alt="iCloud sharing in Remote storage on iPhone" width="300">

Changes sync automatically or via **Sync now** under **Settings → Sync**. If the same screen was edited in two places at once, a conflict prompt lets you keep the remote copy, overwrite it with your local copy, or save the remote copy as a new screen. Stop sharing anytime under **Remote storage** (**Stop sharing** or **Leave sharing**); both sides keep their local copies.

## Editing locks and parental controls

Wingmate includes two ways to prevent accidental changes: an app-wide editing code and a per-screen lock. Both restrict editing and settings only. You can still communicate.

### App-wide editing code

Find **Editing access** under **Settings → Parental controls**. When enabled, the code is required both for editing and for changing options on the [Parental controls](#parental-controls) page.

1. Tap **Require editing code**.
2. Enter a 4–8 digit PIN, tap the checkmark (✓), and confirm it.

Afterwards you can use **Change editing code** or **Disable editing code**.

- Repeated wrong entries trigger a brief cooldown.
- The code is PIN-only (it does not use Face ID, Touch ID, or your device passcode) and is excluded from backups, so set it up again after restoring.

> [!WARNING]
> A forgotten editing code cannot be reset from the app. Keep it written down somewhere safe.

### Lock a single screen

**Lock screen** (in the three-dot menu on a screen card) freezes pages and buttons on that screen. Locked screens show a padlock icon and cannot be edited until you choose **Unlock screen** (entering your editing code if set), while continuing to work normally for communication.

### Parental controls

Under **Settings → Parental controls** you can also control symbol search:

- **Search for symbols online** – turn off to prevent searching for new online symbols. Existing button symbols stay intact, and your own photos remain available.
- **Show drawings of nudity and sex** – off by default until you turn it on. Drawings related to abuse always remain searchable so anyone can communicate if something has happened to them.

## Voices

Choose your speech engine during setup or under **Settings → Speech & Language**:

| In setup | In settings | Description | Internet |
| --- | --- | --- | --- |
| **System Text-to-Speech** | **System** | Built-in voices on iPhone, iPad, and Mac, including Personal Voice. | Usually works offline |
| **Azure Cognitive Services** | **Azure** | Natural voices from Microsoft using your own API key. | Requires internet (your own Microsoft account/billing) |
| **Google Cloud Text-to-Speech** | **Google** | Voices from Google using your own API key. | Requires internet (your own Google Cloud account/billing) |
| **ElevenLabs** | **ElevenLabs** | Voices from your ElevenLabs account, including custom or cloned voices. | Requires internet (uses your ElevenLabs quota) |

Pick built-in voices inside Wingmate under **Selected voice** (not only in iOS Settings). Online voices require your own API key from Microsoft, Google, or ElevenLabs, stored in the device Keychain and excluded from backups.

To set up an online voice:

1. Go to **Settings → Speech & Language** and select **Azure**, **Google**, or **ElevenLabs**.
2. Tap **Set up Microsoft Azure**, **Set up Google Cloud**, or **Set up ElevenLabs**. The setup walks you through creating a key.
3. Tap **I have a key**, paste your key (plus **Endpoint or region** for Azure), and tap **Allow and save** to let Wingmate send your text to that provider.

If a key fails validation, your previous configuration stays untouched. You can remove a saved key anytime with **Remove key**.

Next, pick a voice under **Selected voice** and choose your language (plus an optional secondary language if supported). With ElevenLabs, you can guide pacing and delivery with bracketed cues like `[slowly]`.

When ElevenLabs is configured, three extra options appear under **ElevenLabs** in **Settings → Speech & Language**:

- **Usage** – check remaining credits and reset date (requires User read permission on your API key).
- **Design voice** – generate previews from a text description under **Describe the voice** and save your favorite.
- **Clone voice** – record or pick an MP3, WAV, or M4A file, confirm permission to clone, and add the voice to your ElevenLabs account.

If an online voice is temporarily unavailable, Wingmate automatically falls back to your device voice and notifies you without losing your message. Choose that voice for each language under **Settings → Speech & Language → Backup voice**, which appears when an online voice is selected. Wingmate uses the same choice if you later switch to the **System** engine.

Use **Pronunciation dictionary** on the main **Settings** page to customize how names and special words are spoken (does not apply to ElevenLabs). See [elevenlabs-tts.md](elevenlabs-tts.md) and [google-cloud-tts.md](google-cloud-tts.md) for API key setup details.

<img src="images/ios/iphone-indstillinger-tale.png" alt="Speech & Language settings on iPhone" width="300">

## Speak into calls and apps

On iOS 18.2 or newer, Wingmate can speak directly into phone calls and other apps using the microphone through Apple’s built-in **Add Audio in Calls** feature. You need no extra apps.

Set it up under **Settings → Speech & Language → Speak into calls and apps**:

1. Turn on **Add Audio in Calls** in iOS Settings (tap **Open iOS Settings** if shown).
2. Tap **Allow speaking into calls** in Wingmate and grant permission.
3. Optionally enter **Your name** for the in-call introduction sentence.

Once configured, status shows **Ready**. During an active call or app using the microphone, it switches to **Active in this call or app**, and an **Introduce me** button appears in **Typing** so you can introduce yourself in one tap without losing your draft.

## Export and printing

To send a single screen to another device or AAC app, open it, tap **Menu → Export**, and pick a format:

- **Open Board (.obz)** – open format readable by other AAC apps.
- **Export to Grid** – a `.gridset` file for Smartbox Grid 3 (in Grid Explorer, choose **Add Grid Set → Grid set file**; see [Smartbox’s Grid Explorer guide](https://hub.smartboxaac.com/knowledgebase/grid-explorer-in-grid-3/)).

To print a screen, tap **Menu → Export screen as PDF** (typically one landscape A4 page per screen page, with navigation buttons labeled with their target page).

### What transfers to Grid

Pages, button positions and spans, labels, vocalizations, colors, and supported images and recordings carry over. When the message bar is enabled, Wingmate adds a Grid chat row at the top. Wingmate word predictions, custom page elements, background images, and per-button voice overrides do not transfer, and Wingmate does not import `.gridset` files back. The built-in Typing screen cannot be exported.

## Backups

A backup bundles your screens, phrases, settings, images, recordings, speech history, voice selections, and pronunciation dictionary from this device into a single `.wingmate-backup` file. Use it when you switch devices or want to keep a copy safe.

Find **Backup Wingmate** under **Settings → Privacy**:

- **Create backup** saves or shares the backup archive.
- **Restore backup** lets you select a file and tap **Validate and replace**, checking the archive before replacing current device data.

API keys, editing codes, and temporary audio caches are excluded for security (your Azure region is kept), so re-enter keys and any editing code after restoring.

A backup includes local copies of your screens. After restoring a backup, link your screens again to resume syncing. See [Share screens](#share-screens).

> [!WARNING]
> Backup files are not encrypted and may contain personal messages, so store them safely.

See [BACKUP_FORMAT.md](BACKUP_FORMAT.md) for format details.

<img src="images/ios/iphone-sikkerhedskopi.png" alt="Backup under Privacy on iPhone" width="300">

## Settings

Open **Settings** from:

- **Typing** or the **Screens** library: the slider icon in the top right (**Settings panel** in VoiceOver; on iPhone with the keyboard open, tap the **+** button to the left of the text box first).
- **Open screen**: **Menu → Settings panel**.

Use **Search settings** at the top to jump straight to any option. **Pronunciation dictionary** appears directly on the main **Settings** page.

| Section | Includes |
| --- | --- |
| **Speech & Language** | **Input controls** (**Select key**, **Rest mode key**), speech engine, voice, languages, and **Speak into calls and apps** |
| **Display & Layout** | **Partner display**, labels and symbols, grid, **High contrast**, **Automatic Fitzgerald word-type colors**, **Smart grammar**, sizing, and message bar |
| **Accessibility** | Touch timing, **Touch Exit**, feedback (**Speech on select**, **Route Previews to Headphones**), pointer highlight, and **Scanning** |
| **Sync** | Google Drive, OneDrive, or a local folder (iCloud sharing starts from a screen’s menu) |
| **Stats** | **Record stats**, **Save the text**, graphs of messages, time and speed, **Export stats**, **Delete all stats**, **Standardized logging (OBL)** |
| **Privacy** | **Show speech history**, **Likely next messages (experimental)**, screen sentence cache, **Feature Usage Reporting**, backups, and privacy policy |
| **Parental controls** | **Editing access**, **Search for symbols online**, and **Show drawings of nudity and sex** |
| **General** | **Open at Startup**, **Power** (**Power Saving Optimizations**), and restart setup wizard |
| **About and support** | Version, privacy policy, help, email, credits, and source code |

Helpful options worth knowing:

- **Power Saving Optimizations** (under **General → Power**): cuts battery use during iOS Low Power Mode with OLED-black backgrounds, fewer animations, and paused background sync, without changing your voice.
- **Partner display** (under **Display & Layout**): shows your message in large text on a connected external or outward-facing display (**Off**, **While speaking**, or **While typing and speaking**), automatically hidden during setup, settings, PIN entry, and editing.
- **Speech on select** (under **Accessibility**): choose **Immediate** or **Sentence only** (stays quiet until you play the full message).
- **Show speech history** (under **Privacy**): only speech played while this is turned on appears in History.
- **Feature Usage Reporting** (under **Privacy**): opt-in, off by default, and never sends text, keys, or screen content (see [PRIVACY_POLICY.md](../PRIVACY_POLICY.md)).
- **Stats**: shows how long messages take and how often you delete one instead of saying it. Off until you turn on **Record stats**. Stats stay on your device until you choose **Export stats**, with or without the text. It also shows older spoken messages from History, without times.
- **Standardized logging (OBL)** (under **Stats**): local usage log for therapists that stays on your device.

<img src="images/ios/iphone-indstillinger-oversigt.png" alt="Settings overview on iPhone" width="300">

## Accessibility and input

Under **Settings → Accessibility**, tailor how buttons are targeted and selected (**Select key** and **Rest mode key** live under **Input controls** at the top of **Settings → Speech & Language**). Durations are in milliseconds (`1000 ms` = 1 second):

- **Hold to select** – requires holding a button for the set duration (`0` disables it; disables swiping between pages).
- **Dwell to select** – selects a button automatically when a pointer rests on it without clicking (`0` disables it).
- **Select on touch** – activates on initial touch instead of release (disables grid scrolling and swiping between pages, while still honoring **Hold to select**).
- **Touch Exit (slide to correct)** – slide across buttons to preview them, lift on the button you want, or slide away to cancel.
- **Swipe between pages** – swipe left for the next page and right for the previous page.
- **Selection debounce** – ignores rapid accidental repeat taps on the same button.
- **Selection highlight** and **Selection sound** – brief visual outline and sound on activation.
- **Auditory fishing** – whispers button labels as you touch or hover over them.
- **Route Previews to Headphones** – plays auditory previews through connected headphones or an earpiece while spoken messages still play over the speaker.
- **Select key** (under **Speech & Language**) – pick **Space**, **Enter**, **F8**, or **F9** to activate the focused or hovered button.
- **Rest mode key** (under **Speech & Language**) – pauses **Dwell to select** and **Select key**. When either is active, a round pause/play button also appears in the bottom right, and holding **Select key** for 2 seconds toggles rest mode. Normal touch still works while resting.
- **Pointer highlight** – choose **System**, **Ring**, or **Outline** to make the pointer easier to see.

### Scanning

With switch control, iPhone and iPad move the highlight through iOS **Switch Control**, while Wingmate controls which regions are scanned and in what order:

1. Connect your switch and enable **Switch Control** in the iOS **Settings** app under **Accessibility → Switch Control** (see [Apple’s guide](https://support.apple.com/en-us/119835)).
2. In Wingmate, go to **Settings → Accessibility → Scanning** and turn on **Enable scanning**.
3. Pick which regions to include: playback area, input field, phrase grid, category strip, and top bar/settings.
4. Choose **Row-wise**, **Column-wise**, or **Linear** for phrase grid order.

Scanning timing is controlled under **Switch Control** in iOS Settings.

<img src="images/ios/iphone-scanning.png" alt="Scanning settings on iPhone" width="300">

### Eye, head, and switch control

Wingmate works with touch, mouse, trackpad, keyboard, switches, and built-in iOS accessibility features, including Eye Tracking, Head Tracking, **Switch Control**, and Voice Control under iOS **Settings → Accessibility**. See [HEAD_EYE_TRACKING.md](HEAD_EYE_TRACKING.md) for details.

## Troubleshooting

**Online voice isn’t working.** Check your internet connection and verify your API key under **Settings → Speech & Language**. Meanwhile, Wingmate automatically falls back to your device voice without clearing your message.

**Device voices are missing or sound wrong.** Select the voice inside Wingmate under **Settings → Speech & Language → Selected voice**. If a voice is missing from the list, download it in the iOS **Settings** app under **Accessibility → Spoken Content → Voices** (called **Read & Speak** on some versions), then select it back in Wingmate.

**Google Drive or OneDrive isn’t showing under Sync.** Make sure you are on the latest TestFlight build and check **Settings → Sync → Add connection**.

**Can’t import an `.obf` or `.obz` file.** Wingmate says why at the top of the **Screens** library. Password-protected files must be exported again without a password, and a damaged or incomplete file must be exported again from the app it came from.

**Can’t edit a screen.** Check whether the screen has a padlock icon in the **Screens** library (use the three-dot menu → **Unlock screen**) and whether an editing code is set under **Parental controls**.

**Forgot the editing code.** The code is stored locally only and cannot be reset inside the app. Reach out to the developer if you are stuck (see [Send feedback](#send-feedback)).

**History or “Likely next” isn’t showing.** Turn on **Show speech history** and then **Likely next messages (experimental)** under **Settings → Privacy**. After speaking a few different messages, suggestions start appearing, including above the keyboard.

**Symbol search returns nothing or feels slow.** Online search requires internet. Also check **Settings → Parental controls** to make sure online search isn’t disabled or sensitive drawings filtered.

**Audio isn’t going into a call or app.** Make sure you are on iOS 18.2 or newer, **Add Audio in Calls** is turned on in iOS Settings, and Wingmate has permission under **Settings → Speech & Language → Speak into calls and apps**.

**App language looks unexpected.** Wingmate follows your device language automatically when a translation is available.

## Send feedback

Report bugs, request features, or ask questions on GitHub at [github.com/Jdreioe/Wingmate/issues](https://github.com/Jdreioe/Wingmate/issues), or email [wingmate@dreioe.dk](mailto:wingmate@dreioe.dk).

When reporting an issue, please include whether you use iPhone, iPad, or Mac, your Wingmate version, and whether it happens in **Typing** or **Screens**.

## About this manual

Wingmate is free, open-source software licensed under GNU GPL 3.0 on [GitHub](https://github.com/Jdreioe/Wingmate).

This manual covers Wingmate **2026.12.23** on iPhone, iPad, and Mac (TestFlight).
