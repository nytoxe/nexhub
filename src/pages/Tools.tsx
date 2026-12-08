import { useEffect, useState } from 'react'
import { api, Bar, field, fmtBytes, Notice, Toggle } from '../Ui'

const TABS = ['Démarrage', 'Fichiers temporaires', 'Stockage', 'Applications', 'Pilotes', 'Réseau'] as const
export default function Tools({ notify }: { notify: (m: string) => void }) {
  const [tab, setTab] = useState<typeof TABS[number]>('Démarrage')
  return (<div className="space-y-4">
    <h1 className="text-2xl font-black">Outils PC</h1>
    <div className="flex flex-wrap gap-2">{TABS.map(t => <button key={t} onClick={() => setTab(t)} className={`btn ${tab === t ? 'btn-primary' : 'btn-ghost'}`}>{t}</button>)}</div>
    <div className="glass p-5">{tab === 'Démarrage' ? <Startup notify={notify} /> : tab === 'Fichiers temporaires' ? <Temp notify={notify} /> : tab === 'Stockage' ? <Storage /> : tab === 'Applications' ? <Apps /> : tab === 'Pilotes' ? <Drivers /> : <Network />}</div>
  </div>)
}
function Startup({ notify }: { notify: (m: string) => void }) {
  const [rows, setRows] = useState<any[] | null>(null)
  const load = () => api('sys:startup').then(setRows); useEffect(() => { load() }, [])
  if (!rows) return <p className="text-zinc-500">Lecture du registre…</p>
  return (<div><Notice>Seules les entrées de l'utilisateur courant sont modifiables (réversible). Les entrées « machine » sont en lecture seule.</Notice>
    {rows.length === 0 && <p className="text-sm text-zinc-500 mt-3">Aucun programme de démarrage trouvé (ou Windows requis).</p>}
    {rows.map(r => <div key={r.scope + r.name} className="border-t border-white/5 mt-2">
      {r.canToggle ? <Toggle on={!r.disabled} label={r.name} hint={r.command.slice(0, 90)} onChange={async v => { const x = await api('sys:startupSet', r.scope, r.name, v); notify(x.ok ? x.detail : x.error ?? x.detail); load() }} />
        : <div className="py-2 text-sm">{r.name} <span className="text-xs text-zinc-500">(machine — lecture seule, {r.disabled ? 'désactivé' : 'actif'})</span></div>}</div>)}</div>)
}
function Temp({ notify }: { notify: (m: string) => void }) {
  const [t, setT] = useState<any>(null); const [c, setC] = useState(false); const [busy, setBusy] = useState(false)
  const scan = async () => { setT(null); setT(await api('sys:tempInfo')) }; useEffect(() => { scan() }, [])
  return (<div className="space-y-3"><p className="text-sm text-zinc-400">Dossier Temp de l'utilisateur uniquement, fichiers de plus d'1 heure. Aucun fichier système n'est touché.</p>
    {t ? <p className="text-lg"><b>{fmtBytes(t.bytes)}</b> nettoyables ({t.files} fichiers)</p> : <p className="text-zinc-500">Analyse…</p>}
    {!c ? <button className="btn btn-primary" disabled={!t || !t.files} onClick={() => setC(true)}>Nettoyer…</button>
      : <div className="flex gap-2 items-center"><span className="text-sm">Supprimer définitivement ces fichiers temporaires ?</span><button className="btn btn-primary" disabled={busy} onClick={async () => { setBusy(true); const r = await api('sys:cleanTemp'); setBusy(false); setC(false); notify(`${fmtBytes(r.freed ?? 0)} libérés`); scan() }}>Confirmer</button><button className="btn btn-ghost" onClick={() => setC(false)}>Annuler</button></div>}</div>)
}
function Storage() {
  const [s, setS] = useState<any[] | null>(null); const [i, setI] = useState<any>(null)
  useEffect(() => { api('sys:storage').then(setS); api('sys:info').then(setI) }, [])
  if (!s) return <p className="text-zinc-500">Analyse des dossiers (jusqu'à quelques secondes)…</p>
  const max = Math.max(1, ...s.map(x => x.bytes))
  return (<div className="space-y-3">{i?.disks.map((d: any) => <div key={d.drive} className="text-sm">{d.drive} — {fmtBytes(d.free)} libres sur {fmtBytes(d.size)}<Bar value={d.size - d.free} max={d.size} color={d.free / d.size < 0.1 ? 'bg-rose-400' : 'bg-neon'} /></div>)}
    <h3 className="font-semibold text-sm pt-2">Dossiers utilisateur</h3>
    {s.map(x => <div key={x.label} className="text-sm">{x.label} : {fmtBytes(x.bytes)}{x.partial ? ' (partiel)' : ''}<Bar value={x.bytes} max={max} color="bg-volt" /></div>)}
    <p className="text-xs text-zinc-500">Astuce : videz Téléchargements et Vidéos pour libérer le plus d'espace.</p></div>)
}
function Apps() {
  const [a, setA] = useState<any[] | null>(null); const [q, setQ] = useState('')
  useEffect(() => { api('sys:apps').then(setA) }, [])
  if (!a) return <p className="text-zinc-500">Lecture des applications installées…</p>
  return (<div className="space-y-3"><div className="flex gap-2"><input className={field} placeholder="Filtrer…" value={q} onChange={e => setQ(e.target.value)} /><button className="btn btn-ghost whitespace-nowrap" onClick={() => api('sys:openLink', 'ms-settings:appsfeatures')}>Désinstaller (Paramètres Windows)</button></div>
    <p className="text-xs text-zinc-500">{a.length} applications. La désinstallation se fait dans Windows : NexHub ne désinstalle rien lui-même.</p>
    <div className="max-h-96 overflow-y-auto text-sm">{a.filter(x => x.name.toLowerCase().includes(q.toLowerCase())).map(x => <div key={x.name} className="flex justify-between border-t border-white/5 py-1"><span>{x.name} <span className="text-xs text-zinc-500">{x.version}</span></span><span className="text-xs text-zinc-500">{x.sizeKB ? fmtBytes(x.sizeKB * 1024) : ''}</span></div>)}</div></div>)
}
function Drivers() {
  const [d, setD] = useState<any[] | null>(null); useEffect(() => { api('sys:drivers').then(setD) }, [])
  if (!d) return <p className="text-zinc-500">Lecture…</p>
  return (<div className="space-y-3">{d.length === 0 && <p className="text-sm text-zinc-500">Aucune carte graphique détectée (Windows requis).</p>}
    {d.map(g => <div key={g.name} className="bg-white/5 rounded-xl p-4 text-sm"><b>{g.name}</b><br />Pilote {g.driver ?? 'inconnu'} — {g.driverDate ?? 'date inconnue'}
      {g.url && <div className="mt-2"><button className="btn btn-ghost" onClick={() => api('sys:openLink', g.url)}>Page de téléchargement {g.vendor}</button></div>}</div>)}
    <p className="text-xs text-zinc-500">NexHub n'installe aucun pilote : comparez la version avec celle du site du fabricant.</p></div>)
}
function Network() {
  const [r, setR] = useState<any>(null); const [busy, setBusy] = useState(false)
  return (<div className="space-y-3"><button className="btn btn-primary" disabled={busy} onClick={async () => { setBusy(true); setR(await api('sys:net')); setBusy(false) }}>{busy ? 'Test en cours…' : 'Lancer le diagnostic'}</button>
    {r && <div className="text-sm space-y-1"><Notice tone={r.online ? 'ok' : 'warn'}>{r.online ? 'Connexion internet OK' : 'Pas de réponse aux tests de ping'}</Notice>
      <p>Résolution DNS : {r.dnsMs !== null ? `${r.dnsMs} ms` : 'échec'}</p>
      {r.pings.map((p: any) => <p key={p.host}>{p.host} : {p.avgMs ?? 'n/d'} ms (min {p.minMs ?? '-'} / max {p.maxMs ?? '-'}) · perte {p.lossPct}%</p>)}</div>}</div>)
}
