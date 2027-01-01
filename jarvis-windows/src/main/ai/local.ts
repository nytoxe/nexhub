import { formatDuration, normalized, parseDuration, parseNumber, similarity } from '../../shared/text'

export type Local =
  | { k: 'run'; tool: string; args: Record<string, unknown>; reply: string }
  | { k: 'say'; text: string } | { k: 'silence' } | { k: 'conversation' } | { k: 'present' } | { k: 'end' }

const politeness = /^(?:s il te plait|s il vous plait|stp|est ce que|tu peux|peux tu|pourrais tu|pouvez vous|vous pouvez|allez|vas y|et|alors) | (?:s il te plait|s il vous plait|stp|maintenant|merci)$/
const timer = /^(?:(?:re)?(?:met|mets|mettre|mettez|lance|lancer|demarre|demarrer|cree|creer|fais|programme|programmer|declenche) )?(?:moi )?(?:un |le )?(?:minuteur|timer|compte a rebours)(?: de| pour| dans| a)? (.+)$/
const stopTimer = /^(?:arrete|arreter|stoppe|stop|coupe|eteins)(?: le| la| l| les| mon)? (?:minuteur|timer|alarme|sonnerie)$/
const volumeSet = /^(?:met|mets|regle|monte|baisse)(?: moi)? (?:le )?(?:son|volume) a (.+?)(?: pour cent)?$/
const volumeUp = /^(?:monte|augmente)(?: un peu)? (?:le )?(?:son|volume)(?: un peu)?$|^plus fort$/
const volumeDown = /^(?:baisse|diminue)(?: un peu)? (?:le )?(?:son|volume)(?: un peu)?$|^moins fort$/
const mute = /^coupe (?:le )?(?:son|volume)$/
const unmute = /^(?:remets|remet|reactive) (?:le )?(?:son|volume)$/
const pause = /^(?:(?:met|mets)(?: la musique| la video)?(?: en| sur)? )?pause$/
const resume = /^(?:reprends|relance|remets)(?: la)? (?:lecture|musique|video)$/
const next = /^(?:(?:met|mets|passe)(?: a)? )?(?:la )?(?:musique|chanson|piste|video|titre|morceau)? ?(?:suivante?|d apres)$/
const lock = /^(?:verrouille|verouille|bloque)(?: moi)?(?: l| le| mon)? (?:ordinateur|ordi|pc|ecran|session)$/
const desktop = /^(?:montre|affiche)(?: moi)? le bureau$|^(?:minimise|reduis) tout(?:es les fenetres)?$/
const shot = /^(?:fais|prends|prend|fait)(?: moi)? une? (?:capture(?: d ecran)?|screenshot|screen)$/
const open = /^(?:ouvre|ouvrir|lance|lancer|demarre|va sur)(?: moi)?(?: l application| l appli| le jeu)? (.+)$/
const time = /^(?:quelle heure est il|il est quelle heure|quelle heure il est|donne moi l heure|l heure)$/
const day = /^(?:quel jour (?:sommes nous|on est|est on)|on est quel jour|quelle est la date(?: d aujourd hui)?)$/
const talk = /^(?:lance|commence|demarre|ouvre)(?: moi)? une conversation(?: avec moi)?$|^(?:on discute|discutons|parlons|parle avec moi|discute avec moi)$/
const present = /^(?:reveille toi|reveil toi|tu es la|es tu la|t es la|debout|coucou|tu m entends)$/
const end = /^(?:stop|arrete|arrete toi|tais toi|silence|merci|merci beaucoup|merci c est tout|c est tout|ce sera tout|au revoir|a plus tard|bonne nuit|laisse tomber|rien|non rien|non merci|fin de la conversation|annule)$/

/** Ordres simples et sans ambiguïté, exécutés immédiatement, sans Internet ni clé. Le reste va à l'IA. */
export function parseLocal(text: string, apps: string[]): Local | null {
  let t = normalized(text)
  if (!t) return null
  if (end.test(t)) return { k: 'end' }
  for (let i = 0; i < 3; i++) t = t.replace(politeness, '').trim()
  const run = (tool: string, args: Record<string, unknown>, reply: string): Local => ({ k: 'run', tool, args, reply })
  let m = t.match(timer)
  if (m) { const s = parseDuration(m[1]); if (s && s <= 86_400) return run('create_timer', { seconds: s }, `C'est parti pour ${formatDuration(s)}.`) }
  if (stopTimer.test(t)) return { k: 'silence' }
  m = t.match(volumeSet)
  if (m) {
    const v = ['fond', 'maximum', 'max'].includes(m[1]) ? 100 : ['moitie', 'la moitie'].includes(m[1]) ? 50 : parseNumber(m[1])
    if (v !== null && v >= 0 && v <= 100) return run('set_volume', { level: v }, `Volume à ${v} pour cent.`)
  }
  if (volumeUp.test(t)) return run('set_volume', { change: 15 }, 'Plus fort.')
  if (volumeDown.test(t)) return run('set_volume', { change: -15 }, 'Moins fort.')
  if (mute.test(t)) return run('mute', { on: true }, 'Son coupé.')
  if (unmute.test(t)) return run('mute', { on: false }, 'Son rétabli.')
  if (pause.test(t) || resume.test(t)) return run('media_control', { action: 'lecture_pause' }, 'C\'est demandé.')
  if (next.test(t)) return run('media_control', { action: 'suivant' }, 'Suivant.')
  if (lock.test(t)) return run('lock_computer', {}, 'Ordinateur verrouillé.')
  if (desktop.test(t)) return run('show_desktop', {}, 'Voici le bureau.')
  if (shot.test(t)) return run('take_screenshot', {}, 'Capture enregistrée dans vos images.')
  const d = new Date()
  if (time.test(t)) return { k: 'say', text: `Il est ${d.getHours()} heures${d.getMinutes() ? ` ${d.getMinutes()}` : ''}.` }
  if (day.test(t)) return { k: 'say', text: `Nous sommes le ${d.toLocaleDateString('fr-FR', { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric' })}.` }
  if (talk.test(t)) return { k: 'conversation' }
  if (present.test(t)) return { k: 'present' }
  m = t.match(open)
  if (m && m[1].split(' ').length <= 4) {
    let best = { n: '', s: 0 }
    for (const n of apps) { const s = similarity(m[1], n); if (s > best.s || (s === best.s && n.length < best.n.length)) best = { n, s } }
    if (best.s >= 0.9) return run('open_app', { name: best.n }, `J'ouvre ${best.n}.`)
  }
  return null
}
