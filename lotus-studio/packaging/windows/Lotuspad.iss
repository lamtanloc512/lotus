; Lotuspad's Windows installer: a setup wizard made by Inno Setup 6 from the jpackage app image. build-windows.sh runs
;   ISCC /DAppVersion=0.1.7 /DSourceDir=<app image>\Lotuspad /DRepoDir=<repository> /DOutputDir=<dist> Lotuspad.iss
; It installs into Program Files for every user, or into %LOCALAPPDATA%\Programs for the current user alone when the
; user picks that (no administrator needed). A newer version installs over an older one: the same AppId, and the old
; runtime and app folders are removed first. The uninstaller leaves the user's ~/.lotus-studio alone.

#ifndef AppVersion
  #error Pass /DAppVersion=x.y.z
#endif
; the file version Windows shows has exactly four numbers: build-windows.sh passes the version padded with zeros
#ifndef FileVersion
  #define FileVersion AppVersion + ".0"
#endif
#ifndef SourceDir
  #error Pass /DSourceDir=the app image's Lotuspad folder
#endif
#ifndef RepoDir
  #error Pass /DRepoDir=the repository
#endif
#ifndef OutputDir
  #define OutputDir "."
#endif

[Setup]
AppId={{1124AEF5-7DBD-4D67-8C62-BB33F5B8A7B6}
AppName=Lotuspad
AppVersion={#AppVersion}
AppVerName=Lotuspad {#AppVersion}
AppPublisher=The Lotus contributors
AppPublisherURL=https://lotus.auvyx.org/
AppSupportURL=https://github.com/lamtanloc512/lotus-ui/issues
AppUpdatesURL=https://github.com/lamtanloc512/lotus-ui/releases
AppCopyright=Apache-2.0
VersionInfoVersion={#FileVersion}
VersionInfoDescription=Lotuspad setup
DefaultDirName={autopf}\Lotuspad
DefaultGroupName=Lotuspad
DisableProgramGroupPage=yes
LicenseFile={#RepoDir}\LICENSE
OutputDir={#OutputDir}
OutputBaseFilename=Lotuspad-{#AppVersion}-windows-x64-setup
SetupIconFile={#RepoDir}\lotus-studio\packaging\windows\Lotuspad.ico
UninstallDisplayIcon={app}\Lotuspad.exe
UninstallDisplayName=Lotuspad
WizardStyle=modern
Compression=lzma2/max
SolidCompression=yes
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
PrivilegesRequired=admin
PrivilegesRequiredOverridesAllowed=dialog
MinVersion=10.0
CloseApplications=yes
RestartApplications=no

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"; Flags: unchecked
Name: "openfolder"; Description: "Add ""Open with Lotuspad"" to folders in File Explorer"; GroupDescription: "File Explorer:"

[InstallDelete]
Type: filesandordirs; Name: "{app}\app"
Type: filesandordirs; Name: "{app}\runtime"

[Files]
Source: "{#SourceDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\Lotuspad"; Filename: "{app}\Lotuspad.exe"
Name: "{autodesktop}\Lotuspad"; Filename: "{app}\Lotuspad.exe"; Tasks: desktopicon

[Registry]
Root: HKA; Subkey: "Software\Classes\Directory\shell\Lotuspad"; ValueType: string; ValueName: ""; ValueData: "Open with Lotuspad"; Flags: uninsdeletekey; Tasks: openfolder
Root: HKA; Subkey: "Software\Classes\Directory\shell\Lotuspad"; ValueType: string; ValueName: "Icon"; ValueData: """{app}\Lotuspad.exe"""; Tasks: openfolder
Root: HKA; Subkey: "Software\Classes\Directory\shell\Lotuspad\command"; ValueType: string; ValueName: ""; ValueData: """{app}\Lotuspad.exe"" ""%V"""; Tasks: openfolder
Root: HKA; Subkey: "Software\Classes\Directory\Background\shell\Lotuspad"; ValueType: string; ValueName: ""; ValueData: "Open with Lotuspad"; Flags: uninsdeletekey; Tasks: openfolder
Root: HKA; Subkey: "Software\Classes\Directory\Background\shell\Lotuspad"; ValueType: string; ValueName: "Icon"; ValueData: """{app}\Lotuspad.exe"""; Tasks: openfolder
Root: HKA; Subkey: "Software\Classes\Directory\Background\shell\Lotuspad\command"; ValueType: string; ValueName: ""; ValueData: """{app}\Lotuspad.exe"" ""%V"""; Tasks: openfolder

[Run]
Filename: "{app}\Lotuspad.exe"; Description: "{cm:LaunchProgram,Lotuspad}"; Flags: nowait postinstall skipifsilent
