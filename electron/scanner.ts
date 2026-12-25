// Connecteurs de détection : uniquement fichiers locaux publics des launchers (lecture seule).
import fs from 'fs'
import path from 'path'
import { Game, Settings } from './types'

export function scanSteam(s: Settings): Game[] {
  const games: Game[] = []
  const libs = new Set<string>([path.join(s.steamPath, 'steamapps')])
  try {
    const vdf = fs.readFileSync(path.join(s.steamPath, 'steamapps', 'libraryfolders.vdf'), 'utf8')
    for (const m of vdf.matchAll(/"path"\s+"([^"]+)"/g)) libs.add(path.join(m[1].replace(/\\\\/g, '\\'), 'steamapps'))
  } catch { /* Steam absent */ }
  for (const lib of libs) {
    let files: string[] = []
    try { files = fs.readdirSync(lib).filter(f => /^appmanifest_\d+\.acf$/.test(f)) } catch { continue }
    for (const f of files) {
      try {
        const txt = fs.readFileSync(path.join(lib, f), 'utf8')
        const appid = /"appid"\s+"(\d+)"/.exec(txt)?.[1]
        const name = /"name"\s+"([^"]+)"/.exec(txt)?.[1]
        const dir = /"installdir"\s+"([^"]+)"/.exec(txt)?.[1]
        if (!appid || !name || appid === '228980' || /Steamworks|Proton|Steam Linux/i.test(name)) continue
        games.push({ id: `steam:${appid}`, name, platform: 'steam', favorite: false, playTimeMin: 0,
          launch: { type: 'uri', target: `steam://rungameid/${appid}` }, installPath: dir ? path.join(lib, 'common', dir) : undefined })
      } catch { /* manifest illisible */ }
    }
  }
  return games
}

export function scanEpic(s: Settings): Game[] {
  const games: Game[] = []
  let files: string[] = []
  try { files = fs.readdirSync(s.epicManifests).filter(f => f.endsWith('.item')) } catch { return games }
  for (const f of files) {
    try {
      const j = JSON.parse(fs.readFileSync(path.join(s.epicManifests, f), 'utf8'))
      if (!j.DisplayName || !j.AppName || j.bIsIncompleteInstall) continue
      const uri = `com.epicgames.launcher://apps/${encodeURIComponent(`${j.CatalogNamespace}:${j.CatalogItemId}:${j.AppName}`)}?action=launch&silent=true`
      games.push({ id: `epic:${j.AppName}`, name: j.DisplayName, platform: 'epic', favorite: false, playTimeMin: 0,
        launch: { type: 'uri', target: uri }, installPath: j.InstallLocation })
    } catch { /* manifest illisible */ }
  }
  return games
}
