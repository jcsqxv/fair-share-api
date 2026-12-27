import react from '@vitejs/plugin-react'
import { keycloakify } from 'keycloakify/vite-plugin'
import { defineConfig } from 'vitest/config'

import { stylesheetLast } from './src/stylesheetLast'

export default defineConfig({
  plugins: [
    react(),
    {
      name: 'stylesheet-last',
      transformIndexHtml: { order: 'post', handler: stylesheetLast },
    },
    keycloakify({
      themeName: 'fairshare',
      accountThemeImplementation: 'none',
      // One JAR, for Keycloak 26 and later.
      keycloakVersionTargets: {
        '22-to-25': false,
        'all-other-versions': 'fairshare-theme.jar',
      },
    }),
  ],
  test: {
    environment: 'jsdom',
    setupFiles: './src/test/setup.ts',
    // Styles load as empty files otherwise, and a test reads the colours.
    css: { include: /src\/index\.css/ },
  },
})
