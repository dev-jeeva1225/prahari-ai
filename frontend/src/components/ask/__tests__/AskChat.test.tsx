import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { AskChat } from '../AskChat'

const source = (n: number, heading: string) => ({
  number: n,
  path: 'docs/ARCHITECTURE.md',
  title: 'Prahari AI — Architecture',
  headings: ['4. Cache design', heading],
  anchor: heading.toLowerCase().replace(/[^a-z0-9]+/g, '-'),
  excerpt: `Excerpt about ${heading}.`,
})

const answered = {
  question: 'q',
  answer: 'The fingerprint keeps **amounts** apart [1]. Run `mvnw verify` [2, 1].\n\n- one point [2]',
  cited: [1, 2],
  reason: null,
  sources: [source(1, 'Entity guard'), source(2, 'Lookup'), source(3, 'Storage')],
  trace: { requestId: 'req_abc', cache: 'miss', provider: 'gemini', latencyMs: 1234 },
}

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

function stub(routes: Record<string, unknown>) {
  const fetchMock = vi.fn(async (input: RequestInfo | URL, _init?: RequestInit) => {
    const url = String(input)
    const key = Object.keys(routes)
      .sort((a, b) => b.length - a.length)
      .find((k) => url.endsWith(k))
    return json(key ? routes[key] : { chunks: 679, embedded: 679, answers: true })
  })
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

function renderChat() {
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <AskChat onClose={() => {}} />
    </QueryClientProvider>,
  )
}

const input = () => screen.getByLabelText('Ask a question about Prahari')

afterEach(() => vi.unstubAllGlobals())

describe('AskChat', () => {
  it('starts with suggestions and the cursor in the question box', async () => {
    stub({})
    renderChat()
    expect(screen.getByText(/I'm Juno/)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /Which personal data is masked/ })).toBeInTheDocument()
    expect(document.activeElement).toBe(input())
    expect(await screen.findByText(/679 sections/)).toBeInTheDocument()
  })

  it('shows the question and a cited answer with sources and the gateway trace', async () => {
    const fetchMock = stub({ '/api/v1/ask': answered })
    renderChat()
    await userEvent.type(input(), 'How does the cache tell amounts apart?{Enter}')

    expect(screen.getByText('How does the cache tell amounts apart?')).toBeInTheDocument()
    expect(await screen.findByText('amounts')).toContainHTML('strong')
    expect(screen.getByText('mvnw verify').tagName).toBe('CODE')
    expect(screen.getAllByRole('button', { name: 'Source 1' }).length).toBeGreaterThan(0)
    expect(screen.getByText(/via Prahari · gemini · fresh answer · 1.2 s/)).toBeInTheDocument()
    // Cited sources are listed; the uncited one waits behind "1 more related section".
    expect(screen.getByRole('link', { name: /Entity guard/ })).toHaveAttribute(
      'href',
      'https://github.com/dev-jeeva1225/prahari-ai/blob/main/docs/ARCHITECTURE.md#entity-guard',
    )
    expect(screen.queryByRole('link', { name: /Storage/ })).toBeNull()
    await userEvent.click(screen.getByRole('button', { name: /1 more related section/ }))
    expect(screen.getByRole('link', { name: /Storage/ })).toBeInTheDocument()

    const post = fetchMock.mock.calls.find(([url, init]) => String(url).endsWith('/api/v1/ask') && init?.method === 'POST')
    expect(JSON.parse(String(post?.[1]?.body))).toEqual({ question: 'How does the cache tell amounts apart?' })
    expect(input()).toHaveValue('')
  })

  it('shows code as a block, untouched, and steps as a numbered list', async () => {
    const answer = [
      'Follow these steps:',
      '1. Open **Policies**.',
      '   - Viewers cannot do this.',
      '2. Click `Purge cache` [1].',
      '',
      '```python',
      'reply = client.create(',
      '    model="prahari/smart",',
      ')',
      '',
      'print(reply.choices[0].message.content)',
      '```',
      '',
      'Done [2].',
    ].join('\n')
    stub({ '/api/v1/ask': { ...answered, answer } })
    renderChat()
    await userEvent.type(input(), 'How?{Enter}')

    const code = (await screen.findByText(/reply = client/)).closest('pre')!
    expect(code.textContent).toBe('reply = client.create(\n    model="prahari/smart",\n)\n\nprint(reply.choices[0].message.content)')
    const steps = screen.getByText(/Viewers cannot do this/).closest('ol')!
    expect(steps.querySelectorAll('li')).toHaveLength(2)
    expect(screen.getByText('Follow these steps:').tagName).toBe('P')
  })

  it('explains why there is no answer and lists the closest sections', async () => {
    stub({ '/api/v1/ask': { ...answered, answer: null, cited: [], reason: 'OFF_TOPIC', trace: null } })
    renderChat()
    await userEvent.click(screen.getByRole('button', { name: /Which personal data is masked/ }))
    expect(await screen.findByText(/only answer questions about Prahari/)).toBeInTheDocument()
    expect(screen.getByText('Closest sections')).toBeInTheDocument()
    // Off topic: no passage is quoted as if it answered the question.
    expect(screen.queryByText(/Best match/)).toBeNull()
    expect(screen.getAllByRole('link')).toHaveLength(3)
  })

  it('falls back to matching sections when the server has no model', async () => {
    const fetchMock = stub({
      '/api/v1/ask/status': { chunks: 679, embedded: 0, answers: false },
      '/api/v1/ask/search': { question: 'q', sources: [source(1, 'Lookup')], onTopic: true, byMeaning: false },
    })
    renderChat()
    await screen.findByText(/679 sections/)
    await userEvent.type(input(), 'cache ttl{Enter}')
    expect(await screen.findByText(/No AI model is connected/)).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /Lookup/ })).toBeInTheDocument()
    expect(screen.getByText('Best match: Lookup')).toBeInTheDocument()
    expect(screen.getByText('Excerpt about Lookup.').tagName).toBe('BLOCKQUOTE')
    const search = fetchMock.mock.calls.find(([url, init]) => String(url).endsWith('/api/v1/ask/search') && init?.method === 'POST')
    expect(JSON.parse(String(search?.[1]?.body))).toEqual({ question: 'cache ttl' })
    expect(fetchMock.mock.calls.some(([url]) => String(url).endsWith('/api/v1/ask'))).toBe(false)
  })

  it('shows the server message on an error and can try again', async () => {
    let calls = 0
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        if (String(input).includes('status')) return json({ chunks: 1, embedded: 1, answers: true })
        calls++
        return calls === 1 ? json({ title: 'Too many questions right now. Try again in 20s.', code: 'rate_limit_exceeded' }, 429) : json(answered)
      }),
    )
    renderChat()
    await userEvent.type(input(), 'hello{Enter}')
    expect(await screen.findByText(/Too many questions right now/)).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Try again' }))
    expect(await screen.findByText('amounts')).toBeInTheDocument()
    expect(screen.getAllByText('hello')).toHaveLength(1)
  })

  it('keeps a thread and clears it with New chat', async () => {
    stub({ '/api/v1/ask': answered })
    renderChat()
    await userEvent.type(input(), 'first question{Enter}')
    await screen.findByText('amounts')
    await userEvent.type(input(), 'second question{Enter}')
    await waitFor(() => expect(screen.getAllByText('amounts')).toHaveLength(2))
    expect(screen.getByText('first question')).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: 'New chat' }))
    expect(screen.queryByText('first question')).toBeNull()
    expect(screen.getByText(/I'm Juno/)).toBeInTheDocument()
  })

  it('sends on Enter but not on Shift+Enter', async () => {
    const fetchMock = stub({ '/api/v1/ask': answered })
    renderChat()
    await userEvent.type(input(), 'line one{Shift>}{Enter}{/Shift}line two')
    expect(input()).toHaveValue('line one\nline two')
    expect(fetchMock.mock.calls.some(([url]) => String(url).endsWith('/api/v1/ask'))).toBe(false)
  })
})
