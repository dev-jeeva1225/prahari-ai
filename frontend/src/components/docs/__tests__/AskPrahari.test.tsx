import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { AskPrahari } from '../AskPrahari'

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

function stub(routes: Record<string, unknown>) {
  const fetchMock = vi.fn(async (input: RequestInfo | URL, _init?: RequestInit) => {
    const url = String(input)
    const key = Object.keys(routes).find((k) => url.includes(k))
    const body = key ? routes[key] : { chunks: 642, embedded: 642, answers: true }
    return new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } })
  })
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

function renderPanel() {
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <AskPrahari />
    </QueryClientProvider>,
  )
}

afterEach(() => vi.unstubAllGlobals())

describe('AskPrahari', () => {
  it('shows a written answer with linked citations and the gateway trace', async () => {
    const fetchMock = stub({ '/api/v1/ask/status': { chunks: 642, embedded: 642, answers: true }, '/api/v1/ask': answered })
    renderPanel()
    await userEvent.type(screen.getByLabelText('Ask a question about Prahari'), 'How does the cache tell amounts apart?')
    await userEvent.click(screen.getByRole('button', { name: 'Ask' }))

    expect(await screen.findByText('amounts')).toContainHTML('strong')
    expect(screen.getByText('mvnw verify').tagName).toBe('CODE')
    expect(screen.getAllByRole('link', { name: '[1]' })[0]).toHaveAttribute('href', '#ask-source-1')
    expect(screen.getByText(/provider gemini · cache miss · 1.2 s/)).toBeInTheDocument()
    const sourceLink = screen.getByRole('link', { name: /Entity guard/ })
    expect(sourceLink).toHaveAttribute('href', 'https://github.com/dev-jeeva1225/prahari-ai/blob/main/docs/ARCHITECTURE.md#entity-guard')
    const post = fetchMock.mock.calls.find(([, init]) => init?.method === 'POST')
    expect(JSON.parse(String(post?.[1]?.body))).toEqual({ question: 'How does the cache tell amounts apart?' })
  })

  it('explains why there is no answer and still lists the sources', async () => {
    stub({
      '/api/v1/ask/status': { chunks: 642, embedded: 642, answers: true },
      '/api/v1/ask': { ...answered, answer: null, cited: [], reason: 'OFF_TOPIC', trace: null },
    })
    renderPanel()
    await userEvent.click(screen.getByRole('button', { name: 'Which personal data is masked?' }))
    expect(await screen.findByText(/only answers questions about Prahari/)).toBeInTheDocument()
    expect(screen.getAllByRole('listitem')).toHaveLength(3)
  })

  it('uses search mode when the server has no model for written answers', async () => {
    const fetchMock = stub({
      '/api/v1/ask/status': { chunks: 642, embedded: 0, answers: false },
      '/api/v1/ask/search': { question: 'q', sources: [source(1, 'Lookup')], onTopic: true, byMeaning: false },
    })
    renderPanel()
    await waitFor(() => expect(screen.getByRole('radio', { name: 'Sections only' })).toHaveAttribute('aria-checked', 'true'))
    await userEvent.type(screen.getByLabelText('Ask a question about Prahari'), 'cache ttl')
    await userEvent.click(screen.getByRole('button', { name: 'Search' }))
    expect(await screen.findByText('Excerpt about Lookup.')).toBeInTheDocument()
    const search = fetchMock.mock.calls.find(([url, init]) => String(url).endsWith('/api/v1/ask/search') && init?.method === 'POST')
    expect(JSON.parse(String(search?.[1]?.body))).toEqual({ question: 'cache ttl' })
  })

  it('shows the server message when the visitor asks too often', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) =>
        String(input).includes('status')
          ? new Response(JSON.stringify({ chunks: 1, embedded: 1, answers: true }), { status: 200 })
          : new Response(JSON.stringify({ title: 'Too many questions right now. Try again in 20s.', code: 'rate_limit_exceeded' }), { status: 429 }),
      ),
    )
    renderPanel()
    await userEvent.type(screen.getByLabelText('Ask a question about Prahari'), 'hello')
    await userEvent.click(screen.getByRole('button', { name: 'Ask' }))
    expect(await screen.findByText('Too many questions right now. Try again in 20s.')).toBeInTheDocument()
  })
})
