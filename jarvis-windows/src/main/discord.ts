import { app, net, shell } from 'electron'
import { bestMatch, formatDateTime, normalized } from '../shared/text'
import type { Secrets, Store } from './store'
import { choice, fail, num, str, type Args, type Tool } from './tools/tool'

interface Guild { id: string; name: string }
interface Chan { id: string; name: string; type: number }
const isVoice = (c: Chan) => c.type === 2 || c.type === 13
const isText = (c: Chan) => [0, 2, 5, 10, 11, 12, 13].includes(c.type)
const sleep = (ms: number) => new Promise(r => setTimeout(r, ms))

/** API REST officielle de Discord (v10), avec le jeton d'un bot appartenant à l'utilisateur. */
export class DiscordApi {
  private cache = new Map<string, { at: number; v: any }>()
  constructor(private secrets: Secrets) {}
  forget() { this.cache.clear() }
  async call(method: string, path: string, body?: unknown, reasons: Record<number, string> = {}): Promise<any> {
    const token = this.secrets.get('discord') ?? fail('Aucun jeton de bot Discord n\'est enregistré (écran Services).')
    for (let i = 0; i < 3; i++) {
      const r = await net.fetch(`https://discord.com/api/v10${path}`, {
        method, signal: AbortSignal.timeout(15_000), body: body === undefined ? undefined : JSON.stringify(body),
        headers: { authorization: `Bot ${token}`, 'user-agent': 'DiscordBot (https://discord.com/developers, 1.0)', ...(body === undefined ? {} : { 'content-type': 'application/json' }) },
      }).catch(() => fail('Discord ne répond pas. Vérifiez Internet.'))
      const data = await r.json().catch(() => null) as any
      if (r.ok) return data
      if (r.status === 429) {
        const wait = Number(data?.retry_after) || 1
        if (wait > 8) fail(`Discord limite les demandes : réessayez dans ${Math.ceil(wait)} secondes.`)
        await sleep(wait * 1000 + 100)
        continue
      }
      fail(reasons[r.status] ?? ({ 401: 'Discord refuse le jeton du bot : vérifiez-le dans l\'écran Services.', 403: 'Le bot n\'a pas la permission nécessaire sur ce serveur ou ce salon.', 404: 'Discord ne trouve pas cet élément.' } as Record<number, string>)[r.status] ?? `Discord a renvoyé une erreur (code ${r.status}${data?.message ? ` : ${data.message}` : ''}).`)
    }
    return fail('Discord limite trop les demandes pour le moment.')
  }
  private async cached<T>(path: string): Promise<T> {
    const c = this.cache.get(path)
    if (c && Date.now() - c.at < 60_000) return c.v
    const v = await this.call('GET', path)
    this.cache.set(path, { at: Date.now(), v })
    return v
  }
  me() { return this.call('GET', '/users/@me') as Promise<{ id: string; username: string }> }
  guilds() { return this.cached<Guild[]>('/users/@me/guilds') }
  channels(g: string) { return this.cached<Chan[]>(`/guilds/${g}/channels`) }
  async voiceChannelOf(g: string, user: string): Promise<string | null> {
    try { return (await this.call('GET', `/guilds/${g}/voice-states/${user}`, undefined, { 404: 'ABSENT' })).channel_id ?? null } catch (e) { if ((e as Error).message === 'ABSENT') return null; throw e }
  }
  move(g: string, user: string, channel: string | null) {
    return this.call('PATCH', `/guilds/${g}/members/${user}`, { channel_id: channel }, { 403: 'Le bot a besoin de la permission « Déplacer des membres » sur ce serveur.', 400: 'Vous n\'êtes pas connecté à un salon vocal de ce serveur.' })
  }
}

/**
 * Connexion temps réel officielle (Gateway) : savoir qui est en vocal, et faire
 * entrer ou sortir le BOT d'un salon. Aucun son n'est envoyé ni reçu : la voix
 * Discord exige un chiffrement de bout en bout (DAVE) que JARVIS n'implémente pas.
 */
export class DiscordGateway {
  private ws: WebSocket | null = null
  private beat?: NodeJS.Timeout
  private seq: number | null = null
  private botId = ''
  private names = new Map<string, string>()
  private voice = new Map<string, Map<string, string>>()
  private watchers = new Set<() => void>()
  botChannel: { guild: string; channel: string } | null = null
  constructor(private secrets: Secrets) {}

  private until(test: () => boolean, ms: number): Promise<boolean> {
    return new Promise(ok => {
      if (test()) return ok(true)
      const end = (v: boolean) => { clearTimeout(t); this.watchers.delete(w); ok(v) }
      const w = () => { if (test()) end(true) }
      const t = setTimeout(() => end(false), ms)
      this.watchers.add(w)
    })
  }
  private changed() { [...this.watchers].forEach(w => w()) }

  private async connect() {
    if (this.ws?.readyState === WebSocket.OPEN && this.botId) return
    this.stop()
    const token = this.secrets.get('discord') ?? fail('Aucun jeton de bot Discord n\'est enregistré.')
    const ws = this.ws = new WebSocket('wss://gateway.discord.gg/?v=10&encoding=json')
    let closed = false
    const send = (o: unknown) => { if (ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify(o)) }
    ws.onmessage = e => {
      const m = JSON.parse(String(e.data))
      if (m.s != null) this.seq = m.s
      if (m.op === 10) {
        const beat = () => send({ op: 1, d: this.seq })
        this.beat = setTimeout(() => { beat(); this.beat = setInterval(beat, m.d.heartbeat_interval) }, m.d.heartbeat_interval * Math.random())
        // Serveurs et états vocaux.
        send({ op: 2, d: { token, intents: 1 | (1 << 7), properties: { os: 'windows', browser: 'jarvis', device: 'jarvis' } } })
      } else if (m.op === 1) send({ op: 1, d: this.seq })
      else if (m.op === 7 || m.op === 9) ws.close()
      else if (m.op === 0) this.event(m.t, m.d)
    }
    ws.onclose = ws.onerror = () => { closed = true; if (this.ws === ws) { clearTimeout(this.beat); this.ws = null; this.botId = ''; this.botChannel = null } this.changed() }
    await this.until(() => !!this.botId || closed, 12_000)
    if (!this.botId) { this.stop(); fail(closed ? 'La connexion temps réel à Discord a été refusée. Vérifiez le jeton du bot.' : 'Discord n\'a pas répondu à temps.') }
  }
  private event(type: string, d: any) {
    const remember = (m: any) => { if (m?.user?.id) this.names.set(m.user.id, m.nick ?? m.user.global_name ?? m.user.username) }
    const state = (guild: string, s: any) => {
      remember(s.member)
      let map = this.voice.get(guild)
      if (!map) this.voice.set(guild, map = new Map())
      if (s.channel_id) map.set(s.user_id, s.channel_id); else map.delete(s.user_id)
      if (s.user_id === this.botId) { if (s.channel_id) this.botChannel = { guild, channel: s.channel_id }; else if (this.botChannel?.guild === guild) this.botChannel = null }
    }
    if (type === 'READY') { this.botId = d.user.id; this.voice.clear() }
    else if (type === 'GUILD_CREATE') { this.voice.set(d.id, new Map()); d.members?.forEach(remember); d.voice_states?.forEach((s: any) => state(d.id, s)) }
    else if (type === 'VOICE_STATE_UPDATE' && d.guild_id) state(d.guild_id, d)
    this.changed()
  }
  private request(guild: string, channel: string | null) { this.ws!.send(JSON.stringify({ op: 4, d: { guild_id: guild, channel_id: channel, self_mute: true, self_deaf: true } })) }
  /** Vrai uniquement si Discord a confirmé la présence du bot. */
  async join(guild: string, channel: string) { await this.connect(); this.request(guild, channel); return this.until(() => this.botChannel?.channel === channel, 8000) }
  async leave() { const c = this.botChannel; if (!c || !this.ws) return false; this.request(c.guild, null); const left = await this.until(() => !this.botChannel, 8000); this.stop(); return left }
  async who(guild: string): Promise<Map<string, string[]>> {
    await this.connect()
    if (!(await this.until(() => this.voice.has(guild), 8000))) fail('Discord n\'a pas envoyé l\'état de ce serveur à temps.')
    const out = new Map<string, string[]>()
    for (const [u, c] of this.voice.get(guild)!) if (u !== this.botId) out.set(c, [...(out.get(c) ?? []), this.names.get(u) ?? `membre ${u}`])
    if (!this.botChannel) this.stop()
    return out
  }
  stop() { clearTimeout(this.beat); const w = this.ws; this.ws = null; this.botId = ''; this.botChannel = null; w?.close() }
}

export function discordTools(api: DiscordApi, gateway: DiscordGateway, store: Store): Tool[] {
  const guild = async (name?: string): Promise<Guild> => {
    const all = await api.guilds()
    if (!all.length) fail('Le bot n\'est membre d\'aucun serveur. Invitez-le d\'abord (écran Services).')
    const wanted = name ?? (store.settings.discordDefaultGuild || undefined), names = all.map(g => g.name).join(', ')
    if (!wanted) return all.length === 1 ? all[0] : fail(`Précisez le serveur : ${names}.`)
    return bestMatch(all, wanted, g => g.name, 0.6) ?? fail(`Serveur « ${wanted} » introuvable. Serveurs du bot : ${names}.`)
  }
  const channel = async (a: Args, voice: boolean): Promise<[Guild, Chan]> => {
    const g = await guild(a.opt('server')), name = a.str('channel').replace(/^#/, '')
    const list = (await api.channels(g.id)).filter(voice ? isVoice : isText)
    const exact = list.filter(c => normalized(c.name) === normalized(name))
    // Un salon vocal contient aussi du texte : à nom égal, le salon textuel l'emporte.
    return [g, exact.find(c => isVoice(c) === voice) ?? exact[0] ?? bestMatch(list, name, c => c.name) ?? fail(`Salon « ${name} » introuvable sur ${g.name}. Salons : ${list.slice(0, 40).map(c => c.name).join(', ')}.`)]
  }
  const open = (g: string, c: string) => shell.openExternal(app.getApplicationNameForProtocol('discord://') ? `discord://-/channels/${g}/${c}` : `https://discord.com/channels/${g}/${c}`)
  const server = str('Nom du serveur ; inutile si un serveur par défaut est réglé ou si le bot n\'en a qu\'un', true)
  const t = (name: string, description: string, label: Tool['label'], params: Tool['params'], run: Tool['run'], untrusted = false): Tool => ({ name, group: 'DISCORD', description, label, params, run, untrusted })

  return [
    t('discord_list_servers', 'Liste les serveurs Discord où le bot est présent.', () => 'Discord : serveurs', {}, async () => (await api.guilds()).map(g => g.name).join('\n') || 'Le bot n\'est sur aucun serveur.', true),
    t('discord_server_info', 'Informations sur un serveur : membres, description.', () => 'Discord : informations du serveur', { server }, async a => { const g = await guild(a.opt('server')), i = await api.call('GET', `/guilds/${g.id}?with_counts=true`); return `${g.name} : ${i.approximate_member_count} membres, dont environ ${i.approximate_presence_count} en ligne. Niveau de boost ${i.premium_tier}. ${i.description ?? ''}`.trim() }, true),
    t('discord_list_channels', 'Liste les salons textuels et vocaux d\'un serveur.', () => 'Discord : salons', { server }, async a => { const g = await guild(a.opt('server')), c = await api.channels(g.id); return `Serveur ${g.name}\nTextuels : ${c.filter(x => isText(x) && !isVoice(x)).map(x => x.name).join(', ')}\nVocaux : ${c.filter(isVoice).map(x => x.name).join(', ')}` }, true),
    t('discord_list_members', 'Cherche ou liste des membres d\'un serveur.', () => 'Discord : membres', { server, query: str('Début du nom à chercher', true) }, async a => {
      const g = await guild(a.opt('server')), q = a.opt('query')
      const list = await api.call('GET', q ? `/guilds/${g.id}/members/search?limit=20&query=${encodeURIComponent(q)}` : `/guilds/${g.id}/members?limit=100`, undefined, { 403: 'Pour lister les membres, activez « Server Members Intent » dans la page Bot du portail développeur Discord.' })
      return list.map((m: any) => `${m.nick ?? m.user.global_name ?? m.user.username} (@${m.user.username}, identifiant ${m.user.id})${m.user.bot ? ' [bot]' : ''}`).join('\n') || 'Aucun membre trouvé.'
    }, true),
    t('discord_read_messages', 'Lit les derniers messages d\'un salon.', a => `Lire #${a.str('channel')}`, { channel: str('Nom du salon'), server, limit: num('Nombre de messages, 25 par défaut', true) }, async a => {
      const [g, c] = await channel(a, false)
      const list: any[] = await api.call('GET', `/channels/${c.id}/messages?limit=${Math.max(1, Math.min(100, a.numOpt('limit') ?? 25))}`)
      if (!list.length) return `Aucun message dans #${c.name}.`
      const body = (m: any) => `${m.content ?? ''}${m.attachments?.length ? ` [${m.attachments.length} pièce(s) jointe(s)]` : ''}${(m.embeds ?? []).map((e: any) => e.title ?? e.description?.slice(0, 200)).filter(Boolean).map((x: string) => ` [${x}]`).join('')}`.trim()
      return `Messages de #${c.name} (${g.name}), du plus ancien au plus récent :\n${list.toReversed().map(m => `[${m.id}] ${m.author.global_name ?? m.author.username}, ${formatDateTime(Date.parse(m.timestamp))} : ${body(m) || '(contenu non visible)'}`).join('\n')}`
        + (list.filter(m => !body(m)).length > list.length / 2 ? '\nLe contenu est masqué : activez « Message Content Intent » dans la page Bot du portail développeur Discord.' : '')
    }, true),
    t('discord_send_message', 'Envoie un message dans un salon, ou répond à un message, au nom du bot.', a => `Écrire dans #${a.str('channel')}`, { channel: str('Nom du salon'), text: str('Message'), server, reply_to: str('Identifiant du message auquel répondre, donné par discord_read_messages', true) }, async (a, ctx) => {
      const [g, c] = await channel(a, false), text = a.str('text'), reply = a.opt('reply_to')
      if (text.length > 2000) fail('Discord limite les messages à 2000 caractères.')
      await ctx.confirm(`Envoyer dans #${c.name} sur ${g.name} : « ${text} »`)
      // Jamais de @everyone ni de mention de rôle déclenchée par une dictée.
      const r = await api.call('POST', `/channels/${c.id}/messages`, { content: text, allowed_mentions: { parse: ['users'] }, ...(reply ? { message_reference: { message_id: reply } } : {}) })
      if (!r?.id) fail('Discord n\'a pas confirmé l\'envoi.')
      return `Message envoyé dans #${c.name} (${g.name}), signé par le bot. Discord a confirmé l'envoi.`
    }),
    t('discord_open_channel', 'Ouvre un salon dans l\'application Discord.', a => `Ouvrir #${a.str('channel')} dans Discord`, { channel: str('Nom du salon'), server }, async a => { const [g, c] = await channel(a, false); await open(g.id, c.id); return `Salon #${c.name} ouvert dans Discord.` }),
    t('discord_who_is_in_voice', 'Indique qui se trouve dans les salons vocaux d\'un serveur.', () => 'Discord : présence en vocal', { server }, async a => {
      const g = await guild(a.opt('server')), names = new Map((await api.channels(g.id)).map(c => [c.id, c.name]))
      return [...await gateway.who(g.id)].map(([c, p]) => `${names.get(c) ?? 'salon'} : ${p.join(', ')}`).join('\n') || `Personne n'est en vocal sur ${g.name}.`
    }, true),
    t('discord_join_voice', 'Rejoint un salon vocal. who=user (par défaut) : place l\'utilisateur dans le salon s\'il est déjà en vocal, sinon ouvre le salon dans Discord. who=bot : y affiche le bot, sans son.', a => `Rejoindre le vocal ${a.str('channel')}`, { channel: str('Nom du salon vocal'), server, who: choice('Qui rejoint', ['user', 'bot'], true) }, async a => {
      const [g, c] = await channel(a, true), me = store.settings.discordUserId
      if (a.opt('who') === 'bot') return (await gateway.join(g.id, c.id)) ? `Le bot est présent dans ${c.name} (${g.name}), confirmé par Discord. Il n'émet et n'écoute aucun son.` : fail(`Discord n'a pas confirmé l'entrée du bot dans ${c.name}. Vérifiez sa permission « Se connecter ».`)
      if (me && await api.voiceChannelOf(g.id, me).catch(() => null)) { await api.move(g.id, me, c.id); return `L'utilisateur était déjà en vocal : il a été déplacé dans ${c.name}.` }
      await open(g.id, c.id)
      return `Salon vocal ${c.name} demandé à Discord. JARVIS ne peut pas vérifier la connexion : si Discord ne l'a pas fait, l'utilisateur doit cliquer sur le salon.`
    }),
    t('discord_leave_voice', 'Quitte le vocal. who=user (par défaut) déconnecte l\'utilisateur, who=bot fait sortir le bot.', () => 'Quitter le vocal', { server, who: choice('Qui quitte', ['user', 'bot'], true) }, async a => {
      if (a.opt('who') === 'bot') { if (!gateway.botChannel) fail('Le bot n\'est dans aucun salon vocal.'); return (await gateway.leave()) ? 'Le bot a quitté le salon vocal.' : fail('Discord n\'a pas confirmé la sortie du bot.') }
      const me = store.settings.discordUserId || fail('Pour cela, indiquez votre identifiant Discord dans l\'écran Services et donnez au bot la permission « Déplacer des membres ».')
      const g = await guild(a.opt('server'))
      if (!(await api.voiceChannelOf(g.id, me))) fail(`L'utilisateur n'est dans aucun salon vocal de ${g.name}.`)
      await api.move(g.id, me, null)
      return `L'utilisateur a été déconnecté du vocal de ${g.name}.`
    }),
  ]
}
