import type { Dispatch } from '@reduxjs/toolkit'
import { forgetTickets } from '../tickets/savedTickets'
import { accountSlice } from './accountSlice'

/**
 * Tells the server who's asking. With Firebase settings (web/.env.local) that's a Firebase ID token.
 * Without them it's a random ID kept in this browser, which only a server started with --no-sign-in
 * accepts.
 */
export const signInEnabled = Boolean(import.meta.env.VITE_FIREBASE_API_KEY)

/** Firebase is a big download, so it's only fetched by a site that uses it. */
export const firebase = () => import('./firebase')

const KEY = 'ticketbooker.userId'
let browserId: string | undefined

function idOfThisBrowser(): string {
  if (browserId) return browserId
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
  return (browserId = id)
}

/** Keeps the store's user up to date from now on. */
export async function followAccount(dispatch: Dispatch) {
  const { userChanged } = accountSlice.actions
  if (!signInEnabled) {
    dispatch(userChanged({ uid: idOfThisBrowser(), email: null, name: null, guest: true }))
    return
  }
  const { watchUser } = await firebase()
  watchUser((user) => {
    if (!user) forgetTickets()
    dispatch(userChanged(user))
  })
}

export async function addIdentity(headers: Headers) {
  if (!signInEnabled) return headers.set('X-User-Id', idOfThisBrowser())
  const token = await (await firebase()).idToken()
  if (token) headers.set('Authorization', `Bearer ${token}`)
}

/** Browsers can't set headers on a WebSocket, so the live feed is told who's asking in its first message. */
export async function socketHello(): Promise<{ token?: string; userId?: string }> {
  if (!signInEnabled) return { userId: idOfThisBrowser() }
  return { token: (await (await firebase()).idToken()) ?? undefined }
}
