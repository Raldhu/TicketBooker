/**
 * Who the server thinks you are. For now this is a random ID kept in this browser, which only a
 * server in development mode accepts. Sign-in will replace the insides of this file with a Firebase
 * token; nothing else needs to know.
 */
const KEY = 'ticketbooker.userId'

let userId: string | undefined

export function currentUserId(): string {
  if (userId) return userId
  let id: string | null = null
  try {
    id = localStorage.getItem(KEY)
  } catch {
    // Storage can be blocked; an ID for this visit is enough.
  }
  if (!id) {
    id = `web-${crypto.getRandomValues(new Uint32Array(1))[0]!.toString(16).padStart(8, '0')}`
    try {
      localStorage.setItem(KEY, id)
    } catch {
      // As above.
    }
  }
  return (userId = id)
}

/** Browsers can't set headers on a WebSocket, so the live feed is told who's asking in its first message. */
export function socketHello(): { token?: string; userId?: string } {
  return { userId: currentUserId() }
}
