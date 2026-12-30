import { FirebaseError, initializeApp } from 'firebase/app'
import {
  connectAuthEmulator, createUserWithEmailAndPassword, getAuth, GoogleAuthProvider, onIdTokenChanged, reload, sendEmailVerification,
  sendPasswordResetEmail, signInAnonymously, signInWithEmailAndPassword, signInWithPopup, signOut as firebaseSignOut, updateProfile,
  type User as FirebaseUser,
} from 'firebase/auth'
import type { User } from './accountSlice'

/** Sign-in through the same Firebase project as the Android app (data/Account.kt), with the same rules. */

const projectId = import.meta.env.VITE_FIREBASE_PROJECT_ID
const auth = getAuth(initializeApp({
  apiKey: import.meta.env.VITE_FIREBASE_API_KEY,
  projectId,
  authDomain: `${projectId}.firebaseapp.com`,
}))
const emulator = import.meta.env.VITE_FIREBASE_AUTH_EMULATOR
if (emulator) connectAuthEmulator(auth, emulator, { disableWarnings: true })

/** An email account only counts once its confirmation link was clicked; the server insists on it too. */
const usable = (user: FirebaseUser | null) => (user && (user.isAnonymous || user.emailVerified) ? user : null)

export function watchUser(onUser: (user: User | null) => void) {
  onIdTokenChanged(auth, () => {
    const user = usable(auth.currentUser)
    onUser(user && { uid: user.uid, email: user.email, name: user.displayName, guest: user.isAnonymous })
  })
}

/** Kept by Firebase, and renewed shortly before its hour is up. */
export async function idToken(): Promise<string | null> {
  await auth.authStateReady()
  return (await usable(auth.currentUser)?.getIdToken()) ?? null
}

export type Outcome =
  | { kind: 'done' }
  /** Closed Google's window: not an error. */
  | { kind: 'cancelled' }
  /** A confirmation link was sent; the account can't be used before it's clicked. */
  | { kind: 'unconfirmed' }
  | { kind: 'failed'; message: string }

const MESSAGES: Record<string, string> = {
  'auth/invalid-credential': 'Wrong email or password.',
  'auth/wrong-password': 'Wrong email or password.',
  'auth/user-not-found': 'Wrong email or password.',
  'auth/invalid-email': 'That doesn’t look like an email address.',
  'auth/weak-password': 'Choose a stronger password.',
  'auth/email-already-in-use': 'An account with this email already exists. Sign in instead, with Google if you made it that way.',
  'auth/too-many-requests': 'Too many attempts. Wait a few minutes and try again.',
  'auth/network-request-failed': 'No internet connection.',
  'auth/popup-blocked': 'Your browser blocked Google’s window. Allow pop-ups for this site and try again.',
  // These two are settings in the Firebase console.
  'auth/unauthorized-domain': 'Google sign-in isn’t allowed on this address. Add it to Firebase’s authorized domains.',
  'auth/operation-not-allowed': 'This way of signing in is turned off.',
  'auth/admin-restricted-operation': 'Guest access is turned off. Sign in with Google or your email instead.',
}

async function attempt(action: () => Promise<Outcome | void>): Promise<Outcome> {
  try {
    return (await action()) ?? { kind: 'done' }
  } catch (e) {
    const code = e instanceof FirebaseError ? e.code : ''
    if (code === 'auth/popup-closed-by-user' || code === 'auth/cancelled-popup-request') return { kind: 'cancelled' }
    return { kind: 'failed', message: MESSAGES[code] ?? 'Sign-in didn’t work. Try again.' }
  }
}

export const signInWithGoogle = () => attempt(async () => {
  const google = new GoogleAuthProvider()
  google.setCustomParameters({ prompt: 'select_account' })
  await signInWithPopup(auth, google)
})

export const signInAsGuest = () => attempt(async () => {
  await signInAnonymously(auth)
})

export const signInWithEmail = (email: string, password: string) => attempt(async () => {
  const { user } = await signInWithEmailAndPassword(auth, email, password)
  await reload(user) // the link may have been clicked since last time
  if (!user.emailVerified) {
    await sendEmailVerification(user).catch(() => {}) // "too many": an earlier link still works
    await firebaseSignOut(auth)
    return { kind: 'unconfirmed' }
  }
  await user.getIdToken(true) // a token that already says "verified"
})

/** Makes the account and sends its confirmation link, then signs straight out until it's clicked. */
export const signUp = (name: string, email: string, password: string) => attempt(async () => {
  const { user } = await createUserWithEmailAndPassword(auth, email, password)
  try {
    await updateProfile(user, { displayName: name })
    await sendEmailVerification(user)
  } finally {
    await firebaseSignOut(auth)
  }
  return { kind: 'unconfirmed' }
})

export const sendPasswordReset = (email: string) => attempt(() => sendPasswordResetEmail(auth, email))

export const signOut = () => firebaseSignOut(auth)
