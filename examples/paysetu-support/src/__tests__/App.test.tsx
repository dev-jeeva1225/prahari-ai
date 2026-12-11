import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { App } from '../App.tsx'
import type { ChatResponse } from '../../shared/types.ts'

function reply(body: ChatResponse, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json' } })
}

const meta = {
  requestId: 'req_1',
  cache: 'exact',
  similarity: null,
  provider: 'cache',
  redactions: 1,
  redactionTypes: { AADHAAR: 1 },
  costInr: 0,
  fallbacks: 0,
  latencyMs: 15,
  dashboardUrl: 'http://dash.test/login?demo=1&next=%2Fapp%2Frequests%2Freq_1',
}

beforeAll(() => {
  Element.prototype.scrollTo = () => {}
})

afterEach(() => {
  vi.unstubAllGlobals()
  sessionStorage.clear()
})

describe('App', () => {
  it('sends the conversation to /api/chat and explains what Prahari did', async () => {
    const fetchMock = vi.fn<typeof fetch>(async () => reply({ ok: true, reply: 'Your KYC is being verified.', meta }))
    vi.stubGlobal('fetch', fetchMock)
    render(<App />)

    await userEvent.type(screen.getByLabelText('Your message'), 'My Aadhaar is 2345 6789 0124{Enter}')

    expect(await screen.findByText('Your KYC is being verified.')).toBeInTheDocument()
    const [url, init] = fetchMock.mock.calls[0]!
    expect(url).toBe('/api/chat')
    expect(JSON.parse(String(init?.body))).toEqual({ messages: [{ role: 'user', content: 'My Aadhaar is 2345 6789 0124' }] })

    expect(screen.getAllByText('Answered from cache').length).toBeGreaterThan(0)
    expect(screen.getByText('Masked Aadhaar')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /Open in Prahari dashboard/ })).toHaveAttribute('href', meta.dashboardUrl)
  })

  it('shows the friendly error and keeps it out of the next request', async () => {
    const fetchMock = vi
      .fn<typeof fetch>()
      .mockResolvedValueOnce(reply({ ok: false, error: 'Lots of questions right now.', code: 'rate_limit_exceeded', meta: null }, 429))
      .mockResolvedValueOnce(reply({ ok: true, reply: 'Done.', meta }))
    vi.stubGlobal('fetch', fetchMock)
    render(<App />)

    const box = screen.getByLabelText('Your message')
    await userEvent.type(box, 'first{Enter}')
    expect(await screen.findByText('Lots of questions right now.')).toBeInTheDocument()
    await userEvent.type(box, 'second{Enter}')
    await screen.findByText('Done.')

    const second = JSON.parse(String(fetchMock.mock.calls[1]![1]?.body))
    expect(second.messages.map((m: { content: string }) => m.content)).toEqual(['first', 'second'])
  })

  it('keeps the open chat across a page refresh, in sessionStorage only', async () => {
    vi.stubGlobal('fetch', vi.fn<typeof fetch>(async () => reply({ ok: true, reply: 'Your KYC is being verified.', meta })))
    const first = render(<App />)
    await userEvent.type(screen.getByLabelText('Your message'), 'KYC status?{Enter}')
    await screen.findByText('Your KYC is being verified.')
    first.unmount()

    render(<App />)
    expect(screen.getByText('KYC status?')).toBeInTheDocument()
    expect(screen.getByText('Your KYC is being verified.')).toBeInTheDocument()
    expect(localStorage.getItem('paysetu-chat-v1')).toBeNull()
  })

  it('forgets the conversation on New chat', async () => {
    vi.stubGlobal('fetch', vi.fn<typeof fetch>(async () => reply({ ok: true, reply: 'Done.', meta })))
    const first = render(<App />)
    await userEvent.type(screen.getByLabelText('Your message'), 'hello{Enter}')
    await screen.findByText('Done.')
    await userEvent.click(screen.getByRole('button', { name: /New chat/ }))
    first.unmount()

    render(<App />)
    expect(screen.queryByText('hello')).not.toBeInTheDocument()
  })

  it('explains a platform timeout page instead of blaming the connection', async () => {
    vi.stubGlobal('fetch', vi.fn<typeof fetch>(async () => new Response('An error occurred', { status: 504 })))
    render(<App />)
    await userEvent.type(screen.getByLabelText('Your message'), 'hello{Enter}')
    expect(await screen.findByText(/waking up/)).toBeInTheDocument()
  })

  it('ignores a corrupt saved chat', () => {
    sessionStorage.setItem('paysetu-chat-v1', '{not json')
    render(<App />)
    expect(screen.getByLabelText('Your message')).toBeInTheDocument()
  })
})
