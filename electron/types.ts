export type Platform = 'steam' | 'epic' | 'manual'
export interface Game {
  id: string; name: string; platform: Platform
  launch: { type: 'uri' | 'exe'; target: string }
  installPath?: string; favorite: boolean
  lastPlayed?: number; playTimeMin: number
}
export interface Settings {
  language: 'fr' | 'en'; minimizeOnLaunch: boolean; steamPath: string; epicManifests: string
  theme: 'dark' | 'light'; accent: string; animations: boolean; transparency: boolean
  minimizeToTray: boolean; autoStart: boolean; notifications: boolean; autoUpdate: boolean; autoDetect: boolean
  supabaseUrl: string; supabaseKey: string
}
export interface Profile {
  pseudo: string; bio: string; avatar: string; bannerHue: number; status: 'online' | 'away' | 'dnd' | 'offline'
  privacy: { showGames: boolean; showPlaytime: boolean; showFriends: boolean; showStats: boolean }
}
export interface GameProfile { gameId: string; kind: 'performance' | 'balanced' | 'quality' | 'silent' | 'custom'; powerPlan: 'unchanged' | 'balanced' | 'high' | 'saver'; closeApps: string[] }
export interface SessionReport { id: string; gameId: string; name: string; start: number; end: number; minutes: number; avgCpu: number; maxCpu: number; avgRamPct: number; maxRamPct: number; maxGpu: number | null; maxGpuTemp: number | null }
export interface HistoryEntry {
  id: string; ts: number; mode: string; results: { id: string; label: string; ok: boolean; detail: string }[]
  restores: { type: 'startup-enable' | 'relaunch' | 'power-plan'; scope?: string; name?: string; path?: string; guid?: string; label: string }[]
  report?: { ramFreeBeforeMB: number; ramFreeAfterMB: number; tempFreedBytes: number }; restored: boolean
}
