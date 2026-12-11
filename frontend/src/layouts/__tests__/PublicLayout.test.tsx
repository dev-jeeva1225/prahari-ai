import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { PublicLayout } from '../PublicLayout'

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

function renderWithMe(me: Response) {
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL) => {
      const url = typeof input === 'string' ? input : input.toString()
      return url.startsWith('/api/v1/auth/me') ? me.clone() : json({ status: 'UP' })
    }),
  )
  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter initialEntries={['/']}>
        <Routes>
          <Route element={<PublicLayout />}>
            <Route index element={<p>Landing</p>} />
          </Route>
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

beforeEach(() => {
  vi.stubGlobal('matchMedia', (query: string) => ({ matches: false, media: query, addEventListener: () => {}, removeEventListener: () => {} }))
})

afterEach(() => vi.unstubAllGlobals())

describe('PublicLayout header', () => {
  it('offers sign-in to a signed-out visitor', async () => {
    renderWithMe(json({ title: 'Unauthorized' }, 401))
    const nav = await screen.findByRole('navigation', { name: 'Main' })
    expect(await screen.findByRole('link', { name: 'Sign in' })).toHaveAttribute('href', '/login')
    expect(nav).not.toHaveTextContent('Dashboard')
  })

  it('links a signed-in visitor straight to the dashboard', async () => {
    renderWithMe(json({ userId: 'u1', tenantId: 't1', email: 'viewer@demo.prahari', role: 'VIEWER', canWrite: false }))
    expect(await screen.findByRole('link', { name: 'Dashboard' })).toHaveAttribute('href', '/app')
    expect(screen.queryByRole('link', { name: 'Sign in' })).not.toBeInTheDocument()
  })
})
