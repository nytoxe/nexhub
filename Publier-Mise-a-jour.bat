@echo off
chcp 65001 >nul
cd /d "%~dp0"
title NexHub : publier une mise a jour
echo === NexHub : publier une mise a jour ===
if not exist .git (echo Lance d'abord Publier-sur-GitHub.bat & pause & exit /b)

set /p MSG=Decris la mise a jour (ex: nouveau mode booster) : 
if "%MSG%"=="" set MSG=Mise a jour
git add -A
git commit -m "%MSG%" >nul 2>nul

echo Tests...
call npm test || goto :err
call npm version patch -m "v%%s - %MSG%" || goto :err
git push --follow-tags || goto :err

for /f "delims=" %%v in ('node -p "require('./package.json').version"') do echo Version %%v envoyee. GitHub la publie dans 5-10 min, puis les apps installees la proposeront.
pause
exit /b
:err
echo.
echo Une erreur est survenue. Copie le message ci-dessus et envoie-le moi.
pause
