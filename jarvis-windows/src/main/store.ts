import { existsSync, mkdirSync, readFileSync, renameSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { app, safeStorage } from 'electron'
import { DEFAULTS, type ActionLog, type Conversation, type Memory, type Message, type Schedule, type Settings, type Task } from '../shared/types'

interface Data {
  next: number; settings: Settings; introduced: boolean
  memories: Memory[]; conversations: Conversation[]; messages: Message[]; tasks: Task[]; schedules: Schedule[]; actions: ActionLog[]
}

/** Données de JARVIS, dans un seul fichier du profil Windows de l'utilisateur. */
export class Store {
  data: Data = { next: 1, settings: { ...DEFAULTS }, introduced: false, memories: [], conversations: [], messages: [], tasks: [], schedules: [], actions: [] }
  private timer?: NodeJS.Timeout
  onChange: () => void = () => {}
  private file: string

  constructor() {
    mkdirSync(app.getPath('userData'), { recursive: true })
    this.file = join(app.getPath('userData'), 'jarvis.json')
    for (const f of [this.file, `${this.file}.bak`]) {
      if (!existsSync(f)) continue
      try {
        const saved = JSON.parse(readFileSync(f, 'utf8'))
        this.data = { ...this.data, ...saved, settings: { ...DEFAULTS, ...saved.settings } }
        break
      } catch { /* fichier abîmé : on prend la sauvegarde */ }
    }
    this.purge()
  }

  get settings() { return this.data.settings }
  id() { return this.data.next++ }

  changed() {
    this.onChange()
    this.timer ??= setTimeout(() => this.flush(), 400)
  }

  flush() {
    clearTimeout(this.timer)
    this.timer = undefined
    try {
      const tmp = `${this.file}.tmp`
      writeFileSync(tmp, JSON.stringify(this.data))
      if (existsSync(this.file)) renameSync(this.file, `${this.file}.bak`)
      renameSync(tmp, this.file)
    } catch (e) { console.error('Enregistrement impossible :', (e as Error).message) }
  }

  purge() {
    const d = this.data
    if (d.settings.historyDays > 0) {
      const limit = Date.now() - d.settings.historyDays * 86_400_000
      d.messages = d.messages.filter(m => m.createdAt >= limit)
      d.conversations = d.conversations.filter(c => c.updatedAt >= limit)
      d.actions = d.actions.filter(a => a.createdAt >= limit)
    }
    d.actions = d.actions.slice(-1000)
  }

  addMessage(conversationId: number, role: Message['role'], text: string) {
    this.data.messages.push({ id: this.id(), conversationId, role, text, createdAt: Date.now() })
    const c = this.data.conversations.find(x => x.id === conversationId)
    if (c) c.updatedAt = Date.now()
    this.changed()
  }
  newConversation(title: string): number {
    const id = this.id()
    this.data.conversations.push({ id, title, updatedAt: Date.now() })
    this.changed()
    return id
  }
  latestConversation() { return this.data.conversations.reduce<Conversation | undefined>((a, c) => (!a || c.updatedAt > a.updatedAt ? c : a), undefined) }
  messagesOf(id: number | null) { return this.data.messages.filter(m => m.conversationId === id) }
  log(a: Omit<ActionLog, 'id' | 'createdAt'>) { this.data.actions.push({ ...a, id: this.id(), createdAt: Date.now() }); this.changed() }
}

export const SECRET_NAMES = ['gemini', 'anthropic', 'openai', 'mistral', 'groq', 'openrouter', 'custom', 'discord', 'tavily', 'elevenlabs']

/** Clés chiffrées par Windows (DPAPI) : lisibles uniquement par ce compte, sur cet ordinateur. */
export class Secrets {
  private file = join(app.getPath('userData'), 'cles.json')
  private data: Record<string, string> = {}
  constructor() { try { this.data = JSON.parse(readFileSync(this.file, 'utf8')) } catch { /* aucune clé */ } }
  has(name: string) { return !!this.data[name] }
  names() { return Object.keys(this.data) }
  get(name: string): string | null {
    if (!this.data[name]) return null
    try { return safeStorage.decryptString(Buffer.from(this.data[name], 'base64')) } catch { return null }
  }
  set(name: string, value: string) {
    if (value) {
      if (!safeStorage.isEncryptionAvailable()) throw new Error('Windows ne permet pas de chiffrer la clé : elle n\'a pas été enregistrée.')
      this.data[name] = safeStorage.encryptString(value).toString('base64')
    } else delete this.data[name]
    writeFileSync(this.file, JSON.stringify(this.data))
  }
}
