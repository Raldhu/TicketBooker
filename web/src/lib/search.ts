import type { EventDto } from '../api/types'

const plain = (text: string) => text.normalize('NFD').replace(/\p{M}+/gu, '').toLowerCase()

/** Whether every word of [search] is somewhere in the event; "atletico" finds "Atlético" (as in the Android app). */
export function matchesSearch(event: EventDto, search: string): boolean {
  const text = plain([event.title, event.homeTeam, event.awayTeam, event.subtitle, event.venueName, event.category].join(' '))
  return plain(search).split(/\s+/).every((word) => text.includes(word))
}
