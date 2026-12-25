import { useEffect, useState } from 'react'
import { AnimatePresence, motion } from 'framer-motion'
import { Game, GameProfile, Settings as SettingsT } from './types'
import { api, fmtMin } from './Ui'
import Home from './pages/Home'
import Library from './pages/Library'
import Friends from './pages/Friends'
import FindPlayers from './pages/FindPlayers'
import Settings from './pages/Settings'
import Soon from './pages/Soon'
import Booster from './pages/Booster'
import FrameGen from './pages/FrameGen'
import Tools from './pages/Tools'
import Monitor from './pages/Monitor'
import Profiles from './pages/Profiles'
import Account from './pages/Account'
import Stats from './pages/Stats'
import UpdateButton from './UpdateButton'

const GROUPS = [
  { label: 'Jeux', icon: '🎮', items: ['My Games', 'Store & Discovery', 'Game Profiles', 'Statistics'] },
  { label: 'Social', icon: '👥', items: ['Friends', 'Find Players', 'Messages', 'Communities', 'Tournaments'] },
  { label: 'PC', icon: '⚡', items: ['Frame Gen', 'Booster', 'PC Dashboard', 'PC Tools'] },
  { label: 'Moi', icon: '👤', items: ['Account', 'Settings'] }
] as const
type Page = 'Home' | typeof GROUPS[number]['items'][number]
const groupOf = (p: Page) => GROUPS.find(g => (g.items as readonly string[]).includes(p))?.label ?? ''

export default function App() {
  const [page, setPage] = useState<Page>('Home')
  const [games, setGames] = useState<Game[]>([])
  const [query, setQuery] = useState('')
  const [toast, setToast] = useState('')
  const [open, setOpen] = useState('')
  const [settings, setSettingsState] = useState<SettingsT | null>(null)
  const [me, setMe] = useState<any>(null)
  const [prompt, setPrompt] = useState<{ gameId: string; name: string; profile: GameProfile | null } | null>(null)

  useEffect(() => {
    window.nexhub.listGames().then(setGames); window.nexhub.getSettings().then(setSettingsState); api('me:get').then(setMe)
    const off = [
      window.nexhub.on('game:active', g => setPrompt(g)),
      window.nexhub.on('game:ended', r => { setPrompt(null); notify(`Session ${r.name} : ${fmtMin(r.minutes)} · CPU moy. ${r.avgCpu}%`); window.nexhub.listGames().then(setGames) })
    ]
    return () => off.forEach(f => f())
  }, [])
  useEffect(() => { const g = groupOf(page); if (g) setOpen(g) }, [page])
  useEffect(() => { if (page === 'Account') api('me:get').then(setMe) }, [page])
  useEffect(() => { // apparence
    if (!settings) return
    const r = document.documentElement; const n = parseInt(settings.accent.slice(1), 16)
    r.style.setProperty('--volt', `${(n >> 16) & 255} ${(n >> 8) & 255} ${n & 255}`)
    r.classList.toggle('light', settings.theme === 'light'); r.classList.toggle('noanim', !settings.animations); r.classList.toggle('opaque', !settings.transparency)
  }, [settings])

  const notify = (m: string) => { if (settings && !settings.notifications) return; setToast(m); setTimeout(() => setToast(''), 3500) }
  const setSettings = async (p: Partial<SettingsT>) => setSettingsState(await window.nexhub.setSettings(p))
  const launch = async (g: Game) => {
    const r = await window.nexhub.launch(g.id)
    notify(r.ok ? `Lancement de ${g.name}…` : `Échec : ${r.error}`)
    setGames(await window.nexhub.listGames())
  }
  const rescan = async () => { const r = await window.nexhub.scanGames(); setGames(r); notify(`${r.length} jeu(x) après détection`) }
  const shared = { games, setGames, launch, notify, query }
  const goto = (p: string) => setPage(p as Page)

  const view = () => {
    switch (page) {
      case 'Home': return <Home {...shared} go={goto} />
      case 'My Games': return <Library {...shared} />
      case 'Friends': return <Friends />
      case 'Find Players': return <FindPlayers />
      case 'Statistics': return <Stats games={games} />
      case 'Booster': return <Booster notify={notify} />
      case 'Frame Gen': return <FrameGen notify={notify} />
      case 'PC Dashboard': return <Monitor />
      case 'PC Tools': return <Tools notify={notify} />
      case 'Game Profiles': return <Profiles games={games} notify={notify} />
      case 'Account': return settings && <Account settings={settings} setSettings={setSettings} notify={notify} />
      case 'Settings': return settings && <Settings settings={settings} setSettings={setSettings} notify={notify} go={goto} rescan={rescan} />
      default: return <Soon name={page} />
    }
  }
  const statusColor = { online: 'text-emerald-400', away: 'text-amber-400', dnd: 'text-rose-400', offline: 'text-zinc-500' } as Record<string, string>
  const statusLabel = { online: 'En ligne', away: 'Absent', dnd: 'Ne pas déranger', offline: 'Hors ligne' } as Record<string, string>
  const applyProfile = async (close: boolean) => { const r = await api('prof:apply', prompt!.gameId, close); setPrompt(null); notify(r.ok ? r.results.map((x: any) => `${x.ok ? '✓' : '✗'} ${x.label}`).join(' · ') || 'Profil appliqué' : r.error) }

  return (
    <div className="h-screen flex bg-[radial-gradient(ellipse_at_top_left,#1b1033_0%,#07070c_55%)]">
      <aside className="w-60 bg-panel/80 border-r border-white/5 flex flex-col p-4">
        <div className="text-xl font-black tracking-widest bg-gradient-to-r from-volt to-neon bg-clip-text text-transparent mb-1">NEXHUB</div>
        <div className="text-[10px] text-zinc-500 mb-4">YOUR GAMING WORLD. ONE HUB.</div>
        <nav className="flex-1 space-y-1 overflow-y-auto">
          <button onClick={() => setPage('Home')} className={`w-full text-left px-3 py-2 rounded-xl text-sm transition ${page === 'Home' ? 'bg-volt/20 text-white shadow-[inset_2px_0_0_#22d3ee]' : 'text-zinc-400 hover:bg-white/5'}`}>🏠 Home</button>
          {GROUPS.map(g => (
            <div key={g.label}>
              <button onClick={() => setOpen(open === g.label ? '' : g.label)} className="w-full flex items-center justify-between px-3 py-2 rounded-xl text-sm font-semibold text-zinc-300 hover:bg-white/5">
                <span>{g.icon} {g.label}</span><span className="text-xs text-zinc-500">{open === g.label ? '▾' : '▸'}</span>
              </button>
              {open === g.label && (
                <div className="ml-4 pl-2 border-l border-white/10 space-y-0.5 mt-0.5">
                  {g.items.map(n => (
                    <button key={n} onClick={() => setPage(n)} className={`w-full text-left px-3 py-1.5 rounded-lg text-sm transition ${page === n ? 'bg-volt/20 text-white shadow-[inset_2px_0_0_#22d3ee]' : 'text-zinc-400 hover:bg-white/5'}`}>{n}</button>
                  ))}
                </div>)}
            </div>
          ))}
        </nav>
        <button onClick={() => setPage('Account')} className="glass p-3 flex items-center gap-3 mt-3 text-left">
          <div className="w-9 h-9 rounded-full bg-gradient-to-br from-volt to-neon flex items-center justify-center">{me?.avatar ?? '🎮'}</div>
          <div><div className="text-sm font-semibold">{me?.pseudo ?? 'Joueur'}</div><div className={`text-xs ${statusColor[me?.status ?? 'online']}`}>● {statusLabel[me?.status ?? 'online']}</div></div>
        </button>
      </aside>
      <main className="flex-1 flex flex-col min-w-0">
        <header className="h-14 flex items-center gap-3 px-6 border-b border-white/5">
          <input value={query} onChange={e => setQuery(e.target.value)} placeholder="Recherche universelle (jeux)…"
            className="flex-1 max-w-xl bg-white/5 rounded-xl px-4 py-2 text-sm outline-none focus:ring-1 ring-volt" />
          <UpdateButton notify={notify} />
          <button onClick={() => setPage('Settings')} className="btn btn-ghost">⚙</button>
        </header>
        <div className="flex-1 overflow-y-auto p-6">
          <AnimatePresence mode="wait">
            <motion.div key={page} initial={{ opacity: 0, y: 8 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0 }} transition={{ duration: settings?.animations === false ? 0 : 0.15 }}>{view()}</motion.div>
          </AnimatePresence>
        </div>
      </main>
      {prompt && (
        <div className="fixed bottom-6 left-72 glass p-4 w-96 ring-1 ring-neon/40">
          <div className="text-sm"><b>{prompt.name}</b> est en cours d'exécution.</div>
          {prompt.profile ? <>
            <div className="text-xs text-zinc-400 my-2">Profil « {prompt.profile.kind} » : plan d'alimentation {prompt.profile.powerPlan}{prompt.profile.closeApps.length ? `, fermer ${prompt.profile.closeApps.join(', ')}` : ''}.</div>
            <div className="flex gap-2 flex-wrap"><button className="btn btn-primary" onClick={() => applyProfile(false)}>Appliquer</button>
              {prompt.profile.closeApps.length > 0 && <button className="btn btn-ghost" onClick={() => applyProfile(true)}>Appliquer + fermer les apps</button>}
              <button className="btn btn-ghost" onClick={() => setPrompt(null)}>Ignorer</button></div></>
            : <div className="flex gap-2 mt-2"><button className="btn btn-ghost" onClick={() => { setPrompt(null); setPage('Game Profiles') }}>Créer un profil</button><button className="btn btn-ghost" onClick={() => setPrompt(null)}>Ignorer</button></div>}
        </div>)}
      {toast && <div className="fixed bottom-6 right-6 glass px-4 py-3 text-sm max-w-md">{toast}</div>}
    </div>
  )
}
