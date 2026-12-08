import { app, BrowserWindow, dialog, ipcMain, Menu, nativeImage, shell, Tray } from 'electron'
import { spawn } from 'child_process'
import path from 'path'
import fs from 'fs'
import { load, save } from './store'
import { scanEpic, scanSteam } from './scanner'
import { Game } from './types'
import { initUpdater } from './updater'
import { registerIpc } from './ipc'
import { ICON_PNG_BASE64 } from './icon'
import { log } from './log'

const ALLOWED_URI = /^(steam:\/\/|com\.epicgames\.launcher:\/\/)/
let win: BrowserWindow | null = null
let tray: Tray | null = null
let quitting = false

const icon = () => nativeImage.createFromDataURL(`data:image/png;base64,${ICON_PNG_BASE64}`)
function syncTray() {
  if (load().settings.minimizeToTray && !tray) {
    tray = new Tray(icon()); tray.setToolTip('NexHub')
    tray.setContextMenu(Menu.buildFromTemplate([{ label: 'Ouvrir NexHub', click: () => win?.show() }, { label: 'Quitter', click: () => { quitting = true; app.quit() } }]))
    tray.on('click', () => win?.show())
  } else if (!load().settings.minimizeToTray && tray) { tray.destroy(); tray = null }
}

function createWindow() {
  win = new BrowserWindow({
    width: 1280, height: 800, minWidth: 980, minHeight: 640, backgroundColor: '#07070c', autoHideMenuBar: true, icon: icon(),
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, nodeIntegration: false, sandbox: true }
  })
  win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }))
  win.webContents.on('will-navigate', e => e.preventDefault())
  win.on('close', e => { if (!quitting && load().settings.minimizeToTray) { e.preventDefault(); win?.hide() } })
  if (app.isPackaged) win.loadFile(path.join(__dirname, '../dist/index.html'))
  else win.loadURL('http://localhost:5173')
}

const isStr = (v: unknown): v is string => typeof v === 'string' && v.length > 0 && v.length < 600
function mergeGames(found: Game[]) {
  const db = load()
  for (const g of found) {
    const old = db.games.find(x => x.id === g.id)
    if (old) { old.name = g.name; old.launch = g.launch; old.installPath = g.installPath } else db.games.push(g)
  }
  save()
}

app.on('before-quit', () => { quitting = true })
app.whenReady().then(() => {
  ipcMain.handle('games:list', () => load().games)
  ipcMain.handle('games:scan', () => { const s = load().settings; mergeGames([...scanSteam(s), ...scanEpic(s)]); return load().games })
  ipcMain.handle('games:add', async () => {
    const r = await dialog.showOpenDialog(win!, { title: 'Choisir un jeu (.exe)', properties: ['openFile'], filters: [{ name: 'Exécutable', extensions: ['exe'] }] })
    if (r.canceled || !r.filePaths[0]) return load().games
    const p = r.filePaths[0]
    mergeGames([{ id: `manual:${Buffer.from(p).toString('base64url').slice(0, 40)}`, name: path.basename(p, '.exe'), platform: 'manual', favorite: false, playTimeMin: 0, launch: { type: 'exe', target: p }, installPath: path.dirname(p) }])
    return load().games
  })
  ipcMain.handle('games:launch', (_e, id: unknown) => {
    if (!isStr(id)) return { ok: false, error: 'id invalide' }
    const db = load(); const g = db.games.find(x => x.id === id)
    if (!g) return { ok: false, error: 'jeu introuvable' }
    try {
      if (g.launch.type === 'uri') {
        if (!ALLOWED_URI.test(g.launch.target)) return { ok: false, error: 'protocole non autorisé' }
        shell.openExternal(g.launch.target)
      } else {
        if (!fs.existsSync(g.launch.target)) return { ok: false, error: 'exécutable introuvable' }
        const child = spawn(g.launch.target, [], { cwd: path.dirname(g.launch.target), detached: true, stdio: 'ignore' })
        child.on('error', () => {}) // le temps de jeu est désormais mesuré par la détection de jeu (autoDetect)
      }
      g.lastPlayed = Date.now(); save()
      if (db.settings.minimizeOnLaunch) win?.minimize()
      return { ok: true }
    } catch (e) { log('launch error'); return { ok: false, error: String(e) } }
  })
  ipcMain.handle('games:toggleFavorite', (_e, id: unknown) => { if (!isStr(id)) return load().games; const g = load().games.find(x => x.id === id); if (g) { g.favorite = !g.favorite; save() } return load().games })
  ipcMain.handle('games:remove', (_e, id: unknown) => { if (!isStr(id)) return load().games; const db = load(); db.games = db.games.filter(x => x.id !== id); save(); return db.games })
  registerIpc({ getWin: () => win, syncTray })
  createWindow(); syncTray(); initUpdater(() => win)
})
app.on('window-all-closed', () => app.quit())
