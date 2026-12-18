# Pointer input and Rest mode

Wingmate works with ordinary OS pointer and keyboard events. A mouse, trackpad,
head pointer, eye pointer, or adaptive switch can therefore use the same interface.

## Wingmate interaction settings

Open **Settings → Interaction** (inside **Accessibility** on clients that use
settings tabs) to configure:

- **Hover to select**: keep the pointer over a communication target to use it.
- **Select key**: press Space, Enter, or a chosen function key to use the target
  under the pointer or keyboard focus. Holding the key activates only once.
- **Rest mode key**: pause or resume Hover to select and the Select key.
- **Pointer emphasis**: keep the system pointer or emphasize the current target
  with a larger high-contrast ring or outline.

The Rest mode control stays at the bottom edge of the workspace. While resting,
ordinary taps and clicks continue to work, and resuming starts a fresh hover timer.
The paused status appears as a notification next to the control and goes away on
its own after a few seconds; the control itself remains available to resume.

## iPhone and iPad Eye Tracking

On a supported device with iOS or iPadOS 18 or later, open **Settings →
Accessibility → Eye Tracking**, enable Eye Tracking, and complete calibration.
The system pointer and dwell action work with Wingmate's normal buttons. Apple’s
current instructions are at
<https://support.apple.com/guide/iphone/control-iphone-with-the-movement-of-your-eyes-iph66057d0f6/ios>.

Switch Control can also combine Eye Tracking or Head Tracking with a configured
Select Item switch. Wingmate leaves these native actions intact.

## Android

Android accepts external mouse, keyboard, switch, and OS-provided pointer events.
Pointer emphasis adds to the system pointer; it never hides or replaces it.

## Windows eye trackers

Use the eye tracker's own system pointer, for example TD Control's gaze mouse on
Tobii Dynavox devices. Wingmate reads it as an ordinary pointer. Turn off Wingmate's
**Dwell-to-Select** if the system pointer already clicks by dwell.

## Linux: Gaze Control with tobiifreed (KDE Plasma)

Wingmate Gaze is a small user service that moves the pointer with your eyes across the
whole Plasma desktop and clicks when you look steadily at one spot. Wingmate is a
normal pointer app on top of it, the same as on Windows.

The service reads gaze from [tobiifreed](https://github.com/Aetherall/tobiifree), an
independent open-source driver for some Tobii trackers. Wingmate doesn't bundle or
install tobiifreed and doesn't use Tobii's own SDK.

### Set up

1. Install and start tobiifreed yourself, following its instructions. It must create
   `$XDG_RUNTIME_DIR/tobiifreed/gaze.sock`. Prefer udev rules that grant access to the
   signed-in user (`TAG+="uaccess"`) over world-writable `MODE="0666"`.
2. tobiifreed's debug output can include gaze positions. Run it without debug logging,
   or send its output to `/dev/null` instead of a log file.
3. Install Wingmate with `bash scripts/install-linux-kde.sh`. This also installs
   `wingmate-gaze` and its systemd user unit.
4. In Wingmate, open **Settings → Accessibility → Gaze Control** and turn on
   **Control the pointer with your eyes**. Wingmate starts the service now and at every
   login.
5. Plasma asks once whether Wingmate Gaze may control the pointer. Allow it. Plasma
   remembers the choice. If you decline, use **Ask for pointer permission again**.
6. If **Dwell-to-Select** is on, choose **Turn off Wingmate's Dwell-to-Select**.
   Otherwise each gaze click is followed by a second selection.

### Use

- A ring fills where you look. When it closes, the service clicks at the centre of
  your fixation.
- **Gaze dwell time**, **Movement tolerance** and **Blink tolerance** control how long
  to look, how far your gaze may wander, and how long a blink may last without
  restarting the ring.
- Each screen corner can pause or resume gaze clicks, or bring Wingmate to the front.
  While paused, the pointer still follows your gaze, but only the Rest corner works.
- The service uses the primary screen. To use another one, set
  `display=<screen name>` in `~/.config/wingmate/gaze.conf` (the names are listed by
  `kscreen-doctor -o`).

### Recover

- **tobiifreed is not running**: start tobiifreed. The service reconnects by itself.
- **No eyes detected**: check the tracker's position and calibration in tobiifreed.
- **Not supported tobiifreed version**: update tobiifreed. The service never guesses
  at a format it doesn't recognise.
- To stop gaze control without Wingmate, run
  `systemctl --user disable --now app-io.github.jdreioe.wingmate.gaze.service`.
- To revoke the pointer permission, remove Wingmate Gaze under **System Settings →
  Application Permissions**, or delete `~/.local/state/wingmate/gaze-portal.state`.

The service keeps no gaze history, and it doesn't log gaze positions.
