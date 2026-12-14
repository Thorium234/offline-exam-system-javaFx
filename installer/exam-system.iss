; Inno Setup 6 script for the Thorium Exam Analysis System.
; Build input (jpackage app image) defaults to the output of the CI workflow.

#ifndef AppVersion
  #define AppVersion "2.1.0"
#endif

#ifndef InputDir
  #define InputDir "..\target\dist\Thorium Exam Analysis"
#endif

[Setup]
AppId={{7C4D2A51-9E3B-4A6E-9C4D-7B1F2E8A6D13}
AppName=Thorium Exam Analysis System
AppPublisher=Thorium
AppVersion={#AppVersion}
AppVerName=Thorium Exam Analysis System {#AppVersion}
DefaultDirName={autopf}\Thorium Exam Analysis
DefaultGroupName=Thorium Exam Analysis System
DisableProgramGroupPage=yes
OutputDir=..\target\installer
OutputBaseFilename=ThoriumExamAnalysis-{#AppVersion}-setup
LicenseFile=..\LICENSE.txt
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0
Compression=lzma2/ultra64
SolidCompression=yes
WizardStyle=modern
PrivilegesRequiredOverridesAllowed=dialog

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"; Flags: unchecked

[Files]
Source: "{#InputDir}\*"; DestDir: "{app}"; Flags: recursesubdirs createallsubdirs ignoreversion
Source: "..\LICENSE.txt"; DestDir: "{app}"; Flags: ignoreversion

[Icons]
Name: "{group}\Thorium Exam Analysis System"; Filename: "{app}\Thorium Exam Analysis.exe"
Name: "{group}\{cm:UninstallProgram,Thorium Exam Analysis System}"; Filename: "{uninstallexe}"
Name: "{autodesktop}\Thorium Exam Analysis System"; Filename: "{app}\Thorium Exam Analysis.exe"; Tasks: desktopicon

[Run]
Filename: "{app}\Thorium Exam Analysis.exe"; Description: "{cm:LaunchProgram,Thorium Exam Analysis System}"; Flags: nowait postinstall skipifsilent
