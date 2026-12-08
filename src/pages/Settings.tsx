import { useEffect, useState } from 'react'
import { Settings as S } from '../types'
import { api, field, fmtBytes, Notice, Toggle } from '../Ui'

const TABS = ['Général', 'Apparence', 'Compte', 'Gaming', 'Performances', 'Avancé'] as const
const ACCENTS = ['#8b5cf6', '#ec4899', '#22c55e', '#f97316', '#3b82f6']
export default function Settings({ settings: s, setSettings, notify, go, rescan }: { settings: S; setSettings: (p: Partial<S>) => void; notify: (m: string) => void; go: (p: string) => void; rescan: () => void }) {
  const [tab, setTab] = useState<typeof TABS[number]>('Général')
  return (<div className="max-w-3xl space-y-4">
    <h1 className="text-2xl font-black">Paramètres</h1>
    <div className="flex flex-wrap gap-2">{TABS.map(t => <button key={t} onClick={() => setTab(t)} className={`btn ${tab === t ? 'btn-primary' : 'btn-ghost'}`}>{t}</button>)}</div>
    <div className="glass p-5">
      {tab === 'Général' && <>
        <label className="text-xs text-zinc-400">Langue<select className={field} value={s.language} onChange={e => setSettings({ language: e.target.value as S['language'] })}><option value="fr">Français</option><option value="en">English</option></select></label>
        <p className="text-xs text-zinc-500 mb-2">L'interface est actuellement en français uniquement : ce réglage est enregistré pour la traduction à venir.</p>
        <Toggle on={s.autoStart} label="Démarrer avec Windows" hint="Effectif uniquement dans l'application installée" onChange={v => setSettings({ autoStart: v })} />
        <Toggle on={s.minimizeToTray} label="Réduire dans la barre système à la fermeture" onChange={v => setSettings({ minimizeToTray: v })} />
        <Toggle on={s.notifications} label="Notifications dans l'application" onChange={v => setSettings({ notifications: v })} />
        <Toggle on={s.autoUpdate} label="Vérifier les mises à jour automatiquement" onChange={v => setSettings({ autoUpdate: v })} /></>}
      {tab === 'Apparence' && <>
        <label className="text-xs text-zinc-400">Thème<select className={field} value={s.theme} onChange={e => setSettings({ theme: e.target.value as S['theme'] })}><option value="dark">Sombre</option><option value="light">Clair (basique)</option></select></label>
        <div className="py-3"><span className="text-xs text-zinc-400">Couleur d'accentuation</span><div className="flex gap-2 mt-1">{ACCENTS.map(c => <button key={c} onClick={() => setSettings({ accent: c })} className={`w-8 h-8 rounded-full ${s.accent === c ? 'ring-2 ring-white' : ''}`} style={{ background: c }} />)}</div></div>
        <Toggle on={s.animations} label="Animations" onChange={v => setSettings({ animations: v })} />
        <Toggle on={s.transparency} label="Effets de transparence" onChange={v => setSettings({ transparency: v })} /></>}
      {tab === 'Compte' && <div className="space-y-3"><p className="text-sm text-zinc-400">Profil, sécurité, confidentialité, connexion et données personnelles sont dans le Centre de compte.</p><button className="btn btn-primary" onClick={() => go('Account')}>Ouvrir le Centre de compte</button></div>}
      {tab === 'Gaming' && <div className="space-y-3">
        <label className="text-xs text-zinc-400">Dossier Steam<input className={field} defaultValue={s.steamPath} onBlur={e => setSettings({ steamPath: e.target.value })} /></label>
        <label className="text-xs text-zinc-400">Manifests Epic<input className={field} defaultValue={s.epicManifests} onBlur={e => setSettings({ epicManifests: e.target.value })} /></label>
        <Toggle on={s.autoDetect} label="Détection automatique des jeux en cours" hint="Mesure le temps de jeu et propose votre profil" onChange={v => setSettings({ autoDetect: v })} />
        <Toggle on={s.minimizeOnLaunch} label="Réduire NexHub au lancement d'un jeu" onChange={v => setSettings({ minimizeOnLaunch: v })} />
        <div className="flex gap-2"><button className="btn btn-ghost" onClick={rescan}>Redétecter Steam / Epic</button><button className="btn btn-ghost" onClick={() => go('My Games')}>Gérer mes jeux</button></div></div>}
      {tab === 'Performances' && <Perf go={go} />}
      {tab === 'Avancé' && <Advanced notify={notify} />}
    </div></div>)
}
function Perf({ go }: { go: (p: string) => void }) {
  const [s, setS] = useState<any>(null); useEffect(() => { const f = () => api('sys:sample').then(setS); f(); const id = setInterval(f, 2000); return () => clearInterval(id) }, [])
  return (<div className="space-y-3">{s && <p className="text-sm">CPU <b>{s.cpu}%</b> · Mémoire <b>{fmtBytes(s.ramUsed)}</b> / {fmtBytes(s.ramTotal)} · GPU <b>{s.gpu !== null ? `${s.gpu}%` : 'indisponible'}</b> · Disque <b>{s.disk !== null ? `${s.disk}%` : 'indisponible'}</b></p>}
    <div className="flex gap-2"><button className="btn btn-ghost" onClick={() => go('PC Dashboard')}>Moniteur complet</button><button className="btn btn-primary" onClick={() => go('Booster')}>NexHub Booster</button><button className="btn btn-ghost" onClick={() => go('PC Tools')}>Outils PC</button></div></div>)
}
function Advanced({ notify }: { notify: (m: string) => void }) {
  const [cache, setCache] = useState(0); const [logs, setLogs] = useState<string[]>([]); const [diag, setDiag] = useState<any[] | null>(null); const [sys, setSys] = useState<any>(null); const [rst, setRst] = useState(false)
  const load = () => { api('adv:cacheSize').then(setCache); api('adv:logs').then(setLogs); api('adv:sysinfo').then(setSys) }; useEffect(load, [])
  return (<div className="space-y-5">
    <div><b className="text-sm">Cache</b><p className="text-sm text-zinc-400">Taille : {fmtBytes(cache)}</p><button className="btn btn-ghost mt-1" onClick={async () => { await api('adv:clearCache'); load(); notify('Cache vidé') }}>Vider le cache</button></div>
    <div><b className="text-sm">Journaux</b> <button className="btn btn-ghost ml-2" onClick={() => api('adv:openLogs')}>Ouvrir le dossier</button><pre className="mt-2 text-[10px] text-zinc-400 bg-black/30 rounded-xl p-3 max-h-40 overflow-auto">{logs.join('\n') || 'Journal vide.'}</pre><p className="text-xs text-zinc-500">Aucune donnée sensible n'est écrite dans les journaux.</p></div>
    <div><b className="text-sm">Diagnostics</b><div><button className="btn btn-ghost mt-1" onClick={async () => setDiag(await api('adv:diag'))}>Lancer les diagnostics</button></div>
      {diag && <div className="mt-2 text-sm space-y-1">{diag.map(c => <div key={c.name} className={c.ok ? 'text-emerald-300' : 'text-amber-300'}>{c.ok ? '✓' : '⚠'} {c.name} <span className="text-zinc-500">— {c.detail}</span></div>)}</div>}</div>
    <div><b className="text-sm">Réparation</b><p className="text-xs text-zinc-500">Supprime les doublons et les jeux manuels dont l'exécutable n'existe plus.</p><button className="btn btn-ghost mt-1" onClick={async () => { const r = await api('adv:repair'); notify(`${r.removed} entrée(s) retirée(s)`) }}>Réparer la bibliothèque</button></div>
    <div><b className="text-sm">Réinitialiser les paramètres</b><div className="mt-1">{!rst ? <button className="btn btn-ghost" onClick={() => setRst(true)}>Réinitialiser…</button> : <><span className="text-sm mr-2">Confirmer ?</span><button className="btn btn-primary" onClick={async () => { await api('adv:resetSettings'); setRst(false); notify('Paramètres réinitialisés (relancez pour tout appliquer)') }}>Oui</button> <button className="btn btn-ghost" onClick={() => setRst(false)}>Non</button></>}</div></div>
    {sys && <Notice>NexHub {sys.app} · Electron {sys.electron} · Chromium {sys.chrome} · Node {sys.node} · {sys.os} · admin : {sys.admin ? 'oui' : 'non'}</Notice>}
  </div>)
}
