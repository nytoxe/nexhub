# Test complet sur un vrai Windows, comme un utilisateur : interface, reglage auto, raccourci clavier, affichage, arret.
$ErrorActionPreference = 'Stop'; $exe = "$PSScriptRoot\bin\FrameBoost.exe"; $script:bad = 0
function Check($ok, $name, $detail = '') { if ($ok) { "OK    $name $detail" } else { "ECHEC $name $detail"; $script:bad++ } }
function Run($a, $sec = 60) { $i = New-Object Diagnostics.ProcessStartInfo $exe, $a; $i.UseShellExecute = $false; $i.RedirectStandardOutput = $true; $i.RedirectStandardInput = $true; $i.StandardOutputEncoding = [Text.Encoding]::UTF8; $p = [Diagnostics.Process]::Start($i); $t = $p.StandardOutput.ReadToEndAsync(); if (-not $p.WaitForExit($sec * 1000)) { $p.Kill() }; [pscustomobject]@{ code = $p.ExitCode; out = @($t.Result -split "`n" | Where-Object { $_ } | ForEach-Object { $_ | ConvertFrom-Json }) } }
Add-Type -AssemblyName System.Drawing, System.Windows.Forms
Add-Type 'using System; using System.Text; using System.Runtime.InteropServices; public class U { [DllImport("user32.dll")] public static extern void keybd_event(byte k, byte s, uint f, IntPtr e); [DllImport("user32.dll")] public static extern IntPtr FindWindow(string c, string t); [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h); [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow(); [DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr h); [DllImport("user32.dll")] public static extern bool SetWindowPos(IntPtr h, IntPtr a, int x, int y, int w, int t, uint f); [DllImport("user32.dll")] public static extern bool PostMessage(IntPtr h, uint m, IntPtr a, IntPtr b); }'
function Key($k) { foreach ($x in 0x11, 0x12, $k) { [U]::keybd_event($x, 0, 0, 0) }; Start-Sleep -Milliseconds 60; foreach ($x in $k, 0x12, 0x11) { [U]::keybd_event($x, 0, 2, 0) } }
function Med($s, $k) { $v = @($s | ForEach-Object { $_.$k } | Sort-Object); $v[[int][Math]::Floor($v.Count / 2)] }
Check ((Run '--pacingtest').code -eq 0) 'cadence'
foreach ($q in 'perf', 'balanced') { Check ((Run "--selftest --warp --quality $q" 90).code -eq 0) "image ($q)" }

$demo = Start-Process $exe '--demo 10 --duration 300 --width 400 --height 240' -PassThru; Start-Sleep 2; $h = [U]::FindWindow('FrameBoostDemo', [NullString]::Value); Check ($h -ne 0) 'fenetre de demo trouvee' $h; if ($h -eq 0) { exit 1 }
$slow = Start-Process $exe '--demo 5 --duration 60 --width 260 --height 160' -PassThru; Start-Sleep 2; $slow.Refresh(); $hs = $slow.MainWindowHandle
# Pas de carte graphique ici, tout est calcule par le processeur : x2 a 10 FPS, puis x3 / x4 / x6 a 5 FPS pour que le calcul tienne dans le temps d'une image.
foreach ($c in @(@('low', 2, 0, 12, $h, 8.5), @('max', 2, 40, 65, $h, 8.5), @('max', 3, 115, 165, $hs, 4), @('mix', 4, 85, 130, $hs, 4), @('low', 6, 0, 12, $hs, 4))) {
  $r = Run "--hwnd $($c[4]) --always --mode $($c[0]) --mult $($c[1]) --quality tiny --warp --duration 6"; $st = @($r.out | Where-Object type -eq 'stats' | Select-Object -Skip 1); $b = Med $st 'base'; $o = Med $st 'out'; $d = Med $st 'delayMs'; ($st | Select-Object -Last 1 | ConvertTo-Json -Compress)
  Check ($r.code -eq 0 -and $b -gt $c[5]) "$($c[0]) x$($c[1]) : jeu capte" "$b FPS"; Check ($o -gt $b * $c[1] * 0.85) "$($c[0]) x$($c[1]) : images affichees" "$o FPS"; Check ($d -ge $c[2] -and $d -le $c[3]) "$($c[0]) x$($c[1]) : attente" "$d ms"
}
if (-not $slow.HasExited) { $slow.Kill() }
$big = Start-Process $exe '--demo 30 --duration 12 --width 900 --height 600' -PassThru; Start-Sleep 2; $hb = $big.MainWindowHandle; if ($hb -eq 0) { $big.Refresh(); $hb = $big.MainWindowHandle }
$r = Run "--hwnd $hb --always --mode low --mult 4 --quality high --warp --duration 6"; $st = @($r.out | Where-Object type -eq 'stats' | Select-Object -Skip 1); Check ($r.code -eq 0 -and ($st | Measure-Object late -Maximum).Maximum -gt 0) 'surcharge : images ajoutees sautees'; Check ((Med $st 'delayMs') -lt 60) 'surcharge : delai borne' "$(Med $st 'delayMs') ms"; if (-not $big.HasExited) { $big.Kill() }

# Parcours utilisateur : premier lancement par le .bat, analyse du PC, puis Ctrl+Alt+G dans le « jeu »
$t = "$env:RUNNER_TEMP\Frame Boost"; mkdir $t -Force | Out-Null; Copy-Item $exe, "$PSScriptRoot\Lancer-FrameBoost.bat" $t; $ini = "$env:LOCALAPPDATA\FrameBoost\reglages.ini"; if (Test-Path $ini) { Remove-Item $ini }
Start-Process "$t\Lancer-FrameBoost.bat"; # sans tube : l'interface reste ouverte, l'attendre bloquerait le test
 for ($i = 0; $i -lt 40 -and -not ((Test-Path $ini) -and (Select-String 'done=1' $ini -Quiet)); $i++) { Start-Sleep 1 }
$g = [U]::FindWindow('FrameBoostUI', [NullString]::Value); Check ($g -ne 0) 'interface ouverte par le .bat' $g; Check ((Test-Path $ini) -and (Select-String 'done=1' $ini -Quiet)) 'reglage automatique' ((Get-Content $ini) -join ' ')
[U]::SetWindowPos($g, 0, 440, 0, 0, 0, 1) | Out-Null; Start-Sleep 1; [U]::SetForegroundWindow($h) | Out-Null; Start-Sleep 1; Key 0x47; Start-Sleep 9
$ov = [U]::FindWindow('FrameBoostOverlay', [NullString]::Value); Check ($ov -ne 0 -and [U]::IsWindowVisible($ov)) 'Ctrl+Alt+G : generation active' "fenetre avant : $([U]::GetForegroundWindow()) jeu : $h"
$bm = New-Object Drawing.Bitmap 1024, 768; [Drawing.Graphics]::FromImage($bm).CopyFromScreen(0, 0, 0, 0, $bm.Size); $ms = New-Object IO.MemoryStream; $bm.Save($ms, [Drawing.Imaging.ImageFormat]::Png); "CAPTURE $([Convert]::ToBase64String($ms.ToArray()))"
Key 0x47; Start-Sleep 3; Check ([U]::FindWindow('FrameBoostOverlay', [NullString]::Value) -eq 0) 'Ctrl+Alt+G : arret'
Key 0x47; Start-Sleep 5; Check ([U]::FindWindow('FrameBoostOverlay', [NullString]::Value) -ne 0) 'relance'; [U]::PostMessage($g, 0x10, 0, 0) | Out-Null; Start-Sleep 3; Check ([U]::FindWindow('FrameBoostOverlay', [NullString]::Value) -eq 0 -and [U]::FindWindow('FrameBoostUI', [NullString]::Value) -eq 0) 'fermeture : tout s''arrete'
if (-not $demo.HasExited) { $demo.Kill() }; if ($script:bad) { "$($script:bad) echec(s)"; exit 1 } else { 'Tout est bon'; exit 0 }
