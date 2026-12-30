import { setupListeners } from '@reduxjs/toolkit/query'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { Provider } from 'react-redux'
import { followAccount } from './account/identity'
import { App } from './App'
import './index.css'
import { store } from './store'

void followAccount(store.dispatch)
// Not while developing: it would keep serving yesterday's files.
if (import.meta.env.PROD && 'serviceWorker' in navigator) void navigator.serviceWorker.register('/sw.js').catch(() => {}) // blocked: the site works, just not offline
setupListeners(store.dispatch) // lets a page reload its data when you come back to the tab, or online

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <Provider store={store}>
      <App />
    </Provider>
  </StrictMode>,
)
