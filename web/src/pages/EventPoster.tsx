import { Link } from 'react-router'
import type { EventDto } from '../api/types'
import { countdown, eventTimeLabel } from '../lib/eventTime'

/** The Android app's poster colours (posterPalette in EventListScreen.kt). */
const PALETTES: Record<string, [string, string, string][]> = {
  football: [['#0B1F4D', '#1D4ED8', '#7C3AED'], ['#052E2B', '#0F766E', '#1D4ED8'], ['#3B0A1E', '#B91C1C', '#1E3A8A']],
  cricket: [['#052E16', '#15803D', '#CA8A04'], ['#082F49', '#0369A1', '#15803D']],
  other: [['#3B0764', '#DB2777', '#F59E0B']],
}

interface Props {
  event: EventDto
  /** Its place in the full list, so neighbours differ and a search doesn't recolour the cards. */
  index: number
  /** Twice as wide where three fit side by side. Two in every four make the rows zigzag. */
  large: boolean
  now: number
}

/** An event as a poster: gradient, a stadium from above, and the teams in big type. */
export function EventPoster({ event, index, large, now }: Props) {
  const palettes = PALETTES[event.category.toLowerCase()] ?? PALETTES.other!
  const { homeTeam, awayTeam } = event
  const soon = countdown(event.startsAtMillis, now)
  return (
    <li className={large ? 'lg:col-span-2' : ''}>
      <Link
        to={`/book/${event.id}`}
        style={{ backgroundImage: `linear-gradient(to top, #0000008c, transparent), linear-gradient(135deg, ${palettes[index % palettes.length]!.join(', ')})` }}
        className="group relative flex h-64 flex-col overflow-hidden rounded-[28px] border border-white/10 p-5 text-white transition duration-300 hover:border-white/40 hover:shadow-2xl hover:shadow-electric/20 motion-safe:hover:-translate-y-1"
      >
        <StadiumArt
          cricket={event.category === 'Cricket'}
          className={`pointer-events-none absolute top-1/2 -translate-y-1/2 opacity-35 transition duration-500 group-hover:opacity-55 motion-safe:group-hover:scale-105 ${large ? 'right-1 size-52 lg:right-8 lg:size-72' : 'right-1 size-52'}`}
        />
        <p className="relative self-start rounded-full bg-white/15 px-3 py-1 text-xs font-bold tracking-wide">{event.category}</p>
        <h2 className="relative mt-3">
          <span className={`block truncate leading-tight font-bold ${large ? 'text-2xl lg:text-4xl' : 'text-2xl'}`}>{homeTeam && awayTeam ? homeTeam : event.title}</span>
          {homeTeam && awayTeam && <span className={`block truncate font-semibold text-white/85 ${large ? 'text-lg lg:text-2xl' : 'text-lg'}`}>vs {awayTeam}</span>}
        </h2>
        <p className="relative mt-0.5 truncate text-sm text-white/80">{event.subtitle}</p>
        <div className="relative mt-auto flex items-end justify-between gap-3">
          <div className="min-w-0">
            {soon && <p className="text-sm font-bold text-gold">{soon}</p>}
            <p className="font-semibold">{eventTimeLabel(event.startsAtMillis, now)}</p>
            <p className="truncate text-sm text-white/80">{event.venueName}</p>
          </div>
          <p className="shrink-0 rounded-full bg-gold px-4 py-2 text-sm font-bold text-night">From €{event.fromPrice}</p>
        </div>
      </Link>
    </li>
  )
}

/** The stands as rings around a football pitch, or around an oval with its strip. */
function StadiumArt({ cricket, className }: { cricket: boolean; className: string }) {
  return (
    <svg viewBox="0 0 190 190" aria-hidden className={className} fill="none" stroke="#fff">
      {[0, 1, 2].map((i) => (cricket
        ? <circle key={i} cx="95" cy="95" r={88 - i * 7} strokeWidth="4" strokeOpacity={0.5 - i * 0.12} />
        : <rect key={i} x={3 + i * 7} y={10 + i * 7} width={184 - i * 14} height={170 - i * 14} rx={30 - i * 6} strokeWidth="4" strokeOpacity={0.5 - i * 0.12} />))}
      {cricket ? (
        <>
          <circle cx="95" cy="95" r="49" strokeWidth="1.5" />
          <circle cx="95" cy="95" r="25" strokeOpacity="0.6" />
          <rect x="92" y="84" width="6" height="22" fill="#fff" stroke="none" />
        </>
      ) : (
        <>
          <path strokeWidth="1.5" d="M50 61h90v68H50zM95 61v68M50 79h14v32H50M140 79h-14v32h14" />
          <circle cx="95" cy="95" r="14" strokeWidth="1.5" />
        </>
      )}
    </svg>
  )
}
