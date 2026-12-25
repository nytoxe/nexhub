@echo off
chcp 65001 >nul
cd /d "%~dp0"
title Installation de NexHub
echo === NexHub : installation ===

where node >nul 2>nul
if errorlevel 1 (
  echo Node.js est absent. Installation via winget...
  winget install -e --id OpenJS.NodeJS.LTS --accept-package-agreements --accept-source-agreements
  echo.
  echo Node.js installe. FERME cette fenetre puis relance Installer-NexHub.bat
  pause
  exit /b
)

echo [1/4] Installation des dependances...
call npm install || goto :err
echo [2/4] Tests...
call npm test || goto :err
echo [3/4] Creation de l'installateur Windows...
call npm run dist || goto :err
echo [4/4] Lancement de l'installateur NexHub...
rem Le plus recent d'abord
for /f "delims=" %%f in ('dir /b /o-d release\*Setup*.exe') do (
  start "" "release\%%f"
  exit /b
)
echo Installateur introuvable dans le dossier release.

:err
echo.
echo Une erreur est survenue. Copie le message ci-dessus et envoie-le moi.
pause
exit /b 1
