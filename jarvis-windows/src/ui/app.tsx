import { useEffect, useMemo, useRef, useState } from 'react'
import { formatDateTime, formatDuration, normalized } from '../shared/text'
import type { EngineState } from '../shared/types'
import { act, call, phaseText, useData, useEngine, type Data } from './api'
import { Orb, Waves } from './canvas'
import type { IconName } from './icons'
import { Card, Danger, Icon, IconButton, Note } from './parts'
import { ServicesPage, SettingsPage } from './settings'

const PAGES: [string, string, IconName][] = [
  ['home', 'Accueil', 'home'], ['chat', 'Dialogue', 'forum'], ['commands', 'Commandes', 'terminal'], ['memory', 'Mémoire', 'psychology'],
  ['history', 'Historique', 'history'], ['services', 'Services', 'hub'], ['settings', 'Paramètres', 'settings'],
]

export function App() {
  const s = useEngine(), d = useData()
  const [page, setPage] = useState('home')
  if (!s || !d) return <div className="boot">J.A.R.V.I.S</div>
  const ask = (text: string) => { void call('send', text); setPage('chat') }
  return (
    <div className="app">
      <nav>
        <div className="brand">J.A.R.V.I.S</div>
        {PAGES.map(([id, label, icon]) => <button key={id} className={page === id ? 'on' : ''} aria-current={page === id ? 'page' : undefined} onClick={() => setPage(id)}><Icon name={icon} />{label}</button>)}
        <div className={`listening ${s.wakeActive ? 'yes' : ''}`}><Icon name={s.wakeActive ? 'mic' : 'mic_off'} size={18} /><span>{s.wakeActive ? 'À l\'écoute' : 'Pas d\'écoute'}</span></div>
      </nav>
      <main key={page} className={page}>
        {page === 'home' && <Home s={s} d={d} go={setPage} />}
        {page === 'chat' && <Chat s={s} d={d} />}
        {page === 'commands' && <Commands d={d} ask={ask} />}
        {page === 'memory' && <MemoryPage d={d} />}
        {page === 'history' && <History d={d} open={id => { void call('openConversation', id); setPage('chat') }} />}
        {page === 'services' && <ServicesPage d={d} />}
        {page === 'settings' && <SettingsPage d={d} s={s} />}
      </main>
      {(s.ringing || (s.phase !== 'IDLE' && !['home', 'chat'].includes(page))) && <Dock s={s} />}
    </div>
  )
}

function Dock({ s }: { s: EngineState }) {
  return (
    <div className="dock">
      <Waves phase={s.phase} />
      <div><h1 className={s.phase.toLowerCase()}>{phaseText(s)}</h1><p>{s.confirm ?? (s.phase === 'LISTENING' ? s.heard : s.reply || s.heard)}</p></div>
      {s.confirm ? <><button onClick={act('confirm', false)}>Annuler</button><button className="primary" onClick={act('confirm', true)}>Confirmer</button></> : <button onClick={act(s.ringing ? 'silence' : 'stop')}>Arrêter</button>}
    </div>
  )
}

const ready = (d: Data) => !!d.model && (d.settings.provider === 'custom' ? !!d.settings.customBaseUrl : d.secrets.includes(d.settings.provider))

function Home({ s, d, go }: { s: EngineState; d: Data; go: (p: string) => void }) {
  const idle = s.phase === 'IDLE'
  const next = d.schedules[0]
  return (
    <>
      <button className="orb-button" onClick={act('toggle')} aria-label={idle ? 'Parler à JARVIS' : 'Arrêter'}><Orb phase={s.phase} active={s.wakeActive} /></button>
      <h1 className={s.phase.toLowerCase()} aria-live="polite">{phaseText(s, d)}</h1>
      <div className="speech">
        {s.error ? <p className="bad">{s.error}</p> : s.confirm ? <p>{s.confirm}</p> : <>{s.heard && <p className="heard">{s.heard}</p>}{s.reply && <p>{s.reply}</p>}</>}
      </div>
      <div className="row center">
        {s.confirm ? <><button onClick={act('confirm', false)}>Annuler</button><button className="primary" onClick={act('confirm', true)}>Confirmer</button></>
          : idle ? <><button className="primary" onClick={act('toggle')}><Icon name="mic" />Parler</button><button onClick={act('converse')}><Icon name="forum" />Conversation continue</button></>
            : <button onClick={act('stop')}><Icon name="stop" />Arrêter</button>}
      </div>
      {idle && !s.confirm && <div className="hints">
        {!ready(d) && <button className="hint warn" onClick={() => go('settings')}><Icon name="key" /><span><b>Ajoutez votre clé d'intelligence artificielle</b>Sans elle, JARVIS ne gère que les ordres simples.</span></button>}
        {s.micProblem && <button className="hint warn" onClick={act('openLink', 'ms-settings:privacy-microphone')}><Icon name="mic_off" /><span><b>Ouvrir les réglages du micro</b>{s.micProblem}</span></button>}
        {next && <button className="hint" onClick={() => go('commands')}><Icon name={next.kind === 'TIMER' ? 'timer' : 'alarm'} /><span><b>{next.label}</b><Left at={next.triggerAt} timer={next.kind === 'TIMER'} /></span></button>}
      </div>}
    </>
  )
}

function Left({ at, timer }: { at: number; timer: boolean }) {
  const [, tick] = useState(0)
  useEffect(() => { const t = setInterval(() => tick(x => x + 1), 1000); return () => clearInterval(t) }, [])
  return <>{timer ? `Reste ${formatDuration((at - Date.now()) / 1000)}` : formatDateTime(at)}</>
}

function Chat({ s, d }: { s: EngineState; d: Data }) {
  const [text, setText] = useState('')
  const end = useRef<HTMLDivElement>(null)
  const title = d.conversations.find(c => c.id === s.conversationId)?.title
  const busy = s.phase !== 'IDLE'
  // La réponse en cours d'écriture, tant qu'elle n'est pas encore enregistrée.
  const writing = busy && s.reply && d.messages.at(-1)?.text !== s.reply ? s.reply : ''
  useEffect(() => { void end.current?.scrollIntoView({ block: 'end' }) }, [d.messages.length, writing, s.phase])
  const send = () => { if (text.trim()) { void call('send', text); setText('') } }
  return (
    <>
      <header><h1>{title ?? 'Dialogue'}</h1><button onClick={act('newConversation')}><Icon name="add" />Nouvelle conversation</button></header>
      <div className="messages">
        {!d.messages.length && !busy && <Note>Écrivez votre demande ci-dessous, ou dites « {d.settings.wakePhrase} ».</Note>}
        {d.messages.map(m => <div key={m.id} className={`message ${m.role}`}>{m.text}</div>)}
        {s.phase === 'LISTENING' && <div className="message user live">{s.heard || 'Je vous écoute…'}</div>}
        {writing && <div className="message assistant live">{writing}</div>}
        {s.phase === 'THINKING' && !writing && <div className="message assistant live">{s.activity ?? 'Je réfléchis'}…</div>}
        {s.confirm && <div className="message confirm"><p>{s.confirm}</p><div className="row"><button onClick={act('confirm', false)}>Annuler</button><button className="primary" onClick={act('confirm', true)}>Confirmer</button></div></div>}
        <div ref={end} />
      </div>
      <form className="composer" onSubmit={e => { e.preventDefault(); send() }}>
        <textarea value={text} rows={1} placeholder="Votre demande" aria-label="Votre demande" autoFocus onChange={e => setText(e.target.value)} onKeyDown={e => { if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); send() } }} />
        {busy ? <IconButton name="stop" label="Arrêter" onClick={act('stop')} /> : <IconButton name="mic" label="Parler" onClick={act('toggle')} />}
        <button className="primary" disabled={!text.trim()}><Icon name="send" />Envoyer</button>
      </form>
    </>
  )
}

const QUICK: [IconName, string, string, object][] = [
  ['timer', 'Minuteur 5 min', 'create_timer', { seconds: 300 }], ['timer', 'Minuteur 10 min', 'create_timer', { seconds: 600 }],
  ['volume_up', 'Plus fort', 'set_volume', { change: 15 }], ['volume_up', 'Moins fort', 'set_volume', { change: -15 }],
  ['skip_next', 'Piste suivante', 'media_control', { action: 'suivant' }], ['bolt', 'État du PC', 'get_computer_status', {}],
  ['home', 'Afficher le bureau', 'show_desktop', {}], ['key', 'Verrouiller', 'lock_computer', {}],
]

function Commands({ d, ask }: { d: Data; ask: (t: string) => void }) {
  const [out, setOut] = useState<{ ok: boolean; text: string } | null>(null)
  const [task, setTask] = useState('')
  const examples = useMemo(() => [
    ['Ordinateur', ['Ouvre Discord', 'Ferme Chrome', 'Mets le volume à 40 pour cent', 'Fais une capture d\'écran', 'Qu\'est-ce qui ralentit mon ordinateur ?', 'Éteins l\'ordinateur dans une heure']],
    ['Organisation', ['Rappelle-moi demain à 18 heures de faire mes devoirs', 'Organise mes tâches pour demain', 'Qu\'est-ce que j\'ai prévu aujourd\'hui ?']],
    ...(d.settings.filesEnabled ? [['Fichiers', ['Ouvre mes téléchargements', 'Trouve mon CV et ouvre-le', 'Crée une note avec une liste de courses']]] : []),
    ...(d.settings.webEnabled ? [['Internet', ['Quel temps fera-t-il demain à Paris ?', 'Cherche une musique calme sur YouTube', 'Recherche comment publier un jeu Roblox et résume']]] : []),
    ...(d.settings.discordEnabled && d.secrets.includes('discord') ? [['Discord', ['Résume les derniers messages du salon général', 'Qui est en vocal sur mon serveur ?', 'Rejoins le vocal Général']]] : []),
    ...(d.settings.memoryEnabled ? [['Mémoire', ['Souviens-toi que je préfère les réponses courtes', 'Que sais-tu de moi ?']]] : []),
  ] as [string, string[]][], [d.settings, d.secrets])
  return (
    <>
      <header><h1>Commandes</h1></header>
      <div className="tiles">{QUICK.map(([i, l, t, a]) => <button key={l} onClick={() => void call('tool', t, a).then(setOut).catch(e => setOut({ ok: false, text: e.message }))}><Icon name={i} />{l}</button>)}</div>
      {out && <p className={`result ${out.ok ? '' : 'bad'}`} role="status">{out.text}</p>}
      <div className="columns">
        <Card title="Minuteurs et rappels">
          {!d.schedules.length && <Note>Aucun en cours. Dites par exemple « mets un minuteur de 5 minutes ».</Note>}
          {d.schedules.map(x => <div className="line" key={x.id}><Icon name={x.kind === 'TIMER' ? 'timer' : 'alarm'} /><span>{x.label}<small><Left at={x.triggerAt} timer={x.kind === 'TIMER'} /></small></span><IconButton name="close" label={`Annuler ${x.label}`} onClick={act('cancelSchedule', x.id)} /></div>)}
        </Card>
        <Card title="Tâches">
          <form className="row" onSubmit={e => { e.preventDefault(); void call('addTask', task); setTask('') }}><input value={task} placeholder="Nouvelle tâche" aria-label="Nouvelle tâche" onChange={e => setTask(e.target.value)} /><button disabled={!task.trim()}>Ajouter</button></form>
          {d.tasks.map(t => <div className="line" key={t.id}><input type="checkbox" checked={t.done} aria-label={t.title} onChange={act('toggleTask', t.id)} /><span className={t.done ? 'done' : ''}>{t.title}{t.dueAt && <small>{formatDateTime(t.dueAt)}</small>}</span><IconButton name="delete" label={`Supprimer ${t.title}`} onClick={act('deleteTask', t.id)} /></div>)}
        </Card>
      </div>
      <Card title="Ce que vous pouvez demander">
        <div className="columns three">{examples.map(([t, l]) => <div key={t}><h3>{t}</h3>{l.map(e => <button className="phrase" key={e} onClick={() => ask(e)}>{e}</button>)}</div>)}</div>
      </Card>
    </>
  )
}

const CATEGORIES: Record<string, string> = { PREFERENCE: 'Préférence', INFO: 'Information', PROJET: 'Projet', CONTACT: 'Contact', PERSO: 'Personnel' }

function MemoryPage({ d }: { d: Data }) {
  const [edit, setEdit] = useState({ id: 0, category: 'INFO', content: '' })
  const save = () => { void call('saveMemory', edit.id, edit.category, edit.content); setEdit({ id: 0, category: 'INFO', content: '' }) }
  return (
    <>
      <header><h1>Mémoire</h1>{d.memories.length > 0 && <Danger label="Tout effacer" run={act('clearMemories')} />}</header>
      <Note>Ce que JARVIS sait de vous. C'est enregistré sur cet ordinateur et transmis au fournisseur d'IA avec vos demandes.</Note>
      <form className="card row" onSubmit={e => { e.preventDefault(); save() }}>
        <select value={edit.category} aria-label="Catégorie" onChange={e => setEdit({ ...edit, category: e.target.value })}>{Object.entries(CATEGORIES).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</select>
        <input value={edit.content} placeholder="Je préfère les réponses courtes" aria-label="Souvenir" onChange={e => setEdit({ ...edit, content: e.target.value })} />
        <button className="primary" disabled={!edit.content.trim()}>{edit.id ? 'Enregistrer' : 'Ajouter'}</button>
      </form>
      {!d.memories.length && <Note>Rien pour l'instant. Dites « souviens-toi que… ».</Note>}
      {d.memories.toReversed().map(m => <div className="line card" key={m.id}><span>{m.content}<small>{CATEGORIES[m.category] ?? m.category}</small></span><IconButton name="edit" label="Modifier" onClick={() => setEdit({ id: m.id, category: m.category, content: m.content })} /><IconButton name="delete" label="Oublier" onClick={act('deleteMemory', m.id)} /></div>)}
    </>
  )
}

function History({ d, open }: { d: Data; open: (id: number) => void }) {
  const [tab, setTab] = useState<'talks' | 'actions'>('talks')
  const [q, setQ] = useState('')
  const hit = (t: string) => normalized(t).includes(normalized(q))
  const talks = d.conversations.filter(c => hit(c.title)).toSorted((a, b) => b.updatedAt - a.updatedAt)
  const actions = d.actions.filter(a => hit(a.label)).toReversed()
  return (
    <>
      <header><h1>Historique</h1>{(d.conversations.length > 0 || d.actions.length > 0) && <Danger label="Tout effacer" run={act('clearHistory')} />}</header>
      <div className="row"><div className="choices"><button className={tab === 'talks' ? 'on' : ''} onClick={() => setTab('talks')}>Conversations</button><button className={tab === 'actions' ? 'on' : ''} onClick={() => setTab('actions')}>Actions réalisées</button></div><input value={q} placeholder="Filtrer" aria-label="Filtrer" onChange={e => setQ(e.target.value)} /></div>
      {tab === 'talks' ? (talks.length ? talks.map(c => <div className="line card" key={c.id}><button className="open" onClick={() => open(c.id)}>{c.title}<small>{formatDateTime(c.updatedAt)}</small></button><IconButton name="delete" label={`Supprimer ${c.title}`} onClick={act('deleteConversation', c.id)} /></div>) : <Note>Aucune conversation.</Note>)
        : (actions.length ? actions.map(a => <div className="line card" key={a.id}><span className={a.success ? 'good' : 'bad'}><Icon name={a.success ? 'check' : 'error'} /></span><span>{a.label}<small>{formatDateTime(a.createdAt)} · {a.result}</small></span></div>) : <Note>Aucune action.</Note>)}
    </>
  )
}
