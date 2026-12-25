#!/usr/bin/env bash
# Construit l'application et l'installeur (Linux, WSL ou Git Bash ; il faut .NET 10 et NSIS). Résultat : release/
set -euo pipefail; cd "$(dirname "$0")"
VERSION=$(sed -n 's:.*<Version>\(.*\)</Version>.*:\1:p' Directory.Build.props)
rm -rf publish; mkdir -p release
dotnet publish src/App -c Release -o publish --nologo -v q
cp THIRD_PARTY.md publish/LICENCES-TIERCES.md; cp README.md publish/LISEZ-MOI.md; cp -r licences publish/licences
# Liste exacte des fichiers installés : le désinstalleur n'efface que ceux-là, jamais un dossier entier choisi par l'utilisateur.
{ (cd publish; find . -type f | sed 's:^\./::; s:/:\\:g; s:.*:Delete "$INSTDIR\\&":'); (cd publish; find . -mindepth 1 -depth -type d | sed 's:^\./::; s:/:\\:g; s:.*:RMDir "$INSTDIR\\&":'); } > publish-files.nsh
makensis -V2 -INPUTCHARSET UTF8 "-DVERSION=$VERSION" -DSOURCE=../publish installer/nvidia-bridge.nsi
sha256sum "release/NVIDIA-Bridge-Setup-$VERSION.exe"
