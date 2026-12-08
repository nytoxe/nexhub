export interface Game { id: string; name: string; platform: 'steam' | 'epic' | 'manual'; favorite: boolean; lastPlayed?: number; playTimeMin: number; installPath?: string }
export interface UpdateStatus { state: 'checking' | 'available' | 'none' | 'downloading' | 'ready' | 'error' | 'dev' | 'none-silent'; version?: string; percent?: number; message?: string }
export interface Settings {
  language: 'fr' | 'en'; minimizeOnLaunch: boolean; steamPath: string; epicManifests: string
  theme: 'dark' | 'light'; accent: string; animations: boolean; transparency: boolean
  minimizeToTray: boolean; autoStart: boolean; notifications: boolean; autoUpdate: boolean; autoDetect: boolean
  supabaseUrl: string; supabaseKey: string
}
export interface GameProfile { gameId: string; kind: 'performance' | 'balanced' | 'quality' | 'silent' | 'custom'; powerPlan: 'unchanged' | 'balanced' | 'high' | 'saver'; closeApps: string[] }
declare global {
  interface Window { nexhub: {
    listGames(): Promise<Game[]>; scanGames(): Promise<Game[]>; addGame(): Promise<Game[]>
    launch(id: string): Promise<{ ok: boolean; error?: string }>; toggleFavorite(id: string): Promise<Game[]>
    removeGame(id: string): Promise<Game[]>; getSettings(): Promise<Settings>; setSettings(p: Partial<Settings>): Promise<Settings>
    getVersion(): Promise<string>; checkUpdate(): Promise<void>; downloadUpdate(): Promise<void>; installUpdate(): Promise<void>; onUpdate(cb: (s: UpdateStatus) => void): () => void
    invoke(ch: string, ...a: unknown[]): Promise<any>; on(ch: string, cb: (p: any) => void): () => void
  } }
}
