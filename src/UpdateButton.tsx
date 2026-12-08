import { useEffect, useState } from 'react'
import { UpdateStatus } from './types'

export default function UpdateButton({ notify }: { notify: (m: string) => void }) {
  const [s, setS] = useState<UpdateStatus | null>(null)
  const [v, setV] = useState('')
  useEffect(() => {
    window.nexhub.getVersion().then(setV)
    return window.nexhub.onUpdate(st => {
      setS(st)
      if (st.state === 'available') notify(`Mise à jour ${st.version} disponible`)
      if (st.state === 'dev') notify('Mises à jour actives uniquement dans l\'app installée')
      if (st.state === 'none') notify('NexHub est à jour')
      if (st.state === 'error') notify(st.message ?? 'Erreur de mise à jour')
    })
  }, [])
  const st = s?.state
  if (st === 'available') return <button className="btn btn-primary animate-pulse" onClick={() => window.nexhub.downloadUpdate()}>⬇ Mettre à jour ({s!.version})</button>
  if (st === 'downloading') return <span className="text-xs text-neon">Téléchargement… {s!.percent}%</span>
  if (st === 'ready') return <button className="btn btn-primary" onClick={() => window.nexhub.installUpdate()}>↻ Redémarrer pour installer {s!.version}</button>
  return <button className="btn btn-ghost text-xs" onClick={() => window.nexhub.checkUpdate()}>{st === 'checking' ? 'Recherche…' : `v${v} · Chercher une mise à jour`}</button>
}
