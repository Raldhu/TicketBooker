import type { SeatFeedMessage } from './types'

export type FeedState = 'connecting' | 'live' | 'reconnecting' | 'signed-out'

interface Options {
  url: string
  /** Sent first on every connection: says who's asking. */
  hello: () => Promise<object>
  onMessage: (message: SeatFeedMessage) => void
  onState: (state: FeedState) => void
  createSocket?: (url: string) => WebSocket
}

const FIRST_RETRY_MS = 1_000
const LAST_RETRY_MS = 15_000
/** Close code the server uses when it doesn't accept the sign-in (CloseReason VIOLATED_POLICY). */
const NOT_SIGNED_IN = 1008

/**
 * Follows an event's seats until the returned function is called. A dropped connection is retried,
 * waiting a little longer each time; the server starts every connection with a full snapshot, so
 * nothing missed in between is lost.
 */
export function followSeats({ url, hello, onMessage, onState, createSocket = (u) => new WebSocket(u) }: Options): () => void {
  let socket: WebSocket | undefined
  let retry: ReturnType<typeof setTimeout> | undefined
  let delay = FIRST_RETRY_MS
  let stopped = false

  function connect() {
    const ws = createSocket(url)
    socket = ws
    ws.onopen = () => {
      hello().then(
        (message) => ws.readyState === WebSocket.OPEN && ws.send(JSON.stringify(message)),
        () => ws.close(), // no token, e.g. offline: onclose tries again later
      )
    }
    ws.onmessage = (event) => {
      if (stopped) return
      const message = JSON.parse(event.data as string) as SeatFeedMessage
      if (message.type === 'snapshot') {
        delay = FIRST_RETRY_MS
        onState('live')
      }
      onMessage(message)
    }
    // A failed connection also ends in onclose, so onerror has nothing to add.
    ws.onclose = (event) => {
      if (stopped) return
      if (event.code === NOT_SIGNED_IN) return onState('signed-out') // retrying wouldn't help
      onState('reconnecting')
      retry = setTimeout(connect, delay)
      delay = Math.min(delay * 2, LAST_RETRY_MS)
    }
  }

  onState('connecting')
  connect()
  return () => {
    stopped = true
    clearTimeout(retry)
    socket?.close()
  }
}
