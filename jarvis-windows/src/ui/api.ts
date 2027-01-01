import { useEffect, useState } from 'react'
import type { EngineState, Snapshot } from '../shared/types'

export type Data = Snapshot & { devices: { id: string; label: string }[]; micLabel: string; model: string; neuralInstalled: boolean }
const bridge = (window as any).jarvis as { call(n: string, ...a: unknown[]): Promise<any>; on(e: string, cb: (d: any) => void): () => void }
export const call = (name: string, ...args: unknown[]): Promise<any> => bridge.call(name, ...args)
/** Action dont l'échec éventuel se voit dans l'état de JARVIS. */
export const act = (name: string, ...args: unknown[]) => () => { void call(name, ...args).catch(e => console.error(e)) }

/** Volume du micro et de la voix, lu par les animations sans redessiner l'écran. */
export const level = { mic: 0, voice: 0 }
bridge.on('level', ([m, v]) => { level.mic = m; level.voice = v })

function useChannel<T>(name: string): T | null {
  const [v, set] = useState<T | null>(null)
  useEffect(() => { let fresh = false; const off = bridge.on(name, d => { fresh = true; set(d) }); void call(name).then(d => { if (!fresh) set(d) }); return off }, [name])
  return v
}
export const useEngine = () => useChannel<EngineState>('state')
export const useData = () => useChannel<Data>('data')
export const onPanel = (cb: (v: boolean) => void) => bridge.on('panel', cb)

export function phaseText(s: EngineState, d?: Data | null): string {
  if (s.ringing) return s.ringing
  switch (s.phase) {
    case 'LISTENING': return 'Je vous écoute'
    case 'THINKING': return s.activity ?? 'Je réfléchis'
    case 'SPEAKING': return 'JARVIS'
    case 'CONFIRMING': return 'Votre accord'
    default: return s.micProblem ?? (!s.voiceReady ? s.voiceNotice ?? 'Démarrage des moteurs vocaux…' : d && s.wakeActive ? `Dites « ${d.settings.wakePhrase} »` : 'Écoute permanente coupée')
  }
}
