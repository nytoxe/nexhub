import { Game } from '../types'
const COLOR = { steam: 'text-sky-300', epic: 'text-zinc-300', manual: 'text-neon' } as const
export default function GameCard({ g, launch, fav, remove }: { g: Game; launch: (g: Game) => void; fav?: (id: string) => void; remove?: (id: string) => void }) {
  const hue = [...g.name].reduce((a, c) => a + c.charCodeAt(0), 0) % 360
  return (
    <div className="glass overflow-hidden group">
      <div className="h-28 flex items-end p-3" style={{ background: `linear-gradient(135deg,hsl(${hue} 60% 25%),hsl(${(hue + 60) % 360} 70% 15%))` }}>
        <span className={`text-[10px] uppercase tracking-wider ${COLOR[g.platform]}`}>{g.platform}</span>
      </div>
      <div className="p-3">
        <div className="font-semibold truncate">{g.name}</div>
        <div className="text-xs text-zinc-500 mb-3">{g.playTimeMin > 0 ? `${Math.round(g.playTimeMin / 6) / 10} h` : 'Temps de jeu indisponible'}</div>
        <div className="flex gap-2">
          <button className="btn btn-primary flex-1" onClick={() => launch(g)}>PLAY</button>
          {fav && <button className="btn btn-ghost" onClick={() => fav(g.id)}>{g.favorite ? '★' : '☆'}</button>}
          {remove && <button title="Retirer de la bibliothèque (sans désinstaller)" className="btn btn-ghost" onClick={() => remove(g.id)}>✕</button>}
        </div>
      </div>
    </div>
  )
}
