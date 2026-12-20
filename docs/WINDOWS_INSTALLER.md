# Windows installer

The `Windows installer` workflow (`.github/workflows/windows-installer.yml`) builds the Qt desktop app from `linuxApp/` into an Inno Setup installer. It then installs, launches, upgrades and uninstalls it on the runner. The artifact is an **unsigned test build** named `Wingmate-<version>-x64-unsigned-setup.exe`. Don't distribute it to Communicators.

## Supported systems

- Windows 10 version 1809 (build 17763) or later, and Windows 11. This is the oldest release Qt 6.10 supports, and Setup refuses older versions.
- x64 only. Setup also allows Windows 11 on Arm, which runs the x64 build under emulation. That configuration is untested.
- No Qt, Java, KDE or Visual C++ redistributable needs to be installed. The package carries all of them.

## What the installer does

- Installs for all users into `Program Files\Wingmate` by default, which requires administrator rights. The first page, or `/CURRENTUSER` on the command line, offers a per-user install under `%LOCALAPPDATA%\Programs\Wingmate` without administrator rights.
- Adds **Wingmate** to the Start menu, plus an optional desktop shortcut.
- Upgrades in place. Setup finds the existing install by its fixed `AppId`, asks a running Wingmate to close and replaces the program files. Before copying, it empties `core`, `runtime`, `qml`, `kf6`, `icons` and `data\locale` so no stale jar or QML module loads.
- Uninstalls from **Settings → Apps** and removes the program files, shortcuts and uninstall entry.

Profiles and preferences live in `%LOCALAPPDATA%\wingmate` (state, the session draft, credentials, recordings, `previews.ini`). Setup never writes there. Upgrades and uninstall leave that folder in place, so a reinstall finds the Communicator's data. To remove it, make a Complete Backup first if needed, then delete the folder by hand.

With a per-user install, Java receives the install path in the Windows ANSI code page. A user folder name outside that code page (for example, Cyrillic on a Danish system) stops the core from starting. The default all-users install is not affected.

## Package layout

| Path | Contents |
| --- | --- |
| `wingmate-kde.exe`, `*.dll` | App, Qt, KDE Frameworks, libintl, zlib and the Visual C++ runtime |
| `qt.conf` | Points Qt at this folder for plugins, `qml` and `translations` |
| `platforms`, `styles`, `multimedia`, … | Qt plugins deployed by `windeployqt` |
| `qml` | Qt and KDE QML modules (Kirigami, Kirigami Addons) |
| `kf6` | KDE runtime plugins |
| `icons/breeze`, `icons/breeze-dark` | Icon themes, chosen by Windows light or dark mode |
| `data/locale` | Wingmate and KDE translations |
| `runtime` | Java 21 runtime trimmed with `jlink` |
| `core` | Kotlin core jars and `classpath.txt` |

A build with `-DWINGMATE_BUNDLED_JVM=ON` loads `runtime\bin\server\jvm.dll` and the jars in `core\classpath.txt` relative to the executable. It never reads `JAVA_HOME`, `PATH` or the developer classpath. Without that option, the build keeps using the checkout's classpath and the linked JDK, as the Windows core workflow does.

## Pinned inputs

| Input | Version | Where |
| --- | --- | --- |
| Qt (MSVC 2022 x64, Multimedia, ShaderTools) | 6.10.3 | workflow `QT_VERSION` |
| KDE Frameworks and Breeze icons | 6.33.0, SHA-256 pinned | `linuxApp/packaging/windows/package.py` |
| Kirigami Addons | 1.16.2, SHA-256 pinned | `package.py` |
| libintl, gettext tools, zlib | vcpkg baseline `4702e381` | `linuxApp/packaging/windows/vcpkg.json` |
| Java | Temurin 21, modules listed in `package.py` | workflow |
| Inno Setup | 6.7.1 | workflow `INNO_SETUP_VERSION` |

The workflow caches the KDE and vcpkg prefixes by Qt version and the hashes of `package.py` and `vcpkg.json`. Changing a pin rebuilds them.

## Build locally on Windows

Use the tools from [Windows core verification](../linuxApp/README.md#windows-core-verification) with Qt 6.10.3 (Multimedia and ShaderTools), Python 3.12, vcpkg and Inno Setup 6.7.1. Run from an x64 Developer PowerShell for Visual Studio 2022 at the repository root. Set `$qt` to the Qt folder (for example `C:\Qt\6.10.3\msvc2022_64`) and `$out` to an empty working folder.

```powershell
vcpkg install --triplet x64-windows --x-manifest-root=linuxApp/packaging/windows --x-install-root="$out\vcpkg"
$vcpkg = "$out\vcpkg\x64-windows"
$env:PATH = "$vcpkg\tools\gettext\bin;$vcpkg\bin;$qt\bin;$env:PATH"
$env:CMAKE_PREFIX_PATH = "$qt;$vcpkg"
python linuxApp/packaging/windows/package.py deps --prefix "$out\kde" --work "$out\kde-work"
.\gradlew.bat :linuxApp:bindings:desktopJvmBundle
cmake -S linuxApp -B "$out\build" -G Ninja -DCMAKE_BUILD_TYPE=Release -DBUILD_TESTING=OFF -DWINGMATE_BUNDLED_JVM=ON "-DCMAKE_PREFIX_PATH=$qt;$out\kde;$vcpkg"
cmake --build "$out\build" --parallel
cmake --install "$out\build" --prefix "$out\app"
python linuxApp/packaging/windows/package.py stage --app "$out\app" --kde "$out\kde" --vcpkg $vcpkg --jdk $env:JAVA_HOME --core linuxApp/bindings/build/desktop/bundle/core --out "$out\stage"
iscc /DAppVersion=1.12.0.0 "/DStageDir=$out\stage" "/DOutputDir=$out" linuxApp\packaging\windows\wingmate.iss
```

`wingmate-kde.exe --self-check` opens the window and the profile, then quits. Exit code 0 means both loaded, 1 means the window failed (missing Qt, QML or KDE files), 2 means the core or profile failed (Java runtime or jars), and 3 means startup took longer than two minutes. Add `--data-dir <folder>` to check against a synthetic profile.

## Verification

### In CI

`linuxApp/packaging/windows/verify-installer.ps1` runs on the runner's clean profile. It stops if `%LOCALAPPDATA%\wingmate` already exists, so it never touches real data. It reports step names and file counts only. It checks that:

1. A silent all-users install succeeds and adds a Start menu shortcut to the installed executable.
2. `--self-check` passes when started from that shortcut's target, with `PATH` reduced to `System32` and `JAVA_HOME`, `CLASSPATH` and the Qt/QML path variables removed. The first start creates the synthetic profile.
3. Installing again with the same `AppId` (the upgrade path) leaves every profile file unchanged and keeps the install folder. The self-check then passes against the existing profile.
4. Silent uninstall removes the executable, shortcut and uninstall entry, and leaves the profile unchanged.

CI does not speak, play audio, test Narrator or upgrade from an earlier release, because no earlier release exists yet.

### On a clean Windows machine

Use a Windows 10 22H2 or Windows 11 x64 machine or VM with no Qt, Java or Visual Studio installed, signed in to a test account.

1. Download the CI artifact and run Setup. Expect a SmartScreen warning for the unsigned file. Choose **More info → Run anyway**.
2. Launch **Wingmate** from Start. Confirm the Fluent appearance and Breeze icons in light and dark mode, and Danish translations when Windows is set to Danish.
3. Disconnect the network. Choose Windows (offline) in Settings → Speech, then speak a synthetic Message from Typing and from a Screen.
4. Create a synthetic profile: a Phrase, a Screen from a Starter Vocabulary, a changed setting and an unsent draft. Quit.
5. Run a newer artifact's Setup, or the same one, while Wingmate is open. Confirm Setup asks to close it, then that the Phrase, Screen, setting and draft remain after the upgrade.
6. Uninstall from **Settings → Apps**. Confirm the Start menu entry and `Program Files\Wingmate` are gone and `%LOCALAPPDATA%\wingmate` remains. Reinstall and confirm the profile loads.
7. Repeat steps 1 to 3 with a per-user install (`/CURRENTUSER`) on an account without administrator rights.

## Signing

Nothing is signed. Windows shows SmartScreen and "Unknown publisher" prompts, and some managed devices block unsigned installers. Before distributing to Communicators:

- Obtain an Authenticode code-signing certificate (OV, EV or Azure Trusted Signing) for the publisher name shown in Setup.
- Sign `wingmate-kde.exe` and the other first-party binaries before Inno Setup packages them. Configure Inno Setup's `SignTool` so it signs Setup and its uninstaller, with an RFC 3161 timestamp.
- Keep the certificate or signing credentials in a protected release environment, never on pull request builds, and drop `-unsigned` from `OutputBaseFilename` only for signed builds.

Third-party license notices for Qt, KDE Frameworks, OpenJDK and gettext are not yet assembled in the package. Add them before public distribution.
