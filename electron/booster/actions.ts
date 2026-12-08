// Seules opérations qui modifient quelque chose. Chacune est validée par guard.ts.
import fs from 'fs'
import os from 'os'
import path from 'path'
import { assertAllowedAction, assertTempPath, GuardError, isProtectedProcess } from './guard'
import { isWin, ps, psq, run } from './win'
import { listProcesses, listStartup } from './system'

export const tempRoots = () => [os.tmpdir()]

async function* walk(dir: string): AsyncGenerator<{ p: string; size: number; mtime: number; dir: boolean }> {
  let d; try { d = await fs.promises.opendir(dir) } catch { return }
  try {
    for await (const e of d) {
      const p = path.join(dir, e.name)
      if (e.isSymbolicLink()) continue
      if (e.isDirectory()) { yield* walk(p); yield { p, size: 0, mtime: 0, dir: true } }
      else if (e.isFile()) { try { const s = await fs.promises.stat(p); yield { p, size: s.size, mtime: s.mtimeMs, dir: false } } catch { /* ignoré */ } }
    }
  } catch { /* illisible */ }
}
const MIN_AGE_MS = 3600_000 // on ne touche pas aux fichiers récents (souvent en cours d'utilisation)

export async function scanTemp() {
  let bytes = 0, files = 0
  for (const root of tempRoots()) for await (const f of walk(root)) if (!f.dir && Date.now() - f.mtime > MIN_AGE_MS) { bytes += f.size; files++ }
  return { bytes, files }
}
export async function cleanTemp(onProgress?: (n: number) => void) {
  let freed = 0, deleted = 0, skipped = 0
  for (const root of tempRoots()) {
    for await (const f of walk(root)) {
      try {
        assertTempPath(f.p, [root])
        if (f.dir) { await fs.promises.rmdir(f.p); continue } // ne supprime que les dossiers vides
        if (Date.now() - f.mtime <= MIN_AGE_MS) { skipped++; continue }
        await fs.promises.unlink(f.p); freed += f.size; deleted++
        if (onProgress && deleted % 200 === 0) onProgress(deleted)
      } catch (e) { if (e instanceof GuardError) throw e; skipped++ }
    }
  }
  return { freed, deleted, skipped }
}

export async function closeProcess(name: string, pids: number[]) {
  assertAllowedAction('close-process')
  const cur = (await listProcesses()).find(p => p.name.toLowerCase() === name.toLowerCase())
  if (!cur) return { ok: true, detail: 'déjà fermé' }
  const g = isProtectedProcess(cur.name, cur.path)
  if (g.blocked || cur.kind === 'protected') throw new GuardError(`Fermeture refusée (${cur.reason ?? g.reason ?? 'protégé'}) : ${name}`)
  const targets = pids.filter(p => cur.pids.includes(p))
  for (const pid of targets) await run('taskkill', ['/PID', String(pid)], 8000) // demande de fermeture normale, jamais /F
  await new Promise(r => setTimeout(r, 3000))
  const alive = targets.filter(pid => { try { process.kill(pid, 0); return true } catch { return false } })
  return alive.length ? { ok: false, detail: 'l\'application n\'a pas répondu à la demande de fermeture (non forcée)' } : { ok: true, detail: 'fermée normalement' }
}
export async function relaunch(exePath: string) {
  assertAllowedAction('relaunch')
  if (!isWin || !fs.existsSync(exePath) || !/\.exe$/i.test(exePath) || isProtectedProcess(path.basename(exePath), exePath).blocked) return { ok: false, detail: 'relance impossible' }
  const { spawn } = await import('child_process')
  spawn(exePath, [], { detached: true, stdio: 'ignore', cwd: path.dirname(exePath) }).unref()
  return { ok: true, detail: 'relancée' }
}

export async function setStartupEnabled(scope: string, name: string, enabled: boolean) {
  assertAllowedAction(enabled ? 'startup-enable' : 'startup-disable')
  if (scope !== 'HKCU:') throw new GuardError('Seul le démarrage de l\'utilisateur courant peut être modifié')
  const entry = (await listStartup()).find(e => e.scope === 'HKCU:' && e.name === name)
  if (!entry) return { ok: false, detail: 'entrée introuvable' }
  const bytes = enabled ? '2,0,0,0,0,0,0,0,0,0,0,0' : '3,0,0,0,0,0,0,0,0,0,0,0'
  const key = String.raw`HKCU:\Software\Microsoft\Windows\CurrentVersion\Explorer\StartupApproved\Run`
  await ps(`$p='${key}'; if(!(Test-Path $p)){New-Item -Path $p -Force | Out-Null}; Set-ItemProperty -Path $p -Name ${psq(name)} -Value ([byte[]](${bytes})) -Type Binary`)
  return { ok: true, detail: enabled ? 'réactivée' : 'désactivée au démarrage (réversible)' }
}

const PLANS: Record<string, string> = { balanced: 'SCHEME_BALANCED', high: 'SCHEME_MIN', saver: 'SCHEME_MAX' }
const GUID = /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i
export async function getPowerScheme(): Promise<string | null> { return GUID.exec((await run('powercfg', ['/getactivescheme'])).out)?.[0] ?? null }
export async function setPowerScheme(target: string) {
  assertAllowedAction('power-plan')
  const arg = PLANS[target] ?? (GUID.test(target) && target.length === 36 ? target : null)
  if (!arg) throw new GuardError('Plan d\'alimentation invalide')
  const r = await run('powercfg', ['/setactive', arg])
  return r.code === 0 ? { ok: true, detail: 'plan d\'alimentation appliqué' } : { ok: false, detail: (r.err || r.out || 'échec').trim().slice(0, 160) }
}
export async function createRestorePoint() {
  assertAllowedAction('restore-point')
  const out = await ps(`try{Checkpoint-Computer -Description 'NexHub Booster' -RestorePointType MODIFY_SETTINGS -ErrorAction Stop; 'OK'}catch{'ERR:'+$_.Exception.Message}`, 60000)
  return out.startsWith('OK') ? { ok: true, detail: 'point de restauration créé' } : { ok: false, detail: out.replace(/^ERR:/, '').slice(0, 200) || 'échec (droits administrateur requis ou limite de fréquence Windows)' }
}
