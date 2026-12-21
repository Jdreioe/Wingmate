<#
.SYNOPSIS
Installs, launches, upgrades and uninstalls a Wingmate installer and checks the profile survives.

.DESCRIPTION
Run on a clean Windows machine or test account. The launch uses the default profile folder
(%LOCALAPPDATA%\wingmate), so the script stops if that folder already exists rather than touch a
real Communicator's data. The profile it creates is the synthetic one from a first start.
Output names steps and counts only, never profile contents.

.PARAMETER Installer
Setup executable to install first.

.PARAMETER Upgrade
Setup executable installed over the first. Defaults to the same file, which takes the same
upgrade path (same AppId, existing folder).
#>
param(
    [Parameter(Mandatory)] [string] $Installer,
    [string] $Upgrade = $Installer
)
$ErrorActionPreference = 'Stop'

$AppKey = 'Software\Microsoft\Windows\CurrentVersion\Uninstall\{877F1CB2-CA28-4A38-8AE0-9AB2814AE8B5}_is1'
$ProfileDir = Join-Path $env:LOCALAPPDATA 'wingmate'
$Shortcut = Join-Path $env:ProgramData 'Microsoft\Windows\Start Menu\Programs\Wingmate.lnk'
$TempDir = if ($env:RUNNER_TEMP) { $env:RUNNER_TEMP } else { $env:TEMP }

function Fail([string] $Message) { throw "verify-installer: $Message" }

function Invoke-Setup([string] $Path, [string] $Step) {
    Write-Host "==> $Step"
    $log = Join-Path $TempDir "wingmate-$($Step -replace '\W', '-').log"
    $p = Start-Process $Path -ArgumentList '/VERYSILENT', '/SUPPRESSMSGBOXES', '/NORESTART', '/ALLUSERS', "/LOG=`"$log`"" -Wait -PassThru
    if ($p.ExitCode -ne 0) { Fail "$Step exited with $($p.ExitCode); see $log" }
}

function Get-InstallDir {
    $key = Get-ItemProperty "HKLM:\$AppKey" -ErrorAction SilentlyContinue
    if (-not $key) { Fail 'no uninstall entry after install' }
    $key.InstallLocation.TrimEnd('\')
}

# Starts the app the way the Start menu does, with no developer tools on PATH, and requires
# --self-check to report that the window and the profile loaded.
function Test-Launch([string] $Step) {
    Write-Host "==> $Step"
    if (-not (Test-Path $Shortcut)) { Fail 'Start menu shortcut is missing' }
    $target = (New-Object -ComObject WScript.Shell).CreateShortcut($Shortcut).TargetPath
    if ($target -ne (Join-Path (Get-InstallDir) 'wingmate-kde.exe')) { Fail 'Start menu shortcut points elsewhere' }

    $saved = @{}
    foreach ($name in 'PATH', 'JAVA_HOME', 'CLASSPATH', 'QT_PLUGIN_PATH', 'QML_IMPORT_PATH', 'QML2_IMPORT_PATH', 'QT_QPA_PLATFORM_PLUGIN_PATH') {
        $saved[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
        [Environment]::SetEnvironmentVariable($name, $null, 'Process')
    }
    $env:PATH = "$env:SystemRoot\System32;$env:SystemRoot"
    try {
        $p = Start-Process $target -ArgumentList '--self-check' -PassThru
        if (-not $p.WaitForExit(180000)) { $p.Kill(); Fail "$Step did not finish" }
        $code = $p.ExitCode
    } finally {
        foreach ($name in $saved.Keys) { [Environment]::SetEnvironmentVariable($name, $saved[$name], 'Process') }
    }
    switch ($code) {
        0 { }
        1 { Fail "${Step}: the window failed to load (missing Qt, QML or KDE files)" }
        2 { Fail "${Step}: the core or profile failed to open (Java runtime or core jars)" }
        3 { Fail "${Step}: startup did not finish in time" }
        default { Fail "$Step exited with $code" }
    }
}

# Content hashes keyed by relative path; compared, never printed.
function Get-ProfileSnapshot {
    $snapshot = @{}
    Get-ChildItem $ProfileDir -Recurse -File | ForEach-Object {
        $snapshot[$_.FullName.Substring($ProfileDir.Length)] = (Get-FileHash $_.FullName -Algorithm SHA256).Hash
    }
    $snapshot
}

function Assert-ProfileUnchanged($Before, [string] $Step) {
    $after = Get-ProfileSnapshot
    $changed = @($Before.Keys | Where-Object { $after[$_] -ne $Before[$_] }).Count
    $added = @($after.Keys | Where-Object { -not $Before.ContainsKey($_) }).Count
    if ($changed -or $added) { Fail "$Step changed $changed and added $added profile files" }
    Write-Host "    profile intact ($($Before.Count) files)"
}

if (Test-Path $ProfileDir) { Fail "$ProfileDir exists. Use a clean machine or test account so no real profile is touched." }
if (Test-Path "HKLM:\$AppKey") { Fail 'Wingmate is already installed' }

Invoke-Setup $Installer 'install'
$installDir = Get-InstallDir
Test-Launch 'first launch'
if (-not (Test-Path $ProfileDir) -or -not (Get-ChildItem $ProfileDir -Recurse -File)) { Fail 'first launch created no profile' }
$profileBefore = Get-ProfileSnapshot

Invoke-Setup $Upgrade 'upgrade'
Assert-ProfileUnchanged $profileBefore 'upgrade'
if ((Get-InstallDir) -ne $installDir) { Fail 'upgrade moved the install folder' }
Test-Launch 'launch after upgrade'
$profileBefore = Get-ProfileSnapshot

Write-Host '==> uninstall'
$uninstaller = (Get-ItemProperty "HKLM:\$AppKey").UninstallString.Trim('"')
$p = Start-Process $uninstaller -ArgumentList '/VERYSILENT', '/SUPPRESSMSGBOXES', '/NORESTART' -Wait -PassThru
if ($p.ExitCode -ne 0) { Fail "uninstall exited with $($p.ExitCode)" }
# The uninstaller finishes from a temporary copy; wait for it to remove the app.
$deadline = (Get-Date).AddMinutes(2)
while ((Test-Path (Join-Path $installDir 'wingmate-kde.exe')) -and (Get-Date) -lt $deadline) { Start-Sleep -Seconds 2 }
if (Test-Path (Join-Path $installDir 'wingmate-kde.exe')) { Fail 'uninstall left the app in place' }
if (Test-Path $Shortcut) { Fail 'uninstall left the Start menu shortcut' }
if (Test-Path "HKLM:\$AppKey") { Fail 'uninstall left the uninstall entry' }
Assert-ProfileUnchanged $profileBefore 'uninstall'
Write-Host 'Installer verified: install, Start menu launch, upgrade and uninstall kept the profile.'
