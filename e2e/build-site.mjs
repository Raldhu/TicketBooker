// Builds the website as it's released, except that it signs in with the Firebase emulator.
import { execFileSync } from 'node:child_process'

execFileSync('npx', ['vite', 'build', '--outDir', '../e2e/.web', '--emptyOutDir', '--logLevel', 'warn'], {
  cwd: new URL('../web/', import.meta.url),
  stdio: 'inherit',
  env: { ...process.env, VITE_FIREBASE_API_KEY: 'emulator', VITE_FIREBASE_PROJECT_ID: 'demo-ticketbooker', VITE_FIREBASE_AUTH_EMULATOR: 'http://127.0.0.1:19099' },
})
