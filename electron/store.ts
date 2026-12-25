// Stockage local JSON derrière une interface unique (remplaçable par SQLite sans toucher au reste).
import { app } from 'electron'
import fs from 'fs'
import path from 'path'
import { FrameGenConfig, Game, GameProfile, HistoryEntry, Profile, SessionReport, Settings } from './types'

export interface Data { games: Game[]; settings: Settings; profile: Profile; history: HistoryEntry[]; gameProfiles: GameProfile[]; sessions: SessionReport[]; session?: string; framegen?: FrameGenConfig }
export const defaultSettings = (): Settings => ({
  language: 'fr', minimizeOnLaunch: false, steamPath: 'C:\\Program Files (x86)\\Steam', epicManifests: 'C:\\ProgramData\\Epic\\EpicGamesLauncher\\Data\\Manifests',
  theme: 'dark', accent: '#8b5cf6', animations: true, transparency: true, minimizeToTray: false, autoStart: false, notifications: true, autoUpdate: true, autoDetect: true,
  supabaseUrl: '', supabaseKey: ''
})
export const defaultProfile = (): Profile => ({ pseudo: 'Joueur', bio: '', avatar: '🎮', bannerHue: 265, status: 'online', privacy: { showGames: true, showPlaytime: true, showFriends: false, showStats: true } })
const defaults = (): Data => ({ games: [], settings: defaultSettings(), profile: defaultProfile(), history: [], gameProfiles: [], sessions: [] })
export const dataFile = () => path.join(app.getPath('userData'), 'nexhub-data.json')
let cache: Data | null = null

export function load(): Data {
  if (cache) return cache
  const d = defaults()
  try { const raw = JSON.parse(fs.readFileSync(dataFile(), 'utf8')); cache = { ...d, ...raw, settings: { ...d.settings, ...raw.settings }, profile: { ...d.profile, ...raw.profile, privacy: { ...d.profile.privacy, ...raw.profile?.privacy } } } }
  catch { cache = d }
  return cache!
}
export function save() { if (cache) fs.writeFileSync(dataFile(), JSON.stringify(cache, null, 2)) }
export function replace(d: Data) { cache = d; save() }
