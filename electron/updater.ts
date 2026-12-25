import { autoUpdater } from 'electron-updater'
import { app, BrowserWindow, ipcMain } from 'electron'
import { load } from './store'
import { log } from './log'

let manual = false
export function friendlyUpdateError(raw: string): string {
  const m = raw.toLowerCase()
  if (/404|not found|cannot find latest|latest\.yml|no published versions/.test(m)) return 'Aucune mise à jour publiée pour le moment (dépôt GitHub non configuré, privé ou sans release).'
  if (/enotfound|econnrefused|etimedout|net::|network|getaddrinfo/.test(m)) return 'Impossible de joindre le serveur de mise à jour (connexion internet ?).'
  if (/app-update\.yml|enoent/.test(m)) return 'Mises à jour indisponibles dans cette version (non installée via l\'installateur).'
  if (/403|rate limit/.test(m)) return 'Accès refusé par GitHub (limite atteinte ou dépôt privé).'
  return 'Échec de la vérification des mises à jour.'
}

export function initUpdater(getWin: () => BrowserWindow | null) {
  const send = (s: object) => getWin()?.webContents.send('update:status', s)
  autoUpdater.autoDownload = false
  autoUpdater.on('checking-for-update', () => send({ state: 'checking' }))
  autoUpdater.on('update-available', i => send({ state: 'available', version: i.version }))
  autoUpdater.on('update-not-available', () => send({ state: 'none' }))
  autoUpdater.on('download-progress', p => send({ state: 'downloading', percent: Math.round(p.percent) }))
  autoUpdater.on('update-downloaded', i => send({ state: 'ready', version: i.version }))
  autoUpdater.on('error', e => {
    const raw = String(e?.message ?? e); log(`update error: ${raw.slice(0, 200)}`)
    if (manual) send({ state: 'error', message: friendlyUpdateError(raw) }) // les vérifications automatiques échouent en silence
    else send({ state: 'none-silent' })
  })

  ipcMain.handle('app:version', () => app.getVersion())
  ipcMain.handle('update:check', async () => {
    manual = true
    if (!app.isPackaged) { send({ state: 'dev' }); return } // les mises à jour ne marchent que dans l'app installée
    try { await autoUpdater.checkForUpdates() } catch { /* géré par l'event error */ }
  })
  ipcMain.handle('update:download', () => autoUpdater.downloadUpdate().catch(() => {}))
  ipcMain.handle('update:install', () => autoUpdater.quitAndInstall())

  if (app.isPackaged) {
    const auto = () => { if (load().settings.autoUpdate) autoUpdater.checkForUpdates().catch(() => {}) }
    setTimeout(auto, 5000)
    setInterval(auto, 4 * 3600 * 1000)
  }
}
