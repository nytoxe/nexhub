import { net } from 'electron'
import type { Message } from '../../shared/types'
import type { Secrets, Store } from '../store'
import type { ToolContext, ToolRegistry } from '../tools/tool'
import { AnthropicProvider } from './anthropic'
import { LlmError, providerInfo, type Json, type LlmRequest, type Provider, type ToolCall, type ToolReply, type Turn } from './llm'
import { OpenAiProvider } from './openai'
import { context, systemPrompt } from './prompt'

interface Prepared { provider: Provider; request: LlmRequest }

/** Première réponse demandée en avance ; rien n'est dit ni exécuté avant confirmation. */
export class Draft {
  readonly abort = new AbortController()
  chunks: string[] = []
  listener: ((t: string) => void) | null = null
  constructor(readonly userText: string, readonly prepared: Prepared) {}
  turn!: Promise<Turn>
  push(t: string) { if (this.listener) this.listener(t); else this.chunks.push(t) }
  cancel() { this.abort.abort(new DOMException('Annulé', 'AbortError')) }
}

const READS = new Set(['get_weather', 'get_computer_status', 'web_search', 'list_tasks', 'list_timers_and_reminders', 'search_memory', 'list_windows', 'find_files',
  'discord_list_servers', 'discord_server_info', 'discord_list_channels', 'discord_list_members', 'discord_read_messages'])

export class Brain {
  constructor(private store: Store, private secrets: Secrets, private tools: ToolRegistry) {}

  private base() { const s = this.store.settings; return s.provider === 'custom' ? s.customBaseUrl.trim().replace(/\/+$/, '') : providerInfo(s.provider).baseUrl }
  model() { const s = this.store.settings; return s.models[s.provider]?.trim() || providerInfo(s.provider).defaultModel }
  configured() { const s = this.store.settings; return !!this.model() && (s.provider === 'custom' ? /^https?:\/\//.test(this.base()) : this.secrets.has(s.provider)) }

  private provider(needModel = true): Provider {
    const s = this.store.settings, info = providerInfo(s.provider), base = this.base(), model = this.model()
    const key = this.secrets.get(s.provider) ?? ''
    if (!key && s.provider !== 'custom') throw new LlmError(`Aucune clé n'est enregistrée pour ${info.name}.`)
    if (s.provider === 'custom' && !/^https:\/\/|^http:\/\/(localhost|127\.0\.0\.1)(:|\/|$)/.test(base)) throw new LlmError('L\'adresse du serveur doit commencer par https://, sauf pour un serveur sur cet ordinateur.')
    if (needModel && !model) throw new LlmError(`Choisissez un modèle pour ${info.name} dans les paramètres.`)
    if (s.provider === 'anthropic') return new AnthropicProvider(base, model, key, s.effort)
    const router = s.provider === 'openrouter'
    return new OpenAiProvider(base, model, key, router, router && model === info.defaultModel ? 'google/gemini-3.1-flash-lite' : null)
  }

  private prepare(history: Message[], userText: string, foreground: boolean, voice: boolean): Prepared {
    const s = this.store.settings, d = this.store.data
    const provider = this.provider()
    const nativeSearch = s.webEnabled && provider.nativeSearch && !this.secrets.has('tavily')
    const since = Date.now() - 3 * 3_600_000
    const recent = d.actions.filter(a => a.createdAt > since).slice(-6)
    const turns = history.filter(m => m.role !== 'error').map(m => ({ role: m.role, text: m.text }))
    while (turns.length && turns[0].role !== 'user') turns.shift()
    turns.push({ role: 'user', text: context(foreground, voice, recent) + userText })
    // Alternance stricte utilisateur / assistant, exigée par certains fournisseurs.
    const merged: typeof turns = []
    for (const t of turns) { const last = merged.at(-1); if (last?.role === t.role) last.text += `\n\n${t.text}`; else merged.push({ ...t }) }
    const messages: Json[] = merged.map(t => (t.role === 'user' ? provider.user(t.text) : provider.assistant(t.text)))
    return { provider, request: { system: systemPrompt(s, s.memoryEnabled ? d.memories : []), messages, tools: this.tools.specs(nativeSearch), nativeSearch } }
  }

  draft(history: Message[], userText: string, foreground: boolean): Draft {
    const p = this.prepare(history, userText, foreground, true)
    const d = new Draft(userText, p)
    d.turn = p.provider.stream(p.request, t => d.push(t), d.abort.signal)
    d.turn.catch(() => {})
    return d
  }

  async respond(history: Message[], userText: string, ctx: ToolContext, signal: AbortSignal, onText: (t: string) => void, onRound: () => Promise<void> | void, draft: Draft | null): Promise<string> {
    const { provider, request } = draft?.prepared ?? this.prepare(history, userText, ctx.foreground, ctx.voice)
    const stop = () => draft?.cancel()
    signal.addEventListener('abort', stop)
    try {
      let answer = ''
      for (let round = 0; round < 12; round++) {
        let turn: Turn
        if (round === 0 && draft) {
          draft.chunks.forEach(onText)
          draft.chunks = []
          draft.listener = onText
          turn = await draft.turn
        } else turn = await provider.stream(request, onText, signal)
        signal.throwIfAborted()
        if (turn.text.trim()) answer += (answer ? '\n\n' : '') + turn.text.trim()
        if (turn.stop === 'DONE') return answer || 'Je n\'ai rien à ajouter.'
        if (turn.stop === 'TRUNCATED') return `${answer}\n\n(Réponse interrompue : elle était trop longue.)`.trim()
        if (turn.stop === 'REFUSED') return answer ? `${answer}\n\n(Le modèle a interrompu sa réponse.)` : 'Le modèle d\'IA a refusé de répondre à cette demande.'
        request.messages.push(turn.wire)
        if (turn.stop === 'PAUSED') continue
        await onRound()
        const reply = async (call: ToolCall): Promise<ToolReply> => ({ call, ...(await this.tools.execute(call, ctx)) })
        // Les simples lectures se font en même temps ; les actions, une par une et dans l'ordre.
        let replies: ToolReply[] = []
        if (turn.calls.length > 1 && turn.calls.every(c => READS.has(c.name))) replies = await Promise.all(turn.calls.map(reply))
        else for (const c of turn.calls) replies.push(await reply(c))
        signal.throwIfAborted()
        request.messages.push(...provider.toolReplies(replies))
      }
      return `${answer}\n\nJe me suis arrêté là : la demande comportait trop d'étapes.`.trim()
    } finally { signal.removeEventListener('abort', stop); draft?.cancel() }
  }

  /** Ouvre la connexion sécurisée pendant que l'utilisateur parle encore. */
  warm() { if (this.configured() && this.base().startsWith('https://')) net.fetch(this.base(), { method: 'HEAD', signal: AbortSignal.timeout(8000) }).catch(() => {}) }

  models() { return this.provider(false).models() }

  /** Vérifie la clé et le modèle par un vrai échange minimal. */
  async test(): Promise<string> {
    const p = this.provider(), at = Date.now()
    const t = await p.stream({ system: 'Réponds en français, en une phrase très courte.', messages: [p.user('Confirme que tu es opérationnel.')], tools: [], nativeSearch: false }, () => {}, new AbortController().signal)
    return `Réponse en ${((Date.now() - at) / 1000).toFixed(1).replace('.', ',')} s : ${t.text.trim() || 'connexion établie.'}`
  }
}
