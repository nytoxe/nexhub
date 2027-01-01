import { execFile } from 'child_process'
export const isWin = process.platform === 'win32'

export function run(file: string, args: string[], timeout = 15000): Promise<{ code: number; out: string; err: string }> {
  return new Promise(resolve => {
    execFile(file, args, { timeout, windowsHide: true, maxBuffer: 32 * 1024 * 1024, encoding: 'utf8' }, (e, stdout, stderr) => {
      const c = e ? ((e as { code?: unknown }).code) : 0
      resolve({ code: typeof c === 'number' ? c : e ? 1 : 0, out: String(stdout ?? ''), err: String(stderr ?? '') })
    })
  })
}
export async function ps(cmd: string, timeout = 20000): Promise<string> {
  if (!isWin) return ''
  const r = await run('powershell.exe', ['-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-Command', `[Console]::OutputEncoding=[Text.Encoding]::UTF8; ${cmd}`], timeout)
  return r.out.trim()
}
export async function psJson<T = any>(cmd: string, timeout?: number): Promise<T[]> {
  const out = await ps(`${cmd} | ConvertTo-Json -Compress -Depth 3`, timeout)
  if (!out) return []
  try { const j = JSON.parse(out); return Array.isArray(j) ? j : [j] } catch { return [] }
}
/** Citation PowerShell sûre pour une chaîne (anti-injection). */
export function psq(s: string): string {
  if (/[\r\n\0]/.test(s)) throw new Error('caractères invalides')
  return `'${s.replace(/'/g, "''")}'`
}
export async function isAdmin(): Promise<boolean> { return isWin && (await run('net', ['session'], 5000)).code === 0 }
