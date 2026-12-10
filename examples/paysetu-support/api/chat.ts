// Vercel Function: POST /api/chat. Environment variables are set in the Vercel project settings
// and never reach the browser.
import { handleChat } from '../server/chat.js'

const MAX_BODY_BYTES = 64 * 1024

export async function POST(request: Request): Promise<Response> {
  const text = await request.text()
  if (text.length > MAX_BODY_BYTES) {
    return Response.json({ ok: false, error: 'Message too large.', code: 'too_large', meta: null }, { status: 413 })
  }
  let body: unknown
  try {
    body = JSON.parse(text)
  } catch {
    return Response.json({ ok: false, error: 'Invalid JSON.', code: 'invalid_request', meta: null }, { status: 400 })
  }
  const result = await handleChat(body, process.env)
  return Response.json(result.body, { status: result.status, headers: { 'cache-control': 'no-store' } })
}
