export interface Settings {
  userName: string
  wakeEnabled: boolean; wakePhrase: string; wakeSensitivity: number; bargeIn: boolean; continuousConversation: boolean
  endPause: number; chime: boolean; overlay: boolean; duck: boolean; micId: string; shortcut: string; autoStart: boolean
  ttsEngine: 'NEURAL' | 'SYSTEM' | 'ELEVENLABS'; neuralVoice: number; speechRate: number; elevenVoiceId: string; speakTypedReplies: boolean
  provider: string; models: Record<string, string>; customBaseUrl: string; effort: 'low' | 'medium' | 'high'
  memoryEnabled: boolean; autoMemory: boolean; historyDays: number
  webEnabled: boolean; filesEnabled: boolean; discordEnabled: boolean; discordUserId: string; discordDefaultGuild: string; announceReminders: boolean
}

export const DEFAULTS: Settings = {
  userName: '',
  wakeEnabled: true, wakePhrase: 'Jarvis', wakeSensitivity: 0.55, bargeIn: true, continuousConversation: false,
  endPause: 2, chime: true, overlay: true, duck: true, micId: '', shortcut: 'Control+Alt+J', autoStart: true,
  ttsEngine: 'NEURAL', neuralVoice: 5, speechRate: 1.1, elevenVoiceId: '', speakTypedReplies: false,
  provider: 'openrouter', models: {}, customBaseUrl: '', effort: 'low',
  memoryEnabled: true, autoMemory: true, historyDays: 0,
  webEnabled: true, filesEnabled: true, discordEnabled: false, discordUserId: '', discordDefaultGuild: '', announceReminders: true,
}

export interface Memory { id: number; category: string; content: string; updatedAt: number }
export interface Conversation { id: number; title: string; updatedAt: number }
export interface Message { id: number; conversationId: number; role: 'user' | 'assistant' | 'error'; text: string; createdAt: number }
export interface Task { id: number; title: string; dueAt: number | null; done: boolean }
export interface Schedule { id: number; kind: 'TIMER' | 'REMINDER'; label: string; triggerAt: number; repeat: 'NONE' | 'DAILY' | 'WEEKDAYS' | 'WEEKLY' }
export interface ActionLog { id: number; tool: string; label: string; result: string; success: boolean; createdAt: number }

export type Phase = 'IDLE' | 'LISTENING' | 'THINKING' | 'SPEAKING' | 'CONFIRMING'

export interface EngineState {
  phase: Phase; heard: string; reply: string; activity: string | null; error: string | null; confirm: string | null
  inConversation: boolean; conversationId: number | null; lastDelayMs: number; lastWakeAt: number
  /** Écoute du mot-clé réellement en cours, et sinon pourquoi. */
  wakeActive: boolean; micProblem: string | null; voiceReady: boolean; voiceNotice: string | null
  ringing: string | null
}

export interface ProviderInfo { id: string; name: string; note: string; baseUrl: string; defaultModel: string; keyUrl: string }

export interface Snapshot {
  settings: Settings; secrets: string[]; providers: ProviderInfo[]; version: string
  memories: Memory[]; conversations: Conversation[]; messages: Message[]; tasks: Task[]; schedules: Schedule[]; actions: ActionLog[]
  shortcutOk: boolean
}

/** Mots-clés → processus vocal. */
export type ToVoice =
  | { t: 'init'; neural: boolean }
  | { t: 'wake'; on: boolean; phrase: string; sensitivity: number }
  | { t: 'listen'; id: number; fromWake: boolean; noSpeech: number; pause: number; phrase: string }
  | { t: 'cancel'; id: number }
  | { t: 'say'; id: number; text: string; sid: number; speed: number }
  | { t: 'end'; id: number }
  | { t: 'hush' }

export type FromVoice =
  | { t: 'ready' } | { t: 'fatal'; message: string }
  | { t: 'wake' }
  | { t: 'partial' | 'lull' | 'final'; id: number; text: string }
  | { t: 'sayFailed'; id: number; text: string }
  | { t: 'endFailed'; id: number }

/** Processus vocal ou principal → fenêtre audio. */
export type ToAudio =
  | { t: 'pcm'; id: number; rate: number; samples: Float32Array }
  | { t: 'system'; id: number; text: string; rate: number }
  | { t: 'end'; id: number }
  | { t: 'hush' }
  | { t: 'chime'; up: boolean }
  | { t: 'ring'; on: boolean }
  | { t: 'mic'; on: boolean; deviceId: string }
