import { net } from 'electron'
import type { ProviderInfo } from '../../shared/types'

export type Json = Record<string, any>
export interface ToolSpec { name: string; description: string; schema: Json }
export interface ToolCall { id: string; name: string; args: Json | null }
export interface ToolReply { call: ToolCall; text: string; ok: boolean }
export type Stop = 'DONE' | 'TOOLS' | 'PAUSED' | 'TRUNCATED' | 'REFUSED'
/** `wire` est le message exact à renvoyer au fournisseur. */
export interface Turn { wire: Json; text: string; calls: ToolCall[]; stop: Stop }
export interface LlmRequest { system: string; messages: Json[]; tools: ToolSpec[]; nativeSearch: boolean }

/** Erreur dont le message est destiné à l'utilisateur. */
export class LlmError extends Error {
  constructor(message: string, readonly o: { retryable?: boolean; retryAfter?: number; slow?: boolean } = {}) { super(message) }
}

export interface Provider {
  nativeSearch: boolean
  user(text: string): Json
  assistant(text: string): Json
  toolReplies(r: ToolReply[]): Json[]
  stream(r: LlmRequest, onText: (t: string) => void, signal: AbortSignal): Promise<Turn>
  models(): Promise<string[]>
}

export const PROVIDERS: ProviderInfo[] = [
  { id: 'openrouter', name: 'OpenRouter', note: 'Une seule clé pour des centaines de modèles. Demande du crédit, sauf avec un modèle gratuit.', baseUrl: 'https://openrouter.ai/api/v1', defaultModel: 'google/gemini-3.5-flash-lite', keyUrl: 'https://openrouter.ai/keys' },
  { id: 'gemini', name: 'Google Gemini', note: 'Clé créée sur Google AI Studio.', baseUrl: 'https://generativelanguage.googleapis.com/v1beta/openai', defaultModel: 'gemini-flash-latest', keyUrl: 'https://aistudio.google.com/apikey' },
  { id: 'anthropic', name: 'Claude (Anthropic)', note: 'Recherche web intégrée. Paiement à l\'usage.', baseUrl: 'https://api.anthropic.com/v1', defaultModel: 'claude-opus-5-6', keyUrl: 'https://platform.claude.com/settings/keys' },
  { id: 'openai', name: 'OpenAI', note: 'Paiement à l\'usage. Choisissez un modèle dans la liste.', baseUrl: 'https://api.openai.com/v1', defaultModel: '', keyUrl: 'https://platform.openai.com/api-keys' },
  { id: 'mistral', name: 'Mistral AI', note: 'Fournisseur français.', baseUrl: 'https://api.mistral.ai/v1', defaultModel: 'mistral-medium-latest', keyUrl: 'https://console.mistral.ai/api-keys' },
  { id: 'groq', name: 'Groq', note: 'Réponses très rapides. Choisissez un modèle dans la liste.', baseUrl: 'https://api.groq.com/openai/v1', defaultModel: '', keyUrl: 'https://console.groq.com/keys' },
  { id: 'custom', name: 'Serveur personnalisé', note: 'Toute API compatible OpenAI, en HTTPS, ou un serveur sur cet ordinateur (Ollama, LM Studio).', baseUrl: '', defaultModel: '', keyUrl: '' },
]
export const providerInfo = (id: string) => PROVIDERS.find(p => p.id === id) ?? PROVIDERS[0]

const TOO_SLOW = 'Le modèle d\'IA met trop de temps à répondre. Réessayez, ou choisissez un modèle plus rapide dans les paramètres.'

export async function toLlmError(r: Response): Promise<LlmError> {
  let detail = ''
  try {
    let root = JSON.parse(await r.text())
    if (Array.isArray(root)) root = root[0]
    detail = String(root?.error?.message ?? (typeof root?.error === 'string' ? root.error : root?.message) ?? '').slice(0, 220)
  } catch { /* réponse illisible */ }
  const c = r.status
  const reason = ({
    400: 'Demande refusée par le fournisseur d\'IA', 422: 'Demande refusée par le fournisseur d\'IA', 401: 'Clé API invalide ou absente',
    402: 'Crédit insuffisant chez le fournisseur d\'IA : ajoutez du crédit, ou choisissez un modèle gratuit dans les paramètres',
    403: 'Accès refusé par le fournisseur d\'IA', 404: 'Modèle introuvable : choisissez-en un autre dans les paramètres',
    413: 'Conversation trop longue : démarrez-en une nouvelle', 429: 'Limite d\'utilisation atteinte chez le fournisseur d\'IA',
  } as Record<number, string>)[c] ?? (c >= 500 ? 'Le service d\'IA est momentanément indisponible' : `Erreur ${c} du service d'IA`)
  return new LlmError(detail ? `${reason} (${detail})` : `${reason}.`, { retryable: c === 429 || c >= 500, retryAfter: Number(r.headers.get('retry-after')) || undefined })
}

/**
 * Envoie une demande et lit le flux. S'interrompt si la réponse n'avance pas :
 * certains services envoient des signaux de présence sans jamais répondre.
 */
export async function sse(
  url: string, headers: Record<string, string>, body: Json, signal: AbortSignal, firstMs: number,
  onData: (data: string, alive: () => void) => boolean,
): Promise<void> {
  const ctl = new AbortController()
  let slow = false
  let timer: NodeJS.Timeout
  const arm = (ms: number) => { clearTimeout(timer); timer = setTimeout(() => { slow = true; ctl.abort() }, ms) }
  const stop = () => ctl.abort()
  signal.addEventListener('abort', stop)
  arm(firstMs)
  try {
    signal.throwIfAborted()
    const r = await net.fetch(url, { method: 'POST', headers: { 'content-type': 'application/json', ...headers }, body: JSON.stringify(body), signal: ctl.signal })
    if (!r.ok) throw await toLlmError(r)
    const reader = r.body!.getReader()
    const decoder = new TextDecoder()
    let rest = ''
    let data: string[] = []
    const emit = () => { const d = data.join('\n'); data = []; return !d || onData(d, () => arm(20_000)) }
    for (;;) {
      const { done, value } = await reader.read()
      const lines = (rest + (value ? decoder.decode(value, { stream: true }) : '') + (done ? '\n\n' : '')).split(/\r?\n/)
      rest = lines.pop()!
      for (const line of lines) {
        if (line.startsWith('data:')) data.push(line.slice(5).replace(/^ /, ''))
        else if (!line && !emit()) { void reader.cancel().catch(() => {}); return }
      }
      if (done) return
    }
  } catch (e) {
    if (signal.aborted) throw signal.reason
    if (slow) throw new LlmError(TOO_SLOW, { slow: true })
    throw e
  } finally {
    clearTimeout(timer!)
    signal.removeEventListener('abort', stop)
  }
}

export const sleep = (ms: number, signal?: AbortSignal) => new Promise<void>((ok, no) => {
  if (signal?.aborted) return no(signal.reason)
  const stop = () => { clearTimeout(t); no(signal!.reason) }
  const t = setTimeout(() => { signal?.removeEventListener('abort', stop); ok() }, ms)
  signal?.addEventListener('abort', stop, { once: true })
})

/** Réessaie les pannes passagères, uniquement tant que rien n'a encore été reçu. */
export async function withRetry<T>(started: () => boolean, signal: AbortSignal | undefined, block: () => Promise<T>): Promise<T> {
  for (let attempt = 0; ; attempt++) {
    try { return await block() } catch (e) {
      if (signal?.aborted) throw signal.reason
      if (e instanceof LlmError) {
        const wait = e.o.retryAfter ?? 2 ** attempt
        if (!e.o.retryable || started() || attempt >= 2 || wait > 10) throw e
        await sleep(wait * 1000, signal)
      } else {
        if (started() || attempt >= 1) throw new LlmError('Connexion au service d\'IA impossible. Vérifiez Internet.')
        await sleep(800, signal)
      }
    }
  }
}

export const getJson = async (url: string, headers: Record<string, string>) => {
  const r = await net.fetch(url, { headers, signal: AbortSignal.timeout(20_000) })
  if (!r.ok) throw await toLlmError(r)
  return r.json() as Promise<any>
}
