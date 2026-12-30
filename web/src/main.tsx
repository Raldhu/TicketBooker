import { setupListeners } from '@reduxjs/toolkit/query'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { Provider } from 'react-redux'
import { followAccount } from './account/identity'
import { App } from './App'
import './index.css'
import { store } from './store'

void followAccount(store.dispatch)
setupListeners(store.dispatch) // lets a page reload its data when you come back to the tab, or online

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <Provider store={store}>
      <App />
    </Provider>
  </StrictMode>,
)
