import { useEffect, useState } from 'react'
import { Game } from '../types'
import { api, Bar, fmtMin, Notice } from '../Ui'
export default function Stats({ games }: { games: Game[] }) {
  const [sessions, setSessions] = useState<any[]>([]); useEffect(() => { api('prof:list').then(r => setSessions(r.sessions)) }, [])
  const top = [...games].filter(g => g.playTimeMin > 0).sort((a, b) => b.playTimeMin - a.playTimeMin).slice(0, 10)
  const total = games.reduce((t, g) => t + g.playTimeMin, 0)
  return (<div className="space-y-4"><h1 className="text-2xl font-black">Statistiques</h1>
    <Notice>Données réelles uniquement : temps mesuré par NexHub (détection des jeux en cours). Les succès et statistiques propres aux plateformes ne sont pas disponibles.</Notice>
    <div className="grid sm:grid-cols-3 gap-3"><div className="glass p-4">Jeux<div className="text-2xl font-black">{games.length}</div></div><div className="glass p-4">Temps total mesuré<div className="text-2xl font-black">{fmtMin(total)}</div></div><div className="glass p-4">Sessions<div className="text-2xl font-black">{sessions.length}</div></div></div>
    <div className="glass p-5"><h3 className="font-bold mb-2">Jeux les plus joués</h3>{top.length === 0 && <p className="text-sm text-zinc-500">Pas encore de temps de jeu mesuré.</p>}
      {top.map(g => <div key={g.id} className="text-sm mb-2">{g.name} — {fmtMin(g.playTimeMin)}<Bar value={g.playTimeMin} max={top[0].playTimeMin} color="bg-volt" /></div>)}</div>
    <div className="glass p-5"><h3 className="font-bold mb-2">Activité récente</h3>{sessions.slice(0, 8).map(r => <div key={r.id} className="text-sm border-t border-white/5 py-1">{r.name} · {new Date(r.start).toLocaleDateString()} · {fmtMin(r.minutes)}</div>)}{sessions.length === 0 && <p className="text-sm text-zinc-500">Aucune session.</p>}</div></div>)
}
