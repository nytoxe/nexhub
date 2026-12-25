@echo off
cd /d "%~dp0"
if not exist FrameBoost.exe (
  echo FrameBoost.exe est introuvable.
  echo Fais un clic droit sur le zip, puis "Extraire tout", et relance ce fichier depuis le dossier extrait.
  pause
  exit /b 1
)
start "" FrameBoost.exe
