/// <reference types="vitest/config" />
import { fileURLToPath, URL } from 'node:url'
import { defineConfig, type Plugin } from 'vite'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'

const backend = process.env.VITE_BACKEND_URL ?? 'http://localhost:8080'

// Link previews (LinkedIn, Slack, X) need absolute URLs. Vercel sets VERCEL_PROJECT_PRODUCTION_URL
// at build time; SITE_URL overrides it (for a custom domain). Locally the links stay relative.
const productionHost = process.env.VERCEL_PROJECT_PRODUCTION_URL
const siteUrl = (process.env.SITE_URL ?? (productionHost ? `https://${productionHost}` : '')).replace(/\/$/, '')

const siteUrlPlugin: Plugin = {
  name: 'site-url',
  transformIndexHtml: (html) => html.replaceAll('__SITE_URL__', siteUrl),
}

export default defineConfig({
  plugins: [react(), tailwindcss(), siteUrlPlugin],
  resolve: {
    alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) },
  },
  build: {
    // The shared vendor chunk (React, router, query, zod) is ~156 kB gzipped; pages are split per route.
    chunkSizeWarningLimit: 600,
  },
  server: {
    // Same-origin in development too, mirroring the Vercel rewrites in production.
    proxy: {
      '/api': { target: backend, changeOrigin: true },
      '/v1': { target: backend, changeOrigin: true },
    },
  },
  test: {
    environment: 'jsdom',
    globals: true,
    setupFiles: ['./src/test/setup.ts'],
  },
})
