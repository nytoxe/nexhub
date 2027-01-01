import { net, shell } from 'electron'
import type { Secrets } from '../store'
import { fail, str, type Tool, type ToolContext } from './tool'

const get = (url: string, init: RequestInit = {}) => net.fetch(url, { signal: AbortSignal.timeout(15_000), ...init } as any).catch(() => fail('Le service ne répond pas. Vérifiez Internet.'))
const json = async (r: Response): Promise<any> => { if (!r.ok) fail(`Le service a répondu par une erreur (code ${r.status}).`); return r.json() }

const ENTITIES: Record<string, string> = { amp: '&', lt: '<', gt: '>', quot: '"', apos: '\'', nbsp: ' ', eacute: 'é', egrave: 'è', agrave: 'à', ccedil: 'ç', ecirc: 'ê', rsquo: '’', laquo: '«', raquo: '»', hellip: '…', ndash: '–', mdash: '—', euro: '€' }
const plain = (h: string) => h.replace(/<(br|\/p|\/div|\/li|\/h\d|\/tr)[^>]*>/gi, '\n').replace(/<[^>]+>/g, ' ')
  .replace(/&(#x?[\da-f]+|\w+);/gi, (all, e: string) => { const n = e[0] !== '#' ? NaN : /^#x/i.test(e) ? parseInt(e.slice(2), 16) : parseInt(e.slice(1), 10); return n > 0 && n < 0x110000 ? String.fromCodePoint(n) : ENTITIES[e] ?? all })
  .replace(/[ \t]+/g, ' ').replace(/ *\n */g, '\n').replace(/\n{3,}/g, '\n\n').trim()

async function tavily(q: string, key: string, ctx: ToolContext) {
  const r = await get('https://api.tavily.com/search', { method: 'POST', headers: { authorization: `Bearer ${key}`, 'content-type': 'application/json' }, body: JSON.stringify({ query: q, max_results: 6, include_answer: true }) })
  if (r.status === 401) fail('La clé Tavily est refusée.')
  const d = await json(r)
  return (d.answer ? `Synthèse : ${d.answer}\n\n` : '') + (d.results ?? []).map((x: any) => { ctx.rememberUrl(x.url); return `${x.title}\n${x.url}\n${String(x.content ?? '').slice(0, 900)}` }).join('\n\n')
}

async function free(q: string, ctx: ToolContext) {
  const e = encodeURIComponent(q)
  const [ddg, wiki] = await Promise.all([
    get(`https://api.duckduckgo.com/?q=${e}&format=json&no_html=1&skip_disambig=1`).then(json).then(d => { if (!d.AbstractText) return []; ctx.rememberUrl(d.AbstractURL); return [`${d.Heading} (DuckDuckGo)\n${d.AbstractURL}\n${d.AbstractText}`] }).catch(() => []),
    get(`https://fr.wikipedia.org/w/api.php?action=query&list=search&srsearch=${e}&srlimit=5&format=json&utf8=1`).then(json).then(d => (d.query?.search ?? []).map((x: any) => { const url = `https://fr.wikipedia.org/?curid=${x.pageid}`; ctx.rememberUrl(url); return `${x.title} (Wikipédia)\n${url}\n${plain(x.snippet)}` })).catch(() => []),
  ])
  const all = [...ddg, ...wiki]
  if (!all.length) fail('Aucun résultat. Sans clé Tavily, la recherche se limite à Wikipédia et aux réponses directes de DuckDuckGo.')
  return `Recherche limitée (Wikipédia et DuckDuckGo, sans clé Tavily) :\n\n${all.join('\n\n')}`
}

function publicUrl(url: string): URL {
  let u: URL
  try { u = new URL(/^[a-z]+:/i.test(url) ? url : `https://${url}`) } catch { return fail('Adresse invalide.') }
  const h = u.hostname.toLowerCase()
  const local = h === 'localhost' || h.endsWith('.local') || h.startsWith('[') || !h.includes('.') || /^(10|127|0)\.|^192\.168\.|^169\.254\.|^172\.(1[6-9]|2\d|3[01])\./.test(h)
  if (!['http:', 'https:'].includes(u.protocol) || local || u.username) fail('Seules les adresses web publiques sont autorisées.')
  return u
}

async function page(raw: string, ctx: ToolContext) {
  let url = publicUrl(raw)
  // Empêche un texte malveillant de faire envoyer des données vers une adresse de son choix.
  if (!ctx.knowsUrl(raw)) await ctx.confirmIfTainted(`Consulter la page ${url.href}`)
  const r = await get(url.href, { headers: { accept: 'text/html,text/plain,application/json' } })
  if (r.url) url = publicUrl(r.url)
  if (!r.ok) fail(`La page a répondu par une erreur (code ${r.status}).`)
  const reader = r.body!.getReader(), parts: Uint8Array[] = []
  for (let size = 0; size < 1_500_000;) { const { done, value } = await reader.read(); if (done) break; parts.push(value); size += value.length }
  void reader.cancel().catch(() => {})
  const html = Buffer.concat(parts).toString('utf8')
  const title = plain(/<title[^>]*>([\s\S]*?)<\/title>/i.exec(html)?.[1] ?? '')
  const main = /<(article|main)[\s>][\s\S]*<\/\1>/i.exec(html)?.[0] ?? html
  const text = plain(main.replace(/<(script|style|noscript|svg|nav|header|footer|form)[\s>][\s\S]*?<\/\1>/gi, ' '))
  if (text.length < 40) fail('Cette page ne contient pas de texte lisible sans navigateur.')
  return `${title}\n\n${text.slice(0, 9000)}${text.length > 9000 ? '\n(texte coupé)' : ''}`
}

const SKY: Record<number, string> = {
  0: 'ciel dégagé', 1: 'plutôt dégagé', 2: 'partiellement nuageux', 3: 'couvert', 45: 'brouillard', 48: 'brouillard givrant', 51: 'bruine légère', 53: 'bruine', 55: 'forte bruine', 56: 'bruine verglaçante', 57: 'bruine verglaçante',
  61: 'pluie faible', 63: 'pluie', 65: 'forte pluie', 66: 'pluie verglaçante', 67: 'pluie verglaçante', 71: 'neige faible', 73: 'neige', 75: 'forte neige', 77: 'neige en grains', 80: 'averses', 81: 'averses', 82: 'violentes averses',
  85: 'averses de neige', 86: 'averses de neige', 95: 'orage', 96: 'orage avec grêle', 99: 'orage avec grêle',
}
async function weather(city: string) {
  const p = (await json(await get(`https://geocoding-api.open-meteo.com/v1/search?name=${encodeURIComponent(city)}&count=1&language=fr`))).results?.[0] ?? fail(`Ville introuvable : ${city}.`)
  const r = await json(await get(`https://api.open-meteo.com/v1/forecast?latitude=${p.latitude}&longitude=${p.longitude}&timezone=auto&forecast_days=5&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m,relative_humidity_2m&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max`))
  const n = r.current, d = r.daily, sky = (c: number) => SKY[c] ?? 'temps variable'
  const days = d.time.map((t: string, i: number) => `${new Date(`${t}T12:00`).toLocaleDateString('fr-FR', { weekday: 'long', day: 'numeric', month: 'long' })} : ${sky(d.weather_code[i])}, de ${d.temperature_2m_min[i]} à ${d.temperature_2m_max[i]} °C, risque de pluie ${d.precipitation_probability_max[i] ?? 'inconnu'} %`)
  return `${p.name} (${p.country}). Maintenant : ${sky(n.weather_code)}, ${n.temperature_2m} °C, ressenti ${n.apparent_temperature} °C, vent ${n.wind_speed_10m} km/h, humidité ${n.relative_humidity_2m} %.\nPrévisions :\n${days.join('\n')}`
}

export const webTools = (secrets: Secrets): Tool[] => [
  { name: 'web_search', group: 'WEB', description: 'Cherche des informations sur Internet et renvoie des extraits. Lire ensuite une page avec read_web_page si besoin.', label: a => `Rechercher « ${a.str('query')} »`, untrusted: true, params: { query: str('Requête de recherche') }, run: (a, ctx) => { const key = secrets.get('tavily'); return key ? tavily(a.str('query'), key, ctx) : free(a.str('query'), ctx) } },
  { name: 'read_web_page', group: 'WEB', description: 'Lit le texte d\'une page web publique.', label: a => `Lire ${a.str('url')}`, untrusted: true, params: { url: str('Adresse complète') }, run: (a, ctx) => page(a.str('url'), ctx) },
  { name: 'get_weather', group: 'WEB', description: 'Météo actuelle et prévisions sur 5 jours pour une ville.', label: a => `Météo à ${a.str('city')}`, params: { city: str('Nom de la ville') }, run: a => weather(a.str('city')) },
  {
    name: 'open_website', group: 'WEB', description: 'Ouvre une page web dans le navigateur de l\'utilisateur.', label: a => `Ouvrir ${a.str('url')}`, params: { url: str('Adresse complète') },
    run: async (a, ctx) => { const u = publicUrl(a.str('url')); if (!ctx.knowsUrl(a.str('url'))) await ctx.confirmIfTainted(`Ouvrir la page ${u.href}`); await shell.openExternal(u.href); return `Page ouverte dans le navigateur : ${u.hostname}.` },
  },
  {
    name: 'open_search', group: 'WEB', description: 'Ouvre une recherche dans le navigateur ou l\'application : Google, YouTube, Spotify, Maps.', label: a => `Chercher « ${a.str('query')} » sur ${a.opt('site') ?? 'google'}`,
    params: { query: str('Recherche'), site: { type: 'string', description: 'Service', enum: ['google', 'youtube', 'spotify', 'maps'] } },
    run: async (a, ctx) => {
      const q = encodeURIComponent(a.str('query')), site = a.str('site')
      await ctx.confirmIfTainted(`Ouvrir une recherche « ${a.str('query')} »`)
      const url = ({ google: `https://www.google.com/search?q=${q}`, youtube: `https://www.youtube.com/results?search_query=${q}`, spotify: `https://open.spotify.com/search/${q}`, maps: `https://www.google.com/maps/search/${q}` } as Record<string, string>)[site] ?? fail('Service inconnu.')
      await shell.openExternal(url)
      return 'Recherche ouverte. L\'utilisateur choisit lui-même dans les résultats.'
    },
  },
  {
    name: 'compose_email', group: 'WEB', description: 'Prépare un e-mail dans la messagerie de l\'utilisateur, qui le relit et l\'envoie lui-même.', label: () => 'Préparer un e-mail', params: { to: str('Adresse du destinataire', true), subject: str('Objet'), body: str('Texte') },
    run: async (a, ctx) => {
      const to = a.opt('to') ?? ''
      if (to && !/^[^\s@?&]+@[^\s@?&]+\.[^\s@?&]+$/.test(to)) fail('Adresse e-mail invalide.')
      await ctx.confirmIfTainted(`Préparer un e-mail${to ? ` pour ${to}` : ''}`)
      await shell.openExternal(`mailto:${to}?subject=${encodeURIComponent(a.str('subject'))}&body=${encodeURIComponent(a.str('body').slice(0, 1500))}`)
      return 'E-mail préparé dans la messagerie. Il n\'est PAS envoyé : l\'utilisateur doit le relire et l\'envoyer.'
    },
  },
]
