import { execFile } from 'node:child_process'
import { existsSync, readdirSync, readFileSync } from 'node:fs'
import { join } from 'node:path'
import { shell } from 'electron'
import type { Helper } from '../helper'

export interface App { name: string; kind: 'menu' | 'steam' | 'epic'; id: string }

const SKIP = /uninstall|désinstall|désinstaller|readme|lisez-moi|release notes|help$|aide$|website|documentation/i

/** Applications du menu Démarrer, et jeux Steam et Epic installés. */
export class Apps {
  private cache: App[] = []
  private at = 0
  private loading: Promise<App[]> | null = null
  constructor(private helper: Helper) {}
  names() { return this.cache.map(a => a.name) }
  async list(fresh = false): Promise<App[]> {
    if (!fresh && Date.now() - this.at < 10 * 60_000) return this.cache
    return this.loading ??= this.scan().finally(() => { this.loading = null })
  }
  private async scan(): Promise<App[]> {
    const [menu, steam] = await Promise.all([
      this.helper.call('apps').then(t => t.split('\n').filter(Boolean).map(l => { const [name, id] = l.split('\t'); return { name, kind: 'menu' as const, id } }).filter(a => a.id && !SKIP.test(a.name) && !/^https?:/.test(a.id))),
      this.steam().catch(() => [] as App[]),
    ])
    const seen = new Set<string>()
    this.cache = [...menu, ...steam, ...this.epic()].filter(a => { const k = a.name.toLowerCase(); return !seen.has(k) && seen.add(k) })
    this.at = Date.now()
    return this.cache
  }
  private steam(): Promise<App[]> {
    return new Promise(ok => execFile('reg.exe', ['query', 'HKCU\\Software\\Valve\\Steam', '/v', 'SteamPath'], { windowsHide: true }, (_e, out) => {
      const root = /SteamPath\s+REG_SZ\s+(.+)/.exec(out ?? '')?.[1]?.trim()
      const index = root && join(root, 'steamapps', 'libraryfolders.vdf')
      if (!index || !existsSync(index)) return ok([])
      const libs = [...readFileSync(index, 'utf8').matchAll(/"path"\s+"([^"]+)"/g)].map(m => m[1].replace(/\\\\/g, '\\'))
      const games: App[] = []
      for (const lib of libs) try {
        for (const f of readdirSync(join(lib, 'steamapps')).filter(x => /^appmanifest_\d+\.acf$/.test(x))) {
          const text = readFileSync(join(lib, 'steamapps', f), 'utf8')
          const id = /"appid"\s+"(\d+)"/.exec(text)?.[1], name = /"name"\s+"([^"]+)"/.exec(text)?.[1]
          if (id && name && !/Redistributable|Proton|Steamworks/i.test(name)) games.push({ name, kind: 'steam', id })
        }
      } catch { /* bibliothèque débranchée */ }
      ok(games)
    }))
  }
  private epic(): App[] {
    const dir = join(process.env.ProgramData ?? 'C:\\ProgramData', 'Epic', 'EpicGamesLauncher', 'Data', 'Manifests')
    try {
      return readdirSync(dir).filter(f => f.endsWith('.item')).flatMap(f => {
        const m = JSON.parse(readFileSync(join(dir, f), 'utf8'))
        return m.DisplayName && /^[\w.-]+$/.test(m.AppName ?? '') && !m.AppCategories?.includes('addons') ? [{ name: m.DisplayName, kind: 'epic' as const, id: m.AppName }] : []
      })
    } catch { return [] }
  }
  async launch(a: App) {
    if (a.kind === 'steam') await shell.openExternal(`steam://rungameid/${a.id}`)
    else if (a.kind === 'epic') await shell.openExternal(`com.epicgames.launcher://apps/${a.id}?action=launch&silent=true`)
    else await this.helper.call('app.launch', a.id)
  }
}
