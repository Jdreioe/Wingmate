# Windows virtual microphone: feasibility study

Issue: [#496](https://github.com/Jdreioe/Wingmate/issues/496) · Parent: [#489](https://github.com/Jdreioe/Wingmate/issues/489) · Researched 2026-12-15

## Decision

**Don't build or ship a Wingmate audio driver.** On Windows, Speak into Calls should route to a virtual audio cable that the Communicator or their support person installs separately. VB-CABLE is the reference cable. Wingmate should not bundle it. Wingmate does the mixing in the app: speech plus, optionally, the real microphone. Private cues never go to the cable. This matches the Linux model (`linuxApp/src/AudioSpeechEngine.cpp`), where Wingmate creates a PipeWire sink and source and controls what goes into them.

Ordinary playback (#492) doesn't depend on this decision. Start implementation only after the controlled Windows test below passes. None of the claims marked *untested* have been measured.

## Why not a custom driver

Windows has no user-mode way to create a capture endpoint that other apps can select. Audio drivers are kernel mode: PortCls/WaveRT, or ACX, which Microsoft built on KMDF rather than UMDF to avoid task-switching latency ([ACX overview][acx]). Process loopback (`AUDIOCLIENT_ACTIVATION_TYPE_PROCESS_LOOPBACK`) only lets Wingmate *capture* audio. It doesn't publish a device that Zoom or Teams can pick ([process loopback params][ploop]). I found no inbox virtual microphone API in Microsoft documentation as of this date.

A driver of our own would cost:

| Cost | Evidence |
|---|---|
| Kernel signing. New kernel drivers must be signed through the Microsoft Dev Portal on fresh Windows 10 1607+ installs with Secure Boot | [Kernel-mode code signing policy][kmcs], [1607 change][1607] |
| An EV code-signing certificate and a Partner Center hardware account for attestation submission | [Attestation signing][attest], [Code signing requirements][csreq] |
| Full WHCP certification (HLK runs) for retail distribution through Windows Update. Attestation-signed retail drivers aren't published there | [Attestation signing][attest] |
| Kernel code. A bug crashes the machine of someone who may depend on Wingmate to communicate | Engineering judgement |
| Admin install, reboot, x64 + ARM64 builds, retesting on every Windows feature update | Same burden VB-Audio documents for its own driver ([VB-CABLE][vbcable]) |

These costs don't fit a P3 hobby-scale desktop port. A driver is only worth revisiting if a funded Windows release needs a branded single-install experience.

## Options compared

| | A. External virtual cable (recommended) | B. Bundle VB-CABLE in the installer | C. Own signed driver |
|---|---|---|---|
| Setup | User or support person installs the cable once (admin rights, reboot) ([VB-CABLE][vbcable]); Wingmate detects it | Silent install allowed, but still admin and reboot | Our installer, admin, possibly reboot |
| Permissions | Admin only for the cable install. Speech-only needs no mic permission. Mic mixing needs desktop microphone access | Same | Same, plus our driver signing |
| Licensing | User's relationship with VB-Audio | Allowed only if the end user can identify VB-CABLE and donate. Distribution in companies, institutions or public administrations requires the distributor to buy licenses (suggested minimum 100 for USD/EUR 361) ([VB-Audio licensing][vblic]). Many AAC devices are provisioned by institutions, so this obligation would often apply | None external |
| Latency | *Untested.* Speech is not lip-synced, so a few tens of ms is acceptable; mic mixing is more sensitive | Same as A | Controllable, but only after significant work |
| Compatibility | Current VB-CABLE pack lists XP–Windows 11, 32/64-bit and ARM64 ([VB-CABLE][vbcable]); works with MME, DirectSound, KS and WASAPI apps | Same | Our own test matrix |
| Maintenance | Device detection and routing only | Plus tracking vendor packages and licensing counts | Kernel driver lifecycle (above) |

Commercial alternative: Virtual Audio Cable (Eugene Muzychenko, unrelated to VB-Audio) sells per-user licenses. Its site offers custom developer builds, but it publishes no bundling terms ([VAC purchase][vac]; the site rejects automated fetches, so this is from a search snapshot of the page). Option A doesn't care which cable is installed, so users can choose it themselves.

## Control design for option A

The Windows audio engine mixes every render stream sent to the cable's playback side ("CABLE Input"). Call apps capture the cable's recording side ("CABLE Output") ([VB-CABLE][vbcable]). Wingmate therefore needs only render streams, plus one capture stream when mic mixing is on:

```
Wingmate speech ──────────────▶ CABLE Input ──▶ CABLE Output ──▶ Zoom/Teams/Meet
Real mic (capture) ─[mute]────▶ CABLE Input
Wingmate speech (monitor) ────▶ default speakers/headphones
Scanning & UI cues ───────────▶ default speakers/headphones only
```

**Explicit controls.** Use the same three controls as Linux: Call audio on or off, Mix my microphone on or off, and a microphone picker. Muting the mic stops the passthrough stream inside Wingmate. It does not change the Windows device mute, so other apps aren't affected. Show the active state as text ("Active: Wingmate + Headset mic"), not colour alone.

**Device selection and changes.** Enumerate endpoints and subscribe to add, remove and default changes. Use `QMediaDevices::audioInputsChanged` and `audioOutputsChanged` in Qt ([QMediaDevices][qmd]), or `IMMNotificationClient` directly ([IMMNotificationClient][mmn]). Rules, mirroring `isRealPhysicalMicSource`:
- Never offer the cable's recording endpoint as "my microphone". Mixing it back into CABLE Input creates a feedback loop.
- If the cable disappears, call audio becomes Unavailable and stays off. It never falls back to another output on its own.
- If the chosen mic disappears, stop mixing and say so. Speech keeps working.
- Cables are identified by a user-confirmed device choice, not just the "CABLE" name match. Use the name match only as the default suggestion.

**Feedback prevention.** Speech has two paths: the call and the local monitor. With mic mixing on, the real microphone picks up the local monitor from the speakers, so the call hears speech twice with a delay. The call app's echo canceller won't help because the monitor isn't its own render stream (*untested*). Default the monitor off while mic mixing is on, or recommend headphones in the UI.

**Ducking.** When a call app opens a communications stream, Windows by default attenuates all non-communication streams by 80% ([Default ducking][duck]). Wingmate's render to CABLE Input is such a stream, so speech could arrive in the call 80% quieter (*untested*). Mitigation: opt Wingmate's session out with `IAudioSessionControl2::SetDuckingPreference(TRUE)`. It takes effect after the stream restarts ([SetDuckingPreference][setduck], [Disabling ducking][noduck]). Don't tag the stream `AudioCategory_Communications`, because that would make Wingmate itself duck other audio ([AUDIO_STREAM_CATEGORY][cat]). This probably needs a small Win32 call outside Qt Multimedia.

**Private cues.** Auditory scanning, dwell and UI sounds use a separate sink bound to the default output. Their code path never sees the cable device ID. Same rule as Linux ("never to Call Virtual Mic").

**Permissions.** Speech-only routing renders audio and doesn't need microphone access. Mic mixing does. Today Windows controls desktop apps with one "Let desktop apps access your microphone" switch ([Microsoft Support][perm]). Insider builds are moving to per-app prompts, and apps without a verifiable publisher are labelled *Unsigned* in the prompt ([Windows IT Pro Blog, 2026-09-23][perapp]). This is another reason for the code-signed installer in #495. Handle denial as a visible "microphone blocked" state with a link to Settings, and keep speech-only working.

**Latency.** Shared-mode WASAPI historically used 10 ms engine buffers. Windows 10+ can go lower with `IAudioClient3` when the driver supports it ([Low latency audio][lla], [IAudioClient3][iac3]). Mic passthrough adds a capture buffer, a render buffer and the cable's internal buffer. Measure this before promising "live" mixing. Speech-only latency is not user-visible in practice.

## Controlled Windows test (not run)

No Windows machine was available for this study. Run the following on a clean Windows 11 VM or spare machine with VB-CABLE installed. Use synthetic signals only, never real phrases or a real voice:

1. **Signals.** Speech = Wingmate speaking a fixed synthetic test string, or a 440 Hz tone burst played through the speech path. Microphone = a 1 kHz tone fed through a second virtual cable or a USB loopback, selected as "my microphone". Private cue = a scanning cue at a distinct pitch.
2. **Recorder.** Record "CABLE Output" locally (Audacity WASAPI or `ffmpeg -f dshow`) while a stub call app has a communications stream open on the default device. The Windows Voice Recorder app is a valid stand-in.
3. **Pass criteria.**
   - Speech present. Mic tone present only while mixing is on and unmuted.
   - Cue absent in every case.
   - Speech level unchanged while the communications stream is open (ducking).
   - Unplugging the mic or uninstalling the cable produces the documented state, not silence or a fallback.
   - Record the round-trip latency of the mic tone.
4. **Logs.** Device names, states and timings only. No text, audio files or account data leave the test machine.

## Untested assumptions

- How much audio VB-CABLE's internal buffer adds, and whether mic passthrough stays below about 60 ms end to end.
- Whether default ducking actually attenuates a render stream targeting CABLE Input, and whether `SetDuckingPreference(TRUE)` prevents it.
- Whether Qt Multimedia's WASAPI backend exposes the stable endpoint IDs needed to remember a cable and mic across reboots.
- Whether call apps' echo cancellation removes local monitor leakage (assumed not).
- Whether VB-CABLE's current signing status and behaviour under Memory Integrity (HVCI) on Windows 11 cause install friction for non-technical users.
- Whether the per-app microphone prompt ships to stable Windows, and how it treats unsigned Qt executables.

## Implementation work (to file separately, after the test passes)

1. Windows call-audio routing in the Qt client: device detection, cable selection, speech and monitor sinks, and the fail-closed Unavailable state.
2. Optional mic passthrough with mute, picker, cable exclusion, permission-denied state and monitor-off default.
3. Ducking opt-out for the cable session (Win32, behind a small platform seam).
4. Setup guidance in `docs/MANUAL.md`: what a virtual cable is, where to get one, and the licensing note for institutions.

[acx]: https://learn.microsoft.com/en-us/windows-hardware/drivers/audio/acx-audio-class-extensions-overview
[ploop]: https://learn.microsoft.com/en-us/windows/win32/api/audioclientactivationparams/ns-audioclientactivationparams-audioclient_process_loopback_params
[kmcs]: https://learn.microsoft.com/en-us/windows-hardware/drivers/install/kernel-mode-code-signing-policy--windows-vista-and-later-
[1607]: https://techcommunity.microsoft.com/blog/windowshardwarecertification/driver-signing-changes-in-windows-10-version-1607/364894
[attest]: https://learn.microsoft.com/en-us/windows-hardware/drivers/dashboard/code-signing-attestation
[csreq]: https://learn.microsoft.com/en-us/windows-hardware/drivers/dashboard/code-signing-reqs
[vbcable]: https://vb-audio.com/Cable/
[vblic]: https://vb-audio.com/Services/licensing.htm
[vac]: https://vac.muzychenko.net/en/purchase.htm
[qmd]: https://doc.qt.io/qt-6/qmediadevices.html
[mmn]: https://learn.microsoft.com/en-us/windows/win32/api/mmdeviceapi/nn-mmdeviceapi-immnotificationclient
[duck]: https://learn.microsoft.com/en-us/windows/win32/coreaudio/stream-attenuation
[setduck]: https://learn.microsoft.com/en-us/windows/win32/api/audiopolicy/nf-audiopolicy-iaudiosessioncontrol2-setduckingpreference
[noduck]: https://learn.microsoft.com/en-us/windows/win32/coreaudio/disabling-the-ducking-experience
[cat]: https://learn.microsoft.com/en-us/windows/win32/api/audiosessiontypes/ne-audiosessiontypes-audio_stream_category
[perm]: https://support.microsoft.com/en-us/windows/turn-on-app-permissions-for-your-microphone-in-windows-94991183-f69d-b4cf-4679-c98ca45f577a
[perapp]: https://techcommunity.microsoft.com/blog/windows-itpro-blog/giving-you-more-control-over-camera-microphone-and-location/4559374
[lla]: https://learn.microsoft.com/en-us/windows-hardware/drivers/audio/low-latency-audio
[iac3]: https://learn.microsoft.com/en-us/windows/win32/api/audioclient/nn-audioclient-iaudioclient3
