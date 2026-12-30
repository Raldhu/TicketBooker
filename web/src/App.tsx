import { lazy, Suspense } from 'react'
import { BrowserRouter, Route, Routes } from 'react-router'
import { Message } from './components/Message'
import { EventsPage } from './pages/EventsPage'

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
          <Route path="*" element={<Message title="Page not found" action={{ to: '/', label: 'See all events' }} />} />
        </Routes>
      </Suspense>
    </BrowserRouter>
  )
}
