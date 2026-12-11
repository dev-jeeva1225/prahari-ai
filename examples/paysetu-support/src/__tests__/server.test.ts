// @vitest-environment node
import { decodeBase64Url, handleChat, parseMeta } from '../../server/chat.ts'

const env = {
  PRAHARI_BASE_URL: 'http://prahari.test/v1',
  PRAHARI_API_KEY: 'pk_live_test',
  PRAHARI_DASHBOARD_URL: 'http://dash.test/',
}

function completion(content: string, headers: Record<string, string>, status = 200) {
  const body =
    status === 200
      ? {
          id: 'chatcmpl-1',
          object: 'chat.completion',
          created: 1,
          model: 'sim-primary',
          choices: [{ index: 0, message: { role: 'assistant', content }, finish_reason: 'stop' }],
          usage: { prompt_tokens: 10, completion_tokens: 5, total_tokens: 15 },
        }
      : { error: { message: 'Budget exhausted', type: 'insufficient_quota', code: 'insufficient_quota' } }
  return new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json', ...headers } })
}

describe('handleChat', () => {
  it('calls Prahari with the system prompt and returns the reply with gateway metadata', async () => {
    const fetchMock = vi.fn<typeof fetch>(async () =>
      completion('Your KYC is in progress.', {
        'x-prahari-request-id': 'req_abc',
        'x-prahari-cache': 'miss',
        'x-prahari-provider': 'simulated-primary',
        'x-prahari-redactions': '2',
        'x-prahari-redaction-types': 'AADHAAR=1,PAN=1',
        'x-prahari-cost-inr': '0.0042',
      }),
    )
    const result = await handleChat({ messages: [{ role: 'user', content: 'My PAN is ABCPE1234F' }] }, env, fetchMock)

    expect(result.status).toBe(200)
    expect(result.body).toMatchObject({
      ok: true,
      reply: 'Your KYC is in progress.',
      meta: {
        requestId: 'req_abc',
        cache: 'miss',
        provider: 'simulated-primary',
        redactions: 2,
        redactionTypes: { AADHAAR: 1, PAN: 1 },
        costInr: 0.0042,
        dashboardUrl: 'http://dash.test/login?demo=1&next=%2Fapp%2Frequests%2Freq_abc',
      },
    })

    const [url, init] = fetchMock.mock.calls[0]!
    expect(String(url)).toBe('http://prahari.test/v1/chat/completions')
    expect(new Headers(init?.headers).get('authorization')).toBe('Bearer pk_live_test')
    const sent = JSON.parse(String(init?.body))
    expect(sent.model).toBe('prahari/smart')
    expect(sent.messages[0].role).toBe('system')
    expect(sent.messages[1]).toEqual({ role: 'user', content: 'My PAN is ABCPE1234F' })
    expect(new Headers(init?.headers).get('x-prahari-show-redacted')).toBe('true')
  })

  it('decodes the masked message Prahari sent to the AI', async () => {
    const masked = 'My PAN is [PAN_1] — ₹500 refund'
    const header = btoa(String.fromCharCode(...new TextEncoder().encode(masked)))
      .replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
    const fetchMock = vi.fn<typeof fetch>(async () =>
      completion('ok', { 'x-prahari-request-id': 'req_m', 'x-prahari-redacted-prompt': header }),
    )
    const result = await handleChat({ messages: [{ role: 'user', content: 'My PAN is ABCPE1234F — ₹500 refund' }] }, env, fetchMock)

    expect(result.body).toMatchObject({ ok: true, meta: { sentToAi: masked, sentToAiTruncated: false } })
  })

  it('turns a budget error into a customer-friendly message', async () => {
    const fetchMock = vi.fn<typeof fetch>(async () => completion('', { 'x-prahari-request-id': 'req_x' }, 429))
    const result = await handleChat({ messages: [{ role: 'user', content: 'hi' }] }, { ...env }, fetchMock)
    expect(result.status).toBe(429)
    expect(result.body).toMatchObject({ ok: false, code: 'insufficient_quota' })
    expect(result.body.ok === false && result.body.error).toMatch(/usage budget/)
  })

  it('rejects invalid input without calling Prahari', async () => {
    const fetchMock = vi.fn<typeof fetch>()
    const result = await handleChat({ messages: [{ role: 'assistant', content: 'hi' }] }, env, fetchMock)
    expect(result.status).toBe(400)
    expect(fetchMock).not.toHaveBeenCalled()
  })

  it('keeps long chats working by sending only the latest turns', async () => {
    const fetchMock = vi.fn<typeof fetch>(async () => completion('ok', { 'x-prahari-request-id': 'req_long' }))
    const messages = Array.from({ length: 31 }, (_, i) => ({ role: i % 2 === 0 ? 'user' : 'assistant', content: `turn ${i}` }))
    const result = await handleChat({ messages }, env, fetchMock)

    expect(result.status).toBe(200)
    const sent = JSON.parse(String(fetchMock.mock.calls[0]![1]?.body))
    const history = sent.messages.slice(1) // after the system prompt
    expect(history.length).toBeLessThanOrEqual(20)
    expect(history[0].role).toBe('user')
    expect(history.at(-1)).toEqual({ role: 'user', content: 'turn 30' })
  })

  it('rejects a customer message over 2000 characters but accepts a long assistant reply', async () => {
    const fetchMock = vi.fn<typeof fetch>(async () => completion('ok', { 'x-prahari-request-id': 'req_len' }))
    const tooLong = await handleChat({ messages: [{ role: 'user', content: 'a'.repeat(2001) }] }, env, fetchMock)
    expect(tooLong.status).toBe(400)
    const longReply = await handleChat(
      { messages: [{ role: 'user', content: 'hi' }, { role: 'assistant', content: 'b'.repeat(3000) }, { role: 'user', content: 'more' }] },
      env,
      fetchMock,
    )
    expect(longReply.status).toBe(200)
  })

  it('says the assistant is waking up when the hosting proxy answers 503', async () => {
    const fetchMock = vi.fn<typeof fetch>(async () => new Response('Service starting', { status: 503 }))
    const result = await handleChat({ messages: [{ role: 'user', content: 'hi' }] }, env, fetchMock)
    expect(result.status).toBe(503)
    expect(result.body).toMatchObject({ ok: false, code: 'upstream_unavailable' })
    expect(result.body.ok === false && result.body.error).toMatch(/waking up/)
    expect(fetchMock).toHaveBeenCalledTimes(1) // no retry
  })

  it('reports missing configuration instead of calling out', async () => {
    const result = await handleChat({ messages: [{ role: 'user', content: 'hi' }] }, {})
    expect(result.status).toBe(500)
    expect(result.body).toMatchObject({ ok: false, code: 'not_configured' })
  })
})

describe('parseMeta', () => {
  it('ignores a malformed masked-message header', () => {
    expect(parseMeta(new Headers({ 'x-prahari-redacted-prompt': '%%%' }), 1, {}).sentToAi).toBeNull()
    expect(decodeBase64Url(null)).toBeNull()
  })

  it('handles a cache hit without cost or provider details', () => {
    const meta = parseMeta(new Headers({ 'x-prahari-cache': 'semantic', 'x-prahari-cache-similarity': '0.9731' }), 14, {})
    expect(meta).toMatchObject({ cache: 'semantic', similarity: 0.9731, redactions: 0, costInr: null, dashboardUrl: null })
  })
})
