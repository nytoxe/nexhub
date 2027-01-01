import { getJson, LlmError, sse, withRetry, type Json, type LlmRequest, type Provider, type ToolReply, type Turn } from './llm'

const pick = (o: Json) => Object.fromEntries(Object.entries(o).filter(([k]) => !['index', 'id', 'type', 'function'].includes(k)))

/** Toute API compatible « chat completions » : Gemini, OpenRouter, OpenAI, Mistral, Groq, Ollama… */
export class OpenAiProvider implements Provider {
  nativeSearch = false
  constructor(private base: string, private model: string, private key: string, private openRouter: boolean, private backup: string | null) {}
  user(text: string) { return { role: 'user', content: text } }
  assistant(text: string) { return { role: 'assistant', content: text } }
  toolReplies(r: ToolReply[]) { return r.map(x => ({ role: 'tool', tool_call_id: x.call.id, content: x.ok ? x.text : `ÉCHEC : ${x.text}` })) }
  private headers(): Record<string, string> { return this.key ? { authorization: `Bearer ${this.key}` } : {} }

  async stream(r: LlmRequest, onText: (t: string) => void, signal: AbortSignal): Promise<Turn> {
    if (!this.backup) return this.attempt(r, onText, signal)
    let spoken = false
    try {
      return await this.attempt(r, t => { spoken = true; onText(t) }, signal)
    } catch (e) {
      // Le premier modèle traîne ou tombe en panne : un second, tout aussi rapide, prend le relais.
      if (spoken || !(e instanceof LlmError) || !(e.o.slow || e.o.retryable)) throw e
      this.model = this.backup
      this.backup = null
      return this.attempt(r, onText, signal)
    }
  }

  private attempt(r: LlmRequest, onText: (t: string) => void, signal: AbortSignal): Promise<Turn> {
    const body: Json = { model: this.model, stream: true }
    if (this.openRouter) {
      // Un assistant vocal doit répondre vite : serveur le plus réactif, réflexion courte.
      body.provider = { sort: 'latency' }
      if (!this.model.includes('flash-lite')) body.reasoning = { effort: 'low' }
      // Sans plafond, OpenRouter exige assez de crédit pour la plus longue réponse possible.
      body.max_tokens = 4000
    }
    body.messages = [{ role: 'system', content: r.system }, ...r.messages]
    if (r.tools.length) body.tools = r.tools.map(t => ({ type: 'function', function: { name: t.name, description: t.description, parameters: t.schema } }))

    let started = false
    return withRetry(() => started, signal, async () => {
      let text = ''
      let extra: Json | undefined
      let reason: string | undefined
      const reasoning: Json[] = []
      const calls: { index: number; fields: Json; id: string; name: string; args: string }[] = []
      await sse(`${this.base}/chat/completions`, this.headers(), body, signal, this.backup ? 5_000 : this.openRouter ? 15_000 : 30_000, (data, alive) => {
        if (data === '[DONE]') return false
        const chunk = JSON.parse(data)
        const choice = chunk.choices?.[0]
        const error = chunk.error ?? choice?.error
        if (error) throw new LlmError(`Erreur du service d'IA : ${String(error.message ?? '').slice(0, 200)}`)
        if (!choice) return true
        if (choice.finish_reason) reason = choice.finish_reason
        const d = choice.delta
        if (!d) return true
        if (d.content) { started = true; alive(); text += d.content; onText(d.content) }
        if (d.extra_content) extra = d.extra_content
        for (const part of d.reasoning_details ?? []) addReasoning(reasoning, part)
        for (const part of d.tool_calls ?? []) {
          alive()
          const index = part.index ?? 0
          // Certains serveurs donnent le même index à plusieurs appels : l'identifiant tranche.
          let call = calls.findLast(c => c.index === index)
          if (!call || (part.id && call.id && call.id !== part.id)) calls.push(call = { index, fields: pick(part), id: '', name: '', args: '' })
          else Object.assign(call.fields, pick(part))
          if (part.id) call.id = part.id
          call.name ||= part.function?.name ?? ''
          call.args += part.function?.arguments ?? ''
        }
        return true
      })
      if (!reason && !text && !calls.length) throw new LlmError('Le service d\'IA a renvoyé une réponse vide.', { retryable: true })
      calls.forEach((c, i) => { c.id ||= `call_${i}`; c.args = c.args.trim() || '{}' })
      const wire: Json = { role: 'assistant' }
      if (text || !calls.length) wire.content = text
      if (extra) wire.extra_content = extra
      // À renvoyer tel quel : sans lui, certains modèles refusent la suite après un outil.
      if (reasoning.length) wire.reasoning_details = reasoning
      if (calls.length) wire.tool_calls = calls.map(c => ({ ...c.fields, id: c.id, type: 'function', function: { name: c.name, arguments: c.args } }))
      const parsed = calls.map(c => { let args: Json | null = null; try { args = JSON.parse(c.args) } catch { /* illisible */ } return { id: c.id, name: c.name, args } })
      return { wire, text, calls: parsed, stop: reason === 'content_filter' ? 'REFUSED' : reason === 'length' ? 'TRUNCATED' : parsed.length ? 'TOOLS' : 'DONE' }
    })
  }

  async models(): Promise<string[]> {
    const list = (await withRetry(() => false, undefined, () => getJson(`${this.base}/models`, this.headers()))).data as Json[]
    const excluded = ['embed', 'whisper', 'tts', 'image', 'imagen', 'veo', 'moderation', 'dall-e', 'audio', 'realtime', 'transcribe', 'ocr', 'guard', 'lyria', 'aqa']
    return [...new Set(list.filter(m => !this.openRouter || m.supported_parameters?.includes('tools')).map(m => String(m.id).replace(/^models\//, ''))
      .filter(id => !id.endsWith(':batch') && !excluded.some(x => id.toLowerCase().includes(x))))].sort()
  }
}

/** Recolle les fragments d'un même bloc de réflexion reçus au fil du flux. */
function addReasoning(all: Json[], part: Json) {
  const last = all.at(-1)
  const joined = ['text', 'summary']
  if (!last || last.type !== part.type || last.index !== part.index || !joined.some(k => (k in last && k in part) || part.signature)) { all.push({ ...part }); return }
  for (const [k, v] of Object.entries(part)) {
    if (joined.includes(k)) last[k] = (last[k] ?? '') + (v ?? '')
    else if (v != null || !(k in last)) last[k] = v
  }
}
