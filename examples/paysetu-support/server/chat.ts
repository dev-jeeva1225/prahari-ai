/**
 * PaySetu's chat backend. This is the only place that knows the Prahari API key: the browser
 * talks to /api/chat, and this code talks to Prahari with the standard OpenAI SDK. The only
 * Prahari-specific line is `baseURL`.
 *
 * Runs in two places with the same code: a Vercel Function (api/chat.ts) in production and a
 * Vite dev-server middleware (vite.config.ts) locally.
 */
import OpenAI from 'openai'
import { z } from 'zod'
// .js, not .ts: Vercel compiles each function file to JavaScript and keeps import paths as written.
import { recentHistory } from '../shared/history.js'
import type { ChatResponse, GatewayMeta } from '../shared/types.ts'

export type { ChatResponse, GatewayMeta }

export interface ChatEnv {
  PRAHARI_BASE_URL?: string
  PRAHARI_API_KEY?: string
  PRAHARI_MODEL?: string
  PRAHARI_DASHBOARD_URL?: string
}

/** What a customer can type in one message. Assistant replies may be longer. */
const MAX_QUESTION_CHARS = 2000
const MAX_REPLY_CHARS = 4000

export const ChatRequestSchema = z.object({
  messages: z
    .array(
      z.object({
        role: z.enum(['user', 'assistant']),
        content: z.string().trim().min(1).max(MAX_REPLY_CHARS),
      }),
    )
    .min(1)
    // A hard cap against abuse. The browser sends at most MAX_HISTORY; older turns are trimmed below.
    .max(60)
    .refine((m) => m.at(-1)?.role === 'user', 'The last message must come from the customer.')
    .refine((m) => m.every((x) => x.role === 'assistant' || x.content.length <= MAX_QUESTION_CHARS), 'Message too long.')
    // Long chats keep working: only the latest turns go to the AI.
    .transform((m) => recentHistory(m)),
})

export interface HandlerResult {
  status: number
  body: ChatResponse
}

export const SYSTEM_PROMPT = `You are the customer support assistant for PaySetu, a UPI payments and bill-pay app in India.
Answer in 2 to 4 short sentences. Be friendly and precise.
Facts you can rely on:
- UPI PIN reset: Profile > Bank accounts > Reset UPI PIN; needs the debit card's last 6 digits and expiry, plus an OTP.
- Refunds for failed or duplicate payments are automatic within 5 working days; otherwise raise a dispute from the transaction screen.
- KYC verification usually finishes within 24 hours after documents are submitted.
- Daily UPI limit is ₹1,00,000; new devices are limited to ₹5,000 for the first 24 hours.
- Support never asks for a full card number, CVV, UPI PIN or OTP.
If a question needs account access, ask the customer to raise a ticket in the app.`

// One attempt with a long timeout: a sleeping Render backend takes about a minute to wake, and
// a retry would only start a second wait. Stays below the function's maxDuration of 60 s.
const TIMEOUT_MS = 55_000
const WAKING_UP = 'Our assistant is waking up. Please try again in a minute.'

/** Decodes Prahari's base64url (UTF-8) header value; null when absent or malformed. */
export function decodeBase64Url(value: string | null): string | null {
  if (!value) return null
  try {
    const b64 = value.replace(/-/g, '+').replace(/_/g, '/')
    const binary = atob(b64 + '='.repeat((4 - (b64.length % 4)) % 4))
    const bytes = Uint8Array.from(binary, (c) => c.charCodeAt(0))
    return new TextDecoder('utf-8', { fatal: true }).decode(bytes)
  } catch {
    return null
  }
}

export function parseMeta(headers: Headers, latencyMs: number, env: ChatEnv): GatewayMeta {
  const num = (name: string) => {
    const v = headers.get(name)
    return v === null || v === '' || Number.isNaN(Number(v)) ? null : Number(v)
  }
  const redactionTypes: Record<string, number> = {}
  for (const part of (headers.get('x-prahari-redaction-types') ?? '').split(',')) {
    const [type, count] = part.split('=')
    if (type && count && !Number.isNaN(Number(count))) redactionTypes[type] = Number(count)
  }
  const requestId = headers.get('x-prahari-request-id')
  const dashboard = env.PRAHARI_DASHBOARD_URL?.replace(/\/$/, '')
  return {
    requestId,
    cache: headers.get('x-prahari-cache'),
    similarity: num('x-prahari-cache-similarity'),
    provider: headers.get('x-prahari-provider'),
    redactions: num('x-prahari-redactions') ?? 0,
    redactionTypes,
    costInr: num('x-prahari-cost-inr'),
    fallbacks: num('x-prahari-fallbacks') ?? 0,
    latencyMs,
    sentToAi: decodeBase64Url(headers.get('x-prahari-redacted-prompt')),
    sentToAiTruncated: headers.get('x-prahari-redacted-prompt-truncated') === 'true',
    dashboardUrl:
      dashboard && requestId
        ? `${dashboard}/login?demo=1&next=${encodeURIComponent(`/app/requests/${requestId}`)}`
        : null,
  }
}

/** Customer-facing wording for gateway errors. Internal details stay in the server log. */
function friendlyError(status: number | undefined, code: string | null | undefined): string {
  if (code === 'insufficient_quota') return 'Our assistant has reached its usage budget for now. Please try again later.'
  if (status === 429) return 'Lots of questions right now. Please wait a few seconds and try again.'
  if (code === 'pii_blocked') return 'For your safety, please remove personal details such as Aadhaar or card numbers and ask again.'
  if (status === 401 || status === 403) return 'The assistant is not configured correctly. Please contact support.'
  return 'The assistant is unavailable right now. Please try again in a moment.'
}

export async function handleChat(
  input: unknown,
  env: ChatEnv,
  fetchImpl?: typeof fetch,
): Promise<HandlerResult> {
  const parsed = ChatRequestSchema.safeParse(input)
  if (!parsed.success) {
    return { status: 400, body: { ok: false, error: 'Invalid message.', code: 'invalid_request', meta: null } }
  }
  if (!env.PRAHARI_API_KEY || !env.PRAHARI_BASE_URL) {
    return {
      status: 500,
      body: { ok: false, error: 'Server is missing PRAHARI_BASE_URL or PRAHARI_API_KEY.', code: 'not_configured', meta: null },
    }
  }

  // The integration: the standard OpenAI client, pointed at Prahari.
  const client = new OpenAI({
    baseURL: env.PRAHARI_BASE_URL,
    apiKey: env.PRAHARI_API_KEY,
    timeout: TIMEOUT_MS,
    maxRetries: 0,
    ...(fetchImpl ? { fetch: fetchImpl } : {}),
  })

  const started = Date.now()
  try {
    const { data, response } = await client.chat.completions
      .create({
        model: env.PRAHARI_MODEL || 'prahari/smart',
        temperature: 0.2, // low temperature keeps answers consistent, which also makes them cacheable
        max_tokens: 400,
        messages: [{ role: 'system', content: SYSTEM_PROMPT }, ...parsed.data.messages],
      }, {
        // Ask Prahari to echo the masked message, so the panel can show what left PaySetu.
        headers: { 'x-prahari-show-redacted': 'true' },
      })
      .withResponse()
    const reply = data.choices[0]?.message?.content?.trim() || 'Sorry, I could not find an answer to that.'
    return { status: 200, body: { ok: true, reply, meta: parseMeta(response.headers, Date.now() - started, env) } }
  } catch (err) {
    if (err instanceof OpenAI.APIConnectionTimeoutError) {
      console.error('prahari timeout: backend may be waking up')
      return { status: 504, body: { ok: false, error: WAKING_UP, code: 'upstream_timeout', meta: null } }
    }
    if (err instanceof OpenAI.APIError) {
      // 502/503/504 without a Prahari request id came from the hosting proxy, not the gateway:
      // the backend is starting.
      if (err.status && err.status >= 502 && err.status <= 504 && !err.headers?.get('x-prahari-request-id')) {
        console.error(`prahari unavailable status=${err.status}: backend may be waking up`)
        return { status: 503, body: { ok: false, error: WAKING_UP, code: 'upstream_unavailable', meta: null } }
      }
      const meta = err.headers ? parseMeta(err.headers, Date.now() - started, env) : null
      console.error(`prahari error status=${err.status} code=${err.code} request=${meta?.requestId}`)
      const status = err.status === 429 ? 429 : 502
      return { status, body: { ok: false, error: friendlyError(err.status, err.code), code: err.code ?? null, meta } }
    }
    console.error('chat failed', err)
    return { status: 502, body: { ok: false, error: friendlyError(undefined, null), code: null, meta: null } }
  }
}
