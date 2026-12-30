/* The service worker: keeps the site itself in the browser, so saved tickets open without a connection.
   vite.config.ts fills in the two names in capitals. It never touches what the server says about
   events, seats and tickets; src/tickets/savedTickets.ts keeps the tickets. */
const CACHE = 'ticketbooker-VERSION'
const FILES = ['FILES']

self.addEventListener('install', (event) => {
  const save = async () => {
    const cache = await caches.open(CACHE)
    // The page is always asked for again; the other files have their version in their name.
    await cache.addAll([new Request('/', { cache: 'reload' }), ...FILES])
  }
  event.waitUntil(save())
})

// Runs once no tab uses the version before, so an open tab never loses the files it still needs.
self.addEventListener('activate', (event) => {
  const tidy = async () => {
    for (const name of await caches.keys()) if (name.startsWith('ticketbooker-') && name !== CACHE) await caches.delete(name)
    await self.clients.claim()
  }
  event.waitUntil(tidy())
})

self.addEventListener('fetch', (event) => {
  const { request } = event
  const { origin, pathname } = new URL(request.url)
  if (request.method !== 'GET' || origin !== self.location.origin) return
  if (request.mode === 'navigate') {
    // The newest page when there's a connection worth the name. All pages start from the same file.
    event.respondWith(fetch(request, { signal: AbortSignal.timeout(5000) }).catch(async () => (await caches.match('/')) ?? Response.error()))
  } else if (FILES.includes(pathname)) {
    event.respondWith(caches.match(pathname).then((saved) => saved ?? fetch(request)))
  }
})
