// Modes d'optimisation : analyse réelle -> plan de changements -> application validée -> historique restaurable.
import { ActionKind, assertAllowedAction, GuardError, isProtectedProcess } from './guard'
import * as A from './actions'
import * as S from './system'

export type ModeId = 'minimal' | 'standard' | 'extreme' | 'ultra'
export const LEVEL: Record<ModeId, number> = { minimal: 1, standard: 2, extreme: 3, ultra: 4 }
export const MODES = [
  { id: 'minimal', name: 'MINIMAL', risk: 'Très faible', summary: 'Optimisation légère et très sûre.', actions: ['Nettoyage des fichiers temporaires utilisateur', 'Vidage du cache NexHub', 'Liste des programmes au démarrage', 'Analyse des ressources et applications en arrière-plan'] },
  { id: 'standard', name: 'STANDARD', risk: 'Faible', summary: 'Optimisation équilibrée, tout est validé par vous.', actions: ['Tout Minimal', 'Fermeture proposée des applications gourmandes en RAM', 'Désactivation (réversible) d\'applications au démarrage', 'Analyse des services tiers et conseils Windows'] },
  { id: 'extreme', name: 'EXTRÊME', risk: 'Modéré (contrôlé)', summary: 'Pour les gamers : liste des changements avant application, restauration possible.', actions: ['Tout Standard', 'Point de restauration Windows (droits admin)', 'Plan d\'alimentation Hautes performances (temporaire, restaurable)', 'Fermeture proposée d\'applications d\'arrière-plan'] },
  { id: 'ultra', name: 'ULTRA', risk: 'Avancé (jamais de protection Windows retirée)', summary: 'Diagnostic approfondi pour utilisateurs expérimentés.', actions: ['Tout Extrême', 'Diagnostic CPU/GPU/RAM/disque/réseau et goulots d\'étranglement', 'Analyse du stockage et des pilotes', 'Rapport avant/après et explications détaillées'] }
] as const

export interface PlanItem { id: string; kind: ActionKind; label: string; detail: string; why: string; risk: 'aucun' | 'faible' | 'modéré'; checked: boolean; restorable: boolean; payload: Record<string, unknown> }
export interface RestoreAction { type: 'startup-enable' | 'relaunch' | 'power-plan'; scope?: string; name?: string; path?: string; guid?: string; label: string }
export interface ScanCtx { temp?: { bytes: number; files: number }; startup?: S.StartupEntry[]; procs?: S.Proc[]; powerGuid?: string | null; admin?: boolean }

export function buildPlan(mode: ModeId, c: ScanCtx): PlanItem[] {
  const lv = LEVEL[mode]; const plan: PlanItem[] = []
  if (c.temp && c.temp.bytes > 0) plan.push({ id: 'temp', kind: 'clean-temp', label: 'Nettoyer les fichiers temporaires', detail: `${c.temp.files} fichiers (${(c.temp.bytes / 1048576).toFixed(0)} Mo), uniquement le dossier Temp utilisateur, fichiers de plus d'1 h`, why: 'Libère de l\'espace. Non restaurable (fichiers temporaires).', risk: 'aucun', checked: true, restorable: false, payload: {} })
  plan.push({ id: 'cache', kind: 'clear-cache', label: 'Vider le cache de NexHub', detail: 'Cache interne de l\'application', why: 'Sans effet sur vos données ni vos jeux.', risk: 'aucun', checked: true, restorable: false, payload: {} })
  if (lv >= 2) {
    for (const s of (c.startup ?? []).filter(s => s.canToggle && !s.disabled).slice(0, 12))
      plan.push({ id: `startup:${s.name}`, kind: 'startup-disable', label: `Ne plus lancer « ${s.name} » au démarrage`, detail: s.command.slice(0, 120), why: 'Réduit le temps de démarrage et la RAM. Réversible (réactivation depuis l\'historique).', risk: 'faible', checked: false, restorable: true, payload: { scope: s.scope, name: s.name } })
    const minRam = lv >= 3 ? 150 : 400
    for (const p of (c.procs ?? []).filter(p => p.kind === 'app' || (lv >= 3 && p.kind === 'background' && !!p.path)).filter(p => p.ramMB >= minRam && !isProtectedProcess(p.name, p.path).blocked).slice(0, 8))
      plan.push({ id: `close:${p.name}`, kind: 'close-process', label: `Fermer « ${p.title ?? p.name} » (${p.ramMB} Mo)`, detail: p.path ?? p.name, why: 'Demande de fermeture normale (jamais forcée). Un travail non enregistré peut être perdu : à vous de valider.', risk: 'modéré', checked: false, restorable: !!p.path, payload: { name: p.name, pids: p.pids, path: p.path ?? null } })
  }
  if (lv >= 3) {
    plan.push({ id: 'restore-point', kind: 'restore-point', label: 'Créer un point de restauration Windows', detail: c.admin ? 'Droits administrateur détectés' : 'Nécessite de lancer NexHub en administrateur : sinon l\'étape échouera et sera signalée', why: 'Filet de sécurité avant les changements. Windows limite en général à un point par 24 h.', risk: 'aucun', checked: !!c.admin, restorable: false, payload: {} })
    if (c.powerGuid) plan.push({ id: 'power-high', kind: 'power-plan', label: 'Plan d\'alimentation « Hautes performances »', detail: 'Remis automatiquement sur votre plan actuel via l\'historique', why: 'Évite la limitation CPU. Consomme plus d\'énergie. Effet FPS non garanti.', risk: 'faible', checked: false, restorable: true, payload: { target: 'high', previous: c.powerGuid } })
  }
  return plan
}

export interface ScanResult { mode: ModeId; ts: number; steps: { label: string; ms: number; ok: boolean }[]; findings: Record<string, unknown>; plan: PlanItem[]; before: S.Sample }
type Step = { min: number; label: string; run: (f: Record<string, unknown>, c: ScanCtx) => Promise<void> }
const STEPS: Step[] = [
  { min: 1, label: 'Analyse des ressources système', run: async f => { f.resources = S.sample() } },
  { min: 1, label: 'Fichiers temporaires', run: async (f, c) => { c.temp = await A.scanTemp(); f.temp = c.temp } },
  { min: 1, label: 'Programmes au démarrage', run: async (f, c) => { c.startup = await S.listStartup(); f.startup = c.startup } },
  { min: 1, label: 'Applications et processus en cours', run: async (f, c) => { c.procs = await S.listProcesses(); f.processes = c.procs.slice(0, 15) } },
  { min: 2, label: 'Services tiers au démarrage automatique', run: async f => { f.services = await S.listThirdPartyServices() } },
  { min: 2, label: 'Espace disque et réglages Windows', run: async f => { const i = await S.staticInfo(); f.disks = i.disks; f.tweaks = await S.windowsTweaks() } },
  { min: 3, label: 'Plan d\'alimentation et droits', run: async (f, c) => { c.powerGuid = await A.getPowerScheme(); const { isAdmin } = await import('./win'); c.admin = await isAdmin(); f.admin = c.admin; f.powerGuid = c.powerGuid } },
  { min: 4, label: 'Mesure des goulots d\'étranglement (5 s)', run: async f => {
    const xs: S.Sample[] = []; for (let i = 0; i < 5; i++) { await new Promise(r => setTimeout(r, 1000)); xs.push(S.sample()) }
    const avg = (g: (s: S.Sample) => number | null) => { const v = xs.map(g).filter((n): n is number => n !== null); return v.length ? Math.round(v.reduce((a, b) => a + b, 0) / v.length) : null }
    const m = { cpu: avg(s => s.cpu), ram: avg(s => Math.round(100 * s.ramUsed / s.ramTotal)), gpu: avg(s => s.gpu), disk: avg(s => s.disk) }
    const hot = Object.entries(m).filter(([, v]) => v !== null && v >= 85).map(([k]) => k)
    f.bottleneck = { ...m, verdict: hot.length ? `Ressource saturée pendant la mesure : ${hot.join(', ')}` : 'Aucun goulot détecté pendant cette mesure ponctuelle (à refaire pendant une session de jeu)' } } },
  { min: 4, label: 'Analyse du stockage', run: async f => { f.storage = await S.storageBreakdown() } },
  { min: 4, label: 'Pilotes graphiques', run: async f => { f.drivers = await S.driversInfo() } },
  { min: 4, label: 'Diagnostic réseau', run: async f => { f.network = await S.netDiag() } }
]
export const stepLabels = (mode: ModeId) => STEPS.filter(s => s.min <= LEVEL[mode]).map(s => s.label)

export async function runScan(mode: ModeId, onProgress: (p: { percent: number; label: string }) => void): Promise<ScanResult> {
  const steps = STEPS.filter(s => s.min <= LEVEL[mode]); const f: Record<string, unknown> = {}; const c: ScanCtx = {}; const done: ScanResult['steps'] = []
  const before = S.sample()
  for (let i = 0; i < steps.length; i++) {
    onProgress({ percent: Math.round(100 * i / steps.length), label: steps[i].label })
    const t = Date.now(); let ok = true
    try { await steps[i].run(f, c) } catch { ok = false }
    done.push({ label: steps[i].label, ms: Date.now() - t, ok })
  }
  onProgress({ percent: 100, label: 'Analyse terminée' })
  return { mode, ts: Date.now(), steps: done, findings: f, plan: buildPlan(mode, c), before }
}

export interface ApplyResult { ts: number; results: { id: string; label: string; ok: boolean; detail: string }[]; restores: RestoreAction[]; report: { ramFreeBeforeMB: number; ramFreeAfterMB: number; tempFreedBytes: number } }
export async function applyPlan(items: PlanItem[], hooks: { clearCache: () => Promise<void> }): Promise<ApplyResult> {
  const os = await import('os'); const b = os.freemem(); const results: ApplyResult['results'] = []; const restores: RestoreAction[] = []; let tempFreed = 0
  for (const it of items) {
    try {
      assertAllowedAction(it.kind)
      let r: { ok: boolean; detail: string } = { ok: false, detail: 'non géré' }
      if (it.kind === 'clean-temp') { const x = await A.cleanTemp(); tempFreed += x.freed; r = { ok: true, detail: `${x.deleted} fichiers supprimés, ${(x.freed / 1048576).toFixed(0)} Mo libérés, ${x.skipped} ignorés` } }
      else if (it.kind === 'clear-cache') { await hooks.clearCache(); r = { ok: true, detail: 'cache vidé' } }
      else if (it.kind === 'startup-disable') { r = await A.setStartupEnabled(String(it.payload.scope), String(it.payload.name), false); if (r.ok) restores.push({ type: 'startup-enable', scope: String(it.payload.scope), name: String(it.payload.name), label: `Réactiver « ${it.payload.name} » au démarrage` }) }
      else if (it.kind === 'close-process') { r = await A.closeProcess(String(it.payload.name), (it.payload.pids as number[]) ?? []); if (r.ok && it.payload.path) restores.push({ type: 'relaunch', path: String(it.payload.path), label: `Relancer « ${it.payload.name} »` }) }
      else if (it.kind === 'power-plan') { r = await A.setPowerScheme(String(it.payload.target)); if (r.ok && it.payload.previous) restores.push({ type: 'power-plan', guid: String(it.payload.previous), label: 'Remettre le plan d\'alimentation précédent' }) }
      else if (it.kind === 'restore-point') r = await A.createRestorePoint()
      results.push({ id: it.id, label: it.label, ok: r.ok, detail: r.detail })
    } catch (e) { results.push({ id: it.id, label: it.label, ok: false, detail: e instanceof GuardError ? `BLOQUÉ : ${e.message}` : 'erreur inattendue' }) }
  }
  await new Promise(r => setTimeout(r, 2000))
  return { ts: Date.now(), results, restores, report: { ramFreeBeforeMB: Math.round(b / 1048576), ramFreeAfterMB: Math.round(os.freemem() / 1048576), tempFreedBytes: tempFreed } }
}
export async function applyRestore(r: RestoreAction) {
  if (r.type === 'startup-enable') return A.setStartupEnabled(r.scope ?? 'HKCU:', r.name ?? '', true)
  if (r.type === 'relaunch') return A.relaunch(r.path ?? '')
  return A.setPowerScheme(r.guid ?? '')
}
