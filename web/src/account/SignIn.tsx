import { useState, type FormEvent, type ReactNode } from 'react'
import { Link } from 'react-router'
import { Button, TextButton, TextField } from '../components/ui'
import type { Outcome } from './firebase'
import { firebase } from './identity'

type Page = 'sign-in' | 'sign-up' | 'inbox'

/** Shown wherever an account is needed. Once signed in, whatever it stood in for appears by itself. */
export function SignIn({ title = 'Sign in to pick your seats' }: { title?: string }) {
  const [page, setPage] = useState<Page>('sign-in')
  // Kept here so it isn't typed twice.
  const [email, setEmail] = useState('')
  const shared = { email, onEmail: setEmail, goTo: setPage }
  return (
    <main className="mx-auto flex min-h-dvh max-w-md flex-col justify-center px-6 py-10">
      <title>Sign in · TicketBooker</title>
      <Link to="/" className="mb-6 flex items-center gap-2 text-sm font-semibold text-gold">
        <img src="/icon.png" alt="" className="size-8 rounded-lg" /> TicketBooker
      </Link>
      {page === 'sign-in' && <SignInPage {...shared} title={title} />}
      {page === 'sign-up' && <SignUpPage {...shared} />}
      {page === 'inbox' && (
        <>
          <Heading title="Confirm your email">We sent a link to {email}. Open it, then sign in here. Can’t find it? Look in your spam folder.</Heading>
          <Button onClick={() => setPage('sign-in')}>I’ve confirmed it</Button>
        </>
      )}
    </main>
  )
}

interface PageProps {
  email: string
  onEmail: (email: string) => void
  goTo: (page: Page) => void
}

type Firebase = Awaited<ReturnType<typeof firebase>>

/** Runs one sign-in action at a time and keeps what it said. */
function useAttempt(goTo: PageProps['goTo']) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string>()
  async function run(action: (f: Firebase) => Promise<Outcome>, onDone?: () => void) {
    setBusy(true)
    setError(undefined)
    const outcome = await firebase().then(action).catch((): Outcome => ({ kind: 'failed', message: 'Sign-in couldn’t load. Check your connection and try again.' }))
    setBusy(false)
    if (outcome.kind === 'failed') setError(outcome.message)
    if (outcome.kind === 'unconfirmed') goTo('inbox')
    if (outcome.kind === 'done') onDone?.()
  }
  return { busy, error, setError, run }
}

function SignInPage({ title, email, onEmail, goTo }: PageProps & { title: string }) {
  const { busy, error, setError, run } = useAttempt(goTo)
  const [password, setPassword] = useState('')
  const [info, setInfo] = useState<string>()

  function submit(e: FormEvent) {
    e.preventDefault()
    setInfo(undefined)
    void run((f) => f.signInWithEmail(email.trim(), password))
  }
  function reset() {
    setInfo(undefined)
    if (!email.trim()) return setError('Type your email above first.')
    void run((f) => f.sendPasswordReset(email.trim()), () => setInfo(`If ${email.trim()} has an account, a link to reset its password is on its way.`))
  }

  return (
    <>
      <Heading title={title}>It’s the same account as in the Android app, so your seats and tickets show up in both.</Heading>
      <Button look="outline" disabled={busy} onClick={() => void run((f) => f.signInWithGoogle())}>Continue with Google</Button>
      <Button look="outline" className="mt-3" disabled={busy} onClick={() => void run((f) => f.signInAsGuest())}>Continue as guest</Button>
      <p className="mt-2 text-center text-sm text-text-mid">Guest bookings only show in this browser.</p>

      <p className="my-6 flex items-center gap-3 text-sm text-text-mid before:h-px before:flex-1 before:bg-outline after:h-px after:flex-1 after:bg-outline">or with your email</p>

      <form onSubmit={submit} className="flex flex-col gap-4">
        <TextField label="Email" type="email" autoComplete="email" required value={email} onChange={(e) => onEmail(e.target.value)} />
        <TextField label="Password" type="password" autoComplete="current-password" required value={password} onChange={(e) => setPassword(e.target.value)} />
        <Button type="submit" disabled={busy}>{busy ? 'One moment…' : 'Sign in'}</Button>
      </form>
      <Messages error={error} info={info} />
      <div className="mt-5 flex justify-between text-sm">
        <TextButton disabled={busy} onClick={() => goTo('sign-up')}>Create an account</TextButton>
        <TextButton disabled={busy} onClick={reset}>Forgot password?</TextButton>
      </div>
    </>
  )
}

function SignUpPage({ email, onEmail, goTo }: PageProps) {
  const { busy, error, run } = useAttempt(goTo)
  const [name, setName] = useState('')
  const [password, setPassword] = useState('')

  function submit(e: FormEvent) {
    e.preventDefault()
    void run((f) => f.signUp(name.trim(), email.trim(), password))
  }
  return (
    <>
      <Heading title="Create your account">We’ll email you a link to confirm your address. You can sign in once you’ve opened it.</Heading>
      <form onSubmit={submit} className="flex flex-col gap-4">
        <TextField label="Your name" autoComplete="name" required value={name} onChange={(e) => setName(e.target.value)} />
        <TextField label="Email" type="email" autoComplete="email" required value={email} onChange={(e) => onEmail(e.target.value)} />
        <TextField label="Password (at least 8 characters)" type="password" autoComplete="new-password" required minLength={8} value={password} onChange={(e) => setPassword(e.target.value)} />
        <Button type="submit" disabled={busy}>{busy ? 'One moment…' : 'Create account'}</Button>
      </form>
      <Messages error={error} />
      <TextButton className="mt-5 self-start text-sm" disabled={busy} onClick={() => goTo('sign-in')}>I already have an account</TextButton>
    </>
  )
}

function Heading({ title, children }: { title: string; children: ReactNode }) {
  return (
    <div className="mb-6">
      <h1 className="text-2xl font-bold">{title}</h1>
      <p className="mt-2 text-text-mid">{children}</p>
    </div>
  )
}

function Messages({ error, info }: { error?: string; info?: string }) {
  return (
    <>
      {error && <p role="alert" className="mt-4 text-coral">{error}</p>}
      {info && <p role="status" className="mt-4 text-gold">{info}</p>}
    </>
  )
}
