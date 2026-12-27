import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'

import './index.css'
import { KcPage } from './kc.gen'

// Keycloak's pages remove it themselves, once there is something to show.
if (!window.kcContext) document.getElementById('opening')?.remove()

const root = createRoot(document.getElementById('root')!)

root.render(
  <StrictMode>
    {window.kcContext ? (
      <KcPage kcContext={window.kcContext} />
    ) : (
      <p>These pages only show on Keycloak.</p>
    )}
  </StrictMode>,
)
