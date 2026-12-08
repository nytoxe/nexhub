import { useEffect, useState } from 'react'
import { Game, GameProfile } from '../types'
import { api, field, fmtMin, Notice } from '../Ui'

const PRESETS: Record<GameProfile['kind'], { label: string; plan: GameProfile['powerPlan']; desc: string }> = {
  performance: { label: 'Performance', plan: 'high', desc: 'Plan d\'alimentation Hautes performances' },
  balanced: { label: 'Équilibré', plan: 'balanced', desc: 'Plan d\'alimentation Équilibré' },
  quality: { label: 'Qualité', plan: 'unchanged', desc: 'Aucun changement système (vos réglages en jeu priment)' },
  silent: { label: 'Silencieux', plan: 'saver', desc: 'Plan Économie d\'énergie (ventilateurs plus discrets)' },
  custom: { label: 'Personnalisé', plan: 'unchanged', desc: 'Vous choisissez le plan et les applications' }
}
export default function Profiles({ games, notify }: { games: Game[]; notify: (m: string) => void }) {
  const [profiles, setProfiles] = useState<GameProfile[]>([]); const [sessions, setSessions] = useState<any[]>([])
  const [gid, setGid] = useState<string>(''); const [draft, setDraft] = useState<GameProfile | null>(null)
  const [running, setRunning] = useState<any[]>([]); const [manual, setManual] = useState(''); const [confirm, setConfirm] = useState(false)
  const load = async () => { const r = await api('prof:list'); setProfiles(r.profiles); setSessions(r.sessions) }
  useEffect(() => { load(); return window.nexhub.on('game:ended', load) }, [])
  useEffect(() => { if (!gid) return setDraft(null); setDraft(profiles.find(p => p.gameId === gid) ?? { gameId: gid, kind: 'balanced', powerPlan: 'balanced', closeApps: [] }); setConfirm(false) }, [gid, profiles])
  const loadRunning = async () => setRunning((await api('sys:processes')).filter((p: any) => p.kind !== 'protected').slice(0, 25))
  const save = async () => { const r = await api('prof:save', draft); notify(r.ok ? 'Profil enregistré' : r.error); load() }
  const test = async () => { const r = await api('prof:apply', gid, true); setConfirm(false); notify(r.ok ? r.results.map((x: any) => `${x.ok ? '✓' : '✗'} ${x.label}`).join(' · ') || 'Rien à appliquer' : r.error) }
  const toggleApp = (n: string) => draft && setDraft({ ...draft, kind: 'custom', closeApps: draft.closeApps.includes(n) ? draft.closeApps.filter(x => x !== n) : [...draft.closeApps, n] })
  return (
    <div className="space-y-5">
      <h1 className="text-2xl font-black">Game Profiles</h1>
      <Notice>Un profil ne modifie que 2 choses réelles : le plan d'alimentation Windows (restauré automatiquement à la fin du jeu) et les applications à fermer (avec votre confirmation, fermeture normale). Rien d'autre n'est promis.</Notice>
      <div className="grid md:grid-cols-3 gap-4">
        <div className="glass p-3 max-h-96 overflow-y-auto">{games.length === 0 && <p className="text-sm text-zinc-500 p-2">Ajoutez des jeux dans My Games.</p>}
          {games.map(g => <button key={g.id} onClick={() => setGid(g.id)} className={`w-full text-left px-3 py-2 rounded-xl text-sm ${gid === g.id ? 'bg-volt/20' : 'hover:bg-white/5'}`}>{g.name}{profiles.some(p => p.gameId === g.id) && <span className="text-neon text-xs"> ● {PRESETS[profiles.find(p => p.gameId === g.id)!.kind].label}</span>}</button>)}</div>
        <div className="glass p-5 md:col-span-2 space-y-4">
          {!draft ? <p className="text-zinc-500 text-sm">Choisissez un jeu.</p> : <>
            <div className="flex flex-wrap gap-2">{(Object.keys(PRESETS) as GameProfile['kind'][]).map(k => <button key={k} className={`btn ${draft.kind === k ? 'btn-primary' : 'btn-ghost'}`} onClick={() => setDraft({ ...draft, kind: k, powerPlan: k === 'custom' ? draft.powerPlan : PRESETS[k].plan })}>{PRESETS[k].label}</button>)}</div>
            <p className="text-xs text-zinc-500">{PRESETS[draft.kind].desc}</p>
            <label className="text-xs text-zinc-400">Plan d'alimentation<select className={field} value={draft.powerPlan} onChange={e => setDraft({ ...draft, kind: 'custom', powerPlan: e.target.value as GameProfile['powerPlan'] })}><option value="unchanged">Ne pas changer</option><option value="balanced">Équilibré</option><option value="high">Hautes performances</option><option value="saver">Économie d'énergie</option></select></label>
            <div><div className="flex justify-between items-center mb-1"><span className="text-xs text-zinc-400">Applications à fermer au lancement du jeu</span><button className="btn btn-ghost" onClick={loadRunning}>Lister les apps en cours</button></div>
              <div className="flex flex-wrap gap-2">{[...new Set([...draft.closeApps, ...running.map(r => r.name)])].map(n => <label key={n} className="text-xs bg-white/5 rounded-lg px-2 py-1 flex gap-1"><input type="checkbox" checked={draft.closeApps.includes(n)} onChange={() => toggleApp(n)} />{n}</label>)}</div>
              <div className="flex gap-2 mt-2"><input className={field} placeholder="Ajouter un nom de processus (ex. discord)" value={manual} onChange={e => setManual(e.target.value)} /><button className="btn btn-ghost" onClick={() => { if (manual.trim()) { toggleApp(manual.trim()); setManual('') } }}>Ajouter</button></div>
              <p className="text-xs text-zinc-500 mt-1">Les processus système, antivirus, launchers et anti-triche sont refusés automatiquement.</p></div>
            <div className="flex gap-2 flex-wrap"><button className="btn btn-primary" onClick={save}>Enregistrer</button>
              {profiles.some(p => p.gameId === gid) && <><button className="btn btn-ghost" onClick={() => setConfirm(true)}>Appliquer maintenant</button><button className="btn btn-ghost" onClick={async () => { await api('prof:revert'); notify('Plan d\'alimentation restauré') }}>Restaurer le plan</button><button className="btn btn-ghost" onClick={async () => { await api('prof:delete', gid); setGid(''); load() }}>Supprimer</button></>}</div>
            {confirm && <div className="ring-1 ring-amber-400/50 rounded-xl p-3 text-sm">Appliquer le profil{draft.closeApps.length ? ` et fermer : ${draft.closeApps.join(', ')}` : ''} ?<div className="flex gap-2 mt-2"><button className="btn btn-primary" onClick={test}>Confirmer</button><button className="btn btn-ghost" onClick={() => setConfirm(false)}>Annuler</button></div></div>}</>}
        </div>
      </div>
      <div className="glass p-5"><h3 className="font-bold mb-2">Rapports de sessions</h3>
        {sessions.length === 0 && <p className="text-sm text-zinc-500">Aucune session mesurée. Lancez un jeu depuis NexHub avec « détection automatique » activée dans Paramètres › Gaming.</p>}
        {sessions.slice(0, 15).map(r => <div key={r.id} className="border-t border-white/5 py-2 text-sm"><b>{r.name}</b> · {new Date(r.start).toLocaleString()} · {fmtMin(r.minutes)}
          <div className="text-xs text-zinc-400">CPU moy. {r.avgCpu}% (max {r.maxCpu}%) · RAM moy. {r.avgRamPct}% (max {r.maxRamPct}%) · GPU max {r.maxGpu ?? 'n/d'}{r.maxGpu !== null ? '%' : ''} · Temp GPU max {r.maxGpuTemp ?? 'n/d'}{r.maxGpuTemp !== null ? ' °C' : ''}</div></div>)}</div>
    </div>)
}
