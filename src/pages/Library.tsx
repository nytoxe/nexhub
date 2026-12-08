import { useState } from 'react'
import { Game } from '../types'
import GameCard from './GameCard'
export default function Library({ games, setGames, launch, notify, query }: { games: Game[]; setGames: (g: Game[]) => void; launch: (g: Game) => void; notify: (m: string) => void; query: string }) {
  const [filter, setFilter] = useState<'all' | 'steam' | 'epic' | 'manual' | 'fav'>('all')
  const list = games.filter(g => g.name.toLowerCase().includes(query.toLowerCase()) &&
    (filter === 'all' || (filter === 'fav' ? g.favorite : g.platform === filter))).sort((a, b) => a.name.localeCompare(b.name))
  const scan = async () => { const r = await window.nexhub.scanGames(); setGames(r); notify(`${r.length} jeu(x) au total après détection.`) }
  return (
    <div>
      <div className="flex flex-wrap gap-2 mb-5 items-center">
        {(['all', 'fav', 'steam', 'epic', 'manual'] as const).map(f =>
          <button key={f} onClick={() => setFilter(f)} className={`btn ${filter === f ? 'btn-primary' : 'btn-ghost'}`}>{f === 'all' ? 'Tous' : f === 'fav' ? 'Favoris' : f}</button>)}
        <div className="flex-1" />
        <button className="btn btn-ghost" onClick={scan}>Détecter Steam / Epic</button>
        <button className="btn btn-primary" onClick={async () => setGames(await window.nexhub.addGame())}>+ Ajouter un jeu</button>
      </div>
      {list.length === 0 && <div className="text-zinc-500">Aucun jeu. Lancez la détection ou ajoutez un .exe.</div>}
      <div className="grid grid-cols-2 lg:grid-cols-4 xl:grid-cols-5 gap-4">
        {list.map(g => <GameCard key={g.id} g={g} launch={launch}
          fav={async id => setGames(await window.nexhub.toggleFavorite(id))} remove={async id => setGames(await window.nexhub.removeGame(id))} />)}
      </div>
    </div>
  )
}
