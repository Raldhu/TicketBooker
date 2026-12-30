import type { ReactNode } from 'react'
import { Link } from 'react-router'

/** A whole page that only has something to say: loading, not found, something went wrong. */
export function Message({ title, children, action }: { title: string; children?: ReactNode; action?: { to: string; label: string } }) {
  return (
    <main className="grid min-h-dvh place-items-center p-6 text-center">
      <div role="status">
        <h1 className="text-2xl font-bold">{title}</h1>
        {children && <p className="mt-2 max-w-md text-text-mid">{children}</p>}
        {action && <Link to={action.to} className="mt-5 inline-block font-semibold text-electric hover:underline">{action.label}</Link>}
      </div>
    </main>
  )
}
