// Vercel Function: POST /api/chat. Environment variables are set in the Vercel project settings
// and never reach the browser.
import { handleChat } from '../server/chat.js'
import { VisitorLimiter, visitorKey } from '../server/visitorLimit.js'

const MAX_BODY_BYTES = 64 * 1024

// Module scope: shared by every request this warm function instance serves.
const limiter = new VisitorLimiter()

export async function POST(request: Request): Promise<Response> {
  const retryAfter = limiter.take(visitorKey(request.headers))
  if (retryAfter > 0) {
    return Response.json(
      { ok: false, error: 'You are sending messages very quickly. Please wait a moment and try again.', code: 'visitor_rate_limited', meta: null },
      { status: 429, headers: { 'retry-after': String(retryAfter), 'cache-control': 'no-store' } },
    )
  }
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
