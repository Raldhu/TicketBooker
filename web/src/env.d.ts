/** Settings from web/.env.local; see README.md. Without a Firebase key the site runs without sign-in. */
interface ImportMetaEnv {
  readonly VITE_FIREBASE_API_KEY?: string
  readonly VITE_FIREBASE_PROJECT_ID?: string
  /** Only for tests: a local Firebase Auth emulator, e.g. http://localhost:9099. */
  readonly VITE_FIREBASE_AUTH_EMULATOR?: string
}
