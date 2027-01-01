import { execFile } from 'node:child_process'
import { mkdir, statfs, writeFile } from 'node:fs/promises'
import { cpus, freemem, totalmem, uptime } from 'node:os'
import { join } from 'node:path'
import { app, clipboard, desktopCapturer, screen, shell } from 'electron'
import { bestMatch, formatDuration } from '../../shared/text'
import type { Helper } from '../helper'
import type { Apps } from './apps'
import { bool, choice, fail, num, str, type Tool } from './tool'

const SETTINGS: Record<string, string> = {
  accueil: '', wifi: 'network-wifi', bluetooth: 'bluetooth', reseau: 'network', son: 'sound', affichage: 'display', notifications: 'notifications', batterie: 'powersleep',
  stockage: 'storagesense', applications: 'appsfeatures', demarrage: 'startupapps', micro: 'privacy-microphone', camera: 'privacy-webcam', mises_a_jour: 'windowsupdate',
  comptes: 'yourinfo', langue: 'regionlanguage', date_heure: 'dateandtime', fond_ecran: 'personalization-background', souris: 'mousetouchpad', clavier: 'keyboard', vpn: 'network-vpn', jeux: 'gaming-gamebar',
}
const go = (b: number) => `${(b / 1024 ** 3).toFixed(1).replace('.', ',')} Go`

function shutdown(...args: string[]) {
  return new Promise<void>((ok, no) => execFile('shutdown.exe', args, { windowsHide: true }, e => (e ? no(new Error('Windows a refusé cette demande.')) : ok())))
}
async function cpuLoad(): Promise<number> {
  const read = () => cpus().reduce((a, c) => { const t = c.times; return { idle: a.idle + t.idle, all: a.all + t.user + t.nice + t.sys + t.idle + t.irq } }, { idle: 0, all: 0 })
  const a = read()
  await new Promise(r => setTimeout(r, 400))
  const b = read()
  return Math.round(100 * (1 - (b.idle - a.idle) / Math.max(1, b.all - a.all)))
}

export function deviceTools(helper: Helper, apps: Apps, hidePanel: <T>(f: () => Promise<T>) => Promise<T>): Tool[] {
  interface Win { id: string; app: string; front: boolean; title: string }
  const windows = async (): Promise<Win[]> => (await helper.call('windows')).split('\n').filter(Boolean).map(l => { const [id, a, f, ...t] = l.split('\t'); return { id, app: a, front: f === '1', title: t.join(' ') } })
  const window = async (name: string): Promise<Win[]> => {
    const all = (await windows()).filter(w => w.title !== 'J.A.R.V.I.S')
    const hit = bestMatch(all, name, w => w.app, 0.75) ?? bestMatch(all, name, w => w.title, 0.75) ?? fail(`Aucune fenêtre ouverte ne correspond à « ${name} ». Fenêtres : ${[...new Set(all.map(w => w.app))].join(', ')}.`)
    return all.filter(w => w.app === hit.app)
  }

  return [
    {
      name: 'open_app', group: 'DEVICE', description: 'Ouvre une application ou un jeu installé sur l\'ordinateur.', label: a => `Ouvrir ${a.str('name')}`, params: { name: str('Nom de l\'application ou du jeu') },
      run: async a => {
        const find = (l: Awaited<ReturnType<Apps['list']>>) => bestMatch(l, a.str('name'), x => x.name)
        const hit = find(await apps.list()) ?? find(await apps.list(true)) ?? fail(`« ${a.str('name')} » n'est pas installé, ou porte un autre nom dans le menu Démarrer.`)
        await apps.launch(hit)
        return `Lancement de ${hit.name} demandé à Windows.`
      },
    },
    {
      name: 'close_app', group: 'DEVICE', description: 'Ferme les fenêtres d\'une application, comme avec la croix : elle peut proposer d\'enregistrer.', label: a => `Fermer ${a.str('name')}`, params: { name: str('Nom de l\'application') },
      run: async (a, ctx) => {
        const list = await window(a.str('name'))
        await ctx.confirmIfTainted(`Fermer ${list[0].app}`)
        for (const w of list) await helper.call('window.close', w.id)
        await new Promise(r => setTimeout(r, 1200))
        let left = 0
        for (const w of list) left += Number(await helper.call('window.exists', w.id))
        return left ? `Fermeture demandée, mais ${list[0].app} est encore ouvert : il attend peut-être une réponse, par exemple pour enregistrer.` : `${list[0].app} est fermé.`
      },
    },
    { name: 'list_windows', group: 'DEVICE', description: 'Liste les fenêtres ouvertes et indique celle au premier plan.', label: () => 'Fenêtres ouvertes', untrusted: true, params: {}, run: async () => (await windows()).map(w => `${w.app} : ${w.title}${w.front ? ' (au premier plan)' : ''}`).join('\n') || 'Aucune fenêtre ouverte.' },
    {
      name: 'control_window', group: 'DEVICE', description: 'Met une fenêtre au premier plan, la réduit ou l\'agrandit.', label: a => `${a.opt('action') === 'reduire' ? 'Réduire' : a.opt('action') === 'agrandir' ? 'Agrandir' : 'Afficher'} ${a.str('name')}`,
      params: { name: str('Nom de l\'application'), action: choice('Action', ['afficher', 'reduire', 'agrandir']) },
      run: async a => {
        const list = await window(a.str('name')), act = a.str('action')
        if (act === 'reduire') for (const w of list) await helper.call('window.minimize', w.id)
        else await helper.call(act === 'agrandir' ? 'window.maximize' : 'window.focus', list[0].id)
        return 'C\'est fait.'
      },
    },
    { name: 'show_desktop', group: 'DEVICE', description: 'Affiche le bureau, ou rétablit les fenêtres si le bureau est déjà affiché.', label: () => 'Afficher le bureau', params: {}, run: async () => { await helper.call('desktop'); return 'Raccourci « afficher le bureau » envoyé.' } },
    {
      name: 'set_volume', group: 'DEVICE', description: 'Règle le volume de Windows : level pour une valeur, change pour monter ou baisser.', label: a => (a.opt('level') ? `Volume à ${a.num('level')} %` : 'Changer le volume'),
      params: { level: num('Volume voulu, de 0 à 100', true), change: num('Variation, par exemple 15 ou -15', true) },
      run: async a => {
        const now = Number((await helper.call('volume.get')).split('\t')[0])
        const target = a.numOpt('level') ?? now + (a.numOpt('change') ?? fail('Indiquez level ou change.'))
        return `Volume à ${(await helper.call('volume.set', Math.max(0, Math.min(100, target)))).split('\t')[0]} %.`
      },
    },
    { name: 'mute', group: 'DEVICE', description: 'Coupe ou rétablit le son de Windows.', label: a => (a.bool('on') ? 'Couper le son' : 'Rétablir le son'), params: { on: bool('true pour couper', false) }, run: async a => { await helper.call('volume.mute', a.bool('on') ? 1 : 0); return a.bool('on') ? 'Son coupé.' : 'Son rétabli.' } },
    {
      name: 'media_control', group: 'DEVICE', description: 'Envoie une touche multimédia (musique, vidéo). lecture_pause est une bascule : met en pause si ça joue, relance sinon.', label: a => `Lecture : ${a.str('action').replace('_', ' / ')}`,
      params: { action: choice('Action', ['lecture_pause', 'suivant', 'precedent', 'stop']) },
      run: async a => {
        await helper.call('media', { lecture_pause: 'toggle', suivant: 'next', precedent: 'previous', stop: 'stop' }[a.str('action')] ?? fail('Action inconnue.'))
        return 'Touche multimédia envoyée. Windows n\'indique pas si une application l\'a prise en compte.'
      },
    },
    { name: 'set_brightness', group: 'DEVICE', description: 'Règle la luminosité de l\'écran.', label: a => `Luminosité à ${a.num('level')} %`, params: { level: num('De 0 à 100') }, run: async a => `Luminosité à ${await helper.call('brightness.set', a.num('level'))} %.` },
    {
      name: 'get_computer_status', group: 'DEVICE', description: 'État de l\'ordinateur : processeur, mémoire, disque, batterie, volume, programmes les plus gourmands.', label: () => 'État de l\'ordinateur', params: {},
      run: async () => {
        const [load, disk, battery, volume, top] = await Promise.all([cpuLoad(), statfs(process.env.SystemDrive ? `${process.env.SystemDrive}\\` : '/').catch(() => null), helper.call('battery').catch(() => ''), helper.call('volume.get').catch(() => ''), helper.call('processes').catch(() => '')])
        const [pct, plugged] = battery.split('\t'), [vol, muted] = volume.split('\t')
        return [
          `Processeur : ${cpus()[0]?.model.trim()}, utilisé à ${load} %.`, `Mémoire : ${go(totalmem() - freemem())} utilisés sur ${go(totalmem())}.`,
          disk && `Disque système : ${go(disk.bavail * disk.bsize)} libres sur ${go(disk.blocks * disk.bsize)}.`,
          battery ? `Batterie : ${pct} %${plugged === '1' ? ', branchée' : ''}.` : 'Pas de batterie.', volume && `Volume : ${vol} %${muted === '1' ? ', coupé' : ''}.`, `Allumé depuis ${formatDuration(Math.floor(uptime() / 60) * 60)}.`,
          top && `Programmes les plus gourmands en mémoire : ${top.split('\n').filter(Boolean).map(l => l.split('\t')).map(([n, m]) => `${n} (${m} Mo)`).join(', ')}.`,
        ].filter(Boolean).join('\n')
      },
    },
    { name: 'lock_computer', group: 'DEVICE', description: 'Verrouille la session Windows.', label: () => 'Verrouiller l\'ordinateur', params: {}, run: async (_a, ctx) => { await ctx.confirmIfTainted('Verrouiller l\'ordinateur'); await helper.call('lock'); return 'Ordinateur verrouillé.' } },
    { name: 'turn_off_screen', group: 'DEVICE', description: 'Éteint l\'écran ; il se rallume au premier mouvement de souris.', label: () => 'Éteindre l\'écran', params: {}, run: async () => { await helper.call('screen.off'); return 'Extinction de l\'écran demandée.' } },
    {
      name: 'power', group: 'DEVICE', description: 'Éteint, redémarre ou met en veille l\'ordinateur, ou annule une extinction programmée.', label: a => ({ eteindre: 'Éteindre l\'ordinateur', redemarrer: 'Redémarrer l\'ordinateur', veille: 'Mettre en veille', annuler: 'Annuler l\'extinction' } as Record<string, string>)[a.str('action')] ?? 'Alimentation',
      params: { action: choice('Action', ['eteindre', 'redemarrer', 'veille', 'annuler']), delay_minutes: num('Délai en minutes avant l\'extinction ou le redémarrage', true) },
      run: async (a, ctx) => {
        const act = a.str('action')
        if (act === 'annuler') { await shutdown('/a').catch(() => fail('Aucune extinction n\'était programmée.')); return 'Extinction annulée.' }
        if (act === 'veille') { await ctx.confirm('Mettre l\'ordinateur en veille'); setTimeout(() => helper.call('sleep').catch(() => {}), 4000); return 'Mise en veille dans quelques secondes.' }
        if (act !== 'eteindre' && act !== 'redemarrer') return fail('Action inconnue.')
        const min = Math.max(0, Math.min(1440, a.numOpt('delay_minutes') ?? 0))
        const when = min ? `dans ${formatDuration(min * 60)}` : 'dans 30 secondes'
        await ctx.confirm(`${act === 'eteindre' ? 'Éteindre' : 'Redémarrer'} l'ordinateur ${when}. Enregistrez votre travail`)
        await shutdown(act === 'eteindre' ? '/s' : '/r', '/t', String(min ? min * 60 : 30))
        return `${act === 'eteindre' ? 'Extinction' : 'Redémarrage'} ${when}. Dire « annule l'extinction » pour l'arrêter.`
      },
    },
    { name: 'empty_recycle_bin', group: 'DEVICE', description: 'Vide la corbeille, définitivement.', label: () => 'Vider la corbeille', params: {}, run: async (_a, ctx) => { await ctx.confirm('Vider définitivement la corbeille'); return `Corbeille vidée : ${await helper.call('trash.empty')} éléments supprimés.` } },
    {
      name: 'open_windows_settings', group: 'DEVICE', description: 'Ouvre une page des paramètres de Windows.', label: a => `Paramètres Windows : ${a.str('page').replace('_', ' ')}`, params: { page: choice('Page', Object.keys(SETTINGS)) },
      run: async a => { const p = SETTINGS[a.str('page')]; if (p === undefined) return fail('Page inconnue.'); await shell.openExternal(`ms-settings:${p}`); return 'Page de paramètres ouverte. L\'utilisateur fait le changement lui-même.' },
    },
    {
      name: 'take_screenshot', group: 'DEVICE', description: 'Enregistre une capture de l\'écran principal dans Images\\JARVIS.', label: () => 'Capture d\'écran', params: {},
      run: () => hidePanel(async () => {
        const d = screen.getPrimaryDisplay()
        const all = await desktopCapturer.getSources({ types: ['screen'], thumbnailSize: { width: Math.round(d.size.width * d.scaleFactor), height: Math.round(d.size.height * d.scaleFactor) } })
        const image = (all.find(s => s.display_id === String(d.id)) ?? all[0])?.thumbnail
        if (!image || image.isEmpty()) return fail('Windows n\'a pas fourni l\'image de l\'écran.')
        const dir = join(app.getPath('pictures'), 'JARVIS')
        await mkdir(dir, { recursive: true })
        const n = new Date(), two = (x: number) => String(x).padStart(2, '0')
        const file = join(dir, `Capture ${n.getFullYear()}-${two(n.getMonth() + 1)}-${two(n.getDate())} ${two(n.getHours())}h${two(n.getMinutes())}m${two(n.getSeconds())}.png`)
        await writeFile(file, image.toPNG())
        return `Capture enregistrée : ${file}`
      }),
    },
    { name: 'read_clipboard', group: 'DEVICE', description: 'Lit le texte copié dans le presse-papiers.', label: () => 'Lire le presse-papiers', untrusted: true, params: {}, run: async () => (await clipboard.readText()).slice(0, 8000) || fail('Le presse-papiers ne contient pas de texte.') },
    { name: 'copy_to_clipboard', group: 'DEVICE', description: 'Copie un texte, que l\'utilisateur pourra coller avec Ctrl+V.', label: () => 'Copier un texte', params: { text: str('Texte à copier') }, run: async a => { await clipboard.writeText(a.str('text')); return 'Texte copié.' } },
    {
      name: 'type_text', group: 'DEVICE', description: 'Écrit un texte à l\'endroit du curseur, dans la fenêtre active, comme au clavier. N\'appuie pas sur Entrée.', label: () => 'Écrire au clavier', params: { text: str('Texte à écrire') },
      run: async (a, ctx) => {
        const text = a.str('text').replace(/[\r\n]+/g, ' ')
        if (ctx.foreground) return fail('La fenêtre JARVIS est au premier plan : l\'utilisateur doit d\'abord cliquer dans l\'application où écrire.')
        await ctx.confirmIfTainted(`Écrire : « ${text.slice(0, 200)} »`)
        await helper.call('type', text)
        return 'Texte tapé dans la fenêtre active.'
      },
    },
  ]
}
