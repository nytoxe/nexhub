import { levenshtein, normalized } from './text'

// « Jarvis » se prononce aussi bien à la française (« jarvisse ») qu'à l'anglaise (« djarvis »).
const JARVIS = [
  'ZH AA1 R V IY1 S', 'ZH AA1 R V IY0 S', 'ZH AA1 R V IH1 S', 'ZH AA1 R V IH0 S', 'JH AA1 R V IY1 S',
  'JH AA1 R V IY0 S', 'JH AA1 R V IH0 S', 'JH AA1 R V AH0 S', 'ZH AE1 R V IY1 S', 'JH AE1 R V IY0 S',
]

/** Règles d'orthographe, de la plus longue à la plus courte. */
const RULES: [string, string][] = [
  ['eau', 'OW1'], ['ille', 'IY1 Y'], ['tion', 'S Y OW1 N'], ['ch', 'SH'], ['ph', 'F'], ['th', 'T'], ['gn', 'N Y'],
  ['qu', 'K'], ['ck', 'K'], ['ou', 'UW1'], ['oi', 'W AA1'], ['au', 'OW1'], ['ai', 'EH1'], ['ei', 'EH1'], ['eu', 'ER1'],
  ['an', 'AA1 N'], ['en', 'AA1 N'], ['on', 'OW1 N'], ['in', 'AE1 N'], ['un', 'AH1 N'], ['ay', 'EY1'], ['ey', 'EY1'],
  ['ge', 'ZH EH1'], ['gi', 'ZH IY1'], ['ce', 'S EH1'], ['ci', 'S IY1'],
  ['ss', 'S'], ['ll', 'L'], ['mm', 'M'], ['nn', 'N'], ['tt', 'T'], ['rr', 'R'], ['pp', 'P'], ['ff', 'F'],
  ['a', 'AA1'], ['e', 'EH1'], ['i', 'IY1'], ['o', 'OW1'], ['u', 'UW1'], ['y', 'IY1'],
  ['b', 'B'], ['c', 'K'], ['d', 'D'], ['f', 'F'], ['g', 'G'], ['h', ''], ['j', 'ZH'], ['k', 'K'], ['l', 'L'], ['m', 'M'],
  ['n', 'N'], ['p', 'P'], ['q', 'K'], ['r', 'R'], ['s', 'S'], ['t', 'T'], ['v', 'V'], ['w', 'W'], ['x', 'K S'], ['z', 'Z'],
]

function phonemes(w: string): string {
  const out: string[] = []
  let rest = w.length > 3 && w.endsWith('e') ? w.slice(0, -1) : w
  while (rest) {
    const rule = RULES.find(([k]) => rest.startsWith(k))
    if (!rule) { rest = rest.slice(1); continue }
    if (rule[1]) out.push(rule[1])
    rest = rest.slice(rule[0].length)
  }
  return out.join(' ')
}

export const isValidPhrase = (p: string) => { const n = normalized(p); return n.length >= 4 && n.length <= 30 && !/\d/.test(n) }

/** Contenu du fichier de mots-clés du détecteur. */
export function keywords(phrase: string): string {
  let variants = ['']
  for (const w of normalized(phrase).split(' ').filter(Boolean)) {
    const options = w === 'jarvis' ? JARVIS : [phonemes(w)]
    variants = variants.flatMap(v => options.map(o => `${v} ${o}`.trim()))
  }
  const loose = [...new Set(variants.flatMap(v => [v, v.replaceAll('ZH ', 'JH ')]))].filter(Boolean)
  return loose.map(v => `${v} @WAKE`).join('\n') + '\n'
}

const LEFTOVERS = new Set(['vis', 'vise', 'visse', 'is', 's', 'rvis', 'arvis', 'ce'])

/** Enlève le mot d'activation (ou sa fin) du début de la phrase transcrite. */
export function strip(text: string, phrase: string): string {
  const wake = normalized(phrase).split(' ')
  let words = text.trim().split(/\s+/).filter(Boolean)
  let removed = 0
  while (words.length && removed < wake.length + 1) {
    const w = normalized(words[0]).replace(/ /g, '')
    const close = wake.some(t => levenshtein(w, t) <= (t.length >= 6 ? 2 : 1))
    if (!w || close || (removed === 0 && LEFTOVERS.has(w))) { words = words.slice(1); removed++ } else break
  }
  const t = words.join(' ').replace(/^[,.!? ]+/, '')
  return t.charAt(0).toUpperCase() + t.slice(1)
}

/** Sans détection préalable : n'enlève que le mot d'activation prononcé clairement en tête. */
export function stripIfPresent(text: string, phrase: string): string {
  const first = normalized(text.trim().split(/\s+/)[0] ?? '').replace(/ /g, '')
  return first.length >= 4 && levenshtein(first, normalized(phrase).split(' ')[0]) <= 1 ? strip(text, phrase) : text
}
