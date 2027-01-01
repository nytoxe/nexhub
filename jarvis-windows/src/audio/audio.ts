/** Fenêtre invisible : capture du micro (avec annulation d'écho) et lecture de la voix. */
import type { ToAudio } from '../shared/types'

const bridge = (window as any).audioBridge as { send(m: unknown): void; on(cb: (m: ToAudio) => void): void }
let port: MessagePort | null = null
window.addEventListener('message', e => {
  if (e.data !== 'voice-port') return
  port = e.ports[0]
  port.onmessage = ev => handle(ev.data as ToAudio)
})

// --- Micro ------------------------------------------------------------------------

const WORKLET = `registerProcessor('tap', class extends AudioWorkletProcessor {
  constructor() { super(); this.buf = new Float32Array(1600); this.n = 0 }
  process(inputs) {
    const c = inputs[0][0]
    if (c) for (let i = 0; i < c.length; i++) { this.buf[this.n++] = c[i]; if (this.n === 1600) { this.port.postMessage(this.buf.slice()); this.n = 0 } }
    return true
  }
})`
let micContext: AudioContext | null = null
let micStream: MediaStream | null = null
let micWanted = { on: false, deviceId: '' }
let micLevel = 0
let opening = false
let retry: ReturnType<typeof setTimeout> | undefined

async function closeMic() {
  micStream?.getTracks().forEach(t => { t.onended = null; t.stop() })
  micStream = null
  const c = micContext
  micContext = null
  micLevel = 0
  await c?.close().catch(() => {})
}

async function openMic() {
  if (opening) return
  opening = true
  clearTimeout(retry)
  const { deviceId } = micWanted
  try {
    await closeMic()
    const ask = (id: string) => navigator.mediaDevices.getUserMedia({ audio: { deviceId: id ? { exact: id } : undefined, channelCount: 1, echoCancellation: true, noiseSuppression: true, autoGainControl: true } })
    // Le micro choisi peut avoir été débranché : on prend alors celui de Windows.
    micStream = await ask(deviceId).catch(e => { if (deviceId) return ask(''); throw e })
    micContext = new AudioContext({ sampleRate: 16000 })
    const url = URL.createObjectURL(new Blob([WORKLET], { type: 'text/javascript' }))
    await micContext.audioWorklet.addModule(url)
    URL.revokeObjectURL(url)
    const tap = new AudioWorkletNode(micContext, 'tap', { numberOfOutputs: 1, channelCount: 1, channelCountMode: 'explicit' })
    tap.port.onmessage = e => {
      const s = e.data as Float32Array
      let sum = 0
      for (const x of s) sum += x * x
      micLevel = Math.min(1, Math.sqrt(sum / s.length) * 9)
      // Copié, et non transféré : Electron ne sait pas transférer un tampon vers un processus Node.
      port?.postMessage(s)
    }
    micContext.createMediaStreamSource(micStream).connect(tap)
    // Sans sortie, le navigateur pourrait arrêter le calcul : on relie en silence.
    const mute = micContext.createGain(); mute.gain.value = 0
    tap.connect(mute).connect(micContext.destination)
    micStream.getTracks()[0].onended = () => { bridge.send({ t: 'mic', problem: 'Le micro a été débranché.' }); again() }
    bridge.send({ t: 'mic', problem: null, label: micStream.getTracks()[0].label })
    void devices()
  } catch (e) {
    await closeMic()
    const name = (e as DOMException).name
    bridge.send({ t: 'mic', problem: name === 'NotAllowedError' ? 'Windows bloque l\'accès au micro : autorisez-le dans les paramètres de confidentialité.' : name === 'NotFoundError' ? 'Aucun micro n\'est branché.' : 'Le micro est inaccessible : une autre application l\'utilise peut-être.' })
    again()
  } finally {
    opening = false
    if (!micWanted.on) void closeMic()
    else if (micWanted.deviceId !== deviceId) void openMic()
  }
}
function again() { clearTimeout(retry); retry = setTimeout(() => { if (micWanted.on) void openMic() }, 5000) }

async function devices() {
  const list = (await navigator.mediaDevices.enumerateDevices()).filter(d => d.kind === 'audioinput' && !['default', 'communications'].includes(d.deviceId))
  bridge.send({ t: 'devices', list: list.map(d => ({ id: d.deviceId, label: d.label })) })
}
navigator.mediaDevices.addEventListener('devicechange', () => { void devices(); if (micWanted.on && !micStream) void openMic() })

// --- Lecture --------------------------------------------------------------------------

const out = new AudioContext()
const meter = out.createAnalyser(); meter.fftSize = 1024; meter.connect(out.destination)
const wave = new Float32Array(1024)
interface Play { nextAt: number; pending: number; ended: boolean; started: boolean }
const plays = new Map<number, Play>()
const sources = new Set<AudioBufferSourceNode>()
let systemTalking = false
const get = (id: number) => { let p = plays.get(id); if (!p) plays.set(id, p = { nextAt: 0, pending: 0, ended: false, started: false }); return p }
function begin(id: number, p: Play) { if (!p.started) { p.started = true; bridge.send({ t: 'started', id }) } }
function check(id: number) { const p = plays.get(id); if (p && p.ended && p.pending === 0) { plays.delete(id); bridge.send({ t: 'played', id }) } }

function handle(m: ToAudio) {
  switch (m.t) {
    case 'pcm': {
      if (!m.samples.length) return
      if (out.state !== 'running') void out.resume()
      const p = get(m.id)
      const buffer = out.createBuffer(1, m.samples.length, m.rate)
      buffer.copyToChannel(m.samples as Float32Array<ArrayBuffer>, 0)
      const s = out.createBufferSource()
      s.buffer = buffer
      s.connect(meter)
      p.nextAt = Math.max(p.nextAt, out.currentTime + 0.03)
      s.start(p.nextAt)
      p.nextAt += buffer.duration
      p.pending++
      sources.add(s)
      s.onended = () => { sources.delete(s); p.pending--; check(m.id) }
      begin(m.id, p)
      break
    }
    case 'system': {
      const p = get(m.id)
      const voices = speechSynthesis.getVoices().filter(v => v.lang.toLowerCase().startsWith('fr'))
      const u = new SpeechSynthesisUtterance(m.text)
      u.lang = 'fr-FR'
      const voice = voices.find(v => v.localService && v.lang === 'fr-FR') ?? voices.find(v => v.localService) ?? voices[0]
      if (voice) u.voice = voice
      u.rate = m.rate
      p.pending++
      let over = false
      const finish = () => { if (over) return; over = true; systemTalking = false; p.pending--; check(m.id) }
      u.onstart = () => { systemTalking = true; begin(m.id, p) }
      u.onend = finish
      u.onerror = e => { if (e.error !== 'canceled' && e.error !== 'interrupted') bridge.send({ t: 'voiceError', message: voices.length ? 'La voix de Windows n\'a pas fonctionné.' : 'Aucune voix française n\'est installée dans Windows.' }); finish() }
      speechSynthesis.speak(u)
      break
    }
    case 'end': get(m.id).ended = true; check(m.id); break
    case 'hush':
      plays.clear()
      sources.forEach(s => { s.onended = null; try { s.stop() } catch { /* déjà arrêté */ } })
      sources.clear()
      speechSynthesis.cancel()
      systemTalking = false
      break
    case 'chime': tone(m.up ? [880, 1318] : [988, 659], 0.07, 0.16); break
    case 'ring':
      clearInterval(ringTimer)
      if (m.on) { const ding = () => tone([880, 1108, 1318, 1760], 0.13, 0.35); ding(); ringTimer = setInterval(ding, 1400) }
      break
    case 'mic':
      if (m.on === micWanted.on && m.deviceId === micWanted.deviceId) return
      micWanted = m
      if (m.on) void openMic(); else if (!opening) void closeMic()
  }
}
let ringTimer: ReturnType<typeof setInterval> | undefined

function tone(notes: number[], each: number, volume: number) {
  if (out.state !== 'running') void out.resume()
  notes.forEach((f, i) => {
    const o = out.createOscillator(), g = out.createGain(), at = out.currentTime + 0.01 + i * each
    o.frequency.value = f
    g.gain.setValueAtTime(0, at); g.gain.linearRampToValueAtTime(volume, at + each * 0.3); g.gain.linearRampToValueAtTime(0, at + each)
    o.connect(g).connect(out.destination); o.start(at); o.stop(at + each)
  })
}

// Volume instantané pour les animations, 25 fois par seconde.
let lastLevel = ''
setInterval(() => {
  let voice = 0
  if (sources.size) {
    meter.getFloatTimeDomainData(wave)
    let e = 0
    for (const x of wave) e += x * x
    voice = Math.min(1, Math.sqrt(e / wave.length) * 5)
  } else if (systemTalking) voice = 0.35 + 0.3 * Math.abs(Math.sin(performance.now() / 170))
  const key = `${micLevel.toFixed(2)}|${voice.toFixed(2)}`
  if (key !== lastLevel) { lastLevel = key; bridge.send({ t: 'level', mic: micLevel, voice }) }
}, 40)

bridge.on(handle)
bridge.send({ t: 'loaded' })
speechSynthesis.getVoices()
