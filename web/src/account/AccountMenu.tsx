import { Link } from 'react-router'
import { TextButton } from '../components/ui'
import { useAppSelector } from '../store'
import { firebase, signInEnabled } from './identity'

/** Who's signed in, and the way out. */
export function AccountMenu() {
  const user = useAppSelector((state) => state.account.user)
  if (!signInEnabled || user === undefined) return null
  if (!user) return <Link to="/sign-in" className="text-sm font-semibold text-electric hover:underline">Sign in</Link>

  async function signOut() {
    // A guest has no way back in.
    if (user?.guest && !confirm('Leave guest mode? You won’t be able to see what you booked as this guest again.')) return
    await (await firebase()).signOut()
  }
  return (
    <p className="flex min-w-0 items-center gap-4 text-sm">
      <span className="truncate text-text-mid">{user.guest ? 'Guest' : (user.name ?? user.email)}</span>
      <TextButton className="shrink-0" onClick={() => void signOut()}>Sign out</TextButton>
    </p>
  )
}
