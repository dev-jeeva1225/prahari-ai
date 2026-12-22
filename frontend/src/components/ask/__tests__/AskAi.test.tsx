import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { AskAiButton, AskAiProvider } from '../AskAi'

const answered = {
  question: 'q',
  answer: 'Masked before the provider sees it [1].',
  cited: [1],
  reason: null,
  sources: [{ number: 1, path: 'README.md', title: 'Prahari AI', headings: ['Privacy'], anchor: 'privacy', excerpt: 'x' }],
  trace: null,
}

function stub() {
  const fetchMock = vi.fn(async (input: RequestInfo | URL, _init?: RequestInit) => {
    const body = String(input).endsWith('/api/v1/ask') ? answered : { chunks: 679, embedded: 679, answers: true }
    return new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } })
  })
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

function renderAskAi(showLauncher = true, launcherOnDesktop = true) {
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <AskAiProvider showLauncher={showLauncher} launcherOnDesktop={launcherOnDesktop}>
        <AskAiButton />
      </AskAiProvider>
    </QueryClientProvider>,
  )
}

const launcher = () => screen.getAllByRole('button', { name: /Ask Juno/ }).at(-1)!

afterEach(() => vi.unstubAllGlobals())

describe('AskAiProvider', () => {
  it('stays closed and calls nothing until opened', async () => {
    const fetchMock = stub()
    renderAskAi()
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(fetchMock).not.toHaveBeenCalled()

    await userEvent.click(launcher())
    expect(await screen.findByRole('dialog', { name: 'Juno' })).toBeInTheDocument()
    const input = await screen.findByLabelText('Ask a question about Prahari')
    await waitFor(() => expect(document.activeElement).toBe(input))
  })

  it('starts a fresh conversation every time it opens', async () => {
    stub()
    renderAskAi()
    await userEvent.click(launcher())
    await userEvent.type(await screen.findByLabelText('Ask a question about Prahari'), 'what is masked?{Enter}')
    expect(await screen.findByText('what is masked?')).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: 'Close Juno' }))
    expect(screen.queryByRole('dialog')).toBeNull()
    await userEvent.click(launcher())
    await screen.findByLabelText('Ask a question about Prahari')
    expect(screen.queryByText('what is masked?')).toBeNull()
    expect(screen.getByRole('heading', { name: /I'm Juno/ })).toBeInTheDocument()
  })

  it('toggles with Ctrl+K, closes on Escape and returns focus', async () => {
    stub()
    renderAskAi()
    const headerButton = screen.getAllByRole('button', { name: /Ask Juno/ })[0]!
    await userEvent.click(headerButton)
    await screen.findByRole('dialog')
    await userEvent.keyboard('{Escape}')
    expect(screen.queryByRole('dialog')).toBeNull()
    await waitFor(() => expect(document.activeElement).toBe(headerButton))

    await userEvent.keyboard('{Control>}k{/Control}')
    expect(await screen.findByRole('dialog')).toBeInTheDocument()
    await userEvent.keyboard('{Control>}k{/Control}')
    expect(screen.queryByRole('dialog')).toBeNull()
  })

  it('can hide the floating launcher', () => {
    stub()
    renderAskAi(false)
    expect(screen.getAllByRole('button', { name: /Ask Juno/ })).toHaveLength(1)
  })

  it('says what it answers on the launcher, and can keep it to narrow screens', () => {
    stub()
    renderAskAi(true, false)
    expect(launcher()).toHaveTextContent('Ask Juno about Prahari')
    expect(launcher()).toHaveClass('lg:hidden')
  })
})
