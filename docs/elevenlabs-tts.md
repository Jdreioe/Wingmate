# ElevenLabs voices

Android and iOS support an ElevenLabs account API key. Impact Program members
can use their own account allowance and voices through this source. Wingmate
does not distribute a shared key or proxy speech through its own server.

In Welcome or Settings → Speech, choose ElevenLabs and open setup. Create a key
with Voices read and Text to Speech access in your ElevenLabs account, paste it,
and choose **Save securely and verify** (**Allow and save** on iPhone and iPad). Enable User read for Usage, Voice
Generation for Voice Design, and Voices write for cloning. Wingmate loads the account voice catalog
before switching engines. Failed verification restores the previous key and
engine. Voice discovery does not spend synthesis credits or verify the key's
Text to Speech permission, so that permission must also be enabled.

With ElevenLabs selected and a key saved, open **Usage** in Speech and language
settings to see credits left, the included allowance, and the reset date when available.
The allowance is for the subscription. API keys can have a separate limit.
When ElevenLabs reports the reset frequency and date, the meter marks the balance
expected at an even spend. **Ahead of pace** means the share of credits used
exceeds the elapsed share of the period by more than five percentage points.
The speech-time estimate assumes 130 words per minute, six characters per word
including spaces, and 0.5 credits per character for the
[Turbo API rate](https://elevenlabs.io/pricing?price.billing_cycle=monthly).
If usage is unavailable, check the key's read access for user information in
ElevenLabs. Speech and voice discovery work with their existing permissions.
Wingmate requests usage when Settings opens with ElevenLabs selected. It keeps
the latest reading visible during refresh and clears it when the key is replaced
or removed.

Choose a voice in the voice picker, then select your language. Account voices
include personal clones and saved library voices. Add or manage those voices in
ElevenLabs, then refresh Wingmate's picker.

In **Speech and language** settings, choose **Design voice** to describe
a voice, listen to generated previews, and save one to your account. Tap trait
chips to add suggestions to the editable description. Wingmate highlights the
traits it recognizes in that description. Choose
**Clone voice** to record in Wingmate or import an MP3, WAV, or M4A recording up
to 10 MB. You can play the sample before uploading. Wingmate sends the recording
to ElevenLabs only after you confirm permission and choose to clone it. You can find ready voices in the existing picker. If ElevenLabs asks for
verification, complete it in ElevenLabs first. Voice creation requires the
appropriate account features and API key write access. Preview generation can
use ElevenLabs credits.

Speech uses the low-latency `eleven_v4_turbo` model and MP3 audio. Write audio tags in square brackets
to direct delivery, such as `[whispers]`, `[laughs]`, or `[sarcastic]`; Wingmate
sends them unchanged. The Typing Screen's Action strip has buttons for common
emotion tags in newly created layouts. Existing saved layouts are kept.
Other voice sources, including system speech fallback, skip tags. Wingmate sends speed
0.7–1.2, but v4 may ignore it; use tags such as `[slowly]` instead. ElevenLabs
does not expose pitch adjustment through this API. v4 ignores SSML breaks, so
explicit pauses such as `<1s>` become `[pause]`, and pauses of 1.5 seconds or
more become `[long pause]`. A request uses the selected voice language;
per-segment language overrides and Wingmate's Azure pronunciation dictionary are
not applied. v4 supports Danish and many other languages. Its normalization of
numbers, dates, and currency differs from other providers.

Speech starts playing while ElevenLabs still generates the rest, on Android, iOS and
the KDE desktop app. Speech that is already cached, preloading, audio export and
speech into calls through Wingmate Call on Android use finished clips. If the connection
breaks off or no audio arrives for 5 seconds (10 seconds for the first audio),
Wingmate goes silent and the backup voice speaks the text again from the start, so
nothing is left out. Only complete clips are cached.

Keys are stored using Android Keystore or this-device-only iOS Keychain items,
separately from Azure and Google credentials. The setup screen can replace or
remove the key. Keys are excluded from Wingmate backups and diagnostics. Requests
use `xi-api-key` headers at `https://api.elevenlabs.io` with redirects disabled.
Provider error bodies are never included in user-visible errors or diagnostics.

Text is sent to ElevenLabs when speech or vocabulary precaching uses this source.
The existing local audio cache avoids repeat requests. On Android, **Preload speech
audio** in Screen or Page settings generates Button audio ahead of use. It is off
by default; Pages inherit their Screen preference unless overridden. Preloading
uses provider credits and device storage, including when selecting a new voice.
Turning it off keeps existing audio and stops subsequent preload requests. Existing system speech
fallback remains available when cloud speech fails. Account quotas and provider
retention policies apply; Wingmate does not request enterprise-only zero retention.
Removing a key does not delete cached audio, History, or ElevenLabs account data.

This source is available on Android and iOS.

References: [account voices](https://elevenlabs.io/docs/api-reference/voices/search),
[synthesis API](https://elevenlabs.io/docs/api-reference/text-to-speech/convert),
[models and languages](https://elevenlabs.io/docs/overview/models),
[audio tags](https://elevenlabs.io/blog/elevenlabs-audio-tags-list).
