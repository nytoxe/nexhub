Unicode true
!include MUI2.nsh
!include x64.nsh
!include WinVer.nsh

Name "JARVIS"
OutFile "${OUT}"
InstallDir "$LOCALAPPDATA\Programs\JARVIS"
RequestExecutionLevel user
SetCompressor /SOLID lzma
SetCompressorDictSize 64
ManifestDPIAware true
BrandingText "JARVIS ${VERSION}"

VIProductVersion "${VERSION}.0"
VIAddVersionKey /LANG=1036 "ProductName" "JARVIS"
VIAddVersionKey /LANG=1036 "FileDescription" "Installation de JARVIS"
VIAddVersionKey /LANG=1036 "FileVersion" "${VERSION}"
VIAddVersionKey /LANG=1036 "ProductVersion" "${VERSION}"
VIAddVersionKey /LANG=1036 "LegalCopyright" ""

!define MUI_ICON "${ICON}"
!define MUI_UNICON "${ICON}"
!define MUI_FINISHPAGE_TITLE "JARVIS est installé"
!define MUI_FINISHPAGE_TEXT "Dites « Jarvis », puis votre demande. Il reste à l'écoute près de l'heure, même fenêtre fermée."
!define MUI_FINISHPAGE_RUN
!define MUI_FINISHPAGE_RUN_TEXT "Lancer JARVIS"
!define MUI_FINISHPAGE_RUN_FUNCTION Launch
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "French"

!define KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\JARVIS"
!define RUNKEY "Software\Microsoft\Windows\CurrentVersion\Run"

Function Launch
  Exec '"$INSTDIR\JARVIS.exe"'
FunctionEnd

Function .onInit
  ${IfNot} ${RunningX64}
  ${OrIfNot} ${AtLeastWin10}
    MessageBox MB_ICONSTOP "JARVIS a besoin de Windows 10 ou 11, en 64 bits." /SD IDOK
    Abort
  ${EndIf}
FunctionEnd

!macro CloseApp
  ${If} ${FileExists} "$INSTDIR\JARVIS.exe"
    DetailPrint "Fermeture de JARVIS..."
    nsExec::Exec /TIMEOUT=8000 '"$INSTDIR\JARVIS.exe" --quit'
    Pop $0
    Sleep 1500
    nsExec::Exec '"$SYSDIR\taskkill.exe" /F /T /IM JARVIS.exe'
    Pop $0
    nsExec::Exec '"$SYSDIR\taskkill.exe" /F /IM jarvis-helper.exe'
    Pop $0
    Sleep 500
  ${EndIf}
!macroend

Section
  !insertmacro CloseApp
  RMDir /r "$INSTDIR\resources"
  SetOutPath "$INSTDIR"
  File /r "${SRC}/*.*"
  WriteUninstaller "$INSTDIR\Desinstaller.exe"
  CreateShortcut "$SMPROGRAMS\JARVIS.lnk" "$INSTDIR\JARVIS.exe" "" "$INSTDIR\JARVIS.exe" 0
  CreateShortcut "$DESKTOP\JARVIS.lnk" "$INSTDIR\JARVIS.exe" "" "$INSTDIR\JARVIS.exe" 0
  WriteRegStr HKCU "${KEY}" "DisplayName" "JARVIS"
  WriteRegStr HKCU "${KEY}" "DisplayVersion" "${VERSION}"
  WriteRegStr HKCU "${KEY}" "DisplayIcon" "$INSTDIR\JARVIS.exe"
  WriteRegStr HKCU "${KEY}" "InstallLocation" "$INSTDIR"
  WriteRegStr HKCU "${KEY}" "UninstallString" '"$INSTDIR\Desinstaller.exe"'
  WriteRegDWORD HKCU "${KEY}" "EstimatedSize" ${SIZE}
  WriteRegDWORD HKCU "${KEY}" "NoModify" 1
  WriteRegDWORD HKCU "${KEY}" "NoRepair" 1
SectionEnd

Section "Uninstall"
  !insertmacro CloseApp
  Delete "$SMPROGRAMS\JARVIS.lnk"
  Delete "$DESKTOP\JARVIS.lnk"
  DeleteRegValue HKCU "${RUNKEY}" "JARVIS"
  DeleteRegValue HKCU "Software\Microsoft\Windows\CurrentVersion\Explorer\StartupApproved\Run" "JARVIS"
  DeleteRegKey HKCU "${KEY}"
  ; Le dossier est toujours celui de JARVIS : on le vérifie avant d'effacer.
  ${If} ${FileExists} "$INSTDIR\JARVIS.exe"
    RMDir /r "$INSTDIR"
  ${EndIf}
  MessageBox MB_YESNO|MB_ICONQUESTION|MB_DEFBUTTON2 "Effacer aussi vos conversations, vos souvenirs et vos clés ?" /SD IDNO IDNO keep
    RMDir /r "$APPDATA\JARVIS"
  keep:
SectionEnd
