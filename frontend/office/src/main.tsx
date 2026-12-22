import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import '@fontsource/ibm-plex-sans/400.css'
import '@fontsource/ibm-plex-sans/500.css'
import '@fontsource/ibm-plex-sans/600.css'
import '@fontsource/jetbrains-mono/400.css'
import '@/shared/styles/theme.css'
import { watchSystemMode } from '@/shared/lib/theme'

watchSystemMode()

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <main className="p-6">
      <h1 className="text-2xl font-semibold text-balance" translate="no">
        Drive Plus Plus
      </h1>
      <p className="text-text-muted">Office app foundations. Screens arrive in later tickets.</p>
    </main>
  </StrictMode>,
)
