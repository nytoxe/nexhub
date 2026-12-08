// Authentification via l'API REST Supabase (GoTrue). Nécessite VOTRE projet Supabase (URL + clé « anon », publique par conception).
// Les jetons restent dans le processus principal ; l'interface ne les voit jamais.
export interface Sess { access_token: string; refresh_token: string; expires_at: number; user: { id: string; email?: string; email_confirmed_at?: string | null; user_metadata?: { pseudo?: string } } }
export interface Vault { load(): Sess | null; save(s: Sess | null): void }
type R = { ok: boolean; error?: string; needsConfirm?: boolean }

export class Account {
  private mem: Sess | null = null
  constructor(private cfg: () => { url: string; key: string }, private vault: Vault) { this.mem = vault.load() }
  private base() { const { url, key } = this.cfg(); return url && key && /^https:\/\//.test(url) ? { url: url.replace(/\/+$/, ''), key } : null }
  configured() { return !!this.base() }
  state() { const u = this.mem?.user; return { configured: this.configured(), loggedIn: !!u, email: u?.email ?? null, emailVerified: !!u?.email_confirmed_at, pseudo: u?.user_metadata?.pseudo ?? null } }
  private async req(p: string, method: string, body?: unknown, token?: string): Promise<{ ok: boolean; json: any }> {
    const b = this.base(); if (!b) return { ok: false, json: { msg: 'Supabase non configuré (URL et clé requises dans Compte)' } }
    try {
      const res = await fetch(b.url + p, { method, headers: { 'Content-Type': 'application/json', apikey: b.key, ...(token ? { Authorization: `Bearer ${token}` } : {}) }, body: body ? JSON.stringify(body) : undefined, signal: AbortSignal.timeout(15000) })
      const t = await res.text(); let json: any = {}; try { json = t ? JSON.parse(t) : {} } catch { /* vide */ }
      return { ok: res.ok, json }
    } catch { return { ok: false, json: { msg: 'Serveur injoignable' } } }
  }
  private err(j: any) { return String(j?.error_description ?? j?.msg ?? j?.message ?? j?.error ?? 'Erreur').slice(0, 200) }
  private keep(j: any) {
    if (!j?.access_token) return false
    this.mem = { access_token: j.access_token, refresh_token: j.refresh_token, expires_at: j.expires_at ?? Math.floor(Date.now() / 1000) + (j.expires_in ?? 3600), user: j.user }
    this.vault.save(this.mem); return true
  }
  private async token(): Promise<string | null> {
    if (!this.mem) return null
    if (this.mem.expires_at - 60 < Date.now() / 1000) {
      const r = await this.req('/auth/v1/token?grant_type=refresh_token', 'POST', { refresh_token: this.mem.refresh_token })
      if (!r.ok || !this.keep(r.json)) { this.mem = null; this.vault.save(null); return null }
    }
    return this.mem!.access_token
  }
  async signUp(email: string, password: string, pseudo: string): Promise<R> {
    if (password.length < 8) return { ok: false, error: 'Mot de passe : 8 caractères minimum' }
    const r = await this.req('/auth/v1/signup', 'POST', { email, password, data: { pseudo } })
    if (!r.ok) return { ok: false, error: this.err(r.json) }
    return this.keep(r.json) ? { ok: true } : { ok: true, needsConfirm: true }
  }
  async signIn(email: string, password: string): Promise<R> {
    const r = await this.req('/auth/v1/token?grant_type=password', 'POST', { email, password })
    return r.ok && this.keep(r.json) ? { ok: true } : { ok: false, error: this.err(r.json) }
  }
  async recover(email: string): Promise<R> { const r = await this.req('/auth/v1/recover', 'POST', { email }); return r.ok ? { ok: true } : { ok: false, error: this.err(r.json) } }
  private async update(body: object): Promise<R> {
    const t = await this.token(); if (!t) return { ok: false, error: 'Non connecté' }
    const r = await this.req('/auth/v1/user', 'PUT', body, t)
    if (!r.ok) return { ok: false, error: this.err(r.json) }
    if (this.mem && r.json?.id) { this.mem.user = r.json; this.vault.save(this.mem) }
    return { ok: true }
  }
  updatePassword(password: string): Promise<R> { return password.length < 8 ? Promise.resolve({ ok: false, error: 'Mot de passe : 8 caractères minimum' }) : this.update({ password }) }
  updatePseudo(pseudo: string): Promise<R> { return this.update({ data: { pseudo } }) }
  async refreshUser(): Promise<void> {
    const t = await this.token(); if (!t) return
    const r = await this.req('/auth/v1/user', 'GET', undefined, t)
    if (r.ok && this.mem) { this.mem.user = r.json; this.vault.save(this.mem) }
  }
  async signOut(all = false): Promise<R> {
    const t = this.mem?.access_token
    if (t) await this.req(`/auth/v1/logout?scope=${all ? 'global' : 'local'}`, 'POST', undefined, t)
    this.mem = null; this.vault.save(null); return { ok: true }
  }
}
