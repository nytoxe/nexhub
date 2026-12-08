import { useEffect, useState } from 'react'
import { api, Bar, fmtBytes, Notice } from '../Ui'

const RISK: Record<string, string> = { 'Très faible': 'text-emerald-300', Faible: 'text-lime-300', 'Modéré (contrôlé)': 'text-amber-300' }
export default function Booster({ notify }: { notify: (m: string) => void }) {
  const [meta, setMeta] = useState<any>(null); const [mode, setMode] = useState<string | null>(null)
  const [prog, setProg] = useState<{ percent: number; label: string } | null>(null); const [scan, setScan] = useState<any>(null)
  const [sel, setSel] = useState<Set<string>>(new Set()); const [confirm, setConfirm] = useState(false)
  const [res, setRes] = useState<any>(null); const [hist, setHist] = useState<any[]>([]); const [busy, setBusy] = useState(false)
  const loadHist = () => api('boost:history').then(setHist)
  useEffect(() => { api('boost:modes').then(setMeta); loadHist(); return window.nexhub.on('scan:progress', p => setProg(p)) }, [])

  const analyze = async (id: string) => {
    setMode(id); setScan(null); setRes(null); setConfirm(false); setBusy(true); setProg({ percent: 0, label: 'Démarrage…' })
    const r = await api('boost:scan', id); setBusy(false); setProg(null)
    if (!r.ok) return notify(r.error ?? 'Analyse impossible')
    setScan(r.scan); setSel(new Set(r.scan.plan.filter((i: any) => i.checked).map((i: any) => i.id)))
  }
  const apply = async () => {
    setBusy(true); const r = await api('boost:apply', mode, [...sel]); setBusy(false); setConfirm(false)
    if (!r.ok) return notify(r.error); setRes(r.result); setScan(null); loadHist()
  }
  const restore = async (id: string) => { const r = await api('boost:restore', id); notify(r.ok ? 'Changements restaurés' : r.error); loadHist() }
  const f = scan?.findings ?? {}
  if (!meta) return null
  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center gap-3">
        <h1 className="text-2xl font-black">NEXHUB <span className="text-neon">BOOSTER</span></h1>
        <span className={`text-xs px-2 py-1 rounded-lg ${meta.admin ? 'bg-emerald-500/20 text-emerald-300' : 'bg-white/10 text-zinc-400'}`}>{meta.admin ? 'Mode administrateur' : 'Droits standard'}</span>
      </div>
      <details className="glass p-4 text-sm"><summary className="cursor-pointer font-semibold">Règles de sécurité : ce que NexHub ne fera JAMAIS</summary>
        <ul className="mt-2 list-disc pl-5 text-zinc-400 space-y-1">{meta.never.map((n: string) => <li key={n}>{n}</li>)}</ul>
        <p className="mt-2 text-zinc-500">Aucun gain de FPS n'est promis : seules des mesures réelles (avant/après) sont affichées.</p></details>

      <div className="grid md:grid-cols-2 gap-4">
        {meta.modes.map((m: any) => (
          <div key={m.id} className={`glass p-5 ${mode === m.id ? 'ring-1 ring-volt' : ''}`}>
            <div className="flex justify-between items-start"><h2 className="text-lg font-black tracking-wider">{m.name}</h2><span className={`text-xs ${RISK[m.risk] ?? 'text-rose-300'}`}>Risque : {m.risk}</span></div>
            <p className="text-sm text-zinc-400 mt-1">{m.summary}</p>
            <ul className="mt-3 text-xs text-zinc-400 list-disc pl-4 space-y-0.5">{m.actions.map((a: string) => <li key={a}>{a}</li>)}</ul>
            <div className="flex gap-2 mt-4">
              <button className="btn btn-ghost flex-1" disabled={busy} onClick={() => analyze(m.id)}>Analyser</button>
              <button className="btn btn-primary flex-1 disabled:opacity-40" disabled={busy || scan?.mode !== m.id || sel.size === 0} onClick={() => setConfirm(true)}>Optimiser ({scan?.mode === m.id ? sel.size : 0})</button>
            </div>
          </div>))}
      </div>

      {prog && <div className="glass p-5"><div className="flex justify-between text-sm mb-2"><span>{prog.label}</span><span>{prog.percent}%</span></div><Bar value={prog.percent} /><p className="text-xs text-zinc-500 mt-2">Progression réelle : chaque étape correspond à une mesure effectuée sur votre PC.</p></div>}

      {scan && (
        <div className="space-y-4">
          <div className="glass p-5 space-y-3">
            <h3 className="font-bold">Résultats de l'analyse {scan.mode.toUpperCase()}</h3>
            <div className="grid sm:grid-cols-3 gap-3 text-sm">
              <div className="bg-white/5 rounded-xl p-3">CPU : <b>{scan.before.cpu}%</b><br />RAM : <b>{fmtBytes(scan.before.ramUsed)}</b> / {fmtBytes(scan.before.ramTotal)}</div>
              {f.temp && <div className="bg-white/5 rounded-xl p-3">Temp utilisateur : <b>{fmtBytes(f.temp.bytes)}</b><br />{f.temp.files} fichiers nettoyables</div>}
              {f.startup && <div className="bg-white/5 rounded-xl p-3">Démarrage : <b>{f.startup.length}</b> programmes<br />{f.startup.filter((s: any) => s.disabled).length} déjà désactivés</div>}
            </div>
            {f.processes && <details open><summary className="cursor-pointer text-sm font-semibold">Processus les plus gourmands en RAM</summary>
              <table className="w-full text-xs mt-2"><tbody>{f.processes.slice(0, 8).map((p: any) => <tr key={p.name} className="border-t border-white/5"><td className="py-1">{p.name}</td><td className="text-zinc-500">{p.kind === 'protected' ? `protégé (${p.reason})` : p.kind === 'app' ? 'application' : 'arrière-plan'}</td><td className="text-right">{p.ramMB} Mo</td></tr>)}</tbody></table></details>}
            {f.services && <details><summary className="cursor-pointer text-sm font-semibold">Services tiers au démarrage automatique ({f.services.length})</summary><p className="text-xs text-zinc-500 my-1">Information uniquement : NexHub ne désactive jamais de service.</p><ul className="text-xs text-zinc-400 columns-2">{f.services.map((s: any) => <li key={s.name}>{s.display}</li>)}</ul></details>}
            {f.tweaks && <div className="text-xs text-zinc-400 space-y-1"><b className="text-sm text-zinc-200">Conseils Windows</b>{f.tweaks.tips.map((t: string) => <p key={t}>• {t}</p>)}</div>}
            {f.disks && <div className="text-xs space-y-1"><b className="text-sm">Disques</b>{f.disks.map((d: any) => <div key={d.drive}>{d.drive} : {fmtBytes(d.free)} libres / {fmtBytes(d.size)}<Bar value={d.size - d.free} max={d.size} color={d.free / d.size < 0.1 ? 'bg-rose-400' : 'bg-neon'} /></div>)}</div>}
            {f.bottleneck && <Notice tone={f.bottleneck.verdict.startsWith('Ressource') ? 'warn' : 'info'}>CPU {f.bottleneck.cpu}% · RAM {f.bottleneck.ram}% · GPU {f.bottleneck.gpu ?? 'n/d'}% · Disque {f.bottleneck.disk ?? 'n/d'}% — {f.bottleneck.verdict}</Notice>}
            {f.storage && <div className="text-xs space-y-1"><b className="text-sm">Stockage (dossiers utilisateur)</b>{f.storage.map((s: any) => <div key={s.label}>{s.label} : {fmtBytes(s.bytes)}{s.partial ? ' (partiel)' : ''}</div>)}</div>}
            {f.drivers && <div className="text-xs text-zinc-400"><b className="text-sm text-zinc-200">Pilotes graphiques</b>{f.drivers.map((d: any) => <p key={d.name}>{d.name} — pilote {d.driver ?? 'inconnu'} ({d.driverDate ?? 'date inconnue'}) {d.url && <a className="text-neon cursor-pointer" onClick={() => api('sys:openLink', d.url)}>Site {d.vendor}</a>}</p>)}</div>}
            {f.network && <Notice>Réseau : DNS {f.network.dnsMs ?? 'échec'} ms · {f.network.pings.map((p: any) => `${p.host} ${p.avgMs ?? 'n/d'} ms (perte ${p.lossPct}%)`).join(' · ')}</Notice>}
          </div>
          <div className="glass p-5">
            <h3 className="font-bold mb-1">Modifications proposées (rien n'est appliqué sans votre validation)</h3>
            {scan.plan.length === 0 && <p className="text-sm text-zinc-500">Aucune modification utile détectée.</p>}
            {scan.plan.map((i: any) => (
              <label key={i.id} className="flex gap-3 py-2 border-t border-white/5 text-sm">
                <input type="checkbox" checked={sel.has(i.id)} onChange={e => { const n = new Set(sel); e.target.checked ? n.add(i.id) : n.delete(i.id); setSel(n) }} />
                <span className="flex-1"><b>{i.label}</b> <span className="text-xs text-zinc-500">risque {i.risk}{i.restorable ? ' · restaurable' : ''}</span>
                  <span className="block text-xs text-zinc-500">{i.detail}</span>
                  <details open={mode === 'ultra'}><summary className="text-xs text-neon cursor-pointer">Pourquoi ?</summary><span className="text-xs text-zinc-400">{i.why}</span></details></span>
              </label>))}
          </div>
        </div>)}

      {confirm && <div className="glass p-5 ring-1 ring-amber-400/50"><p className="text-sm mb-3">Appliquer {sel.size} modification(s) ? Les fermetures d'applications sont des demandes normales (jamais forcées).</p>
        <div className="flex gap-2"><button className="btn btn-primary" disabled={busy} onClick={apply}>Confirmer et optimiser</button><button className="btn btn-ghost" onClick={() => setConfirm(false)}>Annuler</button></div></div>}

      {res && <div className="glass p-5 space-y-2"><h3 className="font-bold">Rapport avant / après</h3>
        <p className="text-sm">RAM libre : <b>{res.report.ramFreeBeforeMB} Mo → {res.report.ramFreeAfterMB} Mo</b> · Temp libéré : <b>{fmtBytes(res.report.tempFreedBytes)}</b></p>
        <p className="text-xs text-zinc-500">Mesures ponctuelles : la RAM libre varie en permanence et ce rapport ne garantit aucun gain de FPS.</p>
        {res.results.map((r: any) => <div key={r.id} className={`text-sm ${r.ok ? 'text-emerald-300' : 'text-rose-300'}`}>{r.ok ? '✓' : '✗'} {r.label} — <span className="text-zinc-400">{r.detail}</span></div>)}</div>}

      <div className="glass p-5"><h3 className="font-bold mb-2">Historique des optimisations</h3>
        {hist.length === 0 && <p className="text-sm text-zinc-500">Aucune optimisation pour l'instant.</p>}
        {hist.map(e => <div key={e.id} className="flex items-center gap-3 py-2 border-t border-white/5 text-sm">
          <div className="flex-1"><b>{e.mode.toUpperCase()}</b> · {new Date(e.ts).toLocaleString()}<div className="text-xs text-zinc-500">{e.results.map((r: any) => `${r.ok ? '✓' : '✗'} ${r.label}`).join(' · ')}</div></div>
          {e.restores.length > 0 && (e.restored ? <span className="text-xs text-zinc-500">restauré</span> : <button className="btn btn-ghost" onClick={() => restore(e.id)}>Restaurer</button>)}</div>)}</div>
    </div>
  )
}
