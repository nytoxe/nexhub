@echo off
chcp 65001 >nul
cd /d "%~dp0"
title Installation de NexHub
echo === NexHub : installation + publication automatique de la mise a jour ===

where node >nul 2>nul
if errorlevel 1 (
  echo Node.js est absent. Installation via winget...
  winget install -e --id OpenJS.NodeJS.LTS --accept-package-agreements --accept-source-agreements
  echo.
  echo Node.js installe. FERME cette fenetre puis relance Installer-NexHub.bat
  pause
  exit /b
)

echo [1/5] Installation des dependances...
call npm install || goto :err
echo [2/5] Tests...
call npm test || goto :err

echo [3/5] Publication sur GitHub...
git remote get-url origin >nul 2>nul
if errorlevel 1 (
  call Publier-sur-GitHub.bat auto || goto :err
) else (
  call :publish || goto :err
)

echo [4/5] Creation de l'installateur Windows...
call npm run dist || goto :err
echo [5/5] Lancement de l'installateur NexHub...
for %%f in (release\*Setup*.exe) do (
  start "" "%%f"
  exit /b
)
echo Installateur introuvable dans le dossier release.
goto :err

:publish
node scripts\set-publish.js
git add -A
git diff --cached --quiet
if not errorlevel 1 (
  echo Aucun changement depuis la derniere version : rien a publier.
  git push --follow-tags >nul 2>nul
  exit /b 0
)
git commit -q -m "Modifications" || exit /b 1
call npm version patch -m "v%%s" || exit /b 1
git push --follow-tags || exit /b 1
for /f "delims=" %%v in ('node -p "require('./package.json').version"') do echo Version %%v envoyee : GitHub la publie dans 5-10 min, les apps installees la proposeront ensuite.
exit /b 0

:err
echo.
echo Une erreur est survenue. Copie le message ci-dessus et envoie-le moi.
pause
exit /b 1
