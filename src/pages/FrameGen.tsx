import { useEffect, useState } from 'react'
import { api, Notice, Toggle } from '../Ui'

const GPUS = [{ id: 'amd', name: 'AMD', sub: 'Radeon', c: 'from-rose-500 to-orange-500' }, { id: 'nvidia', name: 'NVIDIA', sub: 'GeForce', c: 'from-lime-500 to-emerald-500' }, { id: 'intel', name: 'Intel', sub: 'Arc / Iris', c: 'from-sky-500 to-blue-500' }, { id: 'auto', name: 'Auto', sub: 'Je ne sais pas', c: 'from-volt to-neon' }]
const MODES = [
  { id: 'extra', name: '⚡ Zéro attente', text: 'La vraie image s\'affiche tout de suite, les images ajoutées sont prédites. Le meilleur choix pour jouer. Petits défauts possibles autour des objets rapides.' },
  { id: 'inter', name: '🎬 Image plus propre', text: 'Les images ajoutées sont calculées entre deux vraies images. Moins de défauts, mais un délai en plus : à 30 FPS, 17 ms en x2 et 28 ms en x6.' }]
const QUAL = [{ id: 'perf', name: 'Rapide', text: 'PC modeste' }, { id: 'balanced', name: 'Équilibrée', text: 'Conseillée' }, { id: 'high', name: 'Haute', text: 'Carte puissante' }]
const PHASE: Record<string, string> = { off: 'Arrêté', starting: 'Démarrage…', active: 'Actif', paused: 'En pause : reviens dans le jeu' }

export default function FrameGen({ notify }: { notify: (m: string) => void }) {
  const [st, setSt] = useState<any>(null); const [wins, setWins] = useState<any[]>([]); const [sel, setSel] = useState<number | null>(null); const [busy, setBusy] = useState(false)
  const refresh = async () => { const w = await api('fg:windows'); if (Array.isArray(w)) { setWins(w); setSel(s => (w.some(x => x.hwnd === s) ? s : null)) } }
  useEffect(() => { api('fg:state').then(setSt); refresh(); return window.nexhub.on('fg:status', status => setSt((s: any) => (s ? { ...s, status } : s))) }, [])
  if (!st) return null
  const { config: c, status: s, gpus, available, hotkey } = st; const x = s.stats
  const set = async (p: any) => { const r = await api('fg:config', p); if (r.ok) setSt((o: any) => ({ ...o, config: r.config })); else notify(r.error) }
  const start = async () => { if (sel === null) return notify('Choisis d\'abord ton jeu dans la liste'); setBusy(true); const r = await api('fg:start', sel); setBusy(false); if (!r.ok) notify(r.error) }
  const stop = async () => { setBusy(true); await api('fg:stop'); setBusy(false) }
  const demo = async () => { const r = await api('fg:demo'); if (!r.ok) return notify(r.error); setTimeout(refresh, 1200) }
  const pick = (on: boolean) => `text-left rounded-xl p-3 transition ring-1 ${on ? 'ring-volt bg-volt/20' : 'ring-white/10 bg-white/5 hover:bg-white/10'}`
  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center gap-3">
        <h1 className="text-2xl font-black">NEXHUB <span className="text-neon">FRAME GEN</span></h1>
        <span className={`text-xs px-2 py-1 rounded-lg ${s.phase === 'active' ? 'bg-emerald-500/20 text-emerald-300' : 'bg-white/10 text-zinc-400'}`}>{PHASE[s.phase]}</span>
      </div>
      <p className="text-sm text-zinc-400">Ajoute des images entre celles du jeu pour un rendu plus fluide, dans n'importe quel jeu ou application affiché en fenêtre sans bordure.</p>
      {!available && <Notice tone="warn">Indisponible ici : il faut Windows 10 (version 1903) ou plus récent.</Notice>}
      {s.error && <Notice tone="warn">{s.error}</Notice>}
      {s.note && <Notice>{s.note}</Notice>}

      {s.running && <div className="glass p-5">
        <div className="flex flex-wrap justify-between gap-2 text-sm"><b>{s.title ?? 'Démarrage…'}</b><span className="text-zinc-500">{s.gpu}</span></div>
        {x ? <><div className="text-4xl font-black my-3">{Math.round(x.base)} <span className="text-zinc-500">→</span> <span className="text-neon">{Math.round(x.out)}</span> <span className="text-base font-semibold text-zinc-400">FPS</span></div>
          <div className="grid sm:grid-cols-3 gap-3 text-sm">
            <div className="bg-white/5 rounded-xl p-3">Délai du moteur<br /><b>{x.delayMs >= 0 ? `${x.delayMs} ms` : 'indisponible'}</b></div>
            <div className="bg-white/5 rounded-xl p-3">Calcul par image du jeu<br /><b>{x.genMs || x.flowMs ? `${(x.flowMs + x.genMs * (x.mult - 1)).toFixed(1)} ms` : 'indisponible'}</b></div>
            <div className="bg-white/5 rounded-xl p-3">Multiplicateur réel<br /><b>x{x.mult}</b> sur écran {x.hz} Hz</div></div>
          <p className="text-xs text-zinc-500 mt-2">Valeurs mesurées en direct. Le délai du moteur va de la réception de l'image à son envoi à l'écran. L'affichage par-dessus le jeu coûte en plus environ un rafraîchissement d'écran, soit {(1000 / x.hz).toFixed(0)} ms sur le tien.</p>
          {x.late > x.gen * 0.1 && x.late > 2 && <div className="mt-2"><Notice tone="warn">Ta carte graphique est saturée : {Math.round(x.late)} images ajoutées sautées par seconde. Choisis « Rapide », baisse le multiplicateur ou limite les FPS du jeu.</Notice></div>}
          {x.mult < c.mult && <div className="mt-2"><Notice tone="warn">Ton écran affiche {x.hz} images par seconde au maximum : x{c.mult} n'y serait pas visible, le moteur utilise x{x.mult}.</Notice></div>}</>
          : <p className="text-sm text-zinc-400 mt-2">{s.phase === 'paused' ? 'Clique dans la fenêtre du jeu : la génération reprend toute seule.' : 'En attente des images du jeu…'}</p>}
      </div>}

      <div className="glass p-5 space-y-3">
        <h2 className="font-bold">1. Ta carte graphique</h2>
        <div className="grid grid-cols-2 lg:grid-cols-4 gap-3">{GPUS.map(g => { const found = gpus.find((y: any) => y.vendor === g.id); return (
          <button key={g.id} aria-pressed={c.gpu === g.id} className={pick(c.gpu === g.id)} onClick={() => set({ gpu: g.id })}>
            <span className={`text-lg font-black bg-gradient-to-r ${g.c} bg-clip-text text-transparent`}>{g.name}</span><span className="block text-xs text-zinc-400">{found ? `✓ ${found.name}` : g.sub}</span></button>) })}</div>
        <h2 className="font-bold pt-2">2. Multiplicateur</h2>
        <div className="grid grid-cols-5 gap-2">{[2, 3, 4, 5, 6].map(n => <button key={n} aria-pressed={c.mult === n} className={`${pick(c.mult === n)} !text-center text-xl font-black`} onClick={() => set({ mult: n })}>x{n}</button>)}</div>
        <h2 className="font-bold pt-2">3. Priorité</h2>
        <div className="grid md:grid-cols-2 gap-3">{MODES.map(m => <button key={m.id} aria-pressed={c.mode === m.id} className={pick(c.mode === m.id)} onClick={() => set({ mode: m.id })}><b className="text-sm">{m.name}</b><span className="block text-xs text-zinc-400 mt-1">{m.text}</span></button>)}</div>
        <h2 className="font-bold pt-2">4. Qualité du calcul</h2>
        <div className="grid grid-cols-3 gap-3">{QUAL.map(q => <button key={q.id} aria-pressed={c.quality === q.id} className={pick(c.quality === q.id)} onClick={() => set({ quality: q.id })}><b className="text-sm">{q.name}</b><span className="block text-xs text-zinc-400">{q.text}</span></button>)}</div>
        <Toggle on={c.osd} onChange={v => set({ osd: v })} label="Afficher le compteur de FPS dans le jeu" />
        <Toggle on={c.dedupe} onChange={v => set({ dedupe: v })} label="Ignorer les images en double" hint="À activer pour Remote Play, une vidéo ou un émulateur" />
        {s.running && <p className="text-xs text-zinc-500">Un réglage changé en cours de jeu relance le moteur, environ une seconde.</p>}
      </div>

      <div className="glass p-5 space-y-3">
        <div className="flex items-center justify-between gap-3"><h2 className="font-bold">5. Ton jeu</h2><div className="flex gap-2"><button className="btn btn-ghost" onClick={demo}>Ouvrir la démo</button><button className="btn btn-ghost" onClick={refresh}>Actualiser</button></div></div>
        {wins.length === 0 && <p className="text-sm text-zinc-500">Aucune fenêtre trouvée. Lance ton jeu en « Fenêtré sans bordure », puis clique sur Actualiser.</p>}
        <div className="space-y-1 max-h-64 overflow-y-auto">{wins.map(w => <button key={w.hwnd} aria-pressed={sel === w.hwnd} className={`${pick(sel === w.hwnd)} w-full flex justify-between gap-3 text-sm`} onClick={() => setSel(w.hwnd)}><span className="truncate">{w.title}</span><span className="text-xs text-zinc-500 shrink-0">{w.exe} · {w.w}×{w.h}</span></button>)}</div>
        <div className="flex flex-wrap items-center gap-3">
          {s.running ? <button className="btn btn-primary" disabled={busy} onClick={stop}>Arrêter</button> : <button className="btn btn-primary disabled:opacity-40" disabled={busy || !available || sel === null} onClick={start}>Activer x{c.mult}</button>}
          <span className="text-xs text-zinc-500">{hotkey ? <>Ou directement dans le jeu : <b className="text-zinc-300">Ctrl + Alt + G</b> pour activer et arrêter.</> : 'Raccourci Ctrl + Alt + G déjà pris par une autre application.'}</span>
        </div>
      </div>

      <details className="glass p-4 text-sm"><summary className="cursor-pointer font-semibold">À savoir</summary>
        <ul className="mt-2 list-disc pl-5 text-zinc-400 space-y-1">
          <li>Règle le jeu sur « Fenêtré sans bordure ». Le plein écran exclusif ne peut pas être capturé.</li>
          <li>Le jeu paraît plus fluide, mais il ne réagit pas plus vite : les commandes suivent toujours les vraies images.</li>
          <li>Vise au moins 40 vraies images par seconde. Plus la base est basse, plus les défauts se voient.</li>
          <li>Le calcul utilise la carte graphique. Si les vraies images chutent, limite les FPS du jeu ou choisis « Rapide ».</li>
          <li>Rien n'est injecté dans le jeu, mais certains anti-triche refusent les fenêtres superposées. Vérifie les règles des jeux en ligne.</li>
        </ul></details>
    </div>
  )
}
