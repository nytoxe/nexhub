import { join } from 'node:path'
import { app, BrowserWindow, globalShortcut, ipcMain, Menu, nativeImage, Notification, powerMonitor, screen, session, shell, Tray } from 'electron'
import { isValidPhrase } from '../shared/wake'
import { DEFAULTS, type Settings, type Snapshot } from '../shared/types'
import { Brain } from './ai/brain'
import { PROVIDERS } from './ai/llm'
import { DiscordApi, DiscordGateway, discordTools } from './discord'
import { Engine } from './engine'
import { Helper } from './helper'
import { Scheduler } from './scheduler'
import { Secrets, SECRET_NAMES, Store } from './store'
import { agendaTools } from './tools/agenda'
import { Apps } from './tools/apps'
import { deviceTools } from './tools/device'
import { fileTools } from './tools/files'
import { ToolContext, ToolRegistry } from './tools/tool'
import { webTools } from './tools/web'
import { Voice } from './voice'

const APP_ID = 'app.jarvis.windows'
app.setAppUserModelId(APP_ID)
// « --quit » : l'installateur ferme ainsi proprement la version en cours d'utilisation.
if (!app.requestSingleInstanceLock() || process.argv.includes('--quit')) app.exit()

const resources = app.isPackaged ? process.resourcesPath : join(__dirname, '..')
const icon = join(__dirname, 'icon.png')

void app.whenReady().then(() => {
  const store = new Store()
  const secrets = new Secrets()
  const helper = new Helper(join(resources, 'bin', 'jarvis-helper.exe'))
  const apps = new Apps(helper)
  const discord = new DiscordApi(secrets), gateway = new DiscordGateway(secrets)
  const voice = new Voice(store, secrets, join(resources, 'models'))
  let quitting = false
  let shortcutOk = true
  let main: BrowserWindow | null = null
  let panel: BrowserWindow | null = null
  let tray: Tray | null = null

  const scheduler = new Scheduler(store, (s, late) => {
    engine.ring(s, late)
    const n = new Notification({ title: s.kind === 'TIMER' ? 'Minuteur terminé' : 'Rappel', body: late ? `${s.label} (pendant votre absence)` : s.label, silent: true, icon })
    n.on('click', () => engine.silenceRing())
    n.show()
  })
  /** Retire le bandeau de l'écran le temps d'une capture. */
  const hidePanel = async <T>(f: () => Promise<T>): Promise<T> => {
    const was = panel?.isVisible()
    panel?.setOpacity(0)
    await new Promise(r => setTimeout(r, 120))
    try { return await f() } finally { if (was) panel?.setOpacity(1) }
  }
  const tools = new ToolRegistry(store, secrets, [...deviceTools(helper, apps, hidePanel), ...fileTools, ...webTools(secrets), ...agendaTools(store, scheduler), ...discordTools(discord, gateway, store)])
  const brain = new Brain(store, secrets, tools)
  const engine: Engine = new Engine(store, voice, brain, tools, scheduler, helper, apps)
  engine.foreground = () => !!main?.isFocused()

  // --- Autorisations : seul le micro, et seulement pour nos propres pages ---------------

  const ours = (url: string) => url.startsWith('file://')
  session.defaultSession.setPermissionRequestHandler((wc, permission, ok) => ok(permission === 'media' && ours(wc.getURL())))
  session.defaultSession.setPermissionCheckHandler((wc, permission) => permission === 'media' && ours(wc?.getURL() ?? ''))
  app.on('web-contents-created', (_e, wc) => {
    wc.setWindowOpenHandler(() => ({ action: 'deny' }))
    wc.on('will-navigate', e => e.preventDefault())
  })

  // --- Fenêtres --------------------------------------------------------------------------

  const prefs = { preload: join(__dirname, 'preload.js'), sandbox: true, contextIsolation: true, nodeIntegration: false }
  const showMain = () => {
    if (!main) {
      main = new BrowserWindow({
        width: 1180, height: 780, minWidth: 860, minHeight: 600, show: false, backgroundColor: '#02050a', icon, title: 'J.A.R.V.I.S', autoHideMenuBar: true,
        titleBarStyle: 'hidden', titleBarOverlay: { color: '#02050a', symbolColor: '#8db2c6', height: 36 }, webPreferences: prefs,
      })
      main.removeMenu()
      void main.loadFile(join(__dirname, 'index.html'))
      main.once('ready-to-show', () => main?.show())
      main.on('close', e => { if (!quitting) { e.preventDefault(); main?.hide(); engine.tuning = false; firstHide() } })
      main.on('focus', updatePanel)
      main.on('blur', updatePanel)
      main.on('hide', updatePanel)
    } else { if (main.isMinimized()) main.restore(); main.show(); main.focus() }
  }
  const firstHide = () => {
    if (store.data.introduced) return
    store.data.introduced = true
    store.changed()
    new Notification({ title: 'JARVIS reste à l\'écoute', body: 'Dites « Jarvis » à tout moment. Pour l\'arrêter : clic droit sur son icône, près de l\'heure.', icon, silent: true }).show()
  }
  const createPanel = () => {
    panel = new BrowserWindow({
      width: 820, height: 300, show: false, frame: false, transparent: true, resizable: false, movable: false, focusable: false, skipTaskbar: true, hasShadow: false, alwaysOnTop: true, fullscreenable: false, title: 'J.A.R.V.I.S',
      webPreferences: prefs,
    })
    panel.setAlwaysOnTop(true, 'screen-saver')
    panel.setIgnoreMouseEvents(true)
    void panel.loadFile(join(__dirname, 'index.html'), { hash: 'bandeau' })
  }

  let hideTimer: NodeJS.Timeout | undefined
  let interactive = false
  function updatePanel() {
    if (!panel) return
    const s = engine.state
    const busy = (s.phase !== 'IDLE' || !!s.ringing) && !engine.foreground() && (store.settings.overlay || s.phase === 'CONFIRMING' || !!s.ringing)
    // Le bandeau laisse passer la souris vers le jeu, sauf quand il attend une réponse.
    const wanted = s.phase === 'CONFIRMING' || !!s.ringing
    if (wanted !== interactive) { interactive = wanted; panel.setIgnoreMouseEvents(!wanted) }
    if (busy) {
      clearTimeout(hideTimer)
      hideTimer = undefined
      if (!panel.isVisible()) {
        const a = screen.getDisplayNearestPoint(screen.getCursorScreenPoint()).workArea
        const w = Math.min(820, a.width), h = Math.min(300, a.height)
        panel.setBounds({ x: Math.round(a.x + (a.width - w) / 2), y: a.y + a.height - h, width: w, height: h })
        panel.setOpacity(1)
        panel.showInactive()
        panel.moveTop()
      }
      panel.webContents.send('panel', true)
    } else if (panel.isVisible() && !hideTimer) {
      // La fin de la réponse reste lisible un instant.
      const stay = engine.foreground() ? 0 : s.error ? 6000 : s.reply ? 2500 : 300
      hideTimer = setTimeout(() => { panel?.webContents.send('panel', false); hideTimer = setTimeout(() => { hideTimer = undefined; panel?.hide() }, 220) }, stay)
    }
  }

  // --- Interface ---------------------------------------------------------------------------

  const snapshot = (): Snapshot & { devices: typeof voice.devices; micLabel: string; model: string; neuralInstalled: boolean } => ({
    settings: store.settings, secrets: secrets.names(), providers: PROVIDERS, version: app.getVersion(), shortcutOk,
    memories: store.data.memories, conversations: store.data.conversations, messages: store.messagesOf(engine.state.conversationId), tasks: store.data.tasks, schedules: scheduler.list(), actions: store.data.actions.slice(-300),
    devices: voice.devices, micLabel: voice.micLabel, model: brain.model(), neuralInstalled: voice.neuralInstalled(),
  })
  const both = (channel: string, data: unknown) => { for (const w of [main, panel]) if (w && !w.isDestroyed()) w.webContents.send(channel, data) }
  let dataTimer: NodeJS.Timeout | undefined
  const pushData = () => { dataTimer ??= setTimeout(() => { dataTimer = undefined; if (main && !main.isDestroyed()) main.webContents.send('data', snapshot()) }, 60) }
  let conversation = engine.state.conversationId
  engine.onState = () => {
    both('state', engine.state)
    if (engine.state.conversationId !== conversation) { conversation = engine.state.conversationId; pushData() }
    updatePanel()
    updateTray()
  }
  store.onChange = pushData
  voice.onLevel = (mic, out) => { if (panel?.isVisible()) panel.webContents.send('level', [mic, out]); if (main?.isVisible()) main.webContents.send('level', [mic, out]) }
  const status = voice.onStatus
  voice.onStatus = () => { status(); pushData() }

  const applySettings = (before: Settings) => {
    const s = store.settings
    if (s.micId !== before.micId) voice.refreshMic()
    if (s.shortcut !== before.shortcut) registerShortcut()
    if (s.autoStart !== before.autoStart) autoStart()
    if (s.historyDays !== before.historyDays) store.purge()
    engine.refreshWake()
  }
  const registerShortcut = () => {
    globalShortcut.unregisterAll()
    try { shortcutOk = !store.settings.shortcut || globalShortcut.register(store.settings.shortcut, () => engine.toggle()) } catch { shortcutOk = false }
  }
  const autoStart = () => { if (app.isPackaged) app.setLoginItemSettings({ name: 'JARVIS', openAtLogin: store.settings.autoStart, args: ['--hidden'] }) }

  const isStr = (v: unknown, max = 20_000): v is string => typeof v === 'string' && v.length <= max
  const LINKS = ['https://', 'ms-settings:']
  const handlers: Record<string, (...a: any[]) => unknown> = {
    state: () => engine.state,
    data: () => snapshot(),
    toggle: () => engine.toggle(),
    converse: () => engine.converse(),
    stop: () => engine.stop(),
    silence: () => { engine.silenceRing() },
    confirm: yes => engine.answer(yes === true),
    send: text => { if (isStr(text) && text.trim()) engine.send(text.trim()) },
    preview: () => engine.preview('Bonjour. Je suis Jarvis, à votre service. Que puis-je faire pour vous ?'),
    tuning: on => { engine.tuning = on === true },
    openConversation: id => { engine.openConversation(typeof id === 'number' ? id : null); pushData() },
    newConversation: () => engine.newConversation(),
    deleteConversation: id => {
      store.data.conversations = store.data.conversations.filter(c => c.id !== id)
      store.data.messages = store.data.messages.filter(m => m.conversationId !== id)
      if (engine.state.conversationId === id) engine.openConversation(null)
      store.changed()
    },
    clearHistory: () => { store.data.conversations = []; store.data.messages = []; store.data.actions = []; engine.openConversation(null); store.changed() },
    settings: (patch: Partial<Settings>) => {
      if (!patch || typeof patch !== 'object') return
      const before = { ...store.settings }
      for (const [k, v] of Object.entries(patch)) if (k in DEFAULTS && typeof v === typeof DEFAULTS[k as keyof Settings]) (store.settings as any)[k] = v
      const s = store.settings
      if (!isValidPhrase(s.wakePhrase)) s.wakePhrase = before.wakePhrase
      if (!/^\d{0,25}$/.test(s.discordUserId)) s.discordUserId = before.discordUserId
      applySettings(before)
      store.changed()
    },
    secret: (name, value) => {
      if (!SECRET_NAMES.includes(name) || !isStr(value, 500)) throw new Error('Clé invalide.')
      const clean = value.trim()
      if (/[^\x21-\x7e]/.test(clean)) throw new Error('Cette clé contient un caractère interdit : recopiez-la sans espace.')
      secrets.set(name, clean)
      if (name === 'discord') { discord.forget(); gateway.stop() }
      pushData()
    },
    models: () => brain.models(),
    testAi: () => brain.test(),
    testDiscord: async () => { const me = await discord.me(); const g = await discord.guilds(); return `Connecté en tant que ${me.username}. Serveurs : ${g.map(x => x.name).join(', ') || 'aucun, invitez le bot'}.` },
    inviteDiscord: async () => { const me = await discord.me(); await shell.openExternal(`https://discord.com/oauth2/authorize?client_id=${me.id}&scope=bot&permissions=17894400`) },
    elevenVoices: () => voice.elevenVoices(),
    tool: async (name, args) => { if (!isStr(name, 60)) return; return tools.run(name, args ?? {}, new ToolContext(false, true, '', async () => true, () => {})) },
    addTask: title => { if (isStr(title, 300) && title.trim()) { store.data.tasks.push({ id: store.id(), title: title.trim(), dueAt: null, done: false }); store.changed() } },
    toggleTask: id => { const t = store.data.tasks.find(x => x.id === id); if (t) { t.done = !t.done; store.changed() } },
    deleteTask: id => { store.data.tasks = store.data.tasks.filter(t => t.id !== id); store.changed() },
    cancelSchedule: id => { scheduler.cancel(id) },
    saveMemory: (id, category, content) => {
      if (!isStr(content, 2000) || !content.trim() || !isStr(category, 20)) return
      const m = store.data.memories.find(x => x.id === id)
      if (m) Object.assign(m, { category, content: content.trim(), updatedAt: Date.now() }); else store.data.memories.push({ id: store.id(), category, content: content.trim(), updatedAt: Date.now() })
      store.changed()
    },
    deleteMemory: id => { store.data.memories = store.data.memories.filter(m => m.id !== id); store.changed() },
    clearMemories: () => { store.data.memories = []; store.changed() },
    openLink: async url => { if (isStr(url, 300) && LINKS.some(l => url.startsWith(l))) await shell.openExternal(url) },
    quit: () => app.quit(),
  }
  ipcMain.handle('call', async (e, name: string, args: unknown[]) => {
    if (e.sender !== main?.webContents && e.sender !== panel?.webContents) return { error: 'Refusé.' }
    if (!Object.hasOwn(handlers, name)) return { error: 'Commande inconnue.' }
    try { return { value: await handlers[name](...args) } } catch (err) { return { error: (err as Error).message || 'Une erreur est survenue.' } }
  })

  // --- Icône près de l'heure -------------------------------------------------------------------

  let trayKey = ''
  function updateTray() {
    const s = engine.state
    const label = s.micProblem ?? (!s.voiceReady ? s.voiceNotice ?? 'Démarrage…' : s.wakeActive ? `À l'écoute de « ${store.settings.wakePhrase} »` : 'Écoute permanente coupée')
    const key = `${label}|${store.settings.wakeEnabled}`
    if (!tray || key === trayKey) return
    trayKey = key
    tray.setToolTip(`JARVIS\n${label}`.slice(0, 120))
    tray.setContextMenu(Menu.buildFromTemplate([
      { label, enabled: false }, { type: 'separator' },
      { label: 'Ouvrir JARVIS', click: showMain },
      { label: 'Parler maintenant', click: () => engine.toggle() },
      { label: 'Écoute permanente', type: 'checkbox', checked: store.settings.wakeEnabled, click: i => handlers.settings({ wakeEnabled: i.checked }) },
      { type: 'separator' }, { label: 'Quitter JARVIS', click: () => app.quit() },
    ]))
  }

  // --- Démarrage ------------------------------------------------------------------------------------

  app.on('second-instance', (_e, argv) => { if (argv.includes('--quit')) app.quit(); else if (!argv.includes('--hidden')) showMain() })
  app.on('window-all-closed', () => { /* JARVIS reste près de l'heure */ })
  app.on('before-quit', () => { quitting = true })
  app.on('will-quit', () => { globalShortcut.unregisterAll(); gateway.stop(); voice.stop(); helper.stop(); store.flush() })
  powerMonitor.on('resume', () => { scheduler.tick(); voice.refreshMic() })
  powerMonitor.on('shutdown', () => store.flush())

  if (app.isPackaged && process.platform === 'win32') {
    // Les notifications Windows n'apparaissent que si le raccourci du menu Démarrer porte cet identifiant.
    const link = join(app.getPath('appData'), 'Microsoft', 'Windows', 'Start Menu', 'Programs', 'JARVIS.lnk')
    shell.writeShortcutLink(link, 'create', { target: process.execPath, cwd: join(process.execPath, '..'), description: 'Assistant vocal', icon: process.execPath, iconIndex: 0, appUserModelId: APP_ID })
  }
  tray = new Tray(nativeImage.createFromPath(icon).resize({ width: 32, height: 32, quality: 'best' }))
  tray.on('click', showMain)
  updateTray()
  registerShortcut()
  // Seulement si l'entrée manque : un blocage choisi dans le Gestionnaire des tâches est respecté.
  if (store.settings.autoStart && !app.getLoginItemSettings({ args: ['--hidden'] }).openAtLogin) autoStart()
  createPanel()
  voice.open()
  scheduler.tick()
  void apps.list().catch(e => console.error('Applications :', (e as Error).message))
  engine.refreshWake()
  if (!process.argv.includes('--hidden')) showMain()
})
