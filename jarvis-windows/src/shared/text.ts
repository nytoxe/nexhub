/** Minuscules, sans accents ni ponctuation : « Général ! » → « general ». */
export const normalized = (s: string) =>
  s.toLowerCase().normalize('NFD').replace(/\p{Mn}+/gu, '').replace(/œ/g, 'oe').replace(/æ/g, 'ae').replace(/[^a-z0-9]+/g, ' ').trim()

export function levenshtein(a: string, b: string): number {
  if (a === b) return 0
  let prev = Array.from({ length: b.length + 1 }, (_, i) => i)
  for (let i = 1; i <= a.length; i++) {
    const cur = [i]
    for (let j = 1; j <= b.length; j++) cur[j] = Math.min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1))
    prev = cur
  }
  return prev[b.length]
}

/** Score de ressemblance entre 0 et 1, tolérant aux fautes de la reconnaissance vocale. */
export function similarity(query: string, candidate: string): number {
  const q = normalized(query).replace(/ /g, '')
  const c = normalized(candidate).replace(/ /g, '')
  if (!q || !c) return 0
  if (q === c) return 1
  if (normalized(candidate).split(' ').includes(normalized(query))) return 0.92
  if (q.length >= 3 && c.startsWith(q)) return 0.9
  if (q.length >= 4 && c.includes(q)) return 0.82
  if (c.length >= 4 && q.includes(c)) return 0.75
  return 1 - levenshtein(q, c) / Math.max(q.length, c.length)
}

/** Meilleur candidat, le plus court à égalité, ou undefined si rien ne ressemble assez. */
export function bestMatch<T>(list: T[], query: string, name: (t: T) => string, min = 0.68): T | undefined {
  let best: { t: T; s: number; l: number } | undefined
  for (const t of list) {
    const n = name(t)
    const s = similarity(query, n)
    if (s >= min && (!best || s > best.s || (s === best.s && n.length < best.l))) best = { t, s, l: n.length }
  }
  return best?.t
}

const clock = (d: Date) => d.toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' })

export function formatDateTime(ms: number): string {
  const d = new Date(ms)
  const day = (x: Date) => new Date(x.getFullYear(), x.getMonth(), x.getDate()).getTime()
  const diff = Math.round((day(d) - day(new Date())) / 86_400_000)
  if (diff === 0) return `aujourd'hui à ${clock(d)}`
  if (diff === 1) return `demain à ${clock(d)}`
  if (diff === -1) return `hier à ${clock(d)}`
  return `${d.toLocaleDateString('fr-FR', { weekday: 'long', day: 'numeric', month: 'long' })} à ${clock(d)}`
}

export const nowForPrompt = () => {
  const d = new Date()
  return `${d.toLocaleDateString('fr-FR', { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric' })}, ${clock(d)} (${Intl.DateTimeFormat().resolvedOptions().timeZone})`
}

/** Accepte 2026-05-04T18:30, 2026-05-04 18:30 ou 2026-05-04 (heure locale si aucun fuseau). */
export function parseLocalDateTime(text: string): number | null {
  let t = text.trim().replace(' ', 'T')
  if (/^\d{4}-\d{2}-\d{2}$/.test(t)) t += 'T00:00'
  if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}/.test(t)) return null
  const ms = new Date(t).getTime()
  return Number.isNaN(ms) ? null : ms
}

export function formatDuration(totalSeconds: number): string {
  const s = Math.max(0, Math.round(totalSeconds))
  const unit = (n: number, w: string) => (n === 0 ? null : `${n} ${w}${n > 1 ? 's' : ''}`)
  return [unit(Math.floor(s / 3600), 'heure'), unit(Math.floor((s % 3600) / 60), 'minute'), unit(s % 60, 'seconde')].filter(Boolean).join(' ') || '0 seconde'
}

/** Retire la mise en forme et ce qui se lit mal à voix haute. */
export const forSpeech = (s: string) => s
  .replace(/```[\s\S]*?```/g, ' (extrait de code affiché à l\'écran) ')
  .replace(/\[([^\]]+)\]\([^)]*\)/g, '$1')
  .replace(/https?:\/\/\S+/g, '')
  .replace(/^\s{0,3}#{1,6}\s*/gm, '')
  .replace(/^\s*[-*•]\s+/gm, '')
  .replace(/[*_`~|>]/g, '')
  .replace(/\b(\d{1,2})[:h](\d{2})\b/g, (_, h, m) => `${+h} heures${+m ? ` ${+m}` : ''}`)
  .replace(/(?<=\d)\s?°\s?C?/g, ' degrés')
  .replace(/(?<=\d)\s?%/g, ' pour cent')
  .replace(/(?<=\d)\s?€/g, ' euros')
  .replace(/(?<=\d)\s?km\/h/g, ' kilomètres heure')
  .replace(/[\u{1F000}-\u{1FAFF}\u{2600}-\u{27BF}\u{FE0F}\u{200D}]/gu, '')
  .replace(/[ \t]+/g, ' ')
  .trim()

/** Découpe une réponse en phrases au fil de l'écriture. */
export class SentenceSplitter {
  private buffer = ''
  private first = true
  constructor(private out: (s: string) => void) {}
  add(text: string) {
    this.buffer += text
    for (let cut = this.cut(); cut; cut = this.cut()) {
      const piece = this.buffer.slice(0, cut)
      this.buffer = this.buffer.slice(cut)
      this.emit(piece)
    }
  }
  private cut(): number {
    for (let i = 0; i < this.buffer.length - 1; i++) {
      const c = this.buffer[i]
      if (c === '\n' && i > 0) return i + 1
      const space = /\s/.test(this.buffer[i + 1])
      if ('.!?…'.includes(c) && space && i >= 10) return i + 1
      // Première réponse : on démarre dès une virgule pour réduire l'attente.
      if (this.first && c === ',' && space && i >= 18) return i + 1
    }
    return 0
  }
  flush() { const b = this.buffer; this.buffer = ''; this.emit(b) }
  private emit(raw: string) {
    const t = forSpeech(raw)
    if (/[\p{L}\p{N}]/u.test(t)) { this.first = false; this.out(t) }
  }
}

// --- Nombres français ---------------------------------------------------------

const UNITS: Record<string, number> = {
  zero: 0, un: 1, une: 1, deux: 2, trois: 3, quatre: 4, cinq: 5, six: 6, sept: 7, huit: 8, neuf: 9, dix: 10, onze: 11, douze: 12, treize: 13,
  quatorze: 14, quinze: 15, seize: 16, vingt: 20, vingts: 20, trente: 30, quarante: 40, cinquante: 50, soixante: 60, septante: 70, huitante: 80, nonante: 90,
}

/** Lit un nombre déjà normalisé (0 à 9999) ; null si ce n'est pas entièrement un nombre. */
export function parseNumber(text: string): number | null {
  const words = text.split(/[ -]/).filter(Boolean)
  if (!words.length) return null
  let total = 0, current = 0, seen = false
  for (const w of words) {
    if (w === 'et') { if (!seen) return null; continue }
    if (w === 'cent' || w === 'cents') { current = Math.max(1, current) * 100; seen = true; continue }
    if (w === 'mille') { total += Math.max(1, current) * 1000; current = 0; seen = true; continue }
    const v = UNITS[w] ?? (/^\d{1,6}$/.test(w) ? +w : undefined)
    if (v === undefined) return null
    // quatre-vingt(s) : multiplication et non addition
    current = v === 20 && current % 100 === 4 ? current - 4 + 80 : current + v
    seen = true
  }
  return seen ? total + current : null
}

const NUM = '((?:\\d+|[a-z]+)(?: (?:\\d+|[a-z]+)){0,4}?)'
const DURATION = new RegExp(`^(?:${NUM} (?:heures?|h))?(?: ?(?:et )?${NUM} (?:minutes?|min|mn))?(?: ?(?:et )?${NUM} (?:secondes?|sec|s))?$`)
const FIXED: Record<string, number> = {
  'une demi heure': 1800, 'demi heure': 1800, 'une demie heure': 1800, 'un quart d heure': 900, 'quart d heure': 900, 'trois quarts d heure': 2700,
  'une minute et demie': 90, 'une minute et demi': 90, 'une heure et demie': 5400, 'une heure et demi': 5400, 'une heure et quart': 4500,
}

/** Durée en secondes : « une heure et quart », « 5 minutes 30 », « 2 min 10 sec ». */
export function parseDuration(raw: string): number | null {
  const text = raw.trim().replace(/(\d)(h|min|mn|s|sec)\b/g, '$1 $2')
  if (FIXED[text]) return FIXED[text]
  let m = text.match(new RegExp(`^${NUM} (heures?|minutes?) et demie?$`))
  if (m) { const n = parseNumber(m[1]); return n === null ? null : m[2].startsWith('h') ? n * 3600 + 1800 : n * 60 + 30 }
  m = text.match(new RegExp(`^${NUM} (heures?|h|minutes?|min) ${NUM}$`))
  if (m) {
    const a = parseNumber(m[1]), b = parseNumber(m[3])
    if (a !== null && b !== null && b < 60) return m[2].startsWith('h') ? a * 3600 + b * 60 : a * 60 + b
  }
  m = text.match(DURATION)
  if (!m) return null
  let total = 0
  for (const [i, f] of [[1, 3600], [2, 60], [3, 1]]) {
    if (!m[i]) continue
    const n = parseNumber(m[i])
    if (n === null) return null
    total += n * f
  }
  return total > 0 ? total : null
}
