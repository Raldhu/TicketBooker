import { Link, useLocation } from 'react-router'
import { TextButton } from '../components/ui'
import { useAppSelector } from '../store'
import { firebase, signInEnabled } from './identity'

const PILL = 'shrink-0 rounded-full border border-white/30 px-4 py-2 text-sm font-semibold hover:border-gold hover:text-gold'

/** Who's signed in, and the way out. */
export function AccountMenu() {
  const user = useAppSelector((state) => state.account.user)
  const { pathname } = useLocation()
  if (user === undefined) return null
  if (!user) return <Link to="/sign-in" className={PILL}>Sign in</Link>

  async function signOut() {
    // A guest has no way back in.
    if (user?.guest && !confirm('Leave guest mode? You won’t be able to see what you booked as this guest again.')) return
    await (await firebase()).signOut()
  }
  return (
    <div className="flex min-w-0 items-center gap-4 text-sm">
      {pathname !== '/tickets' && <Link to="/tickets" className={PILL}>My tickets</Link>}
      {signInEnabled && (
        <>
          <span className="hidden truncate text-text-mid sm:inline">{user.guest ? 'Guest' : (user.name ?? user.email)}</span>
          <TextButton className="shrink-0" onClick={() => void signOut()}>Sign out</TextButton>
        </>
      )}
    </div>
  )
}
