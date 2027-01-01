import type { Schedule } from '../shared/types'
import { formatDateTime, formatDuration } from '../shared/text'
import type { Store } from './store'

const REPEAT: Record<string, string> = { DAILY: ', tous les jours', WEEKDAYS: ', du lundi au vendredi', WEEKLY: ', toutes les semaines', NONE: '' }
export const describe = (s: Schedule) => (s.kind === 'TIMER' ? `${s.label}, reste ${formatDuration((s.triggerAt - Date.now()) / 1000)}` : `${s.label}, ${formatDateTime(s.triggerAt)}${REPEAT[s.repeat]}`)

export class Scheduler {
  private timer?: NodeJS.Timeout
  constructor(private store: Store, private fire: (s: Schedule, late: boolean) => void) {}
  add(s: Omit<Schedule, 'id'>): Schedule {
    const full = { ...s, id: this.store.id() }
    this.store.data.schedules.push(full)
    this.store.changed()
    this.tick()
    return full
  }
  cancel(id: number): Schedule | undefined {
    const s = this.store.data.schedules.find(x => x.id === id)
    if (s) { this.store.data.schedules = this.store.data.schedules.filter(x => x !== s); this.store.changed(); this.tick() }
    return s
  }
  list() { return [...this.store.data.schedules].sort((a, b) => a.triggerAt - b.triggerAt) }
  /** Déclenche ce qui est dû, puis s'endort jusqu'à la prochaine échéance (aussi après une mise en veille). */
  tick = () => {
    clearTimeout(this.timer)
    const now = Date.now()
    for (const s of this.list().filter(x => x.triggerAt <= now)) {
      if (s.repeat === 'NONE') this.store.data.schedules = this.store.data.schedules.filter(x => x !== s)
      const late = now - s.triggerAt > 120_000
      this.fire({ ...s }, late)
      if (s.repeat !== 'NONE') {
        const d = new Date(s.triggerAt)
        do d.setDate(d.getDate() + (s.repeat === 'WEEKLY' ? 7 : 1)); while (d.getTime() <= now || (s.repeat === 'WEEKDAYS' && [0, 6].includes(d.getDay())))
        s.triggerAt = d.getTime()
      }
      this.store.changed()
    }
    const next = this.list()[0]
    if (next) this.timer = setTimeout(this.tick, Math.min(30_000, Math.max(50, next.triggerAt - Date.now())))
  }
}
