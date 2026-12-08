@echo off
chcp 65001 >nul
cd /d "%~dp0"
title Installation de NexHub
echo === NexHub : installation automatique ===

where node >nul 2>nul
if errorlevel 1 (
  echo Node.js est absent. Installation via winget...
  winget install -e --id OpenJS.NodeJS.LTS --accept-package-agreements --accept-source-agreements
  echo.
  echo Node.js installe. FERME cette fenetre puis relance Installer-NexHub.bat
  pause
  exit /b
)

echo [1/3] Installation des dependances...
call npm install || goto :err
echo [2/3] Creation de l'installateur Windows...
call npm run dist || goto :err
echo [3/3] Lancement de l'installateur NexHub...
for %%f in (release\*Setup*.exe) do (
  start "" "%%f"
  exit /b
)
echo Installateur introuvable dans le dossier release.
:err
echo.
echo Une erreur est survenue. Copie le message ci-dessus et envoie-le moi.
pause
