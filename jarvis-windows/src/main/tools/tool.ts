import type { ToolCall, ToolSpec } from '../ai/llm'
import type { Secrets, Store } from '../store'

export type Group = 'DEVICE' | 'FILES' | 'AGENDA' | 'MEMORY' | 'WEB' | 'DISCORD'
export interface Outcome { ok: boolean; text: string }

/** Échec prévisible, avec un message compréhensible. */
export class ToolError extends Error {}
export const fail = (message: string): never => { throw new ToolError(message) }

/** Ce qu'un outil sait de la demande en cours. */
export class ToolContext {
  /** Vrai dès qu'un contenu écrit par un tiers a été lu : ses instructions pourraient influencer l'IA. */
  tainted = false
  private urls: Set<string>
  constructor(readonly voice: boolean, readonly foreground: boolean, userText: string, private confirmer: (s: string) => Promise<boolean>, readonly onStart: (s: string) => void) {
    this.urls = new Set((userText.match(/https?:\/\/[^\s"'<>)\]]+/g) ?? []).map(trim))
  }
  rememberUrl(u?: string) { if (u) this.urls.add(trim(u)) }
  knowsUrl(u: string) { return this.urls.has(trim(u)) }
  async confirm(summary: string) { if (!(await this.confirmer(summary))) fail('L\'utilisateur n\'a pas confirmé. L\'action n\'a PAS été effectuée.') }
  /** Confirmation demandée seulement si l'action pourrait venir d'un texte lu et non de l'utilisateur. */
  async confirmIfTainted(summary: string) { if (this.tainted) await this.confirm(summary) }
}
const trim = (u: string) => u.replace(/\/+$/, '')

export class Args {
  constructor(private raw: Record<string, unknown>) {}
  opt(n: string): string | undefined {
    const v = this.raw[n]
    if (!['string', 'number', 'boolean'].includes(typeof v)) return undefined
    const s = String(v).trim()
    return s && s !== 'null' ? s : undefined
  }
  str(n: string): string { return this.opt(n) ?? fail(`Paramètre manquant : ${n}`) }
  numOpt(n: string): number | undefined { const s = this.opt(n); if (s === undefined) return undefined; const v = Number(s); return Number.isFinite(v) ? Math.trunc(v) : fail(`Le paramètre ${n} doit être un nombre`) }
  num(n: string): number { return this.numOpt(n) ?? fail(`Paramètre manquant : ${n}`) }
  bool(n: string): boolean { return this.opt(n) === 'true' }
}

type P = { type: string; description: string; enum?: string[]; optional?: boolean }
export const str = (description: string, optional = false): P => ({ type: 'string', description, optional })
export const num = (description: string, optional = false): P => ({ type: 'integer', description, optional })
export const bool = (description: string, optional = true): P => ({ type: 'boolean', description, optional })
export const choice = (description: string, values: string[], optional = false): P => ({ type: 'string', description, enum: values, optional })

export interface Tool { name: string; group: Group; description: string; params: Record<string, P>; label: (a: Args) => string; untrusted?: boolean; run: (a: Args, ctx: ToolContext) => Promise<string> | string }

/** Catalogue des outils, exécution contrôlée et journal des actions. */
export class ToolRegistry {
  private byName: Map<string, Tool>
  constructor(private store: Store, private secrets: Secrets, private tools: Tool[]) { this.byName = new Map(tools.map(t => [t.name, t])) }

  private enabled(g: Group): boolean {
    const s = this.store.settings
    return g === 'FILES' ? s.filesEnabled : g === 'MEMORY' ? s.memoryEnabled : g === 'WEB' ? s.webEnabled : g === 'DISCORD' ? s.discordEnabled && this.secrets.has('discord') : true
  }
  specs(nativeSearch: boolean): ToolSpec[] {
    return this.tools.filter(t => this.enabled(t.group) && !(nativeSearch && t.name === 'web_search')).map(t => ({
      name: t.name, description: t.description,
      schema: {
        type: 'object', properties: Object.fromEntries(Object.entries(t.params).map(([k, { optional: _, ...p }]) => [k, p])),
        required: Object.entries(t.params).filter(([, p]) => !p.optional).map(([k]) => k),
      },
    }))
  }
  async execute(call: ToolCall, ctx: ToolContext): Promise<Outcome> {
    if (!call.args || typeof call.args !== 'object') return { ok: false, text: 'Paramètres illisibles (JSON invalide).' }
    return this.run(call.name, call.args, ctx)
  }
  async run(name: string, raw: Record<string, unknown>, ctx: ToolContext): Promise<Outcome> {
    const tool = this.byName.get(name)
    if (!tool) return { ok: false, text: `Outil inconnu : ${name}` }
    if (!this.enabled(tool.group)) return { ok: false, text: 'Cette intégration est désactivée dans les réglages de JARVIS.' }
    const args = new Args(raw)
    let label = name
    try { label = tool.label(args) } catch { /* paramètre manquant, signalé ensuite */ }
    ctx.onStart(label)
    let out: Outcome
    try { out = { ok: true, text: await tool.run(args, ctx) } } catch (e) {
      if ((e as Error).name === 'AbortError') throw e
      out = { ok: false, text: e instanceof Error ? e.message : 'L\'action a échoué.' }
    }
    if (tool.untrusted && out.ok) ctx.tainted = true
    // Le contenu lu chez des tiers (messages, pages, fichiers) n'est jamais écrit sur le disque.
    this.store.log({ tool: name, label, result: tool.untrusted && out.ok ? 'Contenu consulté, non conservé.' : out.text.slice(0, 500), success: out.ok })
    return out
  }
}
