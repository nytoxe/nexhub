// Journal local. Ne jamais y écrire de mot de passe, jeton, e-mail ou chemin personnel complet.
import { app } from 'electron'
import fs from 'fs'
import path from 'path'
export const logDir = () => path.join(app.getPath('userData'), 'logs')
export function log(msg: string) {
  try { fs.mkdirSync(logDir(), { recursive: true }); fs.appendFileSync(path.join(logDir(), 'nexhub.log'), `${new Date().toISOString()} ${msg.slice(0, 300)}\n`) } catch { /* ignoré */ }
}
export function tailLog(n = 200): string[] {
  try { return fs.readFileSync(path.join(logDir(), 'nexhub.log'), 'utf8').split('\n').filter(Boolean).slice(-n) } catch { return [] }
}
