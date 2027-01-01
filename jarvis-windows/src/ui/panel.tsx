import { useEffect, useState } from 'react'
import { act, onPanel, phaseText, useEngine } from './api'
import { Waves } from './canvas'

/** Bandeau du bas de l'écran, par-dessus les autres applications. */
export function Panel() {
  const s = useEngine()
  const [shown, setShown] = useState(false)
  const [alive, setAlive] = useState(false)
  useEffect(() => onPanel(setShown), [])
  // Les ondes ne sont calculées que lorsqu'elles sont visibles.
  useEffect(() => { if (shown) return setAlive(true); const t = setTimeout(() => setAlive(false), 200); return () => clearTimeout(t) }, [shown])
  if (!s) return null
  const body = s.error ?? (s.phase === 'LISTENING' ? s.heard : s.phase === 'CONFIRMING' ? s.confirm : s.reply || s.heard) ?? ''
  const dim = s.phase === 'THINKING' && !s.reply
  return (
    <div className={`panel ${shown ? 'on' : ''}`}>
      <div className="panel-fade" />
      {alive && <Waves phase={s.phase} />}
      <h1 className={s.phase.toLowerCase()}>{s.error ? 'Un problème est survenu' : s.phase === 'IDLE' && !s.ringing ? 'J.A.R.V.I.S' : phaseText(s)}</h1>
      {/* Une longue dictée défile : on garde toujours les derniers mots à l'écran. */}
      {body && <p className={dim ? 'dim' : ''}>{s.phase === 'LISTENING' && body.length > 170 ? `…${body.slice(-170).replace(/^\S*\s/, '')}` : body.length > 330 ? `${body.slice(0, 330)}…` : body}</p>}
      {s.phase === 'CONFIRMING' && <div className="row"><button onClick={act('confirm', false)}>Annuler</button><button className="primary" onClick={act('confirm', true)}>Confirmer</button></div>}
      {s.ringing && s.phase !== 'CONFIRMING' && <div className="row"><button className="primary" onClick={act('silence')}>Arrêter</button></div>}
    </div>
  )
}
