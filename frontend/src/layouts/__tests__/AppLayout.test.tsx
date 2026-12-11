import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { AppLayout } from '../AppLayout'

const me = { userId: 'u1', tenantId: 't1', email: 'owner@prahari.local', role: 'OWNER', canWrite: true }

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

/** Answers /auth/me with the given responses in order; every other call succeeds with []. */
function stubMe(...responses: (() => Response)[]) {
  let call = 0
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL) => {
      const url = typeof input === 'string' ? input : input.toString()
      if (url.startsWith('/api/v1/auth/me')) return responses[Math.min(call++, responses.length - 1)]!()
      return json([])
    }),
  )
}

function renderApp() {
  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter initialEntries={['/app']}>
        <Routes>
          <Route path="/app" element={<AppLayout />}>
            <Route index element={<p>Dashboard home</p>} />
          </Route>
          <Route path="/login" element={<p>Login page</p>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

beforeEach(() => {
  vi.stubGlobal('matchMedia', (query: string) => ({
    matches: false,
    media: query,
    addEventListener: () => {},
    removeEventListener: () => {},
  }))
})

afterEach(() => vi.unstubAllGlobals())

describe('AppLayout sign-in check', () => {
  it('sends a signed-out visitor to the login page', async () => {
    stubMe(() => json({ title: 'Unauthorized' }, 401))
    renderApp()
    expect(await screen.findByText('Login page')).toBeInTheDocument()
  })

  // The first retry waits about 2 s, as it would for a real cold start.
  it('waits for a sleeping backend instead of signing the user out', { timeout: 8000 }, async () => {
    stubMe(
      () => new Response('Bad gateway', { status: 502 }),
      () => json(me),
    )
    renderApp()
    expect(await screen.findByText('Dashboard home', {}, { timeout: 5000 })).toBeInTheDocument()
    expect(screen.queryByText('Login page')).not.toBeInTheDocument()
  })

  it('links the logo to the landing page', async () => {
    stubMe(() => json(me))
    renderApp()
    await screen.findByText('Dashboard home')
    for (const link of screen.getAllByRole('link', { name: 'Prahari AI home' })) expect(link).toHaveAttribute('href', '/')
  })
})
