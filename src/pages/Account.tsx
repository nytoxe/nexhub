import { useEffect, useState } from 'react'
import { Settings } from '../types'
import { api, field, Notice, Toggle } from '../Ui'

const AVATARS = ['🎮', '👾', '🐉', '🦊', '🚀', '⚔️', '🏆', '🎧', '🔥', '🧠']
export default function Account({ settings, setSettings, notify }: { settings: Settings; setSettings: (p: Partial<Settings>) => void; notify: (m: string) => void }) {
  const [me, setMe] = useState<any>(null); const [pub, setPub] = useState<any>(null); const [acct, setAcct] = useState<any>(null)
  const [mode, setMode] = useState<'in' | 'up' | 'forgot'>('in'); const [email, setEmail] = useState(''); const [pw, setPw] = useState(''); const [pseudo, setPseudo] = useState('')
  const [newPw, setNewPw] = useState(''); const [url, setUrl] = useState(settings.supabaseUrl); const [key, setKey] = useState(settings.supabaseKey); const [del, setDel] = useState('')
  const refresh = () => { api('me:get').then(setMe); api('me:public').then(setPub); api('acct:state').then(setAcct) }
  useEffect(refresh, [])
  if (!me || !acct) return null
  const upd = (p: any) => setMe({ ...me, ...p })
  const saveMe = async () => { setMe(await api('me:set', me)); setPub(await api('me:public')); notify('Profil enregistré') }
  const res = (r: any, ok: string) => { notify(r.ok ? (r.needsConfirm ? 'Compte créé : confirmez votre e-mail puis connectez-vous' : ok) : r.error); refresh(); if (r.ok) { setPw(''); setNewPw('') } }
  return (
    <div className="space-y-5 max-w-4xl">
      <h1 className="text-2xl font-black">Centre de compte</h1>
      <div className="grid md:grid-cols-2 gap-4">
        <div className="glass p-5 space-y-3"><h2 className="font-bold">Profil gamer</h2>
          <label className="text-xs text-zinc-400">Pseudo<input className={field} maxLength={32} value={me.pseudo} onChange={e => upd({ pseudo: e.target.value })} /></label>
          <div className="flex flex-wrap gap-2">{AVATARS.map(a => <button key={a} onClick={() => upd({ avatar: a })} className={`w-9 h-9 rounded-xl ${me.avatar === a ? 'bg-volt/40' : 'bg-white/5'}`}>{a}</button>)}</div>
          <label className="text-xs text-zinc-400">Couleur de bannière<input type="range" min={0} max={360} value={me.bannerHue} onChange={e => upd({ bannerHue: +e.target.value })} className="w-full" /></label>
          <label className="text-xs text-zinc-400">Présentation<textarea className={field} rows={3} maxLength={300} value={me.bio} onChange={e => upd({ bio: e.target.value })} /></label>
          <label className="text-xs text-zinc-400">Statut<select className={field} value={me.status} onChange={e => upd({ status: e.target.value })}><option value="online">En ligne</option><option value="away">Absent</option><option value="dnd">Ne pas déranger</option><option value="offline">Hors ligne</option></select></label>
          <div><b className="text-sm">Confidentialité du profil public</b>
            <Toggle on={me.privacy.showGames} label="Jeux favoris et plateformes" onChange={v => upd({ privacy: { ...me.privacy, showGames: v } })} />
            <Toggle on={me.privacy.showPlaytime} label="Temps de jeu" onChange={v => upd({ privacy: { ...me.privacy, showPlaytime: v } })} />
            <Toggle on={me.privacy.showStats} label="Statistiques" onChange={v => upd({ privacy: { ...me.privacy, showStats: v } })} />
            <Toggle on={me.privacy.showFriends} label="Amis" hint="Liste d'amis réelle indisponible (backend social non branché)" onChange={v => upd({ privacy: { ...me.privacy, showFriends: v } })} /></div>
          <button className="btn btn-primary" onClick={saveMe}>Enregistrer</button></div>
        <div className="glass overflow-hidden self-start"><div className="h-24" style={{ background: `linear-gradient(135deg,hsl(${me.bannerHue} 70% 35%),hsl(${(me.bannerHue + 70) % 360} 70% 20%))` }} />
          <div className="p-5 -mt-10"><div className="w-16 h-16 rounded-2xl bg-panel border-4 border-card flex items-center justify-center text-3xl">{pub?.avatar}</div>
            <div className="font-bold text-lg mt-2">{pub?.pseudo}</div><div className="text-xs text-zinc-500">Profil public — aucune information privée (e-mail, chemins) n'est affichée</div>
            {pub?.bio && <p className="text-sm mt-2">{pub.bio}</p>}
            {pub?.favorites && <p className="text-sm mt-2"><span className="text-zinc-500">Favoris :</span> {pub.favorites.join(', ') || '—'}</p>}
            {pub?.platforms && <p className="text-sm"><span className="text-zinc-500">Plateformes :</span> {pub.platforms.join(', ') || '—'}</p>}
            {pub?.playTimeH !== null && pub?.playTimeH !== undefined && <p className="text-sm"><span className="text-zinc-500">Temps de jeu :</span> {pub.playTimeH} h</p>}
            {pub?.stats && <p className="text-sm"><span className="text-zinc-500">Stats :</span> {pub.stats.games} jeux · {pub.stats.sessions} sessions</p>}</div></div>
      </div>

      <div className="glass p-5 space-y-3"><h2 className="font-bold">Compte en ligne</h2>
        {!acct.configured ? <>
          <Notice tone="warn">Création de compte et connexion nécessitent VOTRE projet Supabase (gratuit). Collez l'URL du projet et la clé « anon public » (clé publique par conception, jamais la clé « service_role »).</Notice>
          <input className={field} placeholder="https://xxxx.supabase.co" value={url} onChange={e => setUrl(e.target.value)} />
          <input className={field} placeholder="Clé anon public" value={key} onChange={e => setKey(e.target.value)} />
          <button className="btn btn-primary" onClick={() => { setSettings({ supabaseUrl: url.trim(), supabaseKey: key.trim() }); setTimeout(refresh, 300) }}>Enregistrer la configuration</button></>
          : acct.loggedIn ? <>
            <p className="text-sm">Connecté : <b>{acct.email}</b> <span className={acct.emailVerified ? 'text-emerald-300' : 'text-amber-300'}>{acct.emailVerified ? '✓ e-mail vérifié' : '⚠ e-mail non vérifié (cliquez sur le lien reçu)'}</span></p>
            <div className="flex gap-2"><input className={field} placeholder="Nouveau pseudo" value={pseudo} onChange={e => setPseudo(e.target.value)} /><button className="btn btn-ghost whitespace-nowrap" onClick={async () => res(await api('acct:pseudo', pseudo), 'Pseudo mis à jour')}>Changer</button></div>
            <div className="flex gap-2"><input className={field} type="password" placeholder="Nouveau mot de passe (8+)" value={newPw} onChange={e => setNewPw(e.target.value)} /><button className="btn btn-ghost whitespace-nowrap" onClick={async () => res(await api('acct:password', newPw), 'Mot de passe modifié')}>Modifier</button></div>
            <div className="flex gap-2 flex-wrap"><button className="btn btn-ghost" onClick={async () => res(await api('acct:signOut'), 'Déconnecté')}>Se déconnecter</button><button className="btn btn-ghost" onClick={async () => res(await api('acct:signOutAll'), 'Tous les appareils déconnectés')}>Déconnecter tous mes appareils</button></div>
            <p className="text-xs text-zinc-500">La liste détaillée des appareils connectés n'est pas fournie par l'API publique Supabase : seule la déconnexion globale est possible.</p></>
          : <>
            <div className="flex gap-2">{([['in', 'Connexion'], ['up', 'Créer un compte'], ['forgot', 'Mot de passe oublié']] as const).map(([k, l]) => <button key={k} className={`btn ${mode === k ? 'btn-primary' : 'btn-ghost'}`} onClick={() => setMode(k)}>{l}</button>)}</div>
            {mode === 'up' && <input className={field} placeholder="Pseudo" maxLength={32} value={pseudo} onChange={e => setPseudo(e.target.value)} />}
            <input className={field} type="email" placeholder="Adresse e-mail" value={email} onChange={e => setEmail(e.target.value)} />
            {mode !== 'forgot' && <input className={field} type="password" placeholder="Mot de passe (8 caractères min.)" value={pw} onChange={e => setPw(e.target.value)} />}
            <button className="btn btn-primary" onClick={async () => mode === 'in' ? res(await api('acct:signIn', email, pw), 'Connecté') : mode === 'up' ? res(await api('acct:signUp', email, pw, pseudo || me.pseudo), 'Compte créé') : res(await api('acct:recover', email), 'E-mail de réinitialisation envoyé')}>{mode === 'in' ? 'Se connecter' : mode === 'up' ? 'Créer mon compte' : 'Envoyer le lien'}</button>
            <button className="text-xs text-zinc-500 underline" onClick={() => setSettings({ supabaseUrl: '', supabaseKey: '' })}>Changer de projet Supabase</button></>}
      </div>

      <div className="glass p-5 space-y-3"><h2 className="font-bold">Mes données</h2>
        <button className="btn btn-ghost" onClick={async () => { const r = await api('me:export'); notify(r.ok ? 'Export enregistré' : r.error) }}>Exporter mes données (JSON)</button>
        <div className="border-t border-white/5 pt-3"><p className="text-sm">Supprimer toutes les données locales (jeux, profil, historique, session). Tapez <b>SUPPRIMER</b> pour confirmer.</p>
          <div className="flex gap-2 mt-2"><input className={field} value={del} onChange={e => setDel(e.target.value)} /><button className="btn btn-ghost" disabled={del !== 'SUPPRIMER'} onClick={async () => { const r = await api('me:resetLocal', del); notify(r.ok ? 'Données locales supprimées' : r.error); setDel(''); refresh() }}>Supprimer</button></div>
          <p className="text-xs text-zinc-500 mt-2">La suppression du compte en ligne lui-même nécessite une fonction serveur dans votre projet Supabase : non implémentée dans cette version.</p></div></div>
    </div>)
}
