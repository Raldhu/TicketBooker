import { lazy, Suspense } from 'react'
import { BrowserRouter, Navigate, Route, Routes } from 'react-router'
import { SignIn } from './account/SignIn'
import { Message } from './components/Message'
import { EventsPage } from './pages/EventsPage'
import { useAppSelector } from './store'
import { TicketsPage } from './tickets/TicketsPage'

// Brings in three.js, which the event list doesn't need.
const VenuePage = lazy(() => import('./pages/VenuePage').then((m) => ({ default: m.VenuePage })))

export function App() {
  return (
    <BrowserRouter>
      <Suspense fallback={<Message title="Loading…" />}>
        <Routes>
          <Route path="/" element={<EventsPage />} />
          {/* Not /events/…: that's the server's. */}
          <Route path="/book/:eventId" element={<VenuePage />} />
          <Route path="/tickets" element={<TicketsPage />} />
          <Route path="/sign-in" element={<SignInRoute />} />
          <Route path="*" element={<Message title="Page not found" action={{ to: '/', label: 'See all events' }} />} />
        </Routes>
      </Suspense>
    </BrowserRouter>
  )
}

function SignInRoute() {
  const user = useAppSelector((state) => state.account.user)
  if (user === undefined) return <Message title="Loading…" />
  return user ? <Navigate to="/" replace /> : <SignIn />
}
