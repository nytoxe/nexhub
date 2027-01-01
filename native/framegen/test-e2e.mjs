// Test de bout en bout sous Windows : une vraie fenetre animee, une vraie capture, un vrai affichage par-dessus.
// node native/framegen/test-e2e.mjs   (sans carte graphique : ajoute --warp automatiquement en CI)
import { spawn, spawnSync, execFileSync } from 'node:child_process'
import path from 'node:path'
import fs from 'node:fs'
import { createRequire } from 'node:module'
import { fileURLToPath } from 'node:url'
const exe = path.join(path.dirname(fileURLToPath(import.meta.url)), 'bin', 'nexhub-framegen.exe')
const warp = process.env.CI ? ['--warp'] : []; let bad = 0
const check = (ok, name, detail = '') => { console.log(`${ok ? 'OK  ' : 'ECHEC'} ${name} ${detail}`); if (!ok) bad++ }
const engines = () => (spawnSync('tasklist', ['/FI', 'IMAGENAME eq nexhub-framegen.exe'], { encoding: 'utf8' }).stdout.match(/nexhub-framegen/gi) ?? []).length
const lines = s => s.split(/\r?\n/).filter(Boolean).map(l => { try { return JSON.parse(l) } catch { return { raw: l } } })
const once = (...a) => { const r = spawnSync(exe, a, { encoding: 'utf8', timeout: 120000 }); return { code: r.status, out: lines(r.stdout ?? '') } }

check(once('--pacingtest').code === 0, 'cadence')
for (const q of ['perf', 'balanced', 'high']) { const r = once('--selftest', ...warp, '--quality', q); check(r.code === 0, `qualité d'image (${q})`, JSON.stringify(r.out.filter(x => x.ok === false || x.type === 'error'))) }
console.log('cartes', JSON.stringify(once('--gpus').out))

const FPS = 10, demo = spawn(exe, ['--demo', String(FPS), '--duration', '60', '--width', '400', '--height', '240'], { stdio: 'ignore' })
await new Promise(r => setTimeout(r, 2000))
const win = (once('--list').out[0] ?? []).find?.(w => w.title.includes('Démo')); check(!!win, 'liste des fenêtres', JSON.stringify(win ?? once('--list').out))
if (win) {
  const run = (mode, mult, shot, heavy) => new Promise(done => {
    const p = spawn(exe, ['--hwnd', String(heavy ?? win.hwnd), '--always', '--parent', '--mode', mode, '--mult', String(mult), '--quality', warp.length && !heavy ? 'tiny' : 'perf', ...warp], { stdio: ['pipe', 'pipe', 'inherit'] }); let s = ''
    p.stdout.on('data', d => { s += d }); let img
    if (shot) setTimeout(() => { try { img = execFileSync('powershell', ['-NoProfile', '-Command', SHOT], { encoding: 'utf8' }).trim() } catch (e) { img = String(e) } }, 3500)
    setTimeout(() => p.stdin.write('q'), 6000); const kill = setTimeout(() => p.kill(), 10000); p.on('exit', code => { clearTimeout(kill); done({ code, out: lines(s), img }) })
  })
  // Le compteur dessine en haut a gauche de la fenetre prouve que l'image affichee est bien celle du moteur.
  const SHOT = `Add-Type -AssemblyName System.Drawing; $b=New-Object Drawing.Bitmap 700,460; $g=[Drawing.Graphics]::FromImage($b); $g.CopyFromScreen(0,0,0,0,$b.Size); $b.Save("$env:TEMP\\fg.png"); $n=0; for($x=60;$x -lt 330;$x++){for($y=80;$y -lt 150;$y++){$c=$b.GetPixel($x,$y); if($c.R -gt 235 -and $c.G -gt 235 -and $c.B -gt 235){$n++}}}; "$n"`
  for (const [mode, mult] of [['extra', 2], ['extra', 4], ['inter', 3]]) {
    const r = await run(mode, mult, mult === 4); const st = r.out.filter(x => x.type === 'stats').slice(1, -1); const med = k => st.map(x => x[k]).sort((a, b) => a - b)[st.length >> 1]
    const base = med('base'), out = med('out'), d = med('delayMs'); console.log(JSON.stringify(r.out.filter(x => x.type !== 'stats')), JSON.stringify(st.at(-1)))
    check(r.code === 0 && r.out.at(-1)?.type === 'stopped', `${mode} x${mult} : démarrage et arrêt propres`)
    check(base > FPS * 0.8 && base < FPS * 1.2, `${mode} x${mult} : images du jeu captées`, `${base} FPS`); check(out > base * mult * 0.85, `${mode} x${mult} : images affichées`, `${out} FPS`)
    if (mode === 'extra') check(d >= 0 && d < 1000 / FPS / 2, `${mode} x${mult} : la vraie image n'attend pas`, `${d} ms`); else check(d > 1000 / FPS * 0.5, 'inter : délai attendu', `${d} ms`)
    if (r.img !== undefined) check(Number(r.img) > 60, 'compteur visible à l\'écran', `${r.img} pixels`)
  }
  if (warp.length) { // surcharge volontaire (calcul lourd sans carte) : des images ajoutees sautent, le delai reste borne, l'arret reste propre
    const big = spawn(exe, ['--demo', '30', '--duration', '30', '--width', '900', '--height', '600'], { stdio: 'ignore' }); await new Promise(r => setTimeout(r, 1500))
    const w = once('--list').out[0].find(x => x.title.includes('30 FPS')), r = await run('extra', 4, false, w.hwnd), st = r.out.filter(x => x.type === 'stats').slice(1); big.kill(); console.log(JSON.stringify(st))
    check(r.code === 0 && r.out.at(-1)?.type === 'stopped' && st.length > 1, 'surcharge : arrêt propre'); check(st.some(x => x.late > 0), 'surcharge : images ajoutées sautées'); check(Math.max(...st.map(x => x.delayMs)) < 100, 'surcharge : délai borné')
  }
  const mod = path.join(path.dirname(fileURLToPath(import.meta.url)), '../../dist-electron/framegen.js')
  if (fs.existsSync(mod)) { // meme chemin que l'application : liste, demarrage, relance immediate, arret
    const { FrameGen, defaultFrameGen } = createRequire(import.meta.url)(mod); const seen = []; const fg = new FrameGen(exe, s => seen.push(s)); const wait = ms => new Promise(r => setTimeout(r, ms))
    const w = (await fg.windows('NexHub.exe')).find(x => x.title.includes('Démo')); check(!!w, 'NexHub : liste'); const cfg = { ...defaultFrameGen(), quality: 'perf' }
    void fg.start(cfg, w.hwnd); void fg.start({ ...cfg, mult: 3 }, w.hwnd); await wait(4000); check(fg.status.running && fg.status.hwnd === w.hwnd, 'NexHub : démarrage', JSON.stringify(fg.status)); check(engines() === 2, 'NexHub : un seul moteur à la fois', `${engines()} processus (démo comprise)`)
    await fg.stop(); await wait(300); check(!fg.status.running && !fg.status.error && engines() === 1, 'NexHub : arrêt', JSON.stringify(fg.status)); await fg.start(cfg, 999999999); await wait(1500); check(/introuvable/.test(fg.status.error ?? ''), 'NexHub : erreur claire si le jeu est fermé', fg.status.error)
    await fg.start(cfg, w.hwnd); await wait(1500); fg.dispose(); await wait(1500); check(engines() === 1, 'NexHub : fermeture = moteur arrêté')
  }
}
demo.kill(); console.log(bad ? `${bad} échec(s)` : 'Tout est bon'); process.exit(bad ? 1 : 0)
