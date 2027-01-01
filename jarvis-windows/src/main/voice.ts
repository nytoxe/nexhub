import { existsSync } from 'node:fs'
import { join } from 'node:path'
import { app, BrowserWindow, ipcMain, MessageChannelMain, net, utilityProcess, type UtilityProcess } from 'electron'
import { SentenceSplitter } from '../shared/text'
import type { FromVoice, ToAudio, ToVoice } from '../shared/types'
import type { Secrets, Store } from './store'

const abortError = () => new DOMException('Annulé', 'AbortError')

/** Micro, reconnaissance et voix : relie la fenêtre audio et le processus vocal. */
export class Voice {
  private proc: UtilityProcess | null = null
  private win: BrowserWindow | null = null
  private n = 0
  private heard: { id: number; partial(t: string): void; lull(t: string): void; final(t: string): void; error(e: Error): void } | null = null
  private playing = new Map<number, { started(): void; played(): void }>()
  private crashes = 0
  private quitting = false
  private wake = { on: false, phrase: 'Jarvis', sensitivity: 0.55 }
  ready = false
  notice: string | null = null
  micProblem: string | null = null
  micLabel = ''
  devices: { id: string; label: string }[] = []
  onWake: () => void = () => {}
  onStatus: () => void = () => {}
  onLevel: (mic: number, voice: number) => void = () => {}

  constructor(private store: Store, private secrets: Secrets, private modelsDir: string) {
    ipcMain.on('audio', (e, m) => {
      if (e.sender !== this.win?.webContents) return
      switch (m.t) {
        case 'loaded': this.startProcess(); this.refreshMic(); break
        case 'level': this.onLevel(m.mic, m.voice); break
        case 'mic': this.micProblem = m.problem; if (m.label) this.micLabel = m.label; this.onStatus(); if (m.problem) this.heard?.error(new Error(m.problem)); break
        case 'devices': this.devices = m.list; this.onStatus(); break
        case 'started': this.playing.get(m.id)?.started(); break
        case 'played': this.playing.get(m.id)?.played(); break
        case 'voiceError': this.notice = m.message; this.onStatus(); break
      }
    })
  }

  open() {
    const win = this.win = new BrowserWindow({ show: false, width: 200, height: 100, skipTaskbar: true, webPreferences: { preload: join(__dirname, 'audio-preload.js'), sandbox: true, contextIsolation: true, nodeIntegration: false, backgroundThrottling: false, autoplayPolicy: 'no-user-gesture-required' } })
    win.webContents.on('render-process-gone', () => { if (!this.quitting) { this.fail('Le son de JARVIS a redémarré.'); setTimeout(() => win.webContents.reload(), 800) } })
    void win.loadFile(join(__dirname, 'audio.html'))
  }

  private startProcess() {
    this.proc?.removeAllListeners('exit')
    this.proc?.kill()
    this.ready = false
    const p = this.proc = utilityProcess.fork(join(__dirname, 'voice.js'), [], { cwd: this.modelsDir, serviceName: 'JARVIS voix', stdio: app.isPackaged ? 'ignore' : 'inherit' })
    p.on('message', (m: FromVoice) => this.fromVoice(m))
    p.on('exit', () => {
      if (this.proc !== p || this.quitting) return
      this.proc = null
      this.ready = false
      this.fail('Le moteur vocal s\'est arrêté.')
      if (++this.crashes <= 3) setTimeout(() => this.startProcess(), 1500)
      else this.notice = 'Le moteur vocal n\'arrive pas à démarrer. Réinstallez JARVIS, ou écrivez-lui dans Dialogue.'
      this.onStatus()
    })
    const { port1, port2 } = new MessageChannelMain()
    this.win!.webContents.postMessage('voice-port', null, [port1])
    p.postMessage({ t: 'init', neural: this.neuralInstalled() } satisfies ToVoice, [port2])
    p.postMessage({ t: 'wake', ...this.wake } satisfies ToVoice)
  }

  private fail(message: string) {
    this.heard?.error(new Error(message))
    for (const p of [...this.playing.values()]) p.played()
  }
  private send(m: ToVoice) { this.proc?.postMessage(m) }
  audio(m: ToAudio) { if (this.win && !this.win.isDestroyed()) this.win.webContents.send('audio', m) }

  private fromVoice(m: FromVoice) {
    switch (m.t) {
      case 'ready': this.ready = true; this.onStatus(); break
      case 'fatal': console.error('Moteur vocal :', m.message); this.heard?.error(new Error('La reconnaissance vocale a échoué.')); this.notice = 'Le moteur vocal a rencontré une erreur. Relancez JARVIS.'; this.onStatus(); break
      case 'wake': this.onWake(); break
      case 'partial': case 'lull': case 'final': if (this.heard?.id === m.id) this.heard[m.t](m.text); break
      // La voix neuronale a échoué : Windows dit la phrase à sa place.
      case 'sayFailed': this.notice = 'La voix neuronale a échoué : JARVIS utilise la voix de Windows.'; this.onStatus(); this.audio({ t: 'system', id: m.id, text: m.text, rate: this.store.settings.speechRate }); break
      case 'endFailed': this.audio({ t: 'end', id: m.id }); break
    }
  }

  /** La voix neuronale peut être livrée à part, pour un installateur plus léger. */
  neuralInstalled() { return [join(this.modelsDir, 'tts'), join(this.modelsDir, '..', '..', 'voix', 'tts')].some(d => existsSync(join(d, 'tts.json'))) }
  refreshMic() { this.audio({ t: 'mic', on: true, deviceId: this.store.settings.micId }) }
  setWake(on: boolean, phrase: string, sensitivity: number) {
    if (on === this.wake.on && phrase === this.wake.phrase && sensitivity === this.wake.sensitivity) return
    this.wake = { on, phrase, sensitivity }
    this.send({ t: 'wake', ...this.wake })
  }

  listen(o: { fromWake: boolean; noSpeech: number; pause: number; signal: AbortSignal; onPartial(t: string): void; onLull?(t: string): void }): Promise<string> {
    return new Promise((ok, no) => {
      if (o.signal.aborted) return no(o.signal.reason)
      if (this.micProblem) return no(new Error(this.micProblem))
      if (!this.proc) return no(new Error(this.notice ?? 'Le moteur vocal redémarre, réessayez dans un instant.'))
      const id = ++this.n
      const done = () => { clearTimeout(guard); o.signal.removeEventListener('abort', stop); if (this.heard?.id === id) this.heard = null }
      const stop = () => { done(); this.send({ t: 'cancel', id }); no(abortError()) }
      // Si le micro ne fournit plus aucun son, on n'attend pas indéfiniment.
      const guard = setTimeout(() => { done(); this.send({ t: 'cancel', id }); no(new Error('Aucun son ne parvient du micro.')) }, 100_000)
      o.signal.addEventListener('abort', stop)
      this.heard = { id, partial: o.onPartial, lull: o.onLull ?? (() => {}), final: t => { done(); ok(t) }, error: e => { done(); no(e) } }
      this.send({ t: 'listen', id, fromWake: o.fromWake, noSpeech: o.noSpeech, pause: o.pause, phrase: this.store.settings.wakePhrase })
    })
  }

  /** Ouvre une prise de parole : les phrases sont dites dès qu'elles arrivent. */
  speech(signal: AbortSignal, onStarted: () => void): { say(sentence: string): void; end(): Promise<void> } {
    const id = ++this.n
    const s = this.store.settings
    const chosen = s.ttsEngine === 'ELEVENLABS' && !(this.secrets.has('elevenlabs') && s.elevenVoiceId) ? 'NEURAL' : s.ttsEngine
    const engine = chosen === 'NEURAL' && !this.neuralInstalled() ? 'SYSTEM' : chosen
    let started = false
    let chain = Promise.resolve()
    let finish!: () => void
    const played = new Promise<void>(ok => { finish = ok })
    const stop = () => { this.hush(); finish() }
    signal.addEventListener('abort', stop, { once: true })
    this.playing.set(id, { started: () => { if (!started) { started = true; onStarted() } }, played: finish })
    const close = () => { this.playing.delete(id); signal.removeEventListener('abort', stop) }
    void played.then(close)
    const system = (text: string) => this.audio({ t: 'system', id, text, rate: s.speechRate })
    return {
      say: text => {
        if (signal.aborted) return
        if (engine === 'NEURAL' && this.proc) this.send({ t: 'say', id, text, sid: s.neuralVoice, speed: s.speechRate })
        else if (engine === 'ELEVENLABS') chain = chain.then(async () => {
          if (signal.aborted) return
          try { await this.eleven(id, text, signal) } catch (e) { if (!signal.aborted) { this.notice = (e as Error).message; this.onStatus(); system(text) } }
        })
        else system(text)
      },
      end: async () => {
        if (engine === 'NEURAL' && this.proc) this.send({ t: 'end', id })
        else { await chain; this.audio({ t: 'end', id }) }
        // Garde-fou : une panne audio ne doit jamais bloquer JARVIS.
        const guard = setTimeout(finish, 180_000)
        await played
        clearTimeout(guard)
        signal.throwIfAborted()
      },
    }
  }

  async say(text: string, signal: AbortSignal, onStarted: () => void = () => {}) {
    const out = this.speech(signal, onStarted)
    const split = new SentenceSplitter(out.say)
    split.add(text)
    split.flush()
    await out.end()
  }

  hush() { this.send({ t: 'hush' }); this.audio({ t: 'hush' }) }

  private async eleven(id: number, text: string, signal: AbortSignal) {
    const s = this.store.settings
    const r = await net.fetch(`https://api.elevenlabs.io/v1/text-to-speech/${encodeURIComponent(s.elevenVoiceId)}/stream?output_format=pcm_24000`, {
      method: 'POST', signal, headers: { 'xi-api-key': this.secrets.get('elevenlabs') ?? '', 'content-type': 'application/json' }, body: JSON.stringify({ text, model_id: 'eleven_flash_v2_5', language_code: 'fr' }),
    }).catch(() => { throw new Error('ElevenLabs ne répond pas : JARVIS utilise la voix de Windows.') })
    if (!r.ok) throw new Error(`ElevenLabs a refusé la demande (code ${r.status}) : vérifiez la clé, la voix et le crédit.`)
    const reader = r.body!.getReader()
    let held = Buffer.alloc(0)
    for (;;) {
      const { done, value } = await reader.read()
      if (value) held = Buffer.concat([held, value])
      const count = done ? held.length >> 1 : Math.floor(held.length / 4800) * 2400
      if (count) {
        const samples = new Float32Array(count)
        for (let i = 0; i < count; i++) samples[i] = held.readInt16LE(i * 2) / 32768
        held = held.subarray(count * 2)
        this.audio({ t: 'pcm', id, rate: 24000, samples })
      }
      if (done) return
    }
  }
  async elevenVoices(): Promise<{ id: string; name: string }[]> {
    const r = await net.fetch('https://api.elevenlabs.io/v1/voices', { headers: { 'xi-api-key': this.secrets.get('elevenlabs') ?? '' }, signal: AbortSignal.timeout(15_000) })
    if (!r.ok) throw new Error(`ElevenLabs a refusé la clé (code ${r.status}).`)
    return ((await r.json()) as any).voices.map((v: any) => ({ id: v.voice_id, name: v.name }))
  }

  stop() { this.quitting = true; this.proc?.kill(); this.win?.destroy() }
}
