; PhantomPad Inno Setup 6 installer script
; Build via: scripts\publish-windows.ps1

#ifndef AppVersion
  #define AppVersion "0.11.0-beta.1"
#endif

#ifndef NumericVersion
  #define NumericVersion "0.11.0.0"
#endif

#ifndef ViGEmSha256
  #define ViGEmSha256 "89220A7865076B342892F98865F3499FB7C4CFD673159E89D352C360FD014C6A"
#endif

#define AppName "PhantomPad"
#define AppExeName "PhantomPad.App.exe"
#define AppMutexName "Local\PhantomPad.App.SingleInstance"
#define AppUrl "https://github.com/Adyan5786/phantompad"
#define FirewallRuleName "PhantomPad"
#define DefaultUdpPort "45821"
#define ViGEmInstaller "ViGEmBus_1.22.0_x64_x86_arm64.exe"
#define StartupRunKey "Software\Microsoft\Windows\CurrentVersion\Run"
#define StartupValueName "PhantomPad"

[Setup]
; Fixed stable AppId — never change across releases.
AppId={{8E6F4B2C-3D9A-4E71-9B5C-2F8A1D4E7C09}
AppName={#AppName}
AppVersion={#AppVersion}
AppVerName={#AppName} {#AppVersion}
VersionInfoVersion={#NumericVersion}
AppPublisher=PhantomPad Contributors
AppPublisherURL={#AppUrl}
AppSupportURL={#AppUrl}
AppUpdatesURL={#AppUrl}
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
PrivilegesRequired=admin
DefaultDirName={autopf}\{#AppName}
DefaultGroupName={#AppName}
DisableProgramGroupPage=yes
SetupIconFile=..\host\src\PhantomPad.App\Assets\phantompad.ico
UninstallDisplayIcon={app}\{#AppExeName}
UninstallDisplayName={#AppName}
LicenseFile=..\LICENSE
InfoBeforeFile=..\THIRD_PARTY_NOTICES.md
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
CloseApplications=yes
AppMutex={#AppMutexName}
OutputDir=out
OutputBaseFilename=PhantomPad-Setup-{#AppVersion}

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"; Flags: unchecked
Name: "startup"; Description: "Start PhantomPad with Windows"; GroupDescription: "Startup options:"; Flags: unchecked

[Files]
Source: "out\publish\{#AppExeName}"; DestDir: "{app}"; Flags: ignoreversion
Source: "out\publish\*"; DestDir: "{app}"; Excludes: "*.pdb,{#AppExeName}"; Flags: ignoreversion recursesubdirs createallsubdirs skipifsourcedoesntexist
Source: "..\LICENSE"; DestDir: "{app}"; Flags: ignoreversion
Source: "..\THIRD_PARTY_NOTICES.md"; DestDir: "{app}"; Flags: ignoreversion
Source: "deps\{#ViGEmInstaller}"; DestDir: "{tmp}"; Flags: deleteafterinstall

[Icons]
Name: "{group}\{#AppName}"; Filename: "{app}\{#AppExeName}"
Name: "{autodesktop}\{#AppName}"; Filename: "{app}\{#AppExeName}"; Tasks: desktopicon

[Registry]
; Explicit HKCU matches WindowsStartupRegistration (HKA under admin would map to HKLM).
Root: HKCU; Subkey: "{#StartupRunKey}"; ValueType: string; ValueName: "{#StartupValueName}"; ValueData: """{app}\{#AppExeName}"""; Flags: uninsdeletevalue; Tasks: startup

[Run]
; Recreate scoped inbound UDP firewall rule matching NetworkRemediation + ProtocolConstants.DefaultUdpPort.
Filename: "{sys}\netsh.exe"; Parameters: "advfirewall firewall delete rule name=""{#FirewallRuleName}"" dir=in protocol=UDP"; StatusMsg: "Updating Windows Firewall rule..."; Flags: runhidden waituntilterminated
Filename: "{sys}\netsh.exe"; Parameters: "advfirewall firewall add rule name=""{#FirewallRuleName}"" dir=in action=allow program=""{app}\{#AppExeName}"" protocol=UDP localport={#DefaultUdpPort} profile=Private remoteip=LocalSubnet enable=yes"; StatusMsg: "Adding Windows Firewall rule..."; Flags: runhidden waituntilterminated
; Launch PhantomPad non-elevated as the interactive user.
Filename: "{app}\{#AppExeName}"; Description: "{cm:LaunchProgram,{#StringChange(AppName, '&', '&&')}}"; Flags: nowait postinstall skipifsilent runasoriginaluser

[UninstallRun]
Filename: "{sys}\netsh.exe"; Parameters: "advfirewall firewall delete rule name=""{#FirewallRuleName}"" dir=in protocol=UDP"; Flags: runhidden waituntilterminated; RunOnceId: "RemovePhantomPadFirewall"

[Code]
const
  UninstallRegKey = 'SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall';

var
  DriverNeedsReboot: Boolean;

function ParseVersionPart(var S: String): Integer;
var
  DotPos: Integer;
  Part: String;
begin
  Result := 0;
  DotPos := Pos('.', S);
  if DotPos > 0 then
  begin
    Part := Copy(S, 1, DotPos - 1);
    Delete(S, 1, DotPos);
  end
  else
  begin
    Part := S;
    S := '';
  end;
  Result := StrToIntDef(Trim(Part), 0);
end;

function IsVersionAtLeast(const VersionStr: String; ReqMajor, ReqMinor, ReqBuild: Integer): Boolean;
var
  Work: String;
  Maj, Min, Bld: Integer;
  DashPos: Integer;
begin
  Work := Trim(VersionStr);
  DashPos := Pos('-', Work);
  if DashPos > 0 then
    Work := Copy(Work, 1, DashPos - 1);

  Maj := ParseVersionPart(Work);
  Min := ParseVersionPart(Work);
  Bld := ParseVersionPart(Work);

  if Maj <> ReqMajor then
    Result := Maj > ReqMajor
  else if Min <> ReqMinor then
    Result := Min > ReqMinor
  else
    Result := Bld >= ReqBuild;
end;

function IsViGEmDisplayName(const DisplayName: String): Boolean;
begin
  Result :=
    (Pos('ViGEm Bus Driver', DisplayName) > 0) or
    (Pos('Nefarius Virtual Gamepad Emulation Bus', DisplayName) > 0);
end;

function FindViGEmInstallInRoot(RootKey: Integer; var FoundVersion: String; var FoundSubkey: String; var FoundUninstall: String): Boolean;
var
  Subkeys: TArrayOfString;
  I: Integer;
  KeyPath, DispName, DispVer, Uninst: String;
begin
  Result := False;
  FoundVersion := '';
  FoundSubkey := '';
  FoundUninstall := '';

  if not RegGetSubkeyNames(RootKey, UninstallRegKey, Subkeys) then
    Exit;

  for I := 0 to GetArrayLength(Subkeys) - 1 do
  begin
    KeyPath := UninstallRegKey + '\' + Subkeys[I];
    if RegQueryStringValue(RootKey, KeyPath, 'DisplayName', DispName) then
    begin
      if IsViGEmDisplayName(DispName) then
      begin
        RegQueryStringValue(RootKey, KeyPath, 'DisplayVersion', DispVer);
        RegQueryStringValue(RootKey, KeyPath, 'UninstallString', Uninst);
        FoundVersion := DispVer;
        FoundSubkey := Subkeys[I];
        FoundUninstall := Uninst;
        Result := True;
        Exit;
      end;
    end;
  end;
end;

function FindViGEmInstall(var FoundVersion: String; var FoundSubkey: String; var FoundUninstall: String): Boolean;
begin
  Result := FindViGEmInstallInRoot(HKLM64, FoundVersion, FoundSubkey, FoundUninstall);
  if not Result then
    Result := FindViGEmInstallInRoot(HKLM32, FoundVersion, FoundSubkey, FoundUninstall);
end;

function NeedsViGEmBusInstall(): Boolean;
var
  FoundVersion, FoundSubkey, FoundUninstall, SysPath: String;
  MS, LS: Cardinal;
  FileMaj, FileMin, FileBld: Integer;
begin
  SysPath := ExpandConstant('{sys}\drivers\ViGEmBus.sys');

  if FindViGEmInstall(FoundVersion, FoundSubkey, FoundUninstall) then
  begin
    // ViGEmBus 1.22.0 ships ViGEmBus.sys with file version 1.21.442.0, so trust
    // the Uninstall DisplayVersion as long as the driver binary exists.
    if (FoundVersion <> '') and IsVersionAtLeast(FoundVersion, 1, 22, 0) and FileExists(SysPath) then
    begin
      Log('ViGEmBus ' + FoundVersion + ' already installed and ViGEmBus.sys present; skipping driver install.');
      Result := False;
      Exit;
    end;
  end
  else if FileExists(SysPath) and GetVersionNumbers(SysPath, MS, LS) then
  begin
    FileMaj := MS shr 16;
    FileMin := MS and $FFFF;
    FileBld := LS shr 16;
    if (FileMaj > 1) or ((FileMaj = 1) and (FileMin > 22)) or ((FileMaj = 1) and (FileMin = 22) and (FileBld >= 0)) then
    begin
      Log('ViGEmBus.sys version >= 1.22.0 present without uninstall entry; skipping driver install.');
      Result := False;
      Exit;
    end;
  end;

  Result := True;
end;

function NeedRestart(): Boolean;
begin
  Result := DriverNeedsReboot;
end;

procedure InstallViGEmBusIfNeeded();
var
  InstallerPath, ActualHash, ExpectedHash: String;
  ResultCode: Integer;
begin
  if not NeedsViGEmBusInstall() then
    Exit;

  InstallerPath := ExpandConstant('{tmp}\{#ViGEmInstaller}');
  if not FileExists(InstallerPath) then
  begin
    SuppressibleMsgBox(
      'The ViGEmBus driver installer could not be found in the temporary folder. ' +
      'PhantomPad will still be installed, but you may need to install ViGEmBus 1.22.0 manually for virtual controller support.',
      mbError, MB_OK, IDOK);
    Exit;
  end;

  ExpectedHash := Uppercase('{#ViGEmSha256}');
  ActualHash := Uppercase(GetSHA256OfFile(InstallerPath));
  if ActualHash <> ExpectedHash then
  begin
    Log('ViGEmBus SHA-256 mismatch. Expected ' + ExpectedHash + ', got ' + ActualHash);
    SuppressibleMsgBox(
      'The bundled ViGEmBus driver installer failed its integrity check (SHA-256 mismatch) and was not run. ' +
      'PhantomPad will still be installed, but please install ViGEmBus 1.22.0 from the official release page.',
      mbError, MB_OK, IDOK);
    Exit;
  end;

  Log('Installing ViGEmBus 1.22.0 (/qn /norestart)...');
  if Exec(InstallerPath, '/qn /norestart', '', SW_HIDE, ewWaitUntilTerminated, ResultCode) then
  begin
    if ResultCode = 0 then
    begin
      Log('ViGEmBus 1.22.0 installed successfully.');
    end
    else if ResultCode = 3010 then
    begin
      Log('ViGEmBus 1.22.0 installed; reboot required (exit code 3010).');
      DriverNeedsReboot := True;
    end
    else
    begin
      Log('ViGEmBus installer exited with code ' + IntToStr(ResultCode));
      SuppressibleMsgBox(
        'The ViGEmBus virtual controller driver installer returned error code ' + IntToStr(ResultCode) + '. ' +
        'PhantomPad has been installed, but virtual controller input will not work until ViGEmBus 1.22.0 is installed successfully.',
        mbError, MB_OK, IDOK);
    end;
  end
  else
  begin
    Log('Failed to launch ViGEmBus installer: ' + SysErrorMessage(ResultCode));
    SuppressibleMsgBox(
      'Could not start the ViGEmBus virtual controller driver installer (' + SysErrorMessage(ResultCode) + '). ' +
      'PhantomPad has been installed, but you may need to install ViGEmBus 1.22.0 manually.',
      mbError, MB_OK, IDOK);
  end;
end;

procedure CurStepChanged(CurStep: TSetupStep);
begin
  if CurStep = ssPostInstall then
    InstallViGEmBusIfNeeded();
end;

function StripQuotes(const S: String): String;
var
  T: String;
begin
  T := Trim(S);
  if (Length(T) >= 2) and (T[1] = '"') and (T[Length(T)] = '"') then
    Result := Copy(T, 2, Length(T) - 2)
  else
    Result := T;
end;

procedure RemoveStartupEntryIfMatching();
var
  RegValue, ExpectedExe: String;
begin
  if RegQueryStringValue(HKCU, '{#StartupRunKey}', '{#StartupValueName}', RegValue) then
  begin
    ExpectedExe := ExpandConstant('{app}\{#AppExeName}');
    if CompareText(StripQuotes(RegValue), ExpectedExe) = 0 then
      RegDeleteValue(HKCU, '{#StartupRunKey}', '{#StartupValueName}');
  end;
end;

function ExtractMsiProductCode(const Subkey, UninstallStr: String): String;
var
  OpenPos, ClosePos: Integer;
begin
  Result := '';
  OpenPos := Pos('{', Subkey);
  ClosePos := Pos('}', Subkey);
  if (OpenPos > 0) and (ClosePos > OpenPos) then
  begin
    Result := Copy(Subkey, OpenPos, ClosePos - OpenPos + 1);
    Exit;
  end;

  OpenPos := Pos('{', UninstallStr);
  ClosePos := Pos('}', UninstallStr);
  if (OpenPos > 0) and (ClosePos > OpenPos) then
    Result := Copy(UninstallStr, OpenPos, ClosePos - OpenPos + 1);
end;

procedure PromptAndUninstallViGEmBus();
var
  FoundVersion, FoundSubkey, FoundUninstall, ProductCode: String;
  ResultCode: Integer;
begin
  if UninstallSilent() then
    Exit;

  if not FindViGEmInstall(FoundVersion, FoundSubkey, FoundUninstall) then
    Exit;

  if MsgBox(
    'Do you also want to uninstall the ViGEmBus virtual controller driver? ' +
    'Select No to keep it (recommended if other controller apps use it).',
    mbConfirmation, MB_YESNO or MB_DEFBUTTON2) <> IDYES then
    Exit;

  ProductCode := ExtractMsiProductCode(FoundSubkey, FoundUninstall);
  if ProductCode <> '' then
  begin
    Exec(ExpandConstant('{sys}\msiexec.exe'), '/x ' + ProductCode + ' /passive /norestart', '', SW_SHOW, ewWaitUntilTerminated, ResultCode);
    if ResultCode = 3010 then
      DriverNeedsReboot := True;
  end
  else if FoundUninstall <> '' then
  begin
    Exec(StripQuotes(FoundUninstall), '', '', SW_SHOW, ewWaitUntilTerminated, ResultCode);
  end;
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  if CurUninstallStep = usUninstall then
  begin
    RemoveStartupEntryIfMatching();
    PromptAndUninstallViGEmBus();
  end;
end;
