import { spawn, type ChildProcessWithoutNullStreams } from 'node:child_process'
import { existsSync } from 'node:fs'

const esc = (s: string) => s.replace(/\\/g, '\\\\').replace(/\r/g, '').replace(/\n/g, '\\n').replace(/\t/g, '\\t')
const unesc = (s: string) => s.replace(/\\(.)/g, (_, c) => (c === 'n' ? '\n' : c === 't' ? '\t' : c))

/** Dialogue avec jarvis-helper.exe (volume, fenêtres, luminosité…). */
export class Helper {
  private child: ChildProcessWithoutNullStreams | null = null
  private waiting = new Map<string, { ok: (s: string) => void; no: (e: Error) => void; timer: NodeJS.Timeout }>()
  private n = 0
  constructor(private path: string) {}

  private start() {
    if (process.platform !== 'win32' || !existsSync(this.path)) throw new Error('L\'assistant système de JARVIS est introuvable. Réinstallez l\'application : votre antivirus l\'a peut-être supprimé.')
    const c = spawn(this.path, [], { windowsHide: true })
    let rest = ''
    c.stdout.setEncoding('utf8')
    c.stdout.on('data', (d: string) => {
      const lines = (rest + d).split('\n')
      rest = lines.pop()!
      for (const line of lines) {
        const [id, status, ...text] = line.split('\t')
        const w = this.waiting.get(id)
        if (!w) continue
        this.waiting.delete(id); clearTimeout(w.timer)
        status === 'ok' ? w.ok(unesc(text.join('\t'))) : w.no(new Error(`${unesc(text.join(' '))}.`))
      }
    })
    const dead = () => {
      if (this.child !== c) return
      this.child = null
      for (const w of this.waiting.values()) { clearTimeout(w.timer); w.no(new Error('L\'assistant système de JARVIS s\'est arrêté.')) }
      this.waiting.clear()
    }
    c.on('exit', dead); c.on('error', dead); c.stdin.on('error', dead)
    this.child = c
    return c
  }

  call(command: string, ...args: (string | number)[]): Promise<string> {
    return new Promise((ok, no) => {
      const c = this.child ?? this.start()
      const id = String(++this.n)
      const timer = setTimeout(() => { this.waiting.delete(id); no(new Error('Windows n\'a pas répondu à temps.')) }, 15_000)
      this.waiting.set(id, { ok, no, timer })
      c.stdin.write([id, command, ...args.map(a => esc(String(a)))].join('\t') + '\n')
    })
  }

  /** Fermer l'entrée laisse l'assistant rétablir les volumes avant de s'arrêter. */
  stop() { this.child?.stdin.end() }
}
