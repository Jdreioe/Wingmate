; Inno Setup 6.3+ script for the Wingmate Windows desktop app.
;   iscc /DAppVersion=1.12.0.42 /DStageDir=<package.py stage --out> /DOutputDir=<dir> wingmate.iss
; Profiles and preferences live in %LOCALAPPDATA%\wingmate, outside {app}. Setup never writes
; there, so upgrades and uninstall leave a Communicator's data alone.

#ifndef AppVersion
  #error Define AppVersion as four numbers, for example /DAppVersion=1.12.0.0
#endif
#ifndef StageDir
  #error Define StageDir as the folder from package.py stage
#endif
#ifndef OutputDir
  #define OutputDir "."
#endif

[Setup]
; Never change AppId: Setup finds the existing installation to upgrade by it.
AppId={{877F1CB2-CA28-4A38-8AE0-9AB2814AE8B5}
AppName=Wingmate
AppVersion={#AppVersion}
AppVerName=Wingmate {#AppVersion}
AppPublisher=Wingmate Contributors
AppPublisherURL=https://github.com/jdreioe/Wingmate
AppSupportURL=https://github.com/jdreioe/Wingmate/issues
VersionInfoVersion={#AppVersion}
DefaultDirName={autopf}\Wingmate
DefaultGroupName=Wingmate
DisableProgramGroupPage=yes
; All users by default; the dialog and /CURRENTUSER allow a per-user install without admin rights.
PrivilegesRequired=admin
PrivilegesRequiredOverridesAllowed=dialog commandline
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
; Windows 10 1809, the oldest release Qt 6.10 supports.
MinVersion=10.0.17763
UninstallDisplayIcon={app}\wingmate-kde.exe
UninstallDisplayName=Wingmate
SetupIconFile=..\..\data\wingmate.ico
LicenseFile={#StageDir}\LICENSE.txt
WizardStyle=modern
Compression=lzma2/max
SolidCompression=yes
; Restart Manager asks to close a running Wingmate before its files are replaced.
CloseApplications=yes
OutputDir={#OutputDir}
; Unsigned until a signing certificate is configured (docs/WINDOWS_INSTALLER.md).
OutputBaseFilename=Wingmate-{#AppVersion}-x64-unsigned-setup

[Languages]
Name: "en"; MessagesFile: "compiler:Default.isl"
Name: "da"; MessagesFile: "compiler:Languages\Danish.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"; Flags: unchecked

[InstallDelete]
; Folders owned by the app whose old contents could be loaded by mistake after an upgrade.
Type: filesandordirs; Name: "{app}\core"
Type: filesandordirs; Name: "{app}\runtime"
Type: filesandordirs; Name: "{app}\qml"
Type: filesandordirs; Name: "{app}\kf6"
Type: filesandordirs; Name: "{app}\icons"
Type: filesandordirs; Name: "{app}\data\locale"

[Files]
Source: "{#StageDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\Wingmate"; Filename: "{app}\wingmate-kde.exe"
Name: "{autodesktop}\Wingmate"; Filename: "{app}\wingmate-kde.exe"; Tasks: desktopicon

[Run]
Filename: "{app}\wingmate-kde.exe"; Description: "{cm:LaunchProgram,Wingmate}"; Flags: nowait postinstall skipifsilent
