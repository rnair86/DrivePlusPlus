import { fileURLToPath } from 'node:url'
import tailwindcss from '@tailwindcss/vite'
import react from '@vitejs/plugin-react'
import { configDefaults, defineConfig } from 'vitest/config'

export default defineConfig({
  plugins: [react(), tailwindcss()],
  resolve: {
    alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) },
  },
  build: {
    // The nginx content security policy does not allow data: fonts.
    assetsInlineLimit: (file) => (/\.woff2?$/.test(file) ? false : undefined),
  },
  server: {
    port: 11173,
    strictPort: true,
    proxy: { '/api': 'http://localhost:11000' },
  },
  test: {
    environment: 'jsdom',
    // e2e/ belongs to Playwright.
    exclude: [...configDefaults.exclude, 'e2e/**'],
    setupFiles: ['./src/shared/testing/setup.ts'],
    env: { TZ: 'Pacific/Auckland' },
  },
})
