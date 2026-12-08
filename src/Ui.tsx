import { ReactNode } from 'react'
export const api = (ch: string, ...a: unknown[]): Promise<any> => window.nexhub.invoke(ch, ...a)
export const fmtBytes = (n: number) => (n >= 1e9 ? `${(n / 1e9).toFixed(1)} Go` : `${Math.round(n / 1e6)} Mo`)
export const fmtMin = (m: number) => (m >= 60 ? `${Math.floor(m / 60)} h ${m % 60} min` : `${m} min`)

export function Toggle({ on, onChange, label, hint }: { on: boolean; onChange: (v: boolean) => void; label: string; hint?: string }) {
  return (
    <label className="flex items-center justify-between gap-4 py-2 cursor-pointer">
      <span><span className="text-sm">{label}</span>{hint && <span className="block text-xs text-zinc-500">{hint}</span>}</span>
      <button type="button" role="switch" aria-checked={on} onClick={() => onChange(!on)} className={`w-10 h-6 rounded-full p-0.5 transition ${on ? 'bg-volt' : 'bg-white/10'}`}>
        <span className={`block w-5 h-5 rounded-full bg-white transition ${on ? 'translate-x-4' : ''}`} />
      </button>
    </label>
  )
}
export function Spark({ data, color = '#22d3ee', h = 48 }: { data: (number | null)[]; color?: string; h?: number }) {
  const pts = data.map((v, i) => (v === null ? null : `${(i / Math.max(1, data.length - 1)) * 200},${h - (Math.min(100, v) / 100) * h}`)).filter(Boolean).join(' ')
  return <svg viewBox={`0 0 200 ${h}`} className="w-full" style={{ height: h }} preserveAspectRatio="none"><polyline points={pts} fill="none" stroke={color} strokeWidth="2" vectorEffect="non-scaling-stroke" /></svg>
}
export function Bar({ value, max = 100, color = 'bg-neon' }: { value: number; max?: number; color?: string }) {
  return <div className="h-2 rounded bg-white/10 overflow-hidden"><div className={`h-full ${color}`} style={{ width: `${Math.min(100, (value / max) * 100)}%` }} /></div>
}
export function Notice({ children, tone = 'info' }: { children: ReactNode; tone?: 'info' | 'warn' | 'ok' }) {
  const c = tone === 'warn' ? 'bg-amber-500/10 text-amber-300' : tone === 'ok' ? 'bg-emerald-500/10 text-emerald-300' : 'bg-white/5 text-zinc-400'
  return <div className={`px-4 py-2 rounded-xl text-sm ${c}`}>{children}</div>
}
export const field = 'w-full bg-white/5 rounded-xl px-3 py-2 text-sm outline-none focus:ring-1 ring-volt'
