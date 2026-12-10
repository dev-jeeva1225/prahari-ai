import { defineConfig, loadEnv, type Plugin } from 'vite'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'
import { handleChat } from './server/chat.ts'

/**
 * Serves POST /api/chat during `npm run dev` with the same handler the Vercel Function uses.
 * Variables come from .env.local; only VITE_-prefixed ones are ever exposed to the browser,
 * and this app defines none, so the API key stays on the server.
 */
function chatApi(env: Record<string, string>): Plugin {
  return {
    name: 'paysetu-chat-api',
    configureServer(server) {
      server.middlewares.use('/api/chat', (req, res) => {
        if (req.method !== 'POST') {
          res.statusCode = 405
          res.end()
          return
        }
        let raw = ''
        req.on('data', (chunk: Buffer) => {
          raw += chunk.toString('utf8')
        })
        req.on('end', () => {
          let body: unknown = null
          try {
            body = JSON.parse(raw)
          } catch {
            // handleChat rejects a null body as invalid
          }
          void handleChat(body, env).then((result) => {
            res.statusCode = result.status
            res.setHeader('content-type', 'application/json')
            res.end(JSON.stringify(result.body))
          })
        })
      })
    },
  }
}

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '')
  return {
    plugins: [react(), tailwindcss(), chatApi(env)],
    server: { port: 5174 },
    test: {
      environment: 'jsdom',
      globals: true,
      setupFiles: ['./src/test-setup.ts'],
    },
  }
})
