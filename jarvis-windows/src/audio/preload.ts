import { contextBridge, ipcRenderer } from 'electron'
contextBridge.exposeInMainWorld('audioBridge', {
  send: (m: unknown) => ipcRenderer.send('audio', m),
  on: (cb: (m: unknown) => void) => { ipcRenderer.on('audio', (_e, m) => cb(m)) },
})
ipcRenderer.on('voice-port', e => window.postMessage('voice-port', '*', e.ports))
