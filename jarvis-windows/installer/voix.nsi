Unicode true
!include MUI2.nsh
!include LogicLib.nsh

Name "Voix de JARVIS"
OutFile "${OUT}"
InstallDir "$LOCALAPPDATA\Programs\JARVIS"
RequestExecutionLevel user
SetCompressor /SOLID lzma
SetCompressorDictSize 32
ManifestDPIAware true
BrandingText "Voix de JARVIS"
!define MUI_ICON "${ICON}"
!define MUI_FINISHPAGE_TITLE "La voix de JARVIS est installée"
!define MUI_FINISHPAGE_TEXT "Relancez JARVIS pour l'entendre."
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_LANGUAGE "French"

Function .onInit
  ${IfNot} ${FileExists} "$INSTDIR\JARVIS.exe"
    MessageBox MB_ICONSTOP "Installez d'abord JARVIS avec JARVIS-Setup, puis relancez ce fichier." /SD IDOK
    Abort
  ${EndIf}
FunctionEnd

Section
  ; Une voix en cours d'utilisation ne peut pas être remplacée : JARVIS est fermé d'abord.
  nsExec::Exec /TIMEOUT=8000 '"$INSTDIR\JARVIS.exe" --quit'
  Pop $0
  Sleep 1500
  nsExec::Exec '"$SYSDIR\taskkill.exe" /F /T /IM JARVIS.exe'
  Pop $0
  SetOutPath "$INSTDIR\voix\tts"
  File /r "${SRC}/*.*"
SectionEnd
