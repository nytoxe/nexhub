import { app, BrowserWindow, dialog, globalShortcut, ipcMain, safeStorage, session, shell } from 'electron'
import fs from 'fs'
import os from 'os'
import path from 'path'
import { Account, Sess } from './account'
import { GameWatcher } from './gamewatch'
import { defaultFrameGen, FrameGen, mergeConfig, validHwnd } from './framegen'
import { applyPlan, applyRestore, MODES, ModeId, PlanItem, runScan } from './booster/modes'
import { NEVER_DO, GuardError } from './booster/guard'
import * as A from './booster/actions'
import * as S from './booster/system'
import { isAdmin, run } from './booster/win'
import { dataFile, defaultProfile, defaultSettings, load, replace, save } from './store'
import { log, logDir, tailLog } from './log'
import { GameProfile, HistoryEntry, Profile, Settings } from './types'

const isStr = (v: unknown, max = 200): v is string => typeof v === 'string' && v.length > 0 && v.length <= max
const bool = (v: unknown) => typeof v === 'boolean'
const SETTING_RULES: Record<string, (v: unknown) => boolean> = {
  language: v => v === 'fr' || v === 'en', theme: v => v === 'dark' || v === 'light', accent: v => typeof v === 'string' && /^#[0-9a-f]{6}$/i.test(v),
  minimizeOnLaunch: bool, animations: bool, transparency: bool, minimizeToTray: bool, autoStart: bool, notifications: bool, autoUpdate: bool, autoDetect: bool,
  steamPath: v => isStr(v, 260), epicManifests: v => isStr(v, 260),
  supabaseUrl: v => typeof v === 'string' && (v === '' || (/^https:\/\/[^\s]+$/.test(v) && v.length < 200)), supabaseKey: v => typeof v === 'string' && v.length < 600
}
const PROFILE_KINDS = ['performance', 'balanced', 'quality', 'silent', 'custom']
const PLAN_KINDS = ['unchanged', 'balanced', 'high', 'saver']

export function registerIpc(ctx: { getWin: () => BrowserWindow | null; syncTray: () => void }) {
  const send = (ch: string, p: unknown) => ctx.getWin()?.webContents.send(ch, p)
  const h = (ch: string, fn: (...a: any[]) => unknown) => ipcMain.handle(ch, async (_e, ...a) => { try { return await fn(...a) } catch (e) { log(`ipc ${ch}: ${e instanceof GuardError ? e.message : 'erreur'}`); return { ok: false, error: e instanceof GuardError ? e.message : 'Erreur interne' } } })

  // ---- Compte (Supabase) ----
  const vault = {
    load: (): Sess | null => { try { const s = load().session; return s && safeStorage.isEncryptionAvailable() ? JSON.parse(safeStorage.decryptString(Buffer.from(s, 'base64'))) : null } catch { return null } },
    save: (s: Sess | null) => { const d = load(); d.session = s && safeStorage.isEncryptionAvailable() ? safeStorage.encryptString(JSON.stringify(s)).toString('base64') : undefined; save() }
  }
  const account = new Account(() => ({ url: load().settings.supabaseUrl, key: load().settings.supabaseKey }), vault)
  h('acct:state', async () => { await account.refreshUser(); return account.state() })
  h('acct:signUp', (e: unknown, p: unknown, n: unknown) => isStr(e, 254) && isStr(p, 200) && isStr(n, 32) ? account.signUp(e, p, n) : { ok: false, error: 'Champs invalides' })
  h('acct:signIn', (e: unknown, p: unknown) => isStr(e, 254) && isStr(p, 200) ? account.signIn(e, p) : { ok: false, error: 'Champs invalides' })
  h('acct:recover', (e: unknown) => isStr(e, 254) ? account.recover(e) : { ok: false, error: 'E-mail invalide' })
  h('acct:password', (p: unknown) => isStr(p, 200) ? account.updatePassword(p) : { ok: false, error: 'Mot de passe invalide' })
  h('acct:pseudo', (n: unknown) => isStr(n, 32) ? account.updatePseudo(n) : { ok: false, error: 'Pseudo invalide' })
  h('acct:signOut', () => account.signOut(false))
  h('acct:signOutAll', () => account.signOut(true))

  // ---- Profil local & export ----
  h('me:get', () => load().profile)
  h('me:set', (p: Partial<Profile>) => {
    const pr = load().profile
    if (isStr(p.pseudo, 32)) pr.pseudo = p.pseudo
    if (typeof p.bio === 'string' && p.bio.length <= 300) pr.bio = p.bio
    if (isStr(p.avatar, 8)) pr.avatar = p.avatar
    if (typeof p.bannerHue === 'number' && p.bannerHue >= 0 && p.bannerHue <= 360) pr.bannerHue = Math.round(p.bannerHue)
    if (['online', 'away', 'dnd', 'offline'].includes(String(p.status))) pr.status = p.status as Profile['status']
    if (p.privacy) for (const k of ['showGames', 'showPlaytime', 'showFriends', 'showStats'] as const) if (bool(p.privacy[k])) pr.privacy[k] = p.privacy[k]
    save(); return pr
  })
  h('me:public', () => { // profil public : jamais d'e-mail, de jeton, de chemins ni de données privées
    const d = load(); const pr = d.profile; const g = d.games
    return { pseudo: pr.pseudo, avatar: pr.avatar, bannerHue: pr.bannerHue, bio: pr.bio, status: pr.status,
      favorites: pr.privacy.showGames ? g.filter(x => x.favorite).map(x => x.name) : null, platforms: pr.privacy.showGames ? [...new Set(g.map(x => x.platform))] : null,
      playTimeH: pr.privacy.showPlaytime ? Math.round(g.reduce((t, x) => t + x.playTimeMin, 0) / 6) / 10 : null,
      stats: pr.privacy.showStats ? { games: g.length, sessions: d.sessions.length } : null, friends: null }
  })
  h('me:export', async () => {
    const d = load(); const { session: _s, ...rest } = d; const { supabaseKey: _k, ...settings } = d.settings
    const r = await dialog.showSaveDialog({ title: 'Exporter mes données', defaultPath: 'nexhub-mes-donnees.json', filters: [{ name: 'JSON', extensions: ['json'] }] })
    if (r.canceled || !r.filePath) return { ok: false, error: 'annulé' }
    fs.writeFileSync(r.filePath, JSON.stringify({ exportedAt: new Date().toISOString(), ...rest, settings, account: account.state() }, null, 2)); return { ok: true }
  })
  h('me:resetLocal', async (confirm: unknown) => {
    if (confirm !== 'SUPPRIMER') return { ok: false, error: 'Confirmation invalide' }
    await account.signOut(false); const s = load().settings
    replace({ games: [], settings: { ...defaultSettings(), supabaseUrl: s.supabaseUrl, supabaseKey: s.supabaseKey }, profile: defaultProfile(), history: [], gameProfiles: [], sessions: [] }); return { ok: true }
  })

  // ---- Réglages ----
  h('settings:get', () => load().settings)
  h('settings:set', (patch: Partial<Settings>) => {
    const s = load().settings as unknown as Record<string, unknown>
    for (const [k, v] of Object.entries(patch ?? {})) if (SETTING_RULES[k]?.(v)) s[k] = v
    save()
    if (app.isPackaged) app.setLoginItemSettings({ openAtLogin: load().settings.autoStart })
    ctx.syncTray(); syncWatcher(); return load().settings
  })

  // ---- Système (lecture) ----
  h('sys:info', () => S.staticInfo()); h('sys:sample', () => S.sample()); h('sys:processes', () => S.listProcesses())
  h('sys:startup', () => S.listStartup()); h('sys:services', () => S.listThirdPartyServices()); h('sys:storage', () => S.storageBreakdown())
  h('sys:apps', () => S.installedApps()); h('sys:drivers', () => S.driversInfo()); h('sys:net', () => S.netDiag()); h('sys:tempInfo', () => A.scanTemp())
  h('app:admin', () => isAdmin())
  h('sys:openLink', (u: unknown) => {
    if (u === 'ms-settings:appsfeatures') { void shell.openExternal(u); return { ok: true } }
    if (isStr(u, 300) && /^https:\/\/([a-z0-9-]+\.)*(nvidia|amd|intel)\.com\//i.test(u)) { void shell.openExternal(u); return { ok: true } }
    return { ok: false, error: 'lien non autorisé' }
  })

  const pushHistory = (mode: string, results: HistoryEntry['results'], restores: HistoryEntry['restores'], report?: HistoryEntry['report']) => {
    const d = load(); const e: HistoryEntry = { id: `${Date.now()}`, ts: Date.now(), mode, results, restores, report, restored: false }
    d.history.unshift(e); d.history = d.history.slice(0, 100); save(); return e
  }
  h('sys:startupSet', async (scope: unknown, name: unknown, enabled: unknown) => {
    if (!isStr(scope, 10) || !isStr(name, 200) || !bool(enabled)) return { ok: false, error: 'paramètres invalides' }
    const r = await A.setStartupEnabled(scope, name, enabled)
    if (r.ok && !enabled) pushHistory('outil', [{ id: 'startup', label: `Démarrage de « ${name} » désactivé`, ok: true, detail: r.detail }], [{ type: 'startup-enable', scope, name, label: `Réactiver « ${name} » au démarrage` }])
    return r
  })
  h('sys:cleanTemp', async () => {
    const r = await A.cleanTemp()
    pushHistory('outil', [{ id: 'temp', label: 'Nettoyage des fichiers temporaires', ok: true, detail: `${r.deleted} fichiers, ${(r.freed / 1048576).toFixed(0)} Mo libérés` }], [], { ramFreeBeforeMB: 0, ramFreeAfterMB: 0, tempFreedBytes: r.freed })
    return { ok: true, ...r }
  })

  // ---- Booster ----
  const lastScan = new Map<string, PlanItem[]>()
  h('boost:modes', async () => ({ modes: MODES, never: NEVER_DO, admin: await isAdmin() }))
  h('boost:scan', async (mode: unknown) => {
    if (!MODES.some(m => m.id === mode)) return { ok: false, error: 'mode invalide' }
    const r = await runScan(mode as ModeId, p => send('scan:progress', { mode, ...p }))
    lastScan.set(mode as string, r.plan); return { ok: true, scan: r }
  })
  h('boost:apply', async (mode: unknown, ids: unknown) => { // le plan vient du dernier scan côté serveur : l'interface ne peut pas injecter d'actions
    const plan = lastScan.get(String(mode)); if (!plan || !Array.isArray(ids)) return { ok: false, error: 'Lancez d\'abord une analyse' }
    const items = plan.filter(i => ids.includes(i.id)); if (!items.length) return { ok: false, error: 'Aucune modification sélectionnée' }
    const result = await applyPlan(items, { clearCache: async () => { await session.defaultSession.clearCache() } })
    lastScan.delete(String(mode)); log(`booster ${mode}: ${items.length} actions`)
    return { ok: true, result, entry: pushHistory(String(mode), result.results, result.restores, result.report) }
  })
  h('boost:history', () => load().history)
  h('boost:restore', async (id: unknown) => {
    const e = load().history.find(x => x.id === id); if (!e || e.restored) return { ok: false, error: 'rien à restaurer' }
    const out = []; for (const r of e.restores) { const x = await applyRestore(r); out.push({ label: r.label, ...x }) }
    e.restored = true; save(); return { ok: true, results: out }
  })

  // ---- Profils de jeu & surveillance ----
  let tempPower: string | null = null
  const revertPower = async () => { if (tempPower) { await A.setPowerScheme(tempPower); tempPower = null } }
  h('prof:list', () => ({ profiles: load().gameProfiles, sessions: load().sessions }))
  h('prof:save', (p: GameProfile) => {
    if (!p || !isStr(p.gameId, 120) || !PROFILE_KINDS.includes(p.kind) || !PLAN_KINDS.includes(p.powerPlan) || !Array.isArray(p.closeApps)) return { ok: false, error: 'profil invalide' }
    const d = load(); d.gameProfiles = d.gameProfiles.filter(x => x.gameId !== p.gameId)
    d.gameProfiles.push({ gameId: p.gameId, kind: p.kind, powerPlan: p.powerPlan, closeApps: p.closeApps.filter(x => isStr(x, 80)).slice(0, 20) }); save(); return { ok: true }
  })
  h('prof:delete', (id: unknown) => { const d = load(); d.gameProfiles = d.gameProfiles.filter(x => x.gameId !== id); save(); return { ok: true } })
  h('prof:apply', async (gameId: unknown, confirmClose: unknown) => {
    const p = load().gameProfiles.find(x => x.gameId === gameId); if (!p) return { ok: false, error: 'aucun profil' }
    const results: { label: string; ok: boolean; detail: string }[] = []
    if (p.powerPlan !== 'unchanged') {
      const prev = await A.getPowerScheme(); const r = await A.setPowerScheme(p.powerPlan)
      if (r.ok && prev && !tempPower) tempPower = prev
      results.push({ label: `Plan d'alimentation : ${p.powerPlan}`, ...r })
    }
    if (confirmClose === true) for (const name of p.closeApps) {
      const proc = (await S.listProcesses()).find(x => x.name.toLowerCase() === name.toLowerCase()); if (!proc) continue
      try { results.push({ label: `Fermer ${name}`, ...(await A.closeProcess(proc.name, proc.pids)) }) } catch (e) { results.push({ label: `Fermer ${name}`, ok: false, detail: e instanceof GuardError ? e.message : 'erreur' }) }
    }
    return { ok: true, results, temporary: !!tempPower }
  })
  h('prof:revert', async () => { await revertPower(); return { ok: true } })

  const watcher = new GameWatcher(() => load().games.map(g => ({ id: g.id, name: g.name, prefix: g.platform === 'manual' ? undefined : g.installPath, exe: g.launch.type === 'exe' ? g.launch.target : undefined })), {
    start: g => { const p = load().gameProfiles.find(x => x.gameId === g.gameId) ?? null; send('game:active', { ...g, profile: p }) },
    end: r => {
      const d = load(); d.sessions.unshift(r); d.sessions = d.sessions.slice(0, 100)
      const g = d.games.find(x => x.id === r.gameId); if (g) { g.playTimeMin += r.minutes; g.lastPlayed = r.end }
      save(); void revertPower(); send('game:ended', r)
    }
  })
  const syncWatcher = () => (load().settings.autoDetect ? watcher.start() : watcher.stop())
  syncWatcher(); h('game:current', () => watcher.activeGame())
  app.on('before-quit', () => { void revertPower() })

  // ---- Génération d'images (moteur natif séparé, voir native/framegen) ----
  const fgExe = app.isPackaged ? path.join(process.resourcesPath, 'framegen', 'nexhub-framegen.exe') : path.join(__dirname, '../native/framegen/bin/nexhub-framegen.exe')
  const fg = new FrameGen(fgExe, s => send('fg:status', s)); const fgCfg = () => mergeConfig(load().framegen ?? defaultFrameGen(), null)
  const fgStart = (target: number | null) => { log(`framegen: x${fgCfg().mult} ${fgCfg().mode} ${fgCfg().gpu}`); return fg.start(fgCfg(), target) }
  const hotkey = globalShortcut.register('Control+Alt+G', () => { if (fg.status.running) void fg.stop(); else if (!ctx.getWin()?.isFocused()) void fgStart(null) })
  h('fg:state', async () => ({ config: fgCfg(), status: fg.status, available: fg.available(), hotkey, gpus: await fg.gpus() }))
  h('fg:config', async (p: unknown) => { load().framegen = mergeConfig(fgCfg(), p); save(); if (fg.status.running && fg.status.hwnd) await fgStart(fg.status.hwnd); return { ok: true, config: fgCfg() } })
  h('fg:windows', () => fg.windows(path.basename(process.execPath)))
  h('fg:start', (hwnd: unknown) => validHwnd(hwnd) ? fgStart(hwnd) : { ok: false, error: 'fenêtre invalide' })
  h('fg:stop', async () => { await fg.stop(); return { ok: true } })
  h('fg:demo', () => fg.demo() ? { ok: true } : { ok: false, error: 'Démo disponible sous Windows uniquement' })
  app.on('will-quit', () => { globalShortcut.unregisterAll(); fg.dispose() })

  // ---- Avancé ----
  h('adv:cacheSize', async () => session.defaultSession.getCacheSize())
  h('adv:clearCache', async () => { await session.defaultSession.clearCache(); return { ok: true } })
  h('adv:logs', () => tailLog(200)); h('adv:openLogs', () => { void shell.openPath(logDir()); return { ok: true } })
  h('adv:resetSettings', () => { const s = load().settings; load().settings = { ...defaultSettings(), supabaseUrl: s.supabaseUrl, supabaseKey: s.supabaseKey }; save(); ctx.syncTray(); return load().settings })
  h('adv:sysinfo', async () => ({ app: app.getVersion(), electron: process.versions.electron, chrome: process.versions.chrome, node: process.versions.node, os: `${os.type()} ${os.release()} ${os.arch()}`, admin: await isAdmin() }))
  h('adv:diag', async () => {
    const checks: { name: string; ok: boolean; detail: string }[] = []
    try { fs.accessSync(dataFile(), fs.constants.R_OK | fs.constants.W_OK); JSON.parse(fs.readFileSync(dataFile(), 'utf8')); checks.push({ name: 'Fichier de données', ok: true, detail: 'lisible et valide' }) } catch { checks.push({ name: 'Fichier de données', ok: false, detail: 'absent ou illisible (sera recréé à la sauvegarde)' }) }
    const w = process.platform === 'win32'; checks.push({ name: 'Windows', ok: w, detail: w ? 'oui' : 'Booster indisponible hors Windows' })
    const ps = w && (await run('powershell.exe', ['-NoProfile', '-Command', 'echo ok'], 8000)).out.includes('ok'); checks.push({ name: 'PowerShell', ok: !!ps, detail: ps ? 'disponible' : 'indisponible' })
    const nv = (await run('nvidia-smi', ['-L'], 4000)).code === 0; checks.push({ name: 'nvidia-smi (GPU/température NVIDIA)', ok: nv, detail: nv ? 'disponible' : 'absent : usage et température GPU indisponibles' })
    const adm = await isAdmin(); checks.push({ name: 'Droits administrateur', ok: adm, detail: adm ? 'oui' : 'non (requis seulement pour le point de restauration)' })
    const net = (await S.netDiag()).online; checks.push({ name: 'Connexion internet', ok: net, detail: net ? 'ok' : 'hors ligne' })
    checks.push({ name: 'Chiffrement de session', ok: safeStorage.isEncryptionAvailable(), detail: safeStorage.isEncryptionAvailable() ? 'disponible' : 'indisponible : la connexion ne sera pas conservée' })
    return checks
  })
  h('adv:repair', () => {
    const d = load(); const n = d.games.length; const seen = new Set<string>()
    d.games = d.games.filter(g => !seen.has(g.id) && seen.add(g.id) && !(g.launch.type === 'exe' && !fs.existsSync(g.launch.target)))
    save(); return { ok: true, removed: n - d.games.length }
  })
}
