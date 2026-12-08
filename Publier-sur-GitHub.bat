@echo off
chcp 65001 >nul
cd /d "%~dp0"
title NexHub : premiere publication sur GitHub
echo === NexHub : connexion a GitHub et premiere publication ===

where git >nul 2>nul || (echo Installation de Git... & winget install -e --id Git.Git --accept-package-agreements --accept-source-agreements & echo Ferme cette fenetre et relance le fichier. & pause & exit /b)
where gh  >nul 2>nul || (echo Installation de GitHub CLI... & winget install -e --id GitHub.cli --accept-package-agreements --accept-source-agreements & echo Ferme cette fenetre et relance le fichier. & pause & exit /b)

gh auth status >nul 2>nul || (echo Connexion a ton compte GitHub dans le navigateur... & gh auth login --web --git-protocol https || goto :err)
gh auth setup-git >nul 2>nul

git config user.name  >nul 2>nul || for /f "delims=" %%u in ('gh api user --jq .login') do git config --global user.name "%%u"
git config user.email >nul 2>nul || for /f "delims=" %%u in ('gh api user --jq .login') do git config --global user.email "%%u@users.noreply.github.com"

if not exist .git (git init -b main || goto :err)
git add -A
git commit -m "NexHub" >nul 2>nul

git remote get-url origin >nul 2>nul
if errorlevel 1 (
  echo Creation du depot public "nexhub" sur ton compte...
  gh repo create nexhub --public --source=. --remote=origin --push || goto :err
) else (
  git push -u origin main || goto :err
)

for /f "delims=" %%v in ('node -p "require('./package.json').version"') do set VER=%%v
git tag v%VER% 2>nul
git push origin v%VER% || goto :err

echo.
echo C'est parti ! GitHub construit l'installateur v%VER% (5-10 min).
echo Suivi :
for /f "delims=" %%r in ('gh repo view --json url --jq .url') do echo   %%r/actions
echo Une fois fini, telecharge NexHub-Setup dans l'onglet Releases et installe-le.
pause
exit /b
:err
echo.
echo Une erreur est survenue. Copie le message ci-dessus et envoie-le moi.
pause
