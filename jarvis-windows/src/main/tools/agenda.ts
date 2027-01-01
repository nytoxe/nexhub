import { formatDateTime, formatDuration, normalized, parseLocalDateTime } from '../../shared/text'
import type { Schedule } from '../../shared/types'
import { describe, type Scheduler } from '../scheduler'
import type { Store } from '../store'
import { bool, choice, fail, num, str, type Tool } from './tool'

const date = (t: string) => parseLocalDateTime(t) ?? fail(`Date illisible : ${t}. Format attendu : 2026-05-04T18:30`)

/** Minuteurs, rappels, tâches et mémoire personnelle. */
export const agendaTools = (store: Store, scheduler: Scheduler): Tool[] => [
  {
    name: 'create_timer', group: 'AGENDA', description: 'Lance un minuteur qui sonne à la fin, sans quitter l\'application en cours.', label: a => `Minuteur de ${formatDuration(a.num('seconds'))}`, params: { seconds: num('Durée totale en secondes'), label: str('Nom du minuteur', true) },
    run: a => {
      const s = a.num('seconds')
      if (s < 1 || s > 86_400) fail('La durée doit être comprise entre 1 seconde et 24 heures.')
      const t = scheduler.add({ kind: 'TIMER', label: a.opt('label') ?? `Minuteur de ${formatDuration(s)}`, triggerAt: Date.now() + s * 1000, repeat: 'NONE' })
      return `Minuteur lancé (identifiant ${t.id}) : fin ${formatDateTime(t.triggerAt)}.`
    },
  },
  {
    name: 'create_reminder', group: 'AGENDA', description: 'Programme un rappel à une date et une heure. L\'ordinateur doit être allumé à ce moment-là.', label: a => `Rappel : ${a.str('text')}`,
    params: { text: str('Ce qu\'il faut rappeler'), when: str('Date et heure locales, format 2026-05-04T18:30'), repeat: choice('Répétition', ['NONE', 'DAILY', 'WEEKDAYS', 'WEEKLY'], true) },
    run: async (a, ctx) => {
      const at = date(a.str('when'))
      if (at < Date.now() - 30_000) fail(`Cette date est déjà passée (${formatDateTime(at)}).`)
      await ctx.confirmIfTainted(`Créer le rappel « ${a.str('text')} », ${formatDateTime(at)}`)
      const repeat = a.opt('repeat') ?? 'NONE'
      if (!['NONE', 'DAILY', 'WEEKDAYS', 'WEEKLY'].includes(repeat)) fail('Répétition inconnue.')
      const s = scheduler.add({ kind: 'REMINDER', label: a.str('text'), triggerAt: at, repeat: repeat as Schedule['repeat'] })
      return `Rappel programmé (identifiant ${s.id}) : ${describe(s)}.`
    },
  },
  { name: 'list_timers_and_reminders', group: 'AGENDA', description: 'Liste les minuteurs en cours et les rappels à venir.', label: () => 'Minuteurs et rappels', params: {}, run: () => scheduler.list().map(s => `[${s.id}] ${s.kind === 'TIMER' ? 'Minuteur' : 'Rappel'} : ${describe(s)}`).join('\n') || 'Aucun minuteur ni rappel en cours.' },
  { name: 'cancel_timer_or_reminder', group: 'AGENDA', description: 'Annule un minuteur ou un rappel. Obtenir l\'identifiant avec list_timers_and_reminders.', label: a => `Annuler le minuteur ou rappel ${a.num('id')}`, params: { id: num('Identifiant') }, run: a => `Annulé : ${(scheduler.cancel(a.num('id')) ?? fail('Aucun minuteur ni rappel actif avec cet identifiant.')).label}.` },
  {
    name: 'add_task', group: 'AGENDA', description: 'Ajoute une tâche à la liste de tâches de JARVIS.', label: a => `Ajouter la tâche « ${a.str('title')} »`, params: { title: str('Intitulé'), due: str('Échéance, format 2026-05-04T18:30 ou 2026-05-04', true) },
    run: async (a, ctx) => {
      await ctx.confirmIfTainted(`Ajouter la tâche « ${a.str('title')} »`)
      const due = a.opt('due'), id = store.id()
      store.data.tasks.push({ id, title: a.str('title'), dueAt: due ? date(due) : null, done: false })
      store.changed()
      return `Tâche ajoutée (identifiant ${id}).`
    },
  },
  { name: 'list_tasks', group: 'AGENDA', description: 'Liste les tâches.', label: () => 'Consulter les tâches', params: { include_done: bool('Inclure les tâches terminées') }, run: a => store.data.tasks.filter(t => a.bool('include_done') || !t.done).map(t => `[${t.id}] ${t.done ? '(terminée) ' : ''}${t.title}${t.dueAt ? `, pour ${formatDateTime(t.dueAt)}` : ''}`).join('\n') || 'Aucune tâche.' },
  {
    name: 'update_task', group: 'AGENDA', description: 'Modifie, termine ou supprime une tâche. Obtenir l\'identifiant avec list_tasks.', label: a => (a.bool('delete') ? 'Supprimer une tâche' : a.bool('done') ? 'Terminer une tâche' : 'Modifier une tâche'),
    params: { id: num('Identifiant'), title: str('Nouvel intitulé', true), due: str('Nouvelle échéance, format 2026-05-04T18:30', true), done: bool('true si terminée'), delete: bool('true pour supprimer') },
    run: async (a, ctx) => {
      const t = store.data.tasks.find(x => x.id === a.num('id')) ?? fail('Aucune tâche avec cet identifiant.')
      await ctx.confirmIfTainted(`Modifier la tâche « ${t.title} »`)
      const due = a.opt('due')
      if (a.bool('delete')) store.data.tasks = store.data.tasks.filter(x => x !== t)
      else { t.title = a.opt('title') ?? t.title; if (due) t.dueAt = date(due); if (a.opt('done')) t.done = a.bool('done') }
      store.changed()
      return a.bool('delete') ? `Tâche supprimée : ${t.title}.` : `Tâche mise à jour : ${t.title}${t.done ? ' (terminée)' : ''}.`
    },
  },
  {
    name: 'save_memory', group: 'MEMORY', description: 'Enregistre durablement une information utile sur l\'utilisateur.', label: () => 'Mémoriser une information', params: { category: choice('Type d\'information', ['PREFERENCE', 'INFO', 'PROJET', 'CONTACT', 'PERSO']), content: str('Information, en une phrase autonome') },
    run: async (a, ctx) => { await ctx.confirmIfTainted(`Mémoriser : « ${a.str('content')} »`); const id = store.id(); store.data.memories.push({ id, category: a.str('category'), content: a.str('content'), updatedAt: Date.now() }); store.changed(); return `Mémorisé (identifiant ${id}).` },
  },
  {
    name: 'update_memory', group: 'MEMORY', description: 'Corrige ou supprime un souvenir existant.', label: a => (a.bool('delete') ? 'Oublier une information' : 'Corriger un souvenir'), params: { id: num('Identifiant du souvenir'), content: str('Nouveau contenu', true), delete: bool('true pour l\'effacer') },
    run: async (a, ctx) => {
      const m = store.data.memories.find(x => x.id === a.num('id')) ?? fail('Aucun souvenir avec cet identifiant.')
      await ctx.confirmIfTainted(`Modifier le souvenir « ${m.content} »`)
      if (a.bool('delete')) store.data.memories = store.data.memories.filter(x => x !== m); else Object.assign(m, { content: a.str('content'), updatedAt: Date.now() })
      store.changed()
      return a.bool('delete') ? `Oublié : ${m.content}` : 'Souvenir mis à jour.'
    },
  },
  {
    name: 'search_memory', group: 'MEMORY', description: 'Cherche dans tous les souvenirs et dans les conversations passées.', label: a => `Chercher « ${a.str('query')} » en mémoire`, untrusted: true, params: { query: str('Un ou deux mots-clés') },
    run: a => {
      const words = normalized(a.str('query')).split(' ').filter(w => w.length > 2)
      const hit = (t: string) => { const n = normalized(t); return words.some(w => n.includes(w)) }
      const past = store.data.messages.filter(m => m.role !== 'error' && hit(m.text)).slice(-8).map(m => `${formatDateTime(m.createdAt)}, ${m.role === 'user' ? 'l\'utilisateur' : 'JARVIS'} : ${m.text.slice(0, 240)}`)
      return [...store.data.memories.filter(m => hit(m.content)).slice(0, 20).map(m => `Souvenir [${m.id}] ${m.category} : ${m.content}`), ...past].join('\n') || 'Rien trouvé à ce sujet.'
    },
  },
]
