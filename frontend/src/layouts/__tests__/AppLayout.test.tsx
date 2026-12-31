import { notifyManager, QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router'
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

function LoginProbe() {
  const { search } = useLocation()
  return <p>Login page{search}</p>
}

function renderApp() {
  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter initialEntries={['/app']}>
        <Routes>
          <Route path="/app" element={<AppLayout />}>
            <Route index element={<p>Dashboard home</p>} />
          </Route>
          <Route path="/login" element={<LoginProbe />} />
          <Route path="/" element={<p>Landing page</p>} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

// Deliver query updates at once. Signing out re-renders the layout before the sign-out callbacks run,
// so a redirect that depends on those callbacks fails here every time instead of now and then.
notifyManager.setScheduler((callback) => callback())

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

describe('AppLayout sign-out', () => {
  function stubSession(logoutStatus: number) {
    let signedIn = true
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        const url = typeof input === 'string' ? input : input.toString()
        if (url.startsWith('/api/v1/auth/logout')) {
          if (logoutStatus === 401) signedIn = false
          if (logoutStatus !== 204) return json({ title: 'Error' }, logoutStatus)
          signedIn = false
          return new Response(null, { status: 204 })
        }
        if (url.startsWith('/api/v1/auth/me')) return signedIn ? json(me) : json({ title: 'Unauthorized' }, 401)
        return json([])
      }),
    )
  }

  it('goes to the landing page, not the login page', async () => {
    stubSession(204)
    renderApp()
    await screen.findByText('Dashboard home')
    await userEvent.click(screen.getAllByRole('button', { name: 'Sign out' })[0]!)
    expect(await screen.findByText('Landing page')).toBeInTheDocument()
  })

  it('treats an expired session as signed out', async () => {
    stubSession(401)
    renderApp()
    await screen.findByText('Dashboard home')
    await userEvent.click(screen.getAllByRole('button', { name: 'Sign out' })[0]!)
    expect(await screen.findByText('Landing page')).toBeInTheDocument()
  })

  it('stays signed in when sign-out fails', async () => {
    stubSession(500)
    renderApp()
    await screen.findByText('Dashboard home')
    await userEvent.click(screen.getAllByRole('button', { name: 'Sign out' })[0]!)
    await new Promise((r) => setTimeout(r, 50))
    expect(screen.getByText('Dashboard home')).toBeInTheDocument()
  })
})

describe('AppLayout demo viewer', () => {
  const viewer = { ...me, email: 'viewer@demo.prahari', role: 'VIEWER', canWrite: false }

  it('signs the demo viewer out and opens the admin sign-in, coming back to the same page', async () => {
    const calls: string[] = []
    let signedIn = true
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        const url = typeof input === 'string' ? input : input.toString()
        calls.push(url)
        if (url.startsWith('/api/v1/auth/logout')) {
          signedIn = false
          return new Response(null, { status: 204 })
        }
        if (url.startsWith('/api/v1/auth/me')) return signedIn ? json(viewer) : json({ title: 'Unauthorized' }, 401)
        return json([])
      }),
    )
    renderApp()
    await screen.findByText('Dashboard home')
    expect(screen.queryByRole('button', { name: 'Sign in' })).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: 'Sign in as admin' }))
    expect(await screen.findByText('Login page?next=%2Fapp')).toBeInTheDocument()
    expect(calls.some((u) => u.startsWith('/api/v1/auth/logout'))).toBe(true)
  })

  it('shows no admin switch to a signed-in admin', async () => {
    stubMe(() => json(me))
    renderApp()
    await screen.findByText('Dashboard home')
    expect(screen.queryByRole('button', { name: 'Sign in as admin' })).not.toBeInTheDocument()
  })
})
