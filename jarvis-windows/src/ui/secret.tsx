import { useState } from 'react'
import { call } from './api'

export function Secret({ name, saved, label }: { name: string; saved: boolean; label: string }) {
  const [v, setV] = useState('')
  const [error, setError] = useState('')
  const save = async (value: string) => { try { await call('secret', name, value); setV(''); setError('') } catch (e) { setError((e as Error).message) } }
  return (
    <div className="field">
      <span>{label}</span>
      {saved
        ? <div className="row"><p className="good">Enregistrée, chiffrée par Windows.</p><button onClick={() => void save('')}>Retirer</button></div>
        : <form className="row" onSubmit={e => { e.preventDefault(); if (v.trim()) void save(v) }}><input type="password" value={v} autoComplete="off" placeholder="Collez la clé ici" aria-label={label} onChange={e => setV(e.target.value)} /><button className="primary" disabled={!v.trim()}>Enregistrer</button></form>}
      {error && <p className="bad">{error}</p>}
    </div>
  )
}
