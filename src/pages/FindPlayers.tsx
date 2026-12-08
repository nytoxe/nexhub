import { useState } from 'react'
const DEMO = [
  { n: 'DemoAce', game: 'Jeu fictif A', lang: 'FR', mode: 'Compétitif', mic: true }, { n: 'DemoLuna', game: 'Jeu fictif B', lang: 'EN', mode: 'Occasionnel', mic: false },
  { n: 'DemoKai', game: 'Jeu fictif A', lang: 'FR', mode: 'Occasionnel', mic: true }]
export default function FindPlayers() {
  const [game, setGame] = useState(''); const [lang, setLang] = useState(''); const [mode, setMode] = useState(''); const [mic, setMic] = useState(false)
  const res = DEMO.filter(p => p.game.toLowerCase().includes(game.toLowerCase()) && (!lang || p.lang === lang) && (!mode || p.mode === mode) && (!mic || p.mic))
  const input = 'bg-white/5 rounded-xl px-3 py-2 text-sm outline-none'
  return (<div>
    <div className="mb-4 px-4 py-2 rounded-xl bg-amber-500/10 text-amber-300 text-sm">DONNÉES DE DÉMONSTRATION — le matching réel nécessite le backend (Supabase).</div>
    <div className="glass p-4 flex flex-wrap gap-3 mb-4">
      <input className={input} placeholder="Jeu" value={game} onChange={e => setGame(e.target.value)} />
      <select className={input} value={lang} onChange={e => setLang(e.target.value)}><option value="">Langue</option><option>FR</option><option>EN</option></select>
      <select className={input} value={mode} onChange={e => setMode(e.target.value)}><option value="">Style</option><option>Compétitif</option><option>Occasionnel</option></select>
      <label className="flex items-center gap-2 text-sm"><input type="checkbox" checked={mic} onChange={e => setMic(e.target.checked)} />Micro</label>
    </div>
    <div className="grid md:grid-cols-2 gap-3">{res.map(p => (
      <div key={p.n} className="glass p-4"><div className="font-semibold">{p.n}</div>
        <div className="text-xs text-zinc-400">{p.game} · {p.lang} · {p.mode} · {p.mic ? 'Micro' : 'Sans micro'}</div></div>))}
      {!res.length && <div className="text-zinc-500">Aucun résultat.</div>}</div></div>)
}
