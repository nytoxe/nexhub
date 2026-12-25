import { contextBridge, ipcRenderer } from 'electron'
const inv = (c: string, ...a: unknown[]) => ipcRenderer.invoke(c, ...a)
// Liste blanche : l'interface ne peut appeler que ces canaux.
const CHANNELS = new Set(['sys:info', 'sys:sample', 'sys:processes', 'sys:startup', 'sys:startupSet', 'sys:services', 'sys:storage', 'sys:apps', 'sys:drivers', 'sys:net', 'sys:tempInfo', 'sys:cleanTemp', 'sys:openLink', 'app:admin',
  'boost:modes', 'boost:scan', 'boost:apply', 'boost:history', 'boost:restore', 'prof:list', 'prof:save', 'prof:delete', 'prof:apply', 'prof:revert', 'game:current',
  'acct:state', 'acct:signUp', 'acct:signIn', 'acct:signOut', 'acct:signOutAll', 'acct:recover', 'acct:password', 'acct:pseudo', 'me:get', 'me:set', 'me:public', 'me:export', 'me:resetLocal',
  'adv:cacheSize', 'adv:clearCache', 'adv:logs', 'adv:openLogs', 'adv:resetSettings', 'adv:sysinfo', 'adv:diag', 'adv:repair',
  'fg:state', 'fg:config', 'fg:windows', 'fg:start', 'fg:stop', 'fg:demo'])
const EVENTS = new Set(['scan:progress', 'game:active', 'game:ended', 'update:status', 'fg:status'])
contextBridge.exposeInMainWorld('nexhub', {
  listGames: () => inv('games:list'), scanGames: () => inv('games:scan'), addGame: () => inv('games:add'),
  launch: (id: string) => inv('games:launch', id), toggleFavorite: (id: string) => inv('games:toggleFavorite', id), removeGame: (id: string) => inv('games:remove', id),
  getVersion: () => inv('app:version'), checkUpdate: () => inv('update:check'), downloadUpdate: () => inv('update:download'), installUpdate: () => inv('update:install'),
  onUpdate: (cb: (s: unknown) => void) => { const h = (_e: unknown, s: unknown) => cb(s); ipcRenderer.on('update:status', h); return () => ipcRenderer.removeListener('update:status', h) },
  getSettings: () => inv('settings:get'), setSettings: (p: unknown) => inv('settings:set', p),
  invoke: (ch: string, ...a: unknown[]) => { if (!CHANNELS.has(ch)) throw new Error('canal non autorisé'); return inv(ch, ...a) },
  on: (ch: string, cb: (p: unknown) => void) => { if (!EVENTS.has(ch)) throw new Error('événement non autorisé'); const h = (_e: unknown, p: unknown) => cb(p); ipcRenderer.on(ch, h); return () => ipcRenderer.removeListener(ch, h) }
})
