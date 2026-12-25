; Installeur de NVIDIA Bridge, pour l'utilisateur courant (aucun droit administrateur).
; makensis -DVERSION=0.1.0 -DSOURCE=../publish installer/nvidia-bridge.nsi
Unicode true
!include "MUI2.nsh"
!include "LogicLib.nsh"
!include "FileFunc.nsh"
!include "x64.nsh"
!define KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\NvidiaBridge"
Name "NVIDIA Bridge"
OutFile "../release/NVIDIA-Bridge-Setup-${VERSION}.exe"
InstallDir "$LOCALAPPDATA\Programs\NVIDIA Bridge"
InstallDirRegKey HKCU "${KEY}" "InstallLocation"
RequestExecutionLevel user
SetCompressor /SOLID lzma
VIProductVersion "${VERSION}.0"
VIAddVersionKey "ProductName" "NVIDIA Bridge"
VIAddVersionKey "FileDescription" "Installeur de NVIDIA Bridge"
VIAddVersionKey "FileVersion" "${VERSION}"
VIAddVersionKey "LegalCopyright" "Projet indépendant, sans lien avec NVIDIA ni AMD"
!define MUI_ICON "../src/App/app.ico"
!define MUI_UNICON "../src/App/app.ico"
!define MUI_FINISHPAGE_RUN "$INSTDIR\NvidiaBridge.exe"
!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "French"

; Le programme ouvert verrouille ses fichiers : on le demande fermé au lieu de le tuer (une installation de jeu peut être en cours).
!macro CheckClosed un
Function ${un}CheckClosed
  retry:
  System::Call 'kernel32::OpenMutexW(i 0x100000, i 0, w "NvidiaBridge.Instance") p .r0'
  ${If} $0 P<> 0
    System::Call 'kernel32::CloseHandle(p r0)'
    MessageBox MB_RETRYCANCEL|MB_ICONEXCLAMATION "NVIDIA Bridge est ouvert. Ferme-le, puis appuie sur Réessayer." /SD IDCANCEL IDRETRY retry
    SetErrorLevel 6
    Abort
  ${EndIf}
FunctionEnd
!macroend
!insertmacro CheckClosed ""
!insertmacro CheckClosed "un."

Function .onInit
  ${IfNot} ${RunningX64}
    MessageBox MB_ICONSTOP "NVIDIA Bridge demande Windows 64 bits." /SD IDOK
    Abort
  ${EndIf}
  Call CheckClosed
FunctionEnd
Function un.onInit
  Call un.CheckClosed
FunctionEnd

Section
  SetOutPath "$INSTDIR"
  File /r "${SOURCE}/*"
  WriteUninstaller "$INSTDIR\Desinstaller.exe"
  CreateShortcut "$SMPROGRAMS\NVIDIA Bridge.lnk" "$INSTDIR\NvidiaBridge.exe"
  CreateShortcut "$DESKTOP\NVIDIA Bridge.lnk" "$INSTDIR\NvidiaBridge.exe"
  WriteRegStr HKCU "${KEY}" "DisplayName" "NVIDIA Bridge"
  WriteRegStr HKCU "${KEY}" "DisplayVersion" "${VERSION}"
  WriteRegStr HKCU "${KEY}" "DisplayIcon" "$INSTDIR\NvidiaBridge.exe"
  WriteRegStr HKCU "${KEY}" "InstallLocation" "$INSTDIR"
  WriteRegStr HKCU "${KEY}" "UninstallString" '"$INSTDIR\Desinstaller.exe"'
  WriteRegStr HKCU "${KEY}" "QuietUninstallString" '"$INSTDIR\Desinstaller.exe" /S'
  WriteRegDWORD HKCU "${KEY}" "NoModify" 1
  WriteRegDWORD HKCU "${KEY}" "NoRepair" 1
  ${GetSize} "$INSTDIR" "/S=0K" $0 $1 $2
  WriteRegDWORD HKCU "${KEY}" "EstimatedSize" $0
SectionEnd

Section "Uninstall"
  DetailPrint "Remise des jeux dans leur état d'origine..."
  ExecWait '"$INSTDIR\NvidiaBridge.exe" --restaurer-tout' $0
  ${If} $0 != 0
    MessageBox MB_YESNO|MB_ICONEXCLAMATION "Au moins un jeu n'a pas pu être entièrement restauré. Ouvre NVIDIA Bridge, page Journal et sauvegardes, pour voir lequel.$\r$\n$\r$\nDésinstaller quand même ? Les sauvegardes sont conservées." /SD IDNO IDYES continue
    SetErrorLevel 5
    Abort
    continue:
  ${EndIf}
  !include "../publish-files.nsh"
  Delete "$INSTDIR\Desinstaller.exe"
  RMDir "$INSTDIR"
  Delete "$SMPROGRAMS\NVIDIA Bridge.lnk"
  Delete "$DESKTOP\NVIDIA Bridge.lnk"
  DeleteRegKey HKCU "${KEY}"
  ; Moteurs téléchargés et essais : effacés. Sauvegardes, réglages, rapports et DLL de l'utilisateur : gardés.
  RMDir /r "$LOCALAPPDATA\NvidiaBridge\moteurs"
  RMDir /r "$LOCALAPPDATA\NvidiaBridge\essais"
SectionEnd
