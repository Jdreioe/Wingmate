# Privacy Policy for Wingmate

**Last Updated: December 24, 2026**

Wingmate ("the App") is developed by Jonas Dreiøe in Denmark, who is responsible for the App ("we"). Contact: [wingmate@dreioe.dk](mailto:wingmate@dreioe.dk).

This Privacy Policy explains how the App handles your information. In short: there is no Wingmate account, your messages are stored on your device, and nothing leaves it except in the situations described below.

## 1. Data Collection and Usage

### 1.1 Local Data
The majority of the data you create or store in Wingmate stays on your device. This includes:
- **Phrases and Categories**: Any text you save for quick access.
- **Screens and Pages**: Visual vocabulary, symbols, personal images, recordings, sounds, and layout choices.
- **Speech History**: A record of the text you have asked the App to speak.
- **Stats**: Off by default. If you turn on stats in Settings, the App records how long your messages take, whether you say or delete them and, unless you turn it off, their text, including messages you deleted. Stats are never sent to us or to Aptabase and are not part of any backup. They leave your device only if you export them, and are deleted after a year or when you delete them. To show older messages, the Stats page also reads your speech history on the device, and an export includes them. An exported file is not encrypted.
- **Prediction Model**: A mathematical model (n-grams) built from your speech history to provide word and letter suggestions. This model is generated and stored locally on your device.
- **Pronunciation Dictionary**: Custom pronunciations you have defined.
- **My wording**: The words you choose and how you want them said, saved only when you press Save.
- **App Settings**: Your preferences for voice, language, and UI scaling.
- **Backups**: Backup archives are created only when you request one and are saved or shared through a location you choose. They are not encrypted and may contain private communication data.
- **Device Backups**: If your device is set up to back itself up, for example to iCloud or your Google account, Wingmate's data, except stats, may be part of that backup. Apple's or Google's terms apply to it. Saved service keys cannot be used from such a backup on another device.

### 1.2 External Services (Text-to-Speech)
Wingmate can use third-party services to convert text into speech. Each online service is optional, needs your own account or key, and is used only after you choose it. On iPhone and iPad, Wingmate asks for your permission once for each online service: when you save its key or, if you already had one, the next time you choose that service. You can switch back to a device voice at any time in Settings.

- **Microsoft Azure Speech Services**: When you use voices provided by Azure, the text you ask Wingmate to speak is sent to Microsoft's servers to be processed into audio, using your own Azure key. The key is stored in the device's secure credential store and is never included in Wingmate backups. The text is handled according to Microsoft's privacy and data retention policies.
- **Google Cloud Text-to-Speech**: When you select Google Cloud voices, the text you ask Wingmate to speak is sent directly to Google's Text-to-Speech API using the API key you provide. The key is stored in the device's secure credential store, is never included in Wingmate backups, and is sent only to Google's fixed Text-to-Speech HTTPS endpoint.
- **ElevenLabs**: When selected, text is sent directly to ElevenLabs using your own API key. The key stays in Android Keystore-backed storage or iOS Keychain and is excluded from Wingmate backups. ElevenLabs account terms, usage limits, and retention policies apply, including provider-side generation history. If you choose to clone or design a voice, the recording or description you provide is sent to ElevenLabs too.
- **System Voices**: If you use your device's built-in text-to-speech engine, data handling is subject to your operating system's privacy policy (e.g., Google's on Android, Apple's on iOS).

### 1.3 Optional Feature Usage Reporting
Wingmate includes optional, **opt-in** feature usage reporting on Android and iOS using Aptabase.

- **Default state**: Disabled by default.
- **Control**: You can enable or disable this at any time in Settings.
- **What may be reported**: Anonymous feature interaction events, such as opening screens, playback button usage, phrase/category management actions, board import/board editor actions, and voice/language/settings changes, together with the app version, operating system and version, device language, and (on Android) device model.
- **What is not reported**: Phrase text, vocalization text, Azure keys, board JSON content, and local file paths.
- **Purpose**: To understand which features are used and improve app quality.
- **Approximate location**: Aptabase derives a country and region from the connection's IP address and stores those; it never stores the IP address itself.
- **Provider privacy model**: Aptabase does not use device identifiers, cookies, fingerprinting, or long-term user identification for these anonymous events.

### 1.4 Symbols, Templates and Imports
- **Online symbol search**: The word you search for is sent to a small Wingmate service hosted by Cloudflare, which forwards it to [OpenSymbols](https://www.opensymbols.org). Your IP address is used briefly to limit the number of searches. Wingmate's service does not store searches or IP addresses. Symbols may also be searched for and downloaded directly from [ARASAAC](https://arasaac.org), and symbol images are downloaded from the site that hosts them. Those sites receive your IP address, as with any download.
- **Starter vocabularies and word lists**: When you choose to download one, it comes from GitHub or Codeberg, and its symbols come from ARASAAC.
- **Google Docs import**: If you import a speech from a public Google Docs link, the App downloads that document from Google.

### 1.5 Sharing and Syncing Screens
Syncing is off until you connect it. Only the Screens you link are stored outside your device, including their names, words, images and recordings. Messages and Speech History are not synced.
- **Google Drive and OneDrive**: Screens are stored in your own account. Sign-in tokens stay in the device's secure credential store. In Google Drive, the App can only reach files it created or that you opened with it. Information received from Google APIs is used only to provide this syncing, and its use follows the [Google API Services User Data Policy](https://developers.google.com/terms/api-services-user-data-policy), including the Limited Use requirements.
- **iCloud sharing (iPhone and iPad)**: Screens you share are stored in your own iCloud account and are visible to the people you invite.
- **Linked files and folders**: Screens are saved where you choose. The provider of that storage may sync them.

We cannot see any of this content. You can disconnect at any time in Settings.

## 2. Data Storage
The data in Section 1.1 is stored locally using each platform's application storage, media files, and secure credential storage. We do not have access to this data, and we do not store it on servers of our own.

## 3. Data Sharing
- **Phone calls and other apps**: If you turn on speaking into calls, the people in the call hear what Wingmate says. Wingmate does not record or listen to the call.
- **Manual Sharing**: You can choose to share audio files generated by the App using your device's system share sheet or by copying them to the clipboard.
- **No Third-Party Selling**: We do not sell or trade your data to third parties.

## 4. Your Rights
Since your data is stored locally, you have full control over it:
- **Access and Correction**: You can view and edit your phrases and settings within the App.
- **Deletion**: You can clear your speech history or delete saved phrases at any time. Uninstalling the App will typically remove all locally stored data.

For data held by an online service you chose, such as ElevenLabs, Google, Microsoft or Apple, use that service's own account settings. If you believe your data has been handled wrongly, you can complain to your data protection authority. In Denmark that is [Datatilsynet](https://www.datatilsynet.dk).

## 5. Children
Wingmate may be used by children together with family, teachers or therapists. The App has no advertising and does not knowingly collect personal information from children.

## 6. Changes
Changes are published on this page with a new date. Earlier versions can be seen in the page's history on GitHub.

## 7. Contact Us
Write to [wingmate@dreioe.dk](mailto:wingmate@dreioe.dk) with any question about this Privacy Policy.
