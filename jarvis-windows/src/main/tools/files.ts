import { mkdir, readdir, readFile, stat, writeFile } from 'node:fs/promises'
import { basename, extname, join, resolve, sep } from 'node:path'
import { app, shell } from 'electron'
import { formatDateTime, normalized, similarity } from '../../shared/text'
import { choice, fail, str, type Tool } from './tool'

const PLACES = { bureau: 'desktop', documents: 'documents', telechargements: 'downloads', images: 'pictures', videos: 'videos', musique: 'music' } as const
const RUNNABLE = new Set(['.exe', '.bat', '.cmd', '.com', '.ps1', '.vbs', '.js', '.jse', '.wsf', '.msi', '.msix', '.scr', '.reg', '.lnk', '.url', '.hta', '.jar', '.pif', '.cpl', '.appref-ms'])
const TEXT = new Set(['.txt', '.md', '.csv', '.log', '.json', '.ini', '.xml', '.srt', '.lua', '.py', '.html', '.yml', '.yaml'])
const roots = () => Object.values(PLACES).map(p => app.getPath(p))

/** Seuls les dossiers personnels habituels sont accessibles. */
function inside(path: string): string {
  const full = resolve(path)
  if (!roots().some(r => full === r || full.toLowerCase().startsWith((r + sep).toLowerCase()))) fail('JARVIS n\'accède qu\'au bureau, aux documents, aux téléchargements, aux images, aux vidéos et à la musique.')
  return full
}

async function search(query: string): Promise<{ path: string; score: number; at: number }[]> {
  const words = normalized(query).split(' ').filter(Boolean)
  const found: { path: string; score: number; at: number }[] = []
  const deadline = Date.now() + 6000
  let queue = roots().map(dir => ({ dir, depth: 0 }))
  const seen = new Set<string>()
  while (queue.length && Date.now() < deadline) {
    const batch = queue.splice(0, 24)
    await Promise.all(batch.map(async ({ dir, depth }) => {
      if (seen.has(dir.toLowerCase())) return
      seen.add(dir.toLowerCase())
      for (const e of await readdir(dir, { withFileTypes: true }).catch(() => [])) {
        if (e.name.startsWith('.') || e.name === 'node_modules' || e.name === 'AppData' || e.isSymbolicLink()) continue
        const path = join(dir, e.name), n = normalized(e.name)
        const score = words.every(w => n.includes(w)) ? 1 : similarity(query, basename(e.name, extname(e.name)))
        if (score >= 0.75) found.push({ path, score, at: 0 })
        if (e.isDirectory() && depth < 6) queue.push({ dir: path, depth: depth + 1 })
      }
    }))
  }
  const top = found.sort((a, b) => b.score - a.score).slice(0, 40)
  for (const f of top) f.at = (await stat(f.path).catch(() => null))?.mtimeMs ?? 0
  return top.sort((a, b) => b.score - a.score || b.at - a.at).slice(0, 15)
}

export const fileTools: Tool[] = [
  {
    name: 'find_files', group: 'FILES', description: 'Cherche des fichiers ou dossiers par leur nom dans les dossiers personnels.', label: a => `Chercher le fichier « ${a.str('query')} »`, untrusted: true, params: { query: str('Mots du nom du fichier') },
    run: async a => (await search(a.str('query'))).map(f => `${f.path} (modifié ${formatDateTime(f.at)})`).join('\n') || 'Aucun fichier trouvé.',
  },
  {
    name: 'open_file', group: 'FILES', description: 'Ouvre un fichier ou un dossier, avec le chemin donné par find_files.', label: a => `Ouvrir ${basename(a.str('path'))}`, params: { path: str('Chemin complet') },
    run: async (a, ctx) => {
      const p = inside(a.str('path'))
      if (!(await stat(p).catch(() => null))) fail('Ce fichier n\'existe pas.')
      if (RUNNABLE.has(extname(p).toLowerCase())) await ctx.confirm(`Lancer le programme ${basename(p)}`)
      const error = await shell.openPath(p)
      if (error) fail(`Windows n'a pas pu l'ouvrir : ${error}`)
      return `${basename(p)} est ouvert.`
    },
  },
  {
    name: 'open_folder', group: 'FILES', description: 'Ouvre un dossier personnel dans l\'explorateur.', label: a => `Ouvrir le dossier ${a.str('folder')}`, params: { folder: choice('Dossier', Object.keys(PLACES)) },
    run: async a => {
      const key = PLACES[a.str('folder') as keyof typeof PLACES] ?? fail('Dossier inconnu.')
      const error = await shell.openPath(app.getPath(key))
      if (error) fail(error)
      return 'Dossier ouvert.'
    },
  },
  {
    name: 'read_text_file', group: 'FILES', description: 'Lit un petit fichier texte (txt, md, csv, json, code…), avec le chemin donné par find_files.', label: a => `Lire ${basename(a.str('path'))}`, untrusted: true, params: { path: str('Chemin complet') },
    run: async (a, ctx) => {
      const p = inside(a.str('path'))
      if (!TEXT.has(extname(p).toLowerCase())) fail('Ce type de fichier ne peut pas être lu comme du texte.')
      await ctx.confirmIfTainted(`Lire le fichier ${basename(p)}`)
      const t = await readFile(p, 'utf8').catch(() => fail('Ce fichier est illisible.'))
      return t.slice(0, 9000) + (t.length > 9000 ? '\n(texte coupé)' : '')
    },
  },
  {
    name: 'create_note', group: 'FILES', description: 'Crée un fichier texte dans Documents\\JARVIS. N\'écrase jamais un fichier existant.', label: a => `Créer la note « ${a.str('title')} »`, params: { title: str('Titre court'), content: str('Contenu') },
    run: async (a, ctx) => {
      await ctx.confirmIfTainted(`Créer la note « ${a.str('title')} »`)
      const dir = join(app.getPath('documents'), 'JARVIS')
      await mkdir(dir, { recursive: true })
      const name = a.str('title').replace(/[<>:"/\\|?*\x00-\x1f]/g, ' ').trim().replace(/[. ]+$/, '').slice(0, 80) || 'Note'
      for (let i = 1; i < 100; i++) {
        const file = join(dir, `${name}${i > 1 ? ` (${i})` : ''}.txt`)
        try { await writeFile(file, a.str('content').replace(/\r?\n/g, '\r\n'), { flag: 'wx' }); return `Note enregistrée : ${file}` } catch (e) { if ((e as NodeJS.ErrnoException).code !== 'EEXIST') fail('Windows a refusé d\'enregistrer la note.') }
      }
      return fail('Trop de notes portent déjà ce titre.')
    },
  },
]
