const DEMO = [
  { n: 'DemoNova', s: 'En jeu', g: 'Jeu fictif A', c: 'text-violet-400' }, { n: 'DemoPixel', s: 'En ligne', g: '', c: 'text-emerald-400' },
  { n: 'DemoRogue', s: 'Absent', g: '', c: 'text-amber-400' }, { n: 'DemoZed', s: 'Hors ligne', g: '', c: 'text-zinc-500' }]
export default function Friends() {
  return (<div>
    <div className="mb-4 px-4 py-2 rounded-xl bg-amber-500/10 text-amber-300 text-sm">DONNÉES DE DÉMONSTRATION — le backend social (Supabase) n'est pas encore branché.</div>
    <div className="grid md:grid-cols-2 gap-3">{DEMO.map(f => (
      <div key={f.n} className="glass p-4 flex items-center gap-3">
        <div className="w-10 h-10 rounded-full bg-gradient-to-br from-volt to-neon" />
        <div className="flex-1"><div className="font-semibold">{f.n}</div><div className={`text-xs ${f.c}`}>● {f.s}{f.g && ` · ${f.g}`}</div></div>
        <button disabled className="btn btn-ghost opacity-50">Inviter</button>
      </div>))}</div></div>)
}
