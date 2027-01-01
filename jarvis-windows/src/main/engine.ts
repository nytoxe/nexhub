import { normalized, SentenceSplitter } from '../shared/text'
import type { EngineState, Phase, Schedule } from '../shared/types'
import type { Brain, Draft } from './ai/brain'
import { LlmError } from './ai/llm'
import { parseLocal } from './ai/local'
import type { Helper } from './helper'
import type { Scheduler } from './scheduler'
import type { Store } from './store'
import type { Apps } from './tools/apps'
import { ToolContext, type ToolRegistry } from './tools/tool'
import type { Voice } from './voice'

interface Answer { text: string; end?: boolean; start?: boolean }
const YES = /^(?:oui|ouais|ok|okay|d accord|je confirme|confirme|confirmer|vas y|allez y|envoie|envoyer|c est bon|affirmatif|exactement|parfait|go)\b/
const NO = /\b(?:non|annule|annuler|stop|arrete|laisse tomber|pas|attends|jamais)\b/
const CONVERSATION_SILENCE = 30
const RESUME_WINDOW = 20 * 60_000

/** Le chef d'orchestre : écoute, comprend, agit et répond. */
export class Engine {
  state: EngineState = {
    phase: 'IDLE', heard: '', reply: '', activity: null, error: null, confirm: null, inConversation: false, conversationId: null, lastDelayMs: 0, lastWakeAt: 0,
    wakeActive: false, micProblem: null, voiceReady: false, voiceNotice: null, ringing: null,
  }
  onState: () => void = () => {}
  foreground: () => boolean = () => false
  /** Pendant le réglage de la sensibilité, une détection ne déclenche pas de conversation. */
  tuning = false
  private current: AbortController | null = null
  private running: Promise<void> = Promise.resolve()
  private pendingConfirm: ((yes: boolean) => void) | null = null
  private draft: Draft | null = null
  private drafts = 0
  private muteWake = false
  private spokenAt = 0
  private ringTimer?: NodeJS.Timeout

  constructor(private store: Store, private voice: Voice, private brain: Brain, private tools: ToolRegistry, private scheduler: Scheduler, private helper: Helper, private apps: Apps) {
    voice.onWake = () => {
      if (this.muteWake) return
      this.set({ lastWakeAt: Date.now() })
      if (!this.tuning) { this.silenceRing(); this.start(true) }
    }
    voice.onStatus = () => this.refreshWake()
  }

  private set(p: Partial<EngineState>) { this.state = { ...this.state, ...p }; this.onState() }
  private phase(phase: Phase) { this.set({ phase }); this.refreshWake() }

  refreshWake() {
    const s = this.store.settings, p = this.state.phase
    const on = s.wakeEnabled && (p === 'IDLE' || p === 'LISTENING' || s.bargeIn)
    this.voice.setWake(on, s.wakePhrase, s.wakeSensitivity)
    const next = { wakeActive: s.wakeEnabled && this.voice.ready && !this.voice.micProblem, micProblem: this.voice.micProblem, voiceReady: this.voice.ready, voiceNotice: this.voice.notice }
    if (Object.entries(next).some(([k, v]) => this.state[k as keyof EngineState] !== v)) this.set(next)
  }

  // --- Commandes de l'interface ------------------------------------------------

  toggle() { if (this.silenceRing()) return; if (this.state.phase === 'LISTENING' || this.state.phase === 'SPEAKING') this.stop(); else this.start(false) }
  converse() { this.start(false, true) }
  stop() { this.pendingConfirm?.(false); this.current?.abort(new DOMException('Annulé', 'AbortError')) }
  answer(yes: boolean) { this.pendingConfirm?.(yes) }
  send(text: string) {
    this.session(async signal => {
      const a = await this.handle(text, false, signal)
      if (this.store.settings.speakTypedReplies && a.text) await this.say(a.text, signal)
    })
  }
  preview(text: string) { this.session(signal => this.say(text, signal)) }
  openConversation(id: number | null) { this.set({ conversationId: id, heard: '', reply: '', error: null }) }
  newConversation() { this.openConversation(this.store.newConversation('Nouvelle conversation')) }

  // --- Minuteurs et rappels --------------------------------------------------------

  ring(s: Schedule, late: boolean) {
    const text = late ? `${s.kind === 'TIMER' ? 'Minuteur terminé' : 'Rappel'} pendant l'absence : ${s.label}` : s.kind === 'TIMER' ? `Terminé : ${s.label}` : `Rappel : ${s.label}`
    clearTimeout(this.ringTimer)
    this.set({ ringing: text })
    const speak = s.kind === 'REMINDER' && this.store.settings.announceReminders && this.state.phase === 'IDLE'
    if (speak) this.session(signal => this.say(text, signal))
    else this.voice.audio({ t: 'ring', on: true })
    this.ringTimer = setTimeout(() => this.silenceRing(), speak ? 20_000 : 60_000)
  }
  silenceRing(): boolean {
    if (!this.state.ringing) return false
    clearTimeout(this.ringTimer)
    this.voice.audio({ t: 'ring', on: false })
    this.set({ ringing: null })
    return true
  }

  // --- Session vocale -----------------------------------------------------------------

  private start(fromWake: boolean, conversation = false) {
    // Redire le mot-clé pendant une conversation continue ne doit pas y mettre fin.
    const keep = conversation || this.state.inConversation
    this.session(signal => this.talk(fromWake, keep, signal))
  }

  private session(block: (signal: AbortSignal) => Promise<void>) {
    this.stop()
    const ctl = this.current = new AbortController()
    const before = this.running
    this.running = (async () => {
      await before
      if (ctl.signal.aborted) return
      this.set({ error: null, heard: '', reply: '', activity: null })
      if (this.store.settings.duck) this.helper.call('duck', process.execPath).catch(() => {})
      // Une recherche lente ne doit pas retarder la demande suivante.
      const aborted = new Promise<never>((_, no) => ctl.signal.addEventListener('abort', () => no(ctl.signal.reason), { once: true }))
      const work = block(ctl.signal)
      work.catch(() => {})
      try { await Promise.race([work, aborted]) } catch (e) {
        if (!ctl.signal.aborted) { console.error('Session :', (e as Error).name); this.set({ error: (e as Error).message || 'Une erreur interne est survenue.' }) }
      } finally {
        this.helper.call('unduck').catch(() => {})
        this.muteWake = false
        this.draft?.cancel()
        this.draft = null
        this.pendingConfirm = null
        this.spokenAt = 0
        this.set({ activity: null, confirm: null, inConversation: false })
        this.phase('IDLE')
      }
    })()
  }

  private async talk(fromWake: boolean, conversationMode: boolean, signal: AbortSignal) {
    const s = this.store.settings
    let conversation = conversationMode || s.continuousConversation
    this.set({ inConversation: conversation })
    if (s.chime) this.voice.audio({ t: 'chime', up: true })
    this.brain.warm()
    let wake = fromWake, greeted = !fromWake, patience = fromWake ? 3 : 7
    for (;;) {
      this.set({ heard: '', error: null })
      this.phase('LISTENING')
      this.drafts = 0
      const text = await this.voice.listen({
        fromWake: wake, noSpeech: patience + (wake ? 0.6 : 0), pause: s.endPause, signal,
        onPartial: heard => this.set({ heard }), onLull: t => this.prepare(t),
      })
      this.spokenAt = Date.now()
      wake = false
      if (!text.trim()) {
        if (greeted) break
        greeted = true
        patience = 7
        await this.say(s.userName ? `Oui, ${s.userName} ?` : 'Oui ?', signal)
        continue
      }
      greeted = true
      const a = await this.handle(text, true, signal)
      if (a.end) break
      if (a.start) { conversation = true; this.set({ inConversation: true }) }
      // Une question de JARVIS appelle une réponse, sans redire le mot-clé.
      if (!conversation && !a.text.trimEnd().endsWith('?')) break
      patience = conversation ? CONVERSATION_SILENCE : 6
    }
    if (s.chime) this.voice.audio({ t: 'chime', up: false })
  }

  /** L'utilisateur marque une pause : on interroge déjà l'IA. S'il reprend, cette réponse est jetée. */
  private prepare(text: string) {
    if (this.draft && normalized(this.draft.userText) === normalized(text)) return
    this.draft?.cancel()
    this.draft = null
    if (this.drafts >= 3 || !this.brain.configured() || parseLocal(text, this.apps.names())) return
    this.drafts++
    try { this.draft = this.brain.draft(this.history(this.currentConversation()), text, this.foreground()) } catch { /* l'erreur sera dite au moment de répondre */ }
  }
  private takeDraft(text: string): Draft | null {
    const d = this.draft
    this.draft = null
    if (d && normalized(d.userText) !== normalized(text)) { d.cancel(); return null }
    return d
  }

  /** Mémorise le délai réellement ressenti entre la fin de l'écoute et le premier mot. */
  private started = () => { if (this.spokenAt) { this.set({ lastDelayMs: Date.now() - this.spokenAt }); this.spokenAt = 0 } }
  /** Si JARVIS prononce lui-même le mot-clé, il ne doit pas se réveiller tout seul. */
  private guard(text: string) { if (normalized(text).includes(normalized(this.store.settings.wakePhrase))) this.muteWake = true }
  private async say(text: string, signal: AbortSignal) {
    signal.throwIfAborted()
    this.guard(text)
    this.set({ reply: text })
    this.phase('SPEAKING')
    await this.voice.say(text, signal, this.started)
    this.muteWake = false
  }

  // --- Traitement d'une demande ---------------------------------------------------------

  /** Conversation ouverte, ou la dernière si elle est récente. */
  private currentConversation(): number | null {
    const open = this.state.conversationId
    if (open && this.store.data.conversations.some(c => c.id === open)) return open
    const last = this.store.latestConversation()
    return last && Date.now() - last.updatedAt < RESUME_WINDOW ? last.id : null
  }
  private history(id: number | null) { return id ? this.store.messagesOf(id).slice(-30) : [] }

  private async handle(text: string, voice: boolean, signal: AbortSignal): Promise<Answer> {
    this.muteWake = false
    this.set({ heard: text, reply: '', error: null })
    this.phase('THINKING')
    const prepared = this.takeDraft(text)
    const conv = this.currentConversation() ?? this.store.newConversation(text.slice(0, 60))
    if (this.state.conversationId !== conv) this.set({ conversationId: conv })
    const history = this.history(conv)
    if (!history.length) { const c = this.store.data.conversations.find(x => x.id === conv); if (c) c.title = text.slice(0, 60) }
    this.store.addMessage(conv, 'user', text)

    const finish = async (reply: string, o: { error?: boolean; end?: boolean; start?: boolean } = {}): Promise<Answer> => {
      signal.throwIfAborted()
      this.set({ reply, activity: null })
      this.store.addMessage(conv, o.error ? 'error' : 'assistant', reply)
      if (voice) await this.say(reply, signal)
      return { text: reply, end: o.end, start: o.start }
    }

    let out: ReturnType<Engine['voiceReply']> | null = null
    const ctx = new ToolContext(voice, this.foreground(), text, async summary => { await out?.drain(); return this.confirm(summary, voice, signal) }, activity => { if (!signal.aborted) this.set({ activity }) })
    const quick = parseLocal(text, this.apps.names())
    if (quick) {
      prepared?.cancel()
      switch (quick.k) {
        case 'run': { const r = await this.tools.run(quick.tool, quick.args, ctx); signal.throwIfAborted(); return finish(r.ok ? quick.reply : r.text) }
        case 'say': return finish(quick.text)
        case 'end': this.silenceRing(); return finish('À votre service.', { end: true })
        case 'conversation': return finish('Avec plaisir. Je vous écoute.', { start: true })
        case 'present': return finish('Je suis là. Que puis-je faire pour vous ?')
        case 'silence': {
          if (this.silenceRing()) return finish('C\'est arrêté.')
          const timers = this.scheduler.list().filter(x => x.kind === 'TIMER')
          if (!timers.length) return finish('Aucun minuteur n\'est en cours.')
          if (timers.length === 1) { this.scheduler.cancel(timers[0].id); return finish('Minuteur annulé.') }
        }
      }
    }
    if (!this.brain.configured()) return finish('Mon intelligence artificielle n\'est pas encore reliée. Ouvrez les paramètres et ajoutez une clé API. En attendant, je peux gérer les commandes simples, comme un minuteur ou le volume.', { error: true })

    out = voice ? this.voiceReply(signal) : null
    let shown = ''
    try {
      const reply = await this.brain.respond(history, text, ctx, signal,
        t => { if (signal.aborted) return; shown += t; this.set({ reply: shown, activity: null }); out?.add(t) },
        () => { out?.flush(); if (shown) shown += '\n\n' }, prepared)
      // Ce que le moteur ajoute lui-même (réponse interrompue, etc.) est dit aussi.
      if (!shown.trim()) out?.add(reply)
      this.set({ reply, activity: null })
      this.store.addMessage(conv, 'assistant', reply)
      await out?.drain()
      return { text: reply }
    } catch (e) {
      if (signal.aborted || !(e instanceof LlmError)) throw e
      await out?.drain()
      return finish(e.message, { error: true })
    }
  }

  /** Prononce la réponse phrase par phrase pendant que l'IA l'écrit encore. */
  private voiceReply(signal: AbortSignal) {
    let speech: ReturnType<Voice['speech']> | null = null
    const split = new SentenceSplitter(sentence => {
      this.guard(sentence)
      if (!speech) { this.phase('SPEAKING'); speech = this.voice.speech(signal, this.started) }
      speech.say(sentence)
    })
    return {
      add: (t: string) => split.add(t),
      flush: () => split.flush(),
      drain: async () => { split.flush(); const s = speech; speech = null; await s?.end(); this.muteWake = false },
    }
  }

  /** Sans réponse claire, l'action n'a pas lieu. */
  private async confirm(summary: string, voice: boolean, signal: AbortSignal): Promise<boolean> {
    signal.throwIfAborted()
    const dialog = new AbortController()
    const stop = () => dialog.abort(signal.reason)
    signal.addEventListener('abort', stop)
    this.set({ confirm: summary, activity: null })
    this.phase('CONFIRMING')
    try {
      const result = await new Promise<boolean>(ok => {
        this.pendingConfirm = ok
        const timer = setTimeout(() => ok(false), voice ? 60_000 : 120_000)
        dialog.signal.addEventListener('abort', () => { clearTimeout(timer); ok(false) })
        if (voice) void (async () => {
          let question = `${summary}. Je confirme ?`
          for (let i = 0; i < 3; i++) {
            this.guard(question)
            await this.voice.say(question, dialog.signal)
            const heard = normalized(await this.voice.listen({ fromWake: false, noSpeech: 6, pause: 1, signal: dialog.signal, onPartial: () => {} }))
            if (NO.test(heard)) return ok(false)
            if (YES.test(heard)) return ok(true)
            question = 'Dites oui pour confirmer, ou non pour annuler.'
          }
          ok(false)
        })().catch(() => { /* micro en panne : les boutons restent utilisables */ })
      })
      signal.throwIfAborted()
      return result
    } finally {
      dialog.abort(new DOMException('Annulé', 'AbortError'))
      signal.removeEventListener('abort', stop)
      this.pendingConfirm = null
      this.muteWake = false
      this.set({ confirm: null })
      if (!signal.aborted) this.phase('THINKING')
    }
  }
}
