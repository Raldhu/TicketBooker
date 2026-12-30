import { expect, it } from 'vitest'
import type { EventDto } from '../api/types'
import { matchesSearch } from './search'

const event = { title: 'FC Barcelona vs Atlético Madrid', homeTeam: 'FC Barcelona', awayTeam: 'Atlético Madrid', subtitle: 'La Liga', venueName: 'Demo Stadium', category: 'Football' } as EventDto

it('finds events by any of their words, whatever the order, case or accents', () => {
  for (const search of ['', '  ', 'atletico', 'MADRID barcelona', 'demo football']) expect(matchesSearch(event, search), search).toBe(true)
  for (const search of ['wembley', 'barcelona wembley']) expect(matchesSearch(event, search), search).toBe(false)
})
