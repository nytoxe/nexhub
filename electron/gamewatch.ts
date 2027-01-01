// Détection des jeux en cours (par chemin d'exécutable) + rapport de session. Aucune dépendance Electron.
import { listProcesses, sample, Sample } from './booster/system'
import { SessionReport } from './types'

export interface WatchGame { id: string; name: string; prefix?: string; exe?: string }
export class GameWatcher {
  private timer?: ReturnType<typeof setInterval>
  private active: { id: string; name: string; start: number; samples: Sample[]; missing: number } | null = null
  private busy = false
  constructor(private getGames: () => WatchGame[], private cb: { start: (g: { gameId: string; name: string }) => void; end: (r: SessionReport) => void }) {}
  start() { if (!this.timer) this.timer = setInterval(() => void this.tick(), 6000) }
  stop() { if (this.timer) clearInterval(this.timer); this.timer = undefined }
  activeGame() { return this.active ? { gameId: this.active.id, name: this.active.name, start: this.active.start } : null }
  private async tick() {
    if (this.busy) return; this.busy = true
    try {
      const procs = await listProcesses(); const norm = (s: string) => s.replace(/\//g, '\\').toLowerCase()
      const games = this.getGames()
      const hit = games.find(g => procs.some(p => p.path && ((g.exe && norm(p.path) === norm(g.exe)) || (g.prefix && norm(p.path).startsWith(norm(g.prefix).replace(/\\+$/, '') + '\\')))))
      if (hit && !this.active) { this.active = { id: hit.id, name: hit.name, start: Date.now(), samples: [], missing: 0 }; this.cb.start({ gameId: hit.id, name: hit.name }) }
      else if (this.active) {
        if (hit?.id === this.active.id) { this.active.missing = 0; this.active.samples.push(sample()) }
        else if (++this.active.missing >= 2) this.finish()
      }
    } finally { this.busy = false }
  }
  private finish() {
    const a = this.active!; this.active = null
    const n = a.samples.length; const avg = (f: (s: Sample) => number) => (n ? Math.round(a.samples.reduce((t, s) => t + f(s), 0) / n) : 0)
    const max = (f: (s: Sample) => number | null) => { const v = a.samples.map(f).filter((x): x is number => x !== null); return v.length ? Math.max(...v) : null }
    const end = Date.now()
    this.cb.end({ id: `${a.id}-${a.start}`, gameId: a.id, name: a.name, start: a.start, end, minutes: Math.max(1, Math.round((end - a.start) / 60000)),
      avgCpu: avg(s => s.cpu), maxCpu: max(s => s.cpu) ?? 0, avgRamPct: avg(s => Math.round(100 * s.ramUsed / s.ramTotal)), maxRamPct: max(s => Math.round(100 * s.ramUsed / s.ramTotal)) ?? 0,
      maxGpu: max(s => s.gpu), maxGpuTemp: max(s => s.gpuTemp) })
  }
}
