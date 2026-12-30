import tailwindcss from '@tailwindcss/vite'
import react from '@vitejs/plugin-react'
import { createHash } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { loadEnv, type Plugin } from 'vite'
import { defineConfig } from 'vitest/config'

/** Paths the Ktor server answers. The app's own pages must not start with any of these. */
const API_PATHS = ['/events', '/venues', '/holds', '/payments', '/me', '/gate', '/health', '/server-info']

/** Writes sw.js from offline/sw.js, with the list of files it keeps. A new build gives a new version. */
const offline = (): Plugin => ({
  name: 'offline',
  apply: 'build',
  generateBundle: {
    order: 'post',
    handler(_, bundle) {
      const files = [...Object.keys(bundle).filter((name) => name.startsWith('assets/')), 'icon.png'].map((name) => `/${name}`).sort()
      const source = readFileSync(new URL('offline/sw.js', import.meta.url), 'utf8')
      const version = createHash('sha256').update(source + files.join()).digest('hex').slice(0, 12)
      this.emitFile({ type: 'asset', fileName: 'sw.js', source: source.replace('VERSION', version).replace("['FILES']", JSON.stringify(files)) })
    },
  },
})

export default defineConfig(({ mode }) => {
  // Where the booking server runs; change it with TICKETBOOKER_SERVER=http://host:port npm run dev
  const target = loadEnv(mode, process.cwd(), 'TICKETBOOKER_').TICKETBOOKER_SERVER ?? 'http://localhost:8080'
  return {
    plugins: [react(), tailwindcss(), offline()],
    // The browser only ever talks to one address, so no CORS setup is needed here or in production.
    server: { proxy: Object.fromEntries(API_PATHS.map((path) => [path, { target, ws: true }])) },
    build: { chunkSizeWarningLimit: 1100 }, // three.js, loaded only on the stadium page
    test: { environment: 'node' },
  }
})
