/**
 * Processus vocal : mot d'activation, reconnaissance et synthèse, entièrement
 * sur l'ordinateur. Séparé de l'application pour ne jamais la ralentir.
 */
import { existsSync } from 'node:fs'
import { cpus } from 'node:os'
import { join } from 'node:path'
import type { MessagePortMain } from 'electron'
import type { FromVoice, ToAudio, ToVoice } from '../shared/types'
import { keywords, strip, stripIfPresent } from '../shared/wake'

// eslint-disable-next-line @typescript-eslint/no-require-imports
const sherpa = require('sherpa-onnx-node')
const RATE = 16000
const MAX_SECONDS = 60
const LULL = 0.5
const PREROLL = 0.6

const main = (process as any).parentPort as { postMessage(m: FromVoice): void; on(e: 'message', cb: (e: { data: ToVoice; ports: MessagePortMain[] }) => void): void }
let audio: MessagePortMain | null = null
const toAudio = (m: ToAudio) => audio?.postMessage(m)
const threads = Math.max(1, Math.min(4, Math.floor(cpus().length / 2)))

// Chemins relatifs au dossier des modèles : un nom de session accentué ne gêne pas leur lecture.
const models = '.'

// --- Mot d'activation -----------------------------------------------------------

/** Le réseau ne tourne que lorsqu'il y a du son : dans le silence, seul le volume est calculé. */
class WakeSpotter {
  private spotter: any
  private stream: any = null
  private floor = 0.002
  private quiet = 0
  private lead: Float32Array[] = []
  private gate: number
  constructor(phrase: string, sensitivity: number) {
    this.gate = 1.9 - 0.6 * sensitivity
    const words = keywords(phrase)
    const dir = join(models, 'kws')
    this.spotter = new sherpa.KeywordSpotter({
      featConfig: { sampleRate: RATE, featureDim: 80 },
      modelConfig: {
        transducer: { encoder: join(dir, 'encoder.onnx'), decoder: join(dir, 'decoder.onnx'), joiner: join(dir, 'joiner.onnx') },
        tokens: join(dir, 'tokens.txt'), numThreads: 1, provider: 'cpu', modelType: 'zipformer2', debug: 0,
      },
      maxActivePaths: 4,
      keywordsBuf: words, keywordsBufSize: Buffer.byteLength(words), keywordsScore: 1 + 2 * sensitivity, keywordsThreshold: 0.45 - 0.35 * sensitivity, numTrailingBlanks: 1,
    })
  }
  accept(chunk: Float32Array, rms: number): boolean {
    this.floor = rms < this.floor ? this.floor * 0.7 + rms * 0.3 : Math.min(this.floor * 1.01, 0.006)
    const loud = rms > Math.max(this.floor * this.gate, 0.0025)
    if (!this.stream) {
      if (!loud) { this.lead.push(chunk); if (this.lead.length > 4) this.lead.shift(); return false }
      this.stream = this.spotter.createStream()
      for (const c of this.lead) this.stream.acceptWaveform({ samples: c, sampleRate: RATE })
      this.lead = []
      this.quiet = 0
      return this.decode(chunk)
    }
    this.quiet = loud ? 0 : this.quiet + chunk.length
    const found = this.decode(chunk)
    if (found || this.quiet > RATE * 1.5) this.reset()
    return found
  }
  private decode(chunk: Float32Array): boolean {
    this.stream.acceptWaveform({ samples: chunk, sampleRate: RATE })
    let found = false
    while (this.spotter.isReady(this.stream)) {
      this.spotter.decode(this.stream)
      if (this.spotter.getResult(this.stream).keyword) { found = true; this.spotter.reset(this.stream) }
    }
    return found
  }
  reset() { this.stream = null; this.lead = [] }
}

let wake = { on: false, phrase: 'Jarvis', sensitivity: 0.55 }
let spotter: WakeSpotter | null = null
let spotterFor = ''

// --- Reconnaissance vocale ---------------------------------------------------------

let recognizer: any = null
function loadRecognizer() {
  const dir = join(models, 'asr')
  recognizer ??= new sherpa.OnlineRecognizer({
    featConfig: { sampleRate: RATE, featureDim: 80 },
    modelConfig: {
      transducer: { encoder: join(dir, 'encoder.onnx'), decoder: join(dir, 'decoder.onnx'), joiner: join(dir, 'joiner.onnx') },
      tokens: join(dir, 'tokens.txt'), numThreads: Math.min(2, threads), provider: 'cpu', modelType: 'zipformer2', debug: 0,
    },
    decodingMethod: 'greedy_search', enableEndpoint: false,
  })
  return recognizer
}

/** Transcrit jusqu'à une pause ; les durées sont mesurées sur le son lui-même. */
class Listening {
  private stream = loadRecognizer().createStream()
  private heard = 0
  private changedAt = 0
  private text = ''
  private lull = false
  done = false
  constructor(private job: Extract<ToVoice, { t: 'listen' }>) {}
  private read() {
    while (recognizer.isReady(this.stream)) recognizer.decode(this.stream)
    const raw = recognizer.getResult(this.stream).text.trim()
    return this.job.fromWake ? strip(raw, this.job.phrase) : stripIfPresent(raw, this.job.phrase)
  }
  accept(chunk: Float32Array) {
    if (this.done) return
    this.stream.acceptWaveform({ samples: chunk, sampleRate: RATE })
    this.heard += chunk.length / RATE
    const now = this.read()
    const { id, noSpeech, pause } = this.job
    if (now !== this.text) { this.text = now; this.changedAt = this.heard; this.lull = false; main.postMessage({ t: 'partial', id, text: now }) }
    const still = this.heard - this.changedAt
    if (!this.text) { if (this.heard > noSpeech) this.finish(''); else if (this.heard > MAX_SECONDS) this.finish(''); return }
    if (!this.lull && still > LULL) { this.lull = true; main.postMessage({ t: 'lull', id, text: this.text }) }
    if (still > pause || this.heard > MAX_SECONDS) {
      this.stream.acceptWaveform({ samples: new Float32Array(RATE * 0.6), sampleRate: RATE })
      this.stream.inputFinished()
      this.finish(this.read())
    }
  }
  private finish(text: string) { this.done = true; main.postMessage({ t: 'final', id: this.job.id, text }) }
}

let listening: Listening | null = null

// --- Micro : 4 secondes gardées en mémoire pour ne rien perdre de la commande --------

const ring: Float32Array[] = []
let ringSize = 0
/** Échantillons entendus depuis la dernière détection du mot-clé. */
let sinceWake = 0

function onMic(chunk: Float32Array) {
  ring.push(chunk); ringSize += chunk.length; sinceWake += chunk.length
  while (ringSize - ring[0].length > RATE * 4) ringSize -= ring.shift()!.length
  try {
    if (wake.on) {
      const wanted = `${wake.phrase}|${wake.sensitivity}`
      if (spotterFor !== wanted) { spotter = new WakeSpotter(wake.phrase, wake.sensitivity); spotterFor = wanted }
      let e = 0
      for (const x of chunk) e += x * x
      if (spotter!.accept(chunk, Math.sqrt(e / chunk.length))) { sinceWake = 0; main.postMessage({ t: 'wake' }) }
    }
    listening?.accept(chunk)
    if (listening?.done) listening = null
  } catch (e) { main.postMessage({ t: 'fatal', message: String((e as Error).message ?? e) }); wake.on = false; listening = null }
}

// --- Synthèse vocale ----------------------------------------------------------------

let tts: Promise<any> | null = null
function loadTts() {
  // Voix livrée avec l'application, ou ajoutée par l'installateur séparé JARVIS-Voix.
  const dir = existsSync(join(models, 'tts', 'tts.json')) ? join(models, 'tts') : join('..', '..', 'voix', 'tts')
  const f = (n: string) => join(dir, n)
  return tts ??= sherpa.OfflineTts.createAsync({
    model: {
      supertonic: {
        durationPredictor: f('duration_predictor.int8.onnx'), textEncoder: f('text_encoder.int8.onnx'), vectorEstimator: f('vector_estimator.int8.onnx'),
        vocoder: f('vocoder.int8.onnx'), ttsJson: f('tts.json'), unicodeIndexer: f('unicode_indexer.bin'), voiceStyle: f('voice.bin'),
      },
      numThreads: threads, provider: 'cpu', debug: 0,
    },
    maxNumSentences: 1,
  })
}

const sayQueue: Extract<ToVoice, { t: 'say' | 'end' }>[] = []
let saying = false
let hushed = 0
const failed = new Set<number>()

async function pumpSay() {
  if (saying) return
  saying = true
  while (sayQueue.length) {
    const m = sayQueue.shift()!
    if (m.t === 'end') {
      // Une phrase a échoué : l'application la fait dire par Windows et clôt elle-même la lecture.
      if (failed.delete(m.id)) main.postMessage({ t: 'endFailed', id: m.id }); else toAudio(m)
      continue
    }
    const era = hushed
    try {
      const engine = await loadTts()
      const out = await engine.generateAsync({
        text: m.text, sid: m.sid, speed: m.speed, enableExternalBuffer: false,
        generationConfig: { sid: m.sid, speed: m.speed, numSteps: 5, extra: { lang: 'fr' } },
      })
      if (era === hushed) toAudio({ t: 'pcm', id: m.id, rate: out.sampleRate, samples: out.samples })
    } catch {
      if (era !== hushed) continue
      failed.add(m.id)
      main.postMessage({ t: 'sayFailed', id: m.id, text: m.text })
    }
  }
  saying = false
}

// --- Messages -------------------------------------------------------------------------

main.on('message', ({ data: m, ports }) => {
  if (ports[0]) {
    audio = ports[0]
    audio.on('message', e => onMic(e.data as Float32Array))
    audio.start()
  }
  try {
    switch (m.t) {
      case 'init':
        loadRecognizer()
        if (m.neural) loadTts().then((e: any) => e.generateAsync({ text: 'Oui.', sid: 5, speed: 1.1, enableExternalBuffer: false, generationConfig: { sid: 5, speed: 1.1, numSteps: 1, extra: { lang: 'fr' } } })).catch(() => {})
        main.postMessage({ t: 'ready' })
        break
      case 'wake': wake = m; if (!m.on) spotter?.reset(); break
      case 'listen': {
        const job = new Listening(m)
        listening = job
        if (m.fromWake) {
          // Rejoue ce qui a été dit depuis le mot-clé, et juste avant.
          let need = sinceWake + RATE * PREROLL
          const back: Float32Array[] = []
          for (let i = ring.length - 1; i >= 0 && need > 0; i--) { back.unshift(ring[i]); need -= ring[i].length }
          for (const c of back) job.accept(c)
        }
        break
      }
      case 'cancel': listening = null; break
      case 'say': case 'end': sayQueue.push(m); void pumpSay(); break
      case 'hush': hushed++; sayQueue.length = 0; failed.clear(); break
    }
  } catch (e) { main.postMessage({ t: 'fatal', message: String((e as Error).message ?? e) }) }
})
