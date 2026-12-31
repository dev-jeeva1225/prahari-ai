import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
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

const chatArea = () => screen.getByRole('region', { name: 'Chat with PaySetu support' })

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

  it('shows the masked message the AI received, with a placeholder of the masked type', async () => {
    const phoneMeta = {
      ...meta,
      cache: 'miss',
      provider: 'gemini',
      redactionTypes: { PHONE: 1 },
      sentToAi: 'is aadhar 8645 linked with [PHONE_1]?',
    }
    vi.stubGlobal('fetch', vi.fn<typeof fetch>(async () => reply({ ok: true, reply: 'I cannot check that.', meta: phoneMeta })))
    render(<App />)

    await userEvent.type(screen.getByLabelText('Your message'), 'is aadhar 8645 linked with 9010203012?{Enter}')
    await screen.findByText('I cannot check that.')

    const sent = screen.getByLabelText('Message as the AI received it')
    expect(sent).toHaveTextContent('is aadhar 8645 linked with [PHONE_1]?')
    expect(sent).not.toHaveTextContent('9010203012')
    expect(within(sent).getByText('[PHONE_1]').tagName).toBe('MARK')
    expect(screen.getByText('[PHONE_1]', { selector: 'code' })).toBeInTheDocument()
    expect(screen.queryByText('[AADHAAR_1]', { selector: 'code' })).not.toBeInTheDocument()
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

  it('does not send a blocked message again, even after a refresh', async () => {
    const fetchMock = vi
      .fn<typeof fetch>()
      .mockResolvedValueOnce(reply({ ok: false, error: 'Please remove personal details.', code: 'pii_blocked', meta: null }, 400))
      .mockImplementation(async () => reply({ ok: true, reply: 'Done.', meta }))
    vi.stubGlobal('fetch', fetchMock)
    const first = render(<App />)
    await userEvent.type(screen.getByLabelText('Your message'), 'my PAN{Enter}')
    await screen.findByText('Please remove personal details.')
    first.unmount()

    render(<App />)
    await userEvent.type(screen.getByLabelText('Your message'), 'hello{Enter}')
    await screen.findByText('Done.')
    expect(JSON.parse(String(fetchMock.mock.calls[1]![1]?.body)).messages).toEqual([{ role: 'user', content: 'hello' }])
  })

  it('does not send while an input method is composing', () => {
    const fetchMock = vi.fn<typeof fetch>(async () => reply({ ok: true, reply: 'Done.', meta }))
    vi.stubGlobal('fetch', fetchMock)
    render(<App />)
    const box = screen.getByLabelText('Your message')
    fireEvent.change(box, { target: { value: 'नमस्ते' } })
    fireEvent.keyDown(box, { key: 'Enter', isComposing: true })
    expect(fetchMock).not.toHaveBeenCalled()
    fireEvent.keyDown(box, { key: 'Enter' })
    expect(fetchMock).toHaveBeenCalledTimes(1)
  })

  it('keeps the open chat across a page refresh, in sessionStorage only', async () => {
    vi.stubGlobal('fetch', vi.fn<typeof fetch>(async () => reply({ ok: true, reply: 'Your KYC is being verified.', meta })))
    const first = render(<App />)
    await userEvent.type(screen.getByLabelText('Your message'), 'KYC status?{Enter}')
    await screen.findByText('Your KYC is being verified.')
    first.unmount()

    render(<App />)
    expect(within(chatArea()).getByText('KYC status?')).toBeInTheDocument()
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
    expect(within(chatArea()).queryByText('hello')).not.toBeInTheDocument()
  })

  it('clears the panel and its counters on New chat', async () => {
    vi.stubGlobal('fetch', vi.fn<typeof fetch>(async () => reply({ ok: true, reply: 'Done.', meta })))
    render(<App />)
    await userEvent.type(screen.getByLabelText('Your message'), 'hello{Enter}')
    await screen.findByText('Done.')
    const panel = screen.getByRole('complementary', { name: 'What Prahari did' })
    expect(within(panel).getByText('“hello”')).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: /New chat/ }))

    expect(within(panel).queryByText('“hello”')).not.toBeInTheDocument()
    expect(within(panel).getByText('Nothing yet in this chat')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /New chat/ })).toBeDisabled()
  })

  it('asks a demo question in a new chat, so the cache can match it', async () => {
    const fetchMock = vi.fn<typeof fetch>(async () => reply({ ok: true, reply: 'Done.', meta }))
    vi.stubGlobal('fetch', fetchMock)
    render(<App />)
    await userEvent.type(screen.getByLabelText('Your message'), 'hello{Enter}')
    await screen.findByText('Done.')

    const demos = screen.getByRole('group', { name: /Demo questions/ })
    await userEvent.click(within(demos).getByRole('button', { name: /Common question/ }))
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2))

    const second = JSON.parse(String(fetchMock.mock.calls[1]![1]?.body))
    expect(second.messages).toEqual([{ role: 'user', content: 'How do I reset my UPI PIN?' }])
    expect(within(chatArea()).queryByText('hello')).not.toBeInTheDocument()
  })

  it('opens the matching panel card from the chip under an answer', async () => {
    vi.stubGlobal(
      'fetch',
      vi
        .fn<typeof fetch>()
        .mockResolvedValueOnce(reply({ ok: true, reply: 'First answer.', meta }))
        .mockResolvedValueOnce(reply({ ok: true, reply: 'Second answer.', meta: { ...meta, requestId: 'req_2' } })),
    )
    render(<App />)
    const box = screen.getByLabelText('Your message')
    await userEvent.type(box, 'one{Enter}')
    await screen.findByText('First answer.')
    await userEvent.type(box, 'two{Enter}')
    await screen.findByText('Second answer.')

    const panel = screen.getByRole('complementary', { name: 'What Prahari did' })
    expect(within(panel).getByRole('article', { name: 'Answer 2' })).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: /What Prahari did for answer 1:/ }))
    expect(within(panel).getByRole('article', { name: 'Answer 1' })).toBeInTheDocument()
    expect(within(panel).queryByRole('article', { name: 'Answer 2' })).not.toBeInTheDocument()

    await userEvent.click(within(panel).getByRole('button', { name: 'Newer answer' }))
    expect(within(panel).getByRole('article', { name: 'Answer 2' })).toBeInTheDocument()
  })

  it('lists every answer on one line in the All answers tab', async () => {
    vi.stubGlobal(
      'fetch',
      vi
        .fn<typeof fetch>()
        .mockResolvedValueOnce(reply({ ok: true, reply: 'First answer.', meta }))
        .mockResolvedValueOnce(reply({ ok: true, reply: 'Second answer.', meta })),
    )
    render(<App />)
    const box = screen.getByLabelText('Your message')
    await userEvent.type(box, 'one{Enter}')
    await screen.findByText('First answer.')
    await userEvent.type(box, 'two{Enter}')
    await screen.findByText('Second answer.')
    const panel = screen.getByRole('complementary', { name: 'What Prahari did' })

    await userEvent.click(within(panel).getByRole('tab', { name: /All answers/ }))
    const rows = within(within(panel).getByRole('tabpanel', { name: 'All answers' })).getAllByRole('button')
    expect(rows.map((r) => r.textContent)).toEqual([expect.stringContaining('#2two'), expect.stringContaining('#1one')])

    await userEvent.click(rows[1]!)
    expect(within(panel).getByRole('article', { name: 'Answer 1' })).toBeInTheDocument()
  })

  it('keeps previous chats in the Chats list and reopens them with their panel', async () => {
    vi.stubGlobal(
      'fetch',
      vi
        .fn<typeof fetch>()
        .mockResolvedValueOnce(reply({ ok: true, reply: 'First answer.', meta }))
        .mockResolvedValueOnce(reply({ ok: true, reply: 'Second answer.', meta })),
    )
    render(<App />)
    const box = screen.getByLabelText('Your message')
    await userEvent.type(box, 'first chat{Enter}')
    await screen.findByText('First answer.')
    await userEvent.click(screen.getByRole('button', { name: 'New chat' }))
    await userEvent.type(box, 'second chat{Enter}')
    await screen.findByText('Second answer.')

    const nav = screen.getByRole('navigation', { name: 'Chats' })
    expect(within(nav).getByText('second chat').closest('[aria-current]')).not.toBeNull()
    await userEvent.click(within(nav).getByRole('button', { name: /^first chat/ }))

    expect(screen.getByText('First answer.')).toBeInTheDocument()
    expect(screen.queryByText('Second answer.')).not.toBeInTheDocument()
    expect(within(nav).getByText('first chat').closest('[aria-current]')).not.toBeNull()
    const panel = screen.getByRole('complementary', { name: 'What Prahari did' })
    expect(within(panel).getByText('“first chat”')).toBeInTheDocument()
    // The chat that was open moved into the list, and the list survives a refresh.
    expect(JSON.parse(sessionStorage.getItem('paysetu-past-chats-v1')!)[0].messages[0].content).toBe('second chat')

    await userEvent.click(within(nav).getByRole('button', { name: 'Delete chat: second chat' }))
    expect(within(nav).queryByText('second chat')).not.toBeInTheDocument()
    expect(sessionStorage.getItem('paysetu-past-chats-v1')).toBeNull()
  })

  it('opens the chats as a drawer from the menu button', async () => {
    render(<App />)
    await userEvent.click(screen.getByRole('button', { name: 'Open chats' }))
    const drawer = screen.getByRole('dialog', { name: 'Chats' })
    expect(within(drawer).getByText('Your chats appear here.')).toBeInTheDocument()
    await userEvent.keyboard('{Escape}')
    expect(screen.queryByRole('dialog', { name: 'Chats' })).not.toBeInTheDocument()
  })

  it('drops panel cards whose answer is not in the restored chat', () => {
    sessionStorage.setItem('paysetu-chat-v1', JSON.stringify({ messages: [], entries: [{ id: 7, question: 'old', meta, error: null }] }))
    render(<App />)
    const panel = screen.getByRole('complementary', { name: 'What Prahari did' })
    expect(within(panel).getByText('Nothing yet in this chat')).toBeInTheDocument()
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
