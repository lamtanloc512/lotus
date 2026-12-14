; Lotus Studio's Windows installer: a setup wizard made by Inno Setup 6 from the jpackage app image. build-windows.sh runs
;   ISCC /DAppVersion=0.1.7 /DSourceDir=<app image>\LotusStudio /DRepoDir=<repository> /DOutputDir=<dist> LotusStudio.iss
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
  #error Pass /DSourceDir=the app image's LotusStudio folder
#endif
#ifndef RepoDir
  #error Pass /DRepoDir=the repository
#endif
#ifndef OutputDir
  #define OutputDir "."
#endif

[Setup]
AppId={{15A36E4E-7741-411F-ADA2-9305BE3CE021}
AppName=Lotus Studio
AppVersion={#AppVersion}
AppVerName=Lotus Studio {#AppVersion}
AppPublisher=The Lotus contributors
AppPublisherURL=https://lotus.auvyx.org/
AppSupportURL=https://github.com/lamtanloc512/lotus-ui/issues
AppUpdatesURL=https://github.com/lamtanloc512/lotus-ui/releases
AppCopyright=Apache-2.0
VersionInfoVersion={#FileVersion}
VersionInfoDescription=Lotus Studio setup
DefaultDirName={autopf}\Lotus Studio
DefaultGroupName=Lotus Studio
DisableProgramGroupPage=yes
LicenseFile={#RepoDir}\LICENSE
OutputDir={#OutputDir}
OutputBaseFilename=LotusStudio-{#AppVersion}-windows-x64-setup
SetupIconFile={#RepoDir}\lotus-studio\packaging\windows\LotusStudio.ico
UninstallDisplayIcon={app}\LotusStudio.exe
UninstallDisplayName=Lotus Studio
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
Name: "openfolder"; Description: "Add ""Open with Lotus Studio"" to folders in File Explorer"; GroupDescription: "File Explorer:"

[InstallDelete]
Type: filesandordirs; Name: "{app}\app"
Type: filesandordirs; Name: "{app}\runtime"

[Files]
Source: "{#SourceDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\Lotus Studio"; Filename: "{app}\LotusStudio.exe"
Name: "{autodesktop}\Lotus Studio"; Filename: "{app}\LotusStudio.exe"; Tasks: desktopicon

[Registry]
Root: HKA; Subkey: "Software\Classes\Directory\shell\LotusStudio"; ValueType: string; ValueName: ""; ValueData: "Open with Lotus Studio"; Flags: uninsdeletekey; Tasks: openfolder
Root: HKA; Subkey: "Software\Classes\Directory\shell\LotusStudio"; ValueType: string; ValueName: "Icon"; ValueData: """{app}\LotusStudio.exe"""; Tasks: openfolder
Root: HKA; Subkey: "Software\Classes\Directory\shell\LotusStudio\command"; ValueType: string; ValueName: ""; ValueData: """{app}\LotusStudio.exe"" ""%V"""; Tasks: openfolder
Root: HKA; Subkey: "Software\Classes\Directory\Background\shell\LotusStudio"; ValueType: string; ValueName: ""; ValueData: "Open with Lotus Studio"; Flags: uninsdeletekey; Tasks: openfolder
Root: HKA; Subkey: "Software\Classes\Directory\Background\shell\LotusStudio"; ValueType: string; ValueName: "Icon"; ValueData: """{app}\LotusStudio.exe"""; Tasks: openfolder
Root: HKA; Subkey: "Software\Classes\Directory\Background\shell\LotusStudio\command"; ValueType: string; ValueName: ""; ValueData: """{app}\LotusStudio.exe"" ""%V"""; Tasks: openfolder

[Run]
Filename: "{app}\LotusStudio.exe"; Description: "{cm:LaunchProgram,Lotus Studio}"; Flags: nowait postinstall skipifsilent
