// Système de protection : TOUTE opération du Booster passe ici. Liste blanche d'actions + listes de processus protégés.
import path from 'path'

export class GuardError extends Error {}

export const ALLOWED_ACTIONS = ['clean-temp', 'clear-cache', 'close-process', 'startup-disable', 'startup-enable', 'power-plan', 'restore-point', 'relaunch'] as const
export type ActionKind = typeof ALLOWED_ACTIONS[number]

export const NEVER_DO = [
  'Désactiver Windows Defender, un antivirus ou le pare-feu',
  'Désactiver Windows Update',
  'Supprimer ou modifier des fichiers système, composants Windows ou pilotes',
  'Modifier le registre en dehors du démarrage utilisateur (HKCU StartupApproved)',
  'Désactiver ou arrêter des services Windows',
  'Modifier les paramètres de sécurité ou les partitions',
  'Terminer de force un processus (aucun /F) ou fermer un processus système',
  'Fermer un logiciel sans votre validation explicite'
]

export function assertAllowedAction(kind: string): asserts kind is ActionKind {
  if (!(ALLOWED_ACTIONS as readonly string[]).includes(kind)) throw new GuardError(`Action bloquée par la protection NexHub : ${kind}`)
}

const CRITICAL = new Set(['system', 'idle', 'registry', 'smss', 'csrss', 'wininit', 'winlogon', 'services', 'lsass', 'lsaiso', 'svchost', 'dwm', 'explorer',
  'fontdrvhost', 'sihost', 'taskhostw', 'ctfmon', 'runtimebroker', 'searchhost', 'searchindexer', 'startmenuexperiencehost', 'shellexperiencehost', 'textinputhost',
  'audiodg', 'spoolsv', 'wudfhost', 'conhost', 'dllhost', 'wmiprvse', 'lsm', 'trustedinstaller', 'tiworker', 'memcompression', 'taskmgr', 'powershell', 'pwsh',
  'cmd', 'msmpeng', 'nissrv', 'securityhealthservice', 'securityhealthsystray', 'smartscreen', 'sgrmbroker', 'nexhub', 'electron'])
const LAUNCHERS = new Set(['steam', 'steamwebhelper', 'steamservice', 'epicgameslauncher', 'eosoverlayrenderer', 'battle.net', 'agent', 'eadesktop', 'origin',
  'ubisoftconnect', 'upc', 'galaxyclient', 'galaxycommunication'])
const SECURITY = /(defender|antivirus|avast|avg|kaspersky|norton|mcafee|bitdefender|eset|malwarebytes|sophos|crowdstrike|firewall|windowsterminal)/i
const DRIVERS_ANTICHEAT = /(nvcontainer|nvdisplay|nvidia|amdrsserv|radeon|amdow|igfx|easyanticheat|battleye|beservice|vgc|vgtray|faceit|ricochet)/i

export function isProtectedProcess(name: string, exePath?: string | null, winDir = process.env.WINDIR ?? 'C:\\Windows'): { blocked: boolean; reason?: string } {
  const n = name.toLowerCase().replace(/\.exe$/, '')
  if (CRITICAL.has(n)) return { blocked: true, reason: 'processus système/critique' }
  if (SECURITY.test(n)) return { blocked: true, reason: 'sécurité' }
  if (DRIVERS_ANTICHEAT.test(n)) return { blocked: true, reason: 'pilote graphique ou anti-triche' }
  if (LAUNCHERS.has(n)) return { blocked: true, reason: 'launcher de jeux' }
  if (exePath) {
    const p = exePath.replace(/\//g, '\\').toLowerCase()
    if (p.startsWith(winDir.toLowerCase() + '\\')) return { blocked: true, reason: 'dossier Windows' }
  }
  return { blocked: false }
}

export function assertTempPath(p: string, roots: string[]) {
  const cmp = (s: string) => (process.platform === 'win32' ? s.toLowerCase() : s)
  const abs = cmp(path.resolve(p))
  for (const root of roots) {
    const r = path.resolve(root)
    if (path.parse(r).root === r) continue // jamais une racine de disque
    if (abs.startsWith(cmp(r) + path.sep)) return
  }
  throw new GuardError(`Chemin hors des dossiers temporaires autorisés : ${p}`)
}
