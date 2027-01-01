import { contextBridge, ipcRenderer } from 'electron'
const EVENTS = ['state', 'data', 'level', 'panel']
contextBridge.exposeInMainWorld('jarvis', {
  call: async (name: string, ...args: unknown[]) => {
    const r = await ipcRenderer.invoke('call', name, args)
    if (r.error) throw new Error(r.error)
    return r.value
  },
  on: (event: string, cb: (data: unknown) => void) => {
    if (!EVENTS.includes(event)) return () => {}
    const f = (_e: unknown, d: unknown) => cb(d)
    ipcRenderer.on(event, f)
    return () => { ipcRenderer.removeListener(event, f) }
  },
})
