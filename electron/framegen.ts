// Génération d'images : pilote le moteur natif (native/framegen). Aucune dépendance Electron, aucun accès au jeu lui-même.
import { ChildProcess, execFile, spawn } from 'child_process'
import fs from 'fs'
import { FrameGenConfig } from './types'

export const defaultFrameGen = (): FrameGenConfig => ({ gpu: 'auto', mult: 2, mode: 'extra', quality: 'balanced', osd: true, dedupe: false })
const RULES: { [K in keyof FrameGenConfig]: (v: unknown) => boolean } = {
  gpu: v => ['auto', 'amd', 'nvidia', 'intel'].includes(v as string), mult: v => [2, 3, 4, 5, 6].includes(v as number), mode: v => v === 'extra' || v === 'inter',
  quality: v => ['perf', 'balanced', 'high'].includes(v as string), osd: v => typeof v === 'boolean', dedupe: v => typeof v === 'boolean'
}
/** Ne garde que les champs connus et valides. */
export function mergeConfig(cur: FrameGenConfig, patch: unknown): FrameGenConfig {
  const out: Record<string, unknown> = { ...defaultFrameGen() }
  for (const src of [cur, patch]) if (src && typeof src === 'object') for (const [k, v] of Object.entries(src)) if (Object.hasOwn(RULES, k) && RULES[k as keyof FrameGenConfig](v)) out[k] = v
  return out as unknown as FrameGenConfig
}
export const validHwnd = (v: unknown): v is number => typeof v === 'number' && Number.isSafeInteger(v) && v > 0
/** target = null : la fenêtre au premier plan (raccourci clavier). */
export function buildArgs(c: FrameGenConfig, target: number | null): string[] {
  return ['--parent', ...(target === null ? ['--foreground'] : ['--hwnd', String(target)]), '--mult', String(c.mult), '--mode', c.mode, '--gpu', c.gpu, '--quality', c.quality, '--osd', c.osd ? '1' : '0', '--dedupe', c.dedupe ? '1' : '0']
}
export interface GameWindow { hwnd: number; title: string; exe: string; w: number; h: number }
export interface Status { running: boolean; phase: 'off' | 'starting' | 'active' | 'paused'; title?: string; hwnd?: number; gpu?: string; note?: string; hz?: number; stats?: Record<string, number>; error?: string }
/** Applique une ligne JSON du moteur à l'état affiché. Toute ligne illisible est ignorée. */
export function reduce(s: Status, line: string): Status {
  let m: any; try { m = JSON.parse(line) } catch { return s }
  switch (m?.type) {
    case 'started': return { ...s, title: String(m.title || m.exe || 'Jeu'), hwnd: validHwnd(m.hwnd) ? m.hwnd : undefined, gpu: String(m.gpu), note: m.note || undefined, hz: Number(m.hz) || undefined }
    case 'active': return { ...s, phase: 'active' }
    case 'paused': return { ...s, phase: 'paused', stats: undefined }
    case 'stats': return { ...s, phase: 'active', stats: m }
    case 'ended': return { ...s, note: 'Le jeu a été fermé.' }
    case 'error': return { ...s, error: String(m.message) }
    default: return s
  }
}

export class FrameGen {
  private child: ChildProcess | null = null; private demoChild: ChildProcess | null = null; private seq = 0
  status: Status = { running: false, phase: 'off' }
  constructor(private exe: string, private onStatus: (s: Status) => void) {}
  available() { return process.platform === 'win32' && fs.existsSync(this.exe) }
  private set(s: Status) { this.status = s; this.onStatus(s) }
  private query<T>(arg: string): Promise<T[]> {
    return new Promise(res => { if (!this.available()) return res([]); execFile(this.exe, [arg], { timeout: 8000, windowsHide: true, encoding: 'utf8' }, (_e, out) => { try { const j = JSON.parse(out); res(Array.isArray(j) ? j : []) } catch { res([]) } }) })
  }
  windows(hide: string) { return this.query<GameWindow>('--list').then(l => l.filter(w => w.exe.toLowerCase() !== hide.toLowerCase())) }
  gpus() { return this.query<{ name: string; vendor: string; vramMB: number }>('--gpus') }
  async start(cfg: FrameGenConfig, target: number | null): Promise<{ ok: boolean; error?: string }> {
    if (!this.available()) return { ok: false, error: 'Moteur indisponible : Windows 10 (1903) ou plus récent est nécessaire.' }
    const n = ++this.seq; await this.kill(); if (n !== this.seq) return { ok: true } // un démarrage ou un arrêt plus récent a pris le relais
    const c = spawn(this.exe, buildArgs(cfg, target), { stdio: ['pipe', 'pipe', 'ignore'], windowsHide: true }); this.child = c
    this.set({ running: true, phase: 'starting' }); let buf = ''
    c.stdin!.on('error', () => {}); c.stdout!.setEncoding('utf8')
    c.stdout!.on('data', (d: string) => { if (this.child !== c) return; buf += d; const l = buf.split('\n'); buf = l.pop()!; let s = this.status; for (const x of l) s = reduce(s, x); this.set(s) })
    const done = (error?: string) => { if (this.child !== c) return; this.child = null; this.set({ running: false, phase: 'off', note: this.status.note, error: this.status.error ?? error }) }
    c.on('error', () => done('Le moteur n\'a pas pu démarrer (antivirus ?).'))
    c.on('close', code => done(code ? `Le moteur s'est arrêté de façon inattendue (code ${code}).` : undefined))
    return { ok: true }
  }
  /** Demande l'arrêt, puis force au bout de 1,5 s. */
  stop() { this.seq++; return this.kill() }
  private kill(): Promise<void> {
    const c = this.child; if (!c) return Promise.resolve()
    return new Promise(res => { const t = setTimeout(() => c.kill(), 1500); c.once('close', () => { clearTimeout(t); res() }); c.stdin!.write('q') })
  }
  demo() { if (!this.available()) return false; if (!this.demoChild) { const d = spawn(this.exe, ['--demo', '30'], { stdio: 'ignore', windowsHide: true }); this.demoChild = d; const end = () => { this.demoChild = null }; d.on('error', end); d.on('exit', end) } return true }
  dispose() { this.child?.stdin?.end(); this.demoChild?.kill() } // tube fermé = le moteur s'arrête tout seul
}
