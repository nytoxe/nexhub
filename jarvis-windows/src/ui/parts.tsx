import { useEffect, useState, type ReactNode } from 'react'
import { ICONS, type IconName } from './icons'

export const Icon = ({ name, size = 20 }: { name: IconName; size?: number }) => <svg width={size} height={size} viewBox="0 0 24 24" fill="currentColor" aria-hidden><path d={ICONS[name]} /></svg>
export const IconButton = ({ name, label, onClick, disabled }: { name: IconName; label: string; onClick: () => void; disabled?: boolean }) => <button className="icon" title={label} aria-label={label} onClick={onClick} disabled={disabled}><Icon name={name} /></button>
export const Note = ({ children }: { children: ReactNode }) => <p className="note">{children}</p>
export const Card = ({ title, children }: { title?: string; children: ReactNode }) => <section className="card">{title && <h2>{title}</h2>}{children}</section>

export function Toggle({ label, note, on, set }: { label: string; note?: string; on: boolean; set: (v: boolean) => void }) {
  return <label className="toggle"><span>{label}{note && <small>{note}</small>}</span><input type="checkbox" role="switch" checked={on} onChange={e => set(e.target.checked)} /></label>
}
export function Choices<T extends string | number>({ value, options, set }: { value: T; options: [T, string][]; set: (v: T) => void }) {
  return <div className="choices">{options.map(([v, l]) => <button key={v} className={v === value ? 'on' : ''} aria-pressed={v === value} onClick={() => set(v)}>{l}</button>)}</div>
}
export function Range({ label, value, min, max, step, format, set }: { label: string; value: number; min: number; max: number; step: number; format: (v: number) => string; set: (v: number) => void }) {
  const [v, setV] = useState(value)
  useEffect(() => setV(value), [value])
  return <label className="range"><span>{label}<b>{format(v)}</b></span><input type="range" {...{ min, max, step }} value={v} onChange={e => setV(+e.target.value)} onPointerUp={() => set(v)} onKeyUp={() => set(v)} /></label>
}
/** Champ enregistré quand on le quitte ou avec Entrée. */
export function Field({ label, value, placeholder, set, list }: { label: string; value: string; placeholder?: string; set: (v: string) => void; list?: string[] }) {
  const [v, setV] = useState(value)
  useEffect(() => setV(value), [value])
  const save = () => { if (v !== value) set(v.trim()) }
  const id = `l-${label.replace(/\W/g, '')}`
  return <label className="field"><span>{label}</span><input value={v} placeholder={placeholder} list={list ? id : undefined} spellCheck={false} onChange={e => setV(e.target.value)} onBlur={save} onKeyDown={e => e.key === 'Enter' && save()} />{list && <datalist id={id}>{list.map(x => <option key={x} value={x} />)}</datalist>}</label>
}
/** Bouton qui montre le résultat, ou l'erreur exacte, juste en dessous. */
export function Check({ label, run }: { label: string; run: () => Promise<string> }) {
  const [s, set] = useState<{ busy?: boolean; ok?: boolean; text?: string }>({})
  const go = async () => { set({ busy: true }); try { set({ ok: true, text: await run() }) } catch (e) { set({ ok: false, text: (e as Error).message }) } }
  return <div className="check"><button onClick={go} disabled={s.busy}>{s.busy ? 'Un instant…' : label}</button>{s.text && <p className={s.ok ? 'good' : 'bad'} role="status">{s.text}</p>}</div>
}
/** Suppression en deux temps, sans fenêtre supplémentaire. */
export function Danger({ label, run }: { label: string; run: () => void }) {
  const [sure, set] = useState(false)
  useEffect(() => { if (sure) { const t = setTimeout(() => set(false), 4000); return () => clearTimeout(t) } }, [sure])
  return <button className="danger" onClick={() => { if (sure) { run(); set(false) } else set(true) }}>{sure ? 'Confirmer la suppression' : label}</button>
}
