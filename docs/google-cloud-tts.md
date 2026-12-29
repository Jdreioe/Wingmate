# Google Cloud Text-to-Speech (BYOK)

Wingmate can use a Google Cloud API key supplied by the user on Android and iOS.
Wingmate does not provide a shared Google credential or proxy speech
through a Wingmate server.

## Setup

Wingmate's Welcome flow and Settings → Speech both provide the same guided
setup. It links directly to the relevant Google Cloud pages and walks through:

1. Creating or selecting a Google Cloud project with billing configured.
2. Enabling the Cloud Text-to-Speech API.
3. Creating an API key and restricting its API access to Cloud Text-to-Speech.
4. On Android or iOS, adding the application restriction shown by Wingmate.
   Wingmate supplies the matching application identity headers on requests.
5. Pasting the key into Wingmate and choosing **Save securely and verify**. On iPhone and iPad
   this step also says that text is sent to Google, and the button is **Allow and save**.

Wingmate verifies the candidate by loading the Google voice catalog before it
switches speech engines. If verification fails, the candidate is removed and
the previous credential and engine selection are restored.

## Voices

The voice picker offers Google's Chirp 3 HD voices only. Google's other models
(Gemini, Studio, Neural2, WaveNet and Standard) are left out because users could
not tell them apart. Someone who already chose one of those voices keeps it until
they pick another.

Google's locale-prefixed catalog rows are combined by speaker, so one `Achird`
entry contains every locale in which Google offers Achird.

As of December 2026, Google has no Chirp 3 HD voices for `af-ZA`, `am-ET`, `ca-ES`,
`cmn-TW`, `eu-ES`, `fil-PH`, `gl-ES`, `is-IS`, `ms-MY` and `pt-PT`. Use another
speech engine for these.

Chirp 3 HD does not support pitch, so Wingmate's pitch setting has no effect on it.

## Playback while Google generates the speech

Speech starts as soon as the first audio arrives instead of when the clip is
finished. This uses `StreamingSynthesize`, which Google documents for gRPC only.
Wingmate calls it over plain HTTPS, and asks for a finished clip from
`text:synthesize` when Google refuses it. `GoogleTtsClient.stream` decides which
of the two is used:

- On Android and iOS, Messages with pauses or a second language need SSML, which
  streaming does not accept, so they play once the clip is finished. Linux and
  Windows request each part separately and stream them.
- The same goes for speech sent into a phone call with Wingmate Call, for Button
  audio prepared in advance, and for the older voices above.

Streamed speech is uncompressed: 24 kHz, 16-bit, mono. It needs a connection of
about 400 kbit/s to play without gaps, and kept clips are about 12 times larger
than the MP3 of a finished clip.

## Credential and phrase handling

- The key is stored separately from Azure credentials using Android Keystore or
  iOS Keychain.
- Wingmate status APIs expose only whether a key is configured.
- Keys are excluded from `.wingmate-backup` archives and diagnostics.
- The key is sent in the `x-goog-api-key` header, never in a URL.
- Credential-bearing requests use the fixed
  `https://texttospeech.googleapis.com` authority and do not follow redirects.
- Text is sent to Google only when Google Cloud is the selected speech engine.

System text-to-speech remains available when no key is configured, the device
is offline, or Google synthesis fails. Google usage, quotas, billing, retention,
and availability remain governed by the user's Google Cloud project and terms.

References: [Text-to-Speech synthesis API](https://cloud.google.com/text-to-speech/docs/reference/rest/v1/text/synthesize),
[voice list API](https://cloud.google.com/text-to-speech/docs/reference/rest/v1/voices/list),
[Chirp 3 HD](https://cloud.google.com/text-to-speech/docs/chirp3-hd),
[Google API key best practices](https://cloud.google.com/docs/authentication/api-keys-best-practices).
