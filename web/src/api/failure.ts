import type { ErrorResponse } from './types'

/** Why a request didn't work. */
export interface Failure {
  /** The HTTP status; 0 when the server couldn't be reached. */
  status: number
  body?: Partial<ErrorResponse>
}

export function failure(error: unknown): Failure {
  const { status, data } = error as { status?: unknown; data?: unknown }
  return typeof status === 'number' ? { status, body: (data ?? undefined) as Failure['body'] } : { status: 0 }
}

/** For people. The server's own messages are written for them too. */
export function explain({ status, body }: Failure): string {
  if (status === 0 || status >= 502) return 'Can’t reach the booking server. Check your connection and try again.'
  if (status === 401) return 'The server didn’t accept your sign-in. Sign out, then sign in again.'
  return body?.message ?? 'That didn’t work. Try again.'
}
