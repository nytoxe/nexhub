import { useEffect, useRef, useState } from 'react'
import { api, Bar, fmtBytes, Notice, Spark } from '../Ui'

export default function Monitor() {
  const [info, setInfo] = useState<any>(null); const [s, setS] = useState<any>(null); const [procs, setProcs] = useState<any[] | null>(null)
  const hist = useRef<{ cpu: number[]; ram: number[]; gpu: (number | null)[]; disk: (number | null)[] }>({ cpu: [], ram: [], gpu: [], disk: [] })
  const [, force] = useState(0); const [net, setNet] = useState<any>(null); const [game, setGame] = useState<any>(null)
  useEffect(() => {
    api('sys:info').then(setInfo); api('game:current').then(setGame)
    const tick = async () => {
      const x = await api('sys:sample'); const h = hist.current; setS(x)
      const push = (a: any[], v: any) => { a.push(v); if (a.length > 60) a.shift() }
      push(h.cpu, x.cpu); push(h.ram, Math.round(100 * x.ramUsed / x.ramTotal)); push(h.gpu, x.gpu); push(h.disk, x.disk); force(n => n + 1)
    }
    tick(); const id = setInterval(tick, 2000)
    const off = [window.nexhub.on('game:active', g => setGame(g)), window.nexhub.on('game:ended', () => setGame(null))]
    return () => { clearInterval(id); off.forEach(f => f()) }
  }, [])
  const h = hist.current
  const card = (title: string, val: string, data: (number | null)[], color: string, sub?: string) => (
    <div className="glass p-4"><div className="flex justify-between text-sm"><span className="text-zinc-400">{title}</span><b>{val}</b></div><Spark data={data} color={color} />{sub && <div className="text-xs text-zinc-500">{sub}</div>}</div>)
  return (
    <div className="space-y-5">
      <h1 className="text-2xl font-black">PC Dashboard</h1>
      {game && <Notice tone="ok">Jeu en cours : <b>{game.name}</b> — la session sera résumée à la fermeture du jeu (Game Profiles).</Notice>}
      {info && <div className="glass p-5 grid md:grid-cols-2 gap-x-6 gap-y-1 text-sm">
        <div><span className="text-zinc-500">Processeur :</span> {info.cpu ?? 'inconnu'} ({info.threads} threads)</div>
        <div><span className="text-zinc-500">Mémoire :</span> {fmtBytes(info.ramTotal)}</div>
        <div><span className="text-zinc-500">Système :</span> {info.os}{info.build ? ` (build ${info.build})` : ''}</div>
        <div><span className="text-zinc-500">Carte graphique :</span> {info.gpus.length ? info.gpus.map((g: any) => g.name).join(', ') : 'non détectée'}</div>
        {info.disks.map((d: any) => <div key={d.drive} className="md:col-span-2"><span className="text-zinc-500">{d.drive}</span> {fmtBytes(d.free)} libres / {fmtBytes(d.size)}<Bar value={d.size - d.free} max={d.size} color={d.free / d.size < 0.1 ? 'bg-rose-400' : 'bg-neon'} /></div>)}</div>}
      {s && <div className="grid md:grid-cols-2 gap-4">
        {card('CPU', `${s.cpu}%`, h.cpu, '#8b5cf6')}
        {card('Mémoire', `${fmtBytes(s.ramUsed)} / ${fmtBytes(s.ramTotal)}`, h.ram, '#22d3ee')}
        {card('GPU', s.gpu !== null ? `${s.gpu}%` : 'indisponible', h.gpu, '#f472b6', s.gpu === null ? 'Nécessite nvidia-smi (GPU NVIDIA). Aucune donnée inventée.' : s.vramTotal ? `VRAM ${s.vramUsed} / ${s.vramTotal} Mo` : undefined)}
        {card('Activité disque', s.disk !== null ? `${s.disk}%` : 'indisponible', h.disk, '#fbbf24')}
        <div className="glass p-4 text-sm"><span className="text-zinc-400">Température GPU :</span> <b>{s.gpuTemp !== null ? `${s.gpuTemp} °C` : 'indisponible'}</b><div className="text-xs text-zinc-500">Température CPU : non disponible sans pilote tiers (non fourni).</div><div className="text-xs text-zinc-500">FPS : aucune source fiable intégrée pour l'instant.</div></div>
        <div className="glass p-4 text-sm"><button className="btn btn-ghost" onClick={async () => setNet(await api('sys:net'))}>Tester le réseau</button>
          {net && <div className="mt-2 text-xs text-zinc-400">DNS {net.dnsMs ?? 'échec'} ms · {net.pings.map((p: any) => `${p.host} ${p.avgMs ?? 'n/d'} ms`).join(' · ')}</div>}</div></div>}
      <div className="glass p-5"><div className="flex justify-between mb-2"><h3 className="font-bold">Processus (RAM)</h3><button className="btn btn-ghost" onClick={async () => setProcs(await api('sys:processes'))}>{procs ? 'Actualiser' : 'Charger'}</button></div>
        {procs && <table className="w-full text-xs"><tbody>{procs.slice(0, 15).map(p => <tr key={p.name} className="border-t border-white/5"><td className="py-1">{p.name}</td><td className="text-zinc-500">{p.kind === 'protected' ? `protégé · ${p.reason}` : p.kind === 'app' ? 'application' : 'arrière-plan'}</td><td className="text-right">{p.ramMB} Mo</td></tr>)}</tbody></table>}
        <p className="text-xs text-zinc-500 mt-2">La fermeture d'applications se fait depuis le Booster (avec validation).</p></div>
    </div>)
}
