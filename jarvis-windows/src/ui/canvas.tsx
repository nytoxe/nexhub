import { useEffect, useRef } from 'react'
import type { Phase } from '../shared/types'
import { level } from './api'

const CYAN = '#22e3ff', BLUE = '#1f7bff', ICE = '#e3f8ff', AMBER = '#ffb547'
export const phaseColor = (p: Phase, active = true) => (p === 'CONFIRMING' ? AMBER : p === 'THINKING' ? BLUE : p === 'IDLE' && !active ? '#2b6c8c' : CYAN)
const rgba = (hex: string, a: number) => `rgba(${parseInt(hex.slice(1, 3), 16)},${parseInt(hex.slice(3, 5), 16)},${parseInt(hex.slice(5, 7), 16)},${a})`
const calm = matchMedia('(prefers-reduced-motion: reduce)')

/** Boucle de dessin commune ; s'arrête quand la fenêtre est cachée. */
function useCanvas(draw: (c: CanvasRenderingContext2D, w: number, h: number, t: number, loud: number) => void, phase: Phase, speed: number) {
  const ref = useRef<HTMLCanvasElement>(null)
  const live = useRef({ draw, phase, speed })
  live.current = { draw, phase, speed }
  useEffect(() => {
    const el = ref.current!, c = el.getContext('2d')!
    let id = 0, last = performance.now(), t = 0, loud = 0
    const frame = (now: number) => {
      id = requestAnimationFrame(frame)
      const dt = Math.min(0.05, (now - last) / 1000)
      last = now
      const { draw, phase, speed } = live.current
      t += dt * speed * (calm.matches ? 0.15 : 1)
      const target = phase === 'SPEAKING' ? level.voice : phase === 'THINKING' ? 0.25 : level.mic
      loud += (target - loud) * Math.min(1, dt * (target > loud ? 20 : 6))
      const w = el.clientWidth, h = el.clientHeight, r = devicePixelRatio
      if (el.width !== Math.round(w * r) || el.height !== Math.round(h * r)) { el.width = Math.round(w * r); el.height = Math.round(h * r) }
      c.setTransform(r, 0, 0, r, 0, 0)
      c.clearRect(0, 0, w, h)
      draw(c, w, h, t, loud)
    }
    id = requestAnimationFrame(frame)
    return () => cancelAnimationFrame(id)
  }, [])
  return ref
}

/** Le cœur de JARVIS : ses anneaux suivent l'état, ses barres suivent le son réel. */
export function Orb({ phase, active }: { phase: Phase; active: boolean }) {
  const color = phaseColor(phase, active)
  const speed = { IDLE: 0.35, LISTENING: 0.8, THINKING: 3, SPEAKING: 1.2, CONFIRMING: 0.5 }[phase]
  const ref = useCanvas((c, w, h, t, loud) => {
    const R = Math.min(w, h) / 2, x = w / 2, y = h / 2
    const arc = (r: number, a: number, width: number, from: number, sweep: number) => { c.beginPath(); c.strokeStyle = rgba(color, a); c.lineWidth = width; c.arc(x, y, r, from, from + sweep); c.stroke() }
    const g = c.createRadialGradient(x, y, 0, x, y, R)
    g.addColorStop(0, rgba(color, 0.2 + loud * 0.25)); g.addColorStop(1, rgba(color, 0))
    c.fillStyle = g; c.fillRect(0, 0, w, h)
    c.lineCap = 'round'
    for (let i = 0; i < 72; i++) {
      const a = (i / 72) * Math.PI * 2 - Math.PI / 2
      const len = R * (0.025 + 0.2 * loud * (0.5 + 0.5 * Math.sin(i * 0.62 + t * 6) * Math.cos(i * 0.23 - t * 3.4)))
      c.beginPath(); c.strokeStyle = rgba(color, 0.45 + 0.55 * loud); c.lineWidth = 2.5
      c.moveTo(x + Math.cos(a) * R * 0.6, y + Math.sin(a) * R * 0.6); c.lineTo(x + Math.cos(a) * (R * 0.6 + len), y + Math.sin(a) * (R * 0.6 + len)); c.stroke()
    }
    c.lineCap = 'butt'
    arc(R * 0.94, 0.35, 1, 0, Math.PI * 2)
    for (let i = 0; i < 60; i++) {
      const a = (i * Math.PI) / 30 + t * 0.1, long = i % 5 === 0, from = R * (long ? 0.885 : 0.905)
      c.beginPath(); c.strokeStyle = rgba(color, long ? 0.7 : 0.28); c.lineWidth = 1.5
      c.moveTo(x + Math.cos(a) * from, y + Math.sin(a) * from); c.lineTo(x + Math.cos(a) * R * 0.925, y + Math.sin(a) * R * 0.925); c.stroke()
    }
    for (let k = 0; k < 3; k++) arc(R * 0.84, 0.85, 3, t * 0.7 + (k * Math.PI * 2) / 3, 1.08)
    for (let k = 0; k < 2; k++) arc(R * 0.52, 0.7, 2, -t * 1.13 + k * Math.PI, 1.92)
    arc(R * 0.46, 0.3, 6, t * 0.44, 4.36)
    const p = R * (0.29 + 0.012 * Math.sin(t * 3) + 0.05 * loud)
    const core = c.createRadialGradient(x, y, 0, x, y, p)
    core.addColorStop(0, ICE); core.addColorStop(0.35, color); core.addColorStop(1, rgba(color, 0.05))
    c.fillStyle = core; c.beginPath(); c.arc(x, y, p, 0, Math.PI * 2); c.fill()
    arc(p, 1, 1.5, 0, Math.PI * 2)
  }, phase, speed)
  return <canvas ref={ref} className="orb" aria-hidden />
}

/** Ondes superposées : calmes dans le silence, amples quand la voix monte. */
export function Waves({ phase }: { phase: Phase }) {
  const color = phaseColor(phase)
  const ref = useCanvas((c, w, h, t, loud) => {
    const mid = h * 0.55
    c.globalCompositeOperation = 'lighter'
    c.lineCap = 'round'
    ;([[color, 1, 1.6], [BLUE, 0.72, 2.3], [ICE, 0.42, 3.1], [color, 0.55, 1.1]] as const).forEach(([tint, scale, f], k) => {
      const amp = h * 0.42 * scale * (0.1 + 0.9 * loud)
      c.beginPath()
      for (let i = 0; i <= 120; i++) {
        const x = i / 120
        c.lineTo(x * w, mid + amp * Math.sin(Math.PI * x) ** 2 * Math.sin(2 * Math.PI * f * x + t * (3.2 + k) * (k % 2 ? -1 : 1)))
      }
      const g = c.createLinearGradient(0, 0, w, 0)
      g.addColorStop(0, rgba(tint, 0)); g.addColorStop(0.5, tint); g.addColorStop(1, rgba(tint, 0))
      c.strokeStyle = g
      c.globalAlpha = 0.2; c.lineWidth = 9; c.stroke()
      c.globalAlpha = 0.95; c.lineWidth = 2.2; c.stroke()
    })
    c.globalAlpha = 1
    c.globalCompositeOperation = 'source-over'
  }, phase, phase === 'THINKING' ? 2.2 : 1)
  return <canvas ref={ref} className="waves" aria-hidden />
}
