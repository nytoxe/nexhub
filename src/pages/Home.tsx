import { Game } from '../types'
import GameCard from './GameCard'
export default function Home({ games, launch, go }: { games: Game[]; launch: (g: Game) => void; go: (p: string) => void }) {
  const recent = [...games].filter(g => g.lastPlayed).sort((a, b) => b.lastPlayed! - a.lastPlayed!).slice(0, 4)
  const favs = games.filter(g => g.favorite).slice(0, 4)
  return (
    <div className="space-y-8">
      <div className="glass p-8 bg-gradient-to-r from-volt/20 to-neon/10">
        <h1 className="text-3xl font-black">YOUR GAMING WORLD. <span className="text-neon">ONE HUB.</span></h1>
        <p className="text-zinc-400 mt-2">{games.length} jeu(x) dans votre bibliothèque.</p>
        <button className="btn btn-primary mt-4" onClick={() => go('My Games')}>Ouvrir ma bibliothèque</button>
      </div>
      <Section title="Derniers jeux lancés" items={recent} launch={launch} empty="Aucun jeu lancé pour l'instant." />
      <Section title="Favoris" items={favs} launch={launch} empty="Ajoutez des favoris depuis My Games." />
    </div>
  )
}
function Section({ title, items, launch, empty }: { title: string; items: Game[]; launch: (g: Game) => void; empty: string }) {
  return (<section><h2 className="font-bold mb-3">{title}</h2>
    {items.length ? <div className="grid grid-cols-2 lg:grid-cols-4 gap-4">{items.map(g => <GameCard key={g.id} g={g} launch={launch} />)}</div>
      : <div className="text-sm text-zinc-500">{empty}</div>}</section>)
}
