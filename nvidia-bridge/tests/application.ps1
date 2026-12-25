# Essai de l'application installée, sous un vrai Windows (lancé par la CI). Utilise des données et un jeu jetables.
$ErrorActionPreference = 'Stop'
function Run($exe, $list, $seconds) {
  $p = Start-Process $exe -ArgumentList $list -PassThru; $null = $p.Handle
  if (-not $p.WaitForExit($seconds * 1000)) { $p.Kill(); throw "$exe : toujours en cours après $seconds s" }
  $p.ExitCode
}
$app = "$env:LOCALAPPDATA\Programs\NVIDIA Bridge"; $data = "$env:LOCALAPPDATA\NvidiaBridge"
$setup = (Get-ChildItem release\*.exe)[0]; "Installeur : $([math]::Round($setup.Length / 1MB)) Mo"
if (($c = Run $setup.FullName '/S' 180) -ne 0) { throw "Installation : code $c" }
if (-not (Test-Path "$app\NvidiaBridge.exe")) { throw 'Application absente après installation' }

$jeu = "$env:RUNNER_TEMP\Mon Jeu"; New-Item -ItemType Directory $jeu, $data -Force | Out-Null
Copy-Item native\probe\bin\nvbridge-probe.exe "$jeu\MonJeu.exe"; Copy-Item "$app\DirectML.dll" "$jeu\nvngx_dlss.dll"; 'original' | Set-Content "$jeu\libxess.dll"
function Photo { (Get-ChildItem $jeu -Recurse -File | Sort-Object FullName | ForEach-Object { "$($_.FullName) $((Get-FileHash $_.FullName).Hash)" }) -join "`n" }
$avant = Photo
@{ manualFolders = @($jeu) } | ConvertTo-Json | Set-Content "$data\etat.json"

$c = Run "$app\NvidiaBridge.exe" @('--visite', "`"$PWD\captures`"") 600
Get-Content "$data\journaux\*.log" -Encoding utf8
if ($c -ne 0) { throw "Visite : code $c" }
if ((Photo) -ne $avant) { throw 'Le jeu a changé après la restauration' }

# Désinstallation alors qu'un jeu est encore modifié : il doit être restauré.
$c = Run "$app\NvidiaBridge.exe" @('--visite', "`"$PWD\captures\active`"", '--laisser-active') 600
if ($c -ne 0) { throw "Deuxième visite : code $c" }
if ((Photo) -eq $avant) { throw 'Le jeu aurait dû être modifié' }
if (($c = Run "$app\Desinstaller.exe" @('/S', "_?=$app") 120) -ne 0) { throw "Désinstallation : code $c" }
if ((Photo) -ne $avant) { throw 'Le jeu n''a pas été restauré par la désinstallation' }
$reste = Get-ChildItem $app -Recurse -File -ErrorAction SilentlyContinue | Where-Object Name -ne 'Desinstaller.exe'
if ($reste) { throw "Fichiers restants : $($reste.Name -join ', ')" }
'Installation, visite, restauration et désinstallation : OK'

# Les artefacts ne sont pas lisibles partout : les captures sortent aussi dans le journal.
foreach ($f in Get-ChildItem captures\*.png) { "CAPTURE $($f.Name)"; $b = [Convert]::ToBase64String([IO.File]::ReadAllBytes($f.FullName)); for ($i = 0; $i -lt $b.Length; $i += 4000) { 'B64 ' + $b.Substring($i, [math]::Min(4000, $b.Length - $i)) }; 'FIN' }
