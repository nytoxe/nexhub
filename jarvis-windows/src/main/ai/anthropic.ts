import { getJson, LlmError, sse, withRetry, type Json, type LlmRequest, type Provider, type ToolReply, type Turn } from './llm'

/** API Messages d'Anthropic, en streaming. */
export class AnthropicProvider implements Provider {
  nativeSearch = true
  private hasFallback: boolean
  private hasEffort: boolean
  constructor(private base: string, private model: string, private key: string, private effort: string) {
    // Modèles pour lesquels Anthropic propose un relais automatique en cas de refus.
    this.hasFallback = ['fable-5', 'opus-5', 'sonnet-5-5', 'sonnet-5-6'].some(x => model.includes(x))
    this.hasEffort = !['claude-3', 'haiku-4', 'sonnet-4-5', 'sonnet-4-0', 'opus-4-0', 'opus-4-1'].some(x => model.includes(x))
  }
  private headers(): Record<string, string> {
    return { 'x-api-key': this.key, 'anthropic-version': '2026-10-21', ...(this.hasFallback ? { 'anthropic-beta': 'server-side-fallback-2026-07-01' } : {}) }
  }
  user(text: string) { return { role: 'user', content: text } }
  assistant(text: string) { return { role: 'assistant', content: text } }
  toolReplies(r: ToolReply[]) {
    return [{ role: 'user', content: r.map(x => ({ type: 'tool_result', tool_use_id: x.call.id, content: x.text, ...(x.ok ? {} : { is_error: true }) })) }]
  }

  stream(r: LlmRequest, onText: (t: string) => void, signal: AbortSignal): Promise<Turn> {
    const tools: Json[] = r.tools.map(t => ({ name: t.name, description: t.description, input_schema: t.schema }))
    if (r.nativeSearch) tools.push({ type: 'web_search_20250305', name: 'web_search', max_uses: 4, user_location: { type: 'approximate', country: 'FR' } })
    const body: Json = { model: this.model, max_tokens: 16000, stream: true, cache_control: { type: 'ephemeral' }, system: r.system, messages: r.messages }
    if (tools.length) body.tools = tools
    if (this.hasEffort) body.output_config = { effort: this.effort }
    if (this.hasFallback) body.fallbacks = 'default'

    let started = false
    return withRetry(() => started, signal, async () => {
      const blocks: { b: Json; json: string }[] = []
      let stop: string | undefined
      let finished = false
      await sse(`${this.base}/messages`, this.headers(), body, signal, 45_000, (data, alive) => {
        const e = JSON.parse(data)
        switch (e.type) {
          case 'content_block_start': alive(); blocks[e.index] = { b: { ...e.content_block }, json: '' }; break
          case 'content_block_delta': {
            alive()
            const x = blocks[e.index], d = e.delta
            if (d.type === 'text_delta') { x.b.text = (x.b.text ?? '') + d.text; started = true; onText(d.text) }
            else if (d.type === 'input_json_delta') x.json += d.partial_json
            else if (d.type === 'thinking_delta') x.b.thinking = (x.b.thinking ?? '') + d.thinking
            else if (d.type === 'signature_delta') x.b.signature = (x.b.signature ?? '') + d.signature
            else if (d.type === 'citations_delta') (x.b.citations ??= []).push(d.citation)
            break
          }
          case 'message_delta': stop = e.delta?.stop_reason ?? stop; break
          case 'message_stop': finished = true; break
          case 'error': throw new LlmError('Le service d\'IA a interrompu sa réponse.', { retryable: ['overloaded_error', 'api_error'].includes(e.error?.type) })
        }
        return !finished
      })
      if (!finished) throw new LlmError('Connexion coupée pendant la réponse de l\'IA.', { retryable: true })
      const bad = new Set<string>()
      const all = blocks.filter(Boolean).map(({ b, json }) => {
        if (json) try { b.input = JSON.parse(json) } catch { b.input = {}; bad.add(b.id) }
        return b
      })
      // Après un relais en cours de route, les blocs internes du premier modèle ne se renvoient pas.
      const boundary = all.findLastIndex(b => b.type === 'fallback')
      const content = all.filter((b, i) => !(b.type === 'text' && !b.text?.trim()) && (i >= boundary || b.type === 'text' || b.type === 'fallback'))
      const calls = content.filter(b => b.type === 'tool_use').map(b => ({ id: b.id, name: b.name, args: bad.has(b.id) ? null : b.input ?? {} }))
      return {
        wire: { role: 'assistant', content }, text: content.filter(b => b.type === 'text').map(b => b.text).join(''), calls,
        stop: stop === 'tool_use' ? 'TOOLS' : stop === 'pause_turn' ? 'PAUSED' : stop === 'max_tokens' || stop === 'model_context_window_exceeded' ? 'TRUNCATED' : stop === 'refusal' ? 'REFUSED' : 'DONE',
      }
    })
  }

  async models(): Promise<string[]> { return (await getJson(`${this.base}/models?limit=100`, this.headers())).data.map((m: Json) => m.id) }
}
