import { useEffect, useState } from 'react'
import type { EngineState, Settings } from '../shared/types'
import { act, call, type Data } from './api'
import { Card, Check, Choices, Field, Icon, Note, Range, Toggle } from './parts'
import { Secret } from './secret'

const save = (p: Partial<Settings>) => { void call('settings', p) }
const fr = (v: number, n = 1) => v.toFixed(n).replace('.', ',')
const Link = ({ url, children }: { url: string; children: string }) => <button className="link" onClick={act('openLink', url)}>{children}</button>

export function SettingsPage({ d, s }: { d: Data; s: EngineState }) {
  const x = d.settings
  const info = d.providers.find(p => p.id === x.provider)!
  const [models, setModels] = useState<string[]>([])
  const [tuning, setTuning] = useState(false)
  const [voices, setVoices] = useState<{ id: string; name: string }[]>([])
  useEffect(() => setModels([]), [x.provider])
  useEffect(() => () => { void call('tuning', false) }, [])
  const model = x.models[x.provider] ?? ''
  const setModel = (m: string) => save({ models: { ...x.models, [x.provider]: m } })
  const mine = Date.now() - s.lastWakeAt < 2500
  const [, tick] = useState(0)
  useEffect(() => { if (!tuning) return; const t = setInterval(() => tick(n => n + 1), 500); return () => clearInterval(t) }, [tuning])

  return (
    <>
      <header><h1>Paramètres</h1><small>Version {d.version}</small></header>
      <div className="columns">
        <div>
          <Card title="Intelligence artificielle">
            <Choices value={x.provider} options={d.providers.map(p => [p.id, p.name])} set={provider => save({ provider })} />
            <Note>{info.note} {info.keyUrl && <Link url={info.keyUrl}>Obtenir une clé</Link>}</Note>
            {x.provider === 'custom' && <Field label="Adresse du serveur" value={x.customBaseUrl} placeholder="http://localhost:11434/v1" set={customBaseUrl => save({ customBaseUrl })} />}
            <Secret key={x.provider} name={x.provider} saved={d.secrets.includes(x.provider)} label={x.provider === 'custom' ? 'Clé (facultative)' : `Clé ${info.name}`} />
            {x.provider === 'openrouter' && <><Choices value={model} options={[['', 'Rapide (conseillé)'], ['openrouter/free', 'Gratuit']]} set={setModel} />{model === 'openrouter/free' && <Note>Plus lent et limité en nombre de demandes. Certains hébergeurs gratuits peuvent conserver vos échanges.</Note>}</>}
            <Field label="Modèle" value={model} placeholder={info.defaultModel || 'Choisissez un modèle'} set={setModel} list={models} />
            {x.provider === 'anthropic' && <><Choices value={x.effort} options={[['low', 'Rapide'], ['medium', 'Équilibré'], ['high', 'Approfondi']]} set={effort => save({ effort })} /></>}
            <Check label="Charger la liste des modèles" run={async () => { const l = await call('models'); setModels(l); return `${l.length} modèles : cliquez dans le champ « Modèle » pour choisir.` }} />
            <Check label="Tester" run={() => call('testAi')} />
          </Card>
          <Card title="Mémoire et données">
            <Toggle label="Mémoire personnelle" on={x.memoryEnabled} set={memoryEnabled => save({ memoryEnabled })} />
            {x.memoryEnabled && <Toggle label="Retenir de lui-même" note="Sinon, seulement quand vous le demandez." on={x.autoMemory} set={autoMemory => save({ autoMemory })} />}
            <p className="label">Conserver l'historique</p>
            <Choices value={x.historyDays} options={[[0, 'Toujours'], [7, '7 jours'], [30, '30 jours'], [90, '90 jours']]} set={historyDays => save({ historyDays })} />
          </Card>
        </div>
        <div>
          <Card title="Écoute">
            <Toggle label="Écoute permanente" note="Le mot-clé est reconnu sur cet ordinateur : aucun son n'est envoyé sur Internet." on={x.wakeEnabled} set={wakeEnabled => save({ wakeEnabled })} />
            <Field label="Mot-clé (4 lettres au moins)" value={x.wakePhrase} set={wakePhrase => save({ wakePhrase })} />
            <Range label="Sensibilité" value={x.wakeSensitivity} min={0} max={1} step={0.05} format={v => `${Math.round(v * 100)} %`} set={wakeSensitivity => save({ wakeSensitivity })} />
            <div className="row"><button aria-pressed={tuning} className={tuning ? 'on' : ''} onClick={() => { setTuning(!tuning); void call('tuning', !tuning) }}>{tuning ? 'Terminer l\'essai' : 'Essayer le mot-clé'}</button>{tuning && <p className={mine ? 'good' : 'note'} role="status">{mine ? 'Entendu !' : s.wakeActive ? `Dites « ${x.wakePhrase} »…` : 'L\'écoute permanente est coupée.'}</p>}</div>
            <Range label="Attente après votre phrase" value={x.endPause} min={1} max={5} step={0.5} format={v => `${fr(v)} s`} set={endPause => save({ endPause })} />
            <Toggle label="Conversation continue" note="Il réécoute après chaque réponse, jusqu'à 30 secondes de silence ou « merci »." on={x.continuousConversation} set={continuousConversation => save({ continuousConversation })} />
            <Toggle label="L'interrompre en disant le mot-clé" on={x.bargeIn} set={bargeIn => save({ bargeIn })} />
            <label className="field"><span>Micro</span><select value={x.micId} onChange={e => save({ micId: e.target.value })}><option value="">Micro par défaut de Windows</option>{d.devices.map(m => <option key={m.id} value={m.id}>{m.label}</option>)}{x.micId && !d.devices.some(m => m.id === x.micId) && <option value={x.micId}>Micro débranché</option>}</select></label>
            {s.micProblem ? <p className="bad">{s.micProblem} <Link url="ms-settings:privacy-microphone">Réglages du micro</Link></p> : d.micLabel && <Note>Utilisé : {d.micLabel}</Note>}
          </Card>
          <Card title="Voix de JARVIS">
            <Choices value={x.ttsEngine} options={[['NEURAL', 'Neuronale'], ['SYSTEM', 'Voix de Windows'], ['ELEVENLABS', 'ElevenLabs']]} set={ttsEngine => save({ ttsEngine })} />
            {x.ttsEngine === 'NEURAL' && !d.neuralInstalled && <p className="bad">Cette voix n'est pas installée : JARVIS utilise celle de Windows. Lancez JARVIS-Voix pour l'ajouter, puis redémarrez JARVIS.</p>}
            {x.ttsEngine === 'NEURAL' && d.neuralInstalled && <><Note>Calculée sur cet ordinateur, gratuite et sans Internet.</Note><Choices value={x.neuralVoice} options={Array.from({ length: 10 }, (_, i) => [i, `Voix ${i + 1}`])} set={neuralVoice => save({ neuralVoice })} /></>}
            {x.ttsEngine === 'SYSTEM' && <Note>La plus légère. Une voix française doit être installée dans Windows.</Note>}
            {x.ttsEngine === 'ELEVENLABS' && <>
              <Note>Payant. Le texte des réponses est envoyé à ElevenLabs. <Link url="https://elevenlabs.io/app/settings/api-keys">Obtenir une clé</Link></Note>
              <Secret name="elevenlabs" saved={d.secrets.includes('elevenlabs')} label="Clé ElevenLabs" />
              {d.secrets.includes('elevenlabs') && <Check label="Charger mes voix" run={async () => { const v = await call('elevenVoices'); setVoices(v); return `${v.length} voix trouvées.` }} />}
              {voices.length > 0 && <Choices value={x.elevenVoiceId} options={voices.map(v => [v.id, v.name])} set={elevenVoiceId => save({ elevenVoiceId })} />}
              {!x.elevenVoiceId && <Note>Tant qu'aucune voix n'est choisie, JARVIS garde la voix neuronale.</Note>}
            </>}
            <Range label="Vitesse" value={x.speechRate} min={0.7} max={1.6} step={0.05} format={v => `× ${fr(v, 2)}`} set={speechRate => save({ speechRate })} />
            <div className="row"><button onClick={act('preview')}><Icon name="record_voice_over" />Écouter un extrait</button>{s.lastDelayMs > 0 && <Note>Dernière réponse : {fr(s.lastDelayMs / 1000)} s entre la fin de l'écoute et le premier mot.</Note>}</div>
            {s.voiceNotice && <p className="bad">{s.voiceNotice}</p>}
            <Toggle label="Lire aussi les réponses aux demandes écrites" on={x.speakTypedReplies} set={speakTypedReplies => save({ speakTypedReplies })} />
          </Card>
          <Card title="Sur l'ordinateur">
            <Toggle label="Animation par-dessus les applications" note="En bas de l'écran, avec votre texte en direct. Invisible dans un jeu en plein écran exclusif : choisissez « fenêtré sans bordure »." on={x.overlay} set={overlay => save({ overlay })} />
            <Toggle label="Baisser le son des autres applications" note="Pendant que vous parlez à JARVIS." on={x.duck} set={duck => save({ duck })} />
            <Toggle label="Signal sonore" on={x.chime} set={chime => save({ chime })} />
            <Toggle label="Annoncer les rappels à voix haute" on={x.announceReminders} set={announceReminders => save({ announceReminders })} />
            <Toggle label="Démarrer avec Windows" on={x.autoStart} set={autoStart => save({ autoStart })} />
            <p className="label">Raccourci pour parler</p>
            <Choices value={x.shortcut} options={[['Control+Alt+J', 'Ctrl + Alt + J'], ['Alt+Shift+J', 'Alt + Maj + J'], ['F9', 'F9'], ['', 'Aucun']]} set={shortcut => save({ shortcut })} />
            {!d.shortcutOk && <p className="bad">Ce raccourci est déjà pris par une autre application.</p>}
            <Field label="Comment vous appeler" value={x.userName} placeholder="Votre prénom" set={userName => save({ userName })} />
          </Card>
        </div>
      </div>
    </>
  )
}

export function ServicesPage({ d }: { d: Data }) {
  const x = d.settings, bot = d.secrets.includes('discord')
  return (
    <>
      <header><h1>Services</h1></header>
      <div className="columns">
        <Card title="Discord">
          <Toggle label="Relier Discord" note="Par un bot qui vous appartient, jamais avec votre compte personnel." on={x.discordEnabled} set={discordEnabled => save({ discordEnabled })} />
          {x.discordEnabled && <>
            <Secret name="discord" saved={bot} label="Jeton du bot" />
            {!bot && <ol><li>Ouvrez le <Link url="https://discord.com/developers/applications">portail développeur Discord</Link> et créez une application.</li><li>Page « Bot » : activez « Message Content Intent » et « Server Members Intent », puis copiez le jeton.</li><li>Collez-le ci-dessus et invitez le bot sur votre serveur.</li></ol>}
            {bot && <><Check label="Vérifier la connexion" run={() => call('testDiscord')} /><Check label="Inviter le bot sur un serveur" run={async () => { await call('inviteDiscord'); return 'La page d\'invitation est ouverte dans votre navigateur.' }} /></>}
            <Field label="Serveur par défaut" value={x.discordDefaultGuild} placeholder="Nom du serveur" set={discordDefaultGuild => save({ discordDefaultGuild })} />
            <Field label="Votre identifiant Discord" value={x.discordUserId} placeholder="Pour vous déplacer entre salons vocaux" set={discordUserId => save({ discordUserId })} />
            <Note>Le bot ne lit pas vos messages privés et n'émet aucun son en vocal. Chaque message est confirmé avant l'envoi.</Note>
          </>}
        </Card>
        <div>
          <Card title="Internet">
            <Toggle label="Recherche, pages web et météo" on={x.webEnabled} set={webEnabled => save({ webEnabled })} />
            {x.webEnabled && <><Secret name="tavily" saved={d.secrets.includes('tavily')} label="Clé Tavily (facultative)" /><Note>Sans elle, la recherche se limite à Wikipédia et DuckDuckGo, sauf avec Claude qui a sa propre recherche. <Link url="https://app.tavily.com">Obtenir une clé</Link></Note></>}
          </Card>
          <Card title="Fichiers">
            <Toggle label="Chercher, ouvrir et lire vos fichiers" note="Uniquement le bureau, les documents, les téléchargements, les images, les vidéos et la musique. JARVIS ne supprime et ne remplace jamais un fichier." on={x.filesEnabled} set={filesEnabled => save({ filesEnabled })} />
            <Note>Un fichier que vous lui demandez de lire est transmis au fournisseur d'IA.</Note>
          </Card>
        </div>
      </div>
    </>
  )
}
