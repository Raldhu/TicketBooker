import tailwindcss from '@tailwindcss/vite'
import react from '@vitejs/plugin-react'
import { loadEnv } from 'vite'
import { defineConfig } from 'vitest/config'

/** Paths the Ktor server answers. The app's own pages must not start with any of these. */
const API_PATHS = ['/events', '/venues', '/holds', '/payments', '/me', '/gate', '/health', '/server-info']

export default defineConfig(({ mode }) => {
  // Where the booking server runs; change it with TICKETBOOKER_SERVER=http://host:port npm run dev
  const target = loadEnv(mode, process.cwd(), 'TICKETBOOKER_').TICKETBOOKER_SERVER ?? 'http://localhost:8080'
  return {
    plugins: [react(), tailwindcss()],
    // The browser only ever talks to one address, so no CORS setup is needed here or in production.
    server: { proxy: Object.fromEntries(API_PATHS.map((path) => [path, { target, ws: true }])) },
    build: { chunkSizeWarningLimit: 1000 }, // three.js, loaded only on the stadium page
    test: { environment: 'node' },
  }
})
