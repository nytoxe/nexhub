@echo off
chcp 65001 >nul
cd /d "%~dp0"
title NexHub : premiere publication sur GitHub
echo === NexHub : connexion a GitHub et premiere publication ===

where git >nul 2>nul || (echo Installation de Git... & winget install -e --id Git.Git --accept-package-agreements --accept-source-agreements & echo Ferme cette fenetre et relance le fichier. & pause & exit /b 1)
where gh  >nul 2>nul || (echo Installation de GitHub CLI... & winget install -e --id GitHub.cli --accept-package-agreements --accept-source-agreements & echo Ferme cette fenetre et relance le fichier. & pause & exit /b 1)

gh auth status >nul 2>nul || (echo Connexion a ton compte GitHub dans le navigateur... & gh auth login --web --git-protocol https --scopes workflow || goto :err)
rem Droit "workflow" necessaire pour envoyer le fichier de publication automatique
gh api -i user 2>nul | findstr /i "X-Oauth-Scopes" | findstr /i "workflow" >nul || (echo Autorisation supplementaire dans le navigateur... & gh auth refresh -h github.com -s workflow || goto :err)
gh auth setup-git >nul 2>nul

for /f "delims=" %%u in ('gh api user --jq .login') do set GHUSER=%%u
if "%GHUSER%"=="" goto :err
git config user.name  >nul 2>nul || git config --global user.name "%GHUSER%"
git config user.email >nul 2>nul || git config --global user.email "%GHUSER%@users.noreply.github.com"
git config core.autocrlf false

if not exist .git (git init -b main || goto :err)
git branch -M main
git add -A
git commit -q -m "NexHub" >nul 2>nul

git remote get-url origin >nul 2>nul
if not errorlevel 1 goto :push

gh repo view %GHUSER%/nexhub >nul 2>nul
if errorlevel 1 (
  echo Creation du depot public "nexhub" sur ton compte...
  gh repo create nexhub --public || goto :err
) else (
  echo Le depot %GHUSER%/nexhub existe deja : on l'utilise.
)
git remote add origin https://github.com/%GHUSER%/nexhub.git || goto :err

:push
set VIS=
for /f "delims=" %%v in ('gh repo view --json visibility --jq .visibility') do set VIS=%%v
if /i "%VIS%"=="PRIVATE" (
  echo ATTENTION : le depot est prive, les apps installees ne verront pas les mises a jour.
  choice /m "Le rendre public"
  if not errorlevel 2 gh repo edit --visibility public --accept-visibility-change-consequences
)

git push -u origin main && goto :pushed
echo Le depot en ligne contient deja des fichiers : fusion en gardant tes fichiers locaux...
set RB=main
for /f "delims=" %%b in ('gh repo view --json defaultBranchRef --jq .defaultBranchRef.name') do set RB=%%b
git fetch origin %RB% || goto :err
git merge origin/%RB% --allow-unrelated-histories -X ours -m "Fusion avec le depot GitHub" || goto :err
git push -u origin main || goto :err
:pushed

for /f "delims=" %%v in ('node -p "require('./package.json').version"') do set VER=%%v
git tag v%VER% 2>nul
git push origin v%VER% || goto :err

echo.
echo C'est parti ! GitHub construit l'installateur v%VER% (5-10 min).
echo Suivi : https://github.com/%GHUSER%/nexhub/actions
if not "%~1"=="auto" pause
exit /b 0

:err
echo.
echo Une erreur est survenue. Copie le message ci-dessus et envoie-le moi.
pause
exit /b 1
