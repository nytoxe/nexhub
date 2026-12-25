// Lecture système (aucune modification ici). Les données indisponibles sont renvoyées null, jamais inventées.
import os from 'os'
import fs from 'fs'
import type { Dir } from 'fs'
import path from 'path'
import dns from 'dns'
import { isWin, ps, psJson, run } from './win'
import { isProtectedProcess } from './guard'

export interface Sample { ts: number; cpu: number; ramUsed: number; ramTotal: number; gpu: number | null; gpuTemp: number | null; vramUsed: number | null; vramTotal: number | null; disk: number | null }
export interface Proc { name: string; pids: number[]; ramMB: number; path?: string; title?: string; kind: 'protected' | 'app' | 'background'; reason?: string }
export interface StartupEntry { scope: 'HKCU:' | 'HKLM:'; name: string; command: string; disabled: boolean; canToggle: boolean }

let prev = cpuTimes()
function cpuTimes() { let idle = 0, total = 0; for (const c of os.cpus()) { const t = c.times; idle += t.idle; total += t.user + t.nice + t.sys + t.idle + t.irq } return { idle, total } }
function cpuUsage() { const cur = cpuTimes(); const di = cur.idle - prev.idle, dt = cur.total - prev.total; prev = cur; return dt > 0 ? Math.max(0, Math.min(100, Math.round(100 * (1 - di / dt)))) : 0 }

const slow = { gpu: null as number | null, gpuTemp: null as number | null, vramUsed: null as number | null, vramTotal: null as number | null, disk: null as number | null }
let slowBusy = false, slowAt = 0
async function refreshSlow() {
  if (slowBusy || Date.now() - slowAt < 4000) return
  slowBusy = true
  try {
    const r = await run('nvidia-smi', ['--query-gpu=utilization.gpu,temperature.gpu,memory.used,memory.total', '--format=csv,noheader,nounits'], 4000)
    const v = r.code === 0 ? r.out.trim().split('\n')[0].split(',').map(x => parseFloat(x)) : []
    const ok = (n: number | undefined) => (n !== undefined && isFinite(n) ? n : null)
    slow.gpu = ok(v[0]); slow.gpuTemp = ok(v[1]); slow.vramUsed = ok(v[2]); slow.vramTotal = ok(v[3])
    if (isWin) {
      const d = await ps(`(Get-CimInstance Win32_PerfFormattedData_PerfDisk_PhysicalDisk -Filter "Name='_Total'").PercentDiskTime`, 8000)
      const n = parseFloat(d.replace(',', '.')); slow.disk = isFinite(n) ? Math.min(100, Math.round(n)) : null
    }
  } finally { slowAt = Date.now(); slowBusy = false }
}
export function sample(): Sample {
  void refreshSlow()
  const total = os.totalmem()
  return { ts: Date.now(), cpu: cpuUsage(), ramUsed: total - os.freemem(), ramTotal: total, ...slow }
}

export async function staticInfo() {
  const [gpus, disks, osr] = isWin ? await Promise.all([
    psJson<any>(`Get-CimInstance Win32_VideoController | Select-Object Name,DriverVersion,@{n='DriverDate';e={if($_.DriverDate){$_.DriverDate.ToString('yyyy-MM-dd')}}}`),
    psJson<any>('Get-CimInstance Win32_LogicalDisk -Filter "DriveType=3" | Select-Object DeviceID,Size,FreeSpace'),
    psJson<any>('Get-CimInstance Win32_OperatingSystem | Select-Object Caption,BuildNumber')
  ]) : [[], [], []]
  const c = os.cpus()
  return {
    cpu: c[0]?.model?.trim() ?? null, threads: c.length, ramTotal: os.totalmem(),
    os: osr[0]?.Caption ?? `${os.type()} ${os.release()}`, build: osr[0]?.BuildNumber ?? null,
    gpus: gpus.map((g: any) => ({ name: String(g.Name), driver: g.DriverVersion ?? null, driverDate: g.DriverDate ?? null })),
    disks: disks.map((d: any) => ({ drive: String(d.DeviceID), size: Number(d.Size), free: Number(d.FreeSpace) })),
    platform: process.platform
  }
}

export async function listProcesses(): Promise<Proc[]> {
  const rows = await psJson<any>('Get-Process | Select-Object Id,ProcessName,WorkingSet64,Path,MainWindowTitle,SessionId', 30000)
  const by = new Map<string, Proc>()
  for (const r of rows) {
    const name = String(r.ProcessName); const key = name.toLowerCase()
    let p = by.get(key)
    if (!p) {
      const guard = r.SessionId === 0 ? { blocked: true, reason: 'session système' } : isProtectedProcess(name, r.Path)
      p = { name, pids: [], ramMB: 0, path: r.Path ?? undefined, title: undefined, kind: guard.blocked ? 'protected' : 'background', reason: guard.reason }
      by.set(key, p)
    }
    p.pids.push(Number(r.Id)); p.ramMB += Number(r.WorkingSet64) / 1048576
    if (r.MainWindowTitle && p.kind === 'background') { p.kind = 'app'; p.title = String(r.MainWindowTitle) }
    if (!p.path && r.Path) p.path = r.Path
  }
  return [...by.values()].map(p => ({ ...p, ramMB: Math.round(p.ramMB) })).sort((a, b) => b.ramMB - a.ramMB)
}

const RUN = String.raw`\Software\Microsoft\Windows\CurrentVersion\Run`
const APPROVED = String.raw`\Software\Microsoft\Windows\CurrentVersion\Explorer\StartupApproved\Run`
export async function listStartup(): Promise<StartupEntry[]> {
  const rows = await psJson<any>(String.raw`$r=@(); foreach($k in @('HKCU:','HKLM:')){ $i=Get-ItemProperty -Path ($k+'${RUN}') -ErrorAction SilentlyContinue; if($i){ foreach($pp in $i.PSObject.Properties){ if($pp.Name -like 'PS*'){continue}; $d=$false; try{ $v=(Get-ItemProperty -Path ($k+'${APPROVED}') -Name $pp.Name -ErrorAction Stop).($pp.Name); if($v -and ($v[0] -band 1)){$d=$true} }catch{}; $r += [pscustomobject]@{scope=$k;name=$pp.Name;command=[string]$pp.Value;disabled=$d} } } }; $r`)
  return rows.map((r: any) => ({ scope: r.scope, name: String(r.name), command: String(r.command), disabled: !!r.disabled, canToggle: r.scope === 'HKCU:' }))
}

export async function listThirdPartyServices() {
  const rows = await psJson<any>(String.raw`Get-CimInstance Win32_Service | Where-Object { $_.State -eq 'Running' -and $_.StartMode -eq 'Auto' -and $_.PathName -notmatch 'system32|SysWOW64|Windows Defender|WindowsApps|Microsoft' } | Select-Object Name,DisplayName`, 30000)
  return rows.map((r: any) => ({ name: String(r.Name), display: String(r.DisplayName) }))
}

export async function windowsTweaks() {
  const r = await psJson<any>(String.raw`$r=[ordered]@{}; try{$r.gameMode=(Get-ItemProperty 'HKCU:\Software\Microsoft\GameBar' -ErrorAction Stop).AutoGameModeEnabled}catch{$r.gameMode=$null}; try{$r.gameDvr=(Get-ItemProperty 'HKCU:\System\GameConfigStore' -ErrorAction Stop).GameDVR_Enabled}catch{$r.gameDvr=$null}; try{$r.hags=(Get-ItemProperty 'HKLM:\SYSTEM\CurrentControlSet\Control\GraphicsDrivers' -ErrorAction Stop).HwSchMode}catch{$r.hags=$null}; [pscustomobject]$r`)
  const t = r[0] ?? {}; const tips: string[] = []
  if (t.gameMode === 0) tips.push('Le Mode Jeu de Windows est désactivé : vous pouvez l\'activer (Paramètres › Jeux › Mode Jeu).')
  if (t.gameDvr === 1) tips.push('Les captures en arrière-plan Xbox Game Bar sont actives : désactivez-les si vous ne les utilisez pas (Paramètres › Jeux › Captures).')
  if (t.hags === 1) tips.push('Planification GPU accélérée désactivée : l\'effet dépend du jeu et du GPU, à tester vous-même (Paramètres › Affichage › Graphismes).')
  if (!tips.length) tips.push('Aucun réglage Windows évident à signaler.')
  return { raw: t, tips }
}

async function dirSize(root: string, deadline: number): Promise<{ bytes: number; partial: boolean }> {
  let bytes = 0; const stack = [root]
  while (stack.length) {
    if (Date.now() > deadline) return { bytes, partial: true }
    const dir = stack.pop()!
    let d: Dir; try { d = await fs.promises.opendir(dir) } catch { continue }
    try {
      for await (const e of d) {
        const p = path.join(dir, e.name)
        if (e.isSymbolicLink()) continue
        if (e.isDirectory()) stack.push(p)
        else if (e.isFile()) { try { bytes += (await fs.promises.stat(p)).size } catch { /* ignoré */ } }
      }
    } catch { /* dossier illisible */ }
  }
  return { bytes, partial: false }
}
export async function storageBreakdown() {
  const h = os.homedir()
  const targets: [string, string][] = [['Téléchargements', 'Downloads'], ['Bureau', 'Desktop'], ['Documents', 'Documents'], ['Vidéos', 'Videos'], ['Images', 'Pictures'], ['Temp utilisateur', path.join('AppData', 'Local', 'Temp')]]
  const out = []
  for (const [label, rel] of targets) { const r = await dirSize(path.join(h, rel), Date.now() + 8000); out.push({ label, ...r }) }
  return out.sort((a, b) => b.bytes - a.bytes)
}

export async function installedApps() {
  const rows = await psJson<any>(String.raw`$p=@('HKLM:\Software\Microsoft\Windows\CurrentVersion\Uninstall\*','HKLM:\Software\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall\*','HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\*'); Get-ItemProperty $p -ErrorAction SilentlyContinue | Where-Object { $_.DisplayName -and -not $_.SystemComponent } | Select-Object DisplayName,DisplayVersion,Publisher,EstimatedSize`, 30000)
  const seen = new Set<string>()
  return rows.filter((r: any) => !seen.has(r.DisplayName) && seen.add(r.DisplayName)).map((r: any) => ({ name: String(r.DisplayName), version: r.DisplayVersion ?? null, publisher: r.Publisher ?? null, sizeKB: r.EstimatedSize ? Number(r.EstimatedSize) : null }))
    .sort((a: any, b: any) => a.name.localeCompare(b.name))
}

export async function driversInfo() {
  const info = await staticInfo()
  return info.gpus.map(g => {
    const n = g.name.toLowerCase()
    const vendor = n.includes('nvidia') ? { v: 'NVIDIA', url: 'https://www.nvidia.com/Download/index.aspx' } : n.includes('amd') || n.includes('radeon') ? { v: 'AMD', url: 'https://www.amd.com/en/support' }
      : n.includes('intel') ? { v: 'Intel', url: 'https://www.intel.com/content/www/us/en/download-center/home.html' } : null
    return { ...g, vendor: vendor?.v ?? null, url: vendor?.url ?? null }
  })
}

export function parsePing(out: string, sent: number) {
  const times: number[] = []; let received = 0
  for (const line of out.split('\n')) {
    if (!/ttl/i.test(line)) continue
    received++
    const m = /(?:=|<)\s*(\d+(?:[.,]\d+)?)\s*ms/i.exec(line); if (m) times.push(parseFloat(m[1].replace(',', '.')))
  }
  const avg = times.length ? Math.round(times.reduce((a, b) => a + b, 0) / times.length) : null
  return { sent, received, lossPct: Math.round(100 * (sent - received) / sent), avgMs: avg, minMs: times.length ? Math.min(...times) : null, maxMs: times.length ? Math.max(...times) : null }
}
export async function netDiag() {
  let dnsMs: number | null = null
  try { const t = Date.now(); await dns.promises.lookup('example.com'); dnsMs = Date.now() - t } catch { /* DNS KO */ }
  const targets = ['1.1.1.1', '8.8.8.8']; const pings = []
  for (const host of targets) {
    const r = await run('ping', isWin ? ['-n', '4', host] : ['-c', '4', host], 20000)
    pings.push({ host, ...parsePing(r.out, 4) })
  }
  return { dnsMs, pings, online: pings.some(p => p.received > 0) }
}
