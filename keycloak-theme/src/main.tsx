import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'

import './index.css'
import { KcPage } from './kc.gen'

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
