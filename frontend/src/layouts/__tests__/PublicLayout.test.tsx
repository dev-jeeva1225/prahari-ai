import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { PublicLayout } from '../PublicLayout'

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

function renderWithMe(me: Response, path = '/') {
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL) => {
      const url = typeof input === 'string' ? input : input.toString()
      return url.startsWith('/api/v1/auth/me') ? me.clone() : json({ status: 'UP' })
    }),
  )
  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter initialEntries={[path]}>
        <Routes>
          <Route element={<PublicLayout />}>
            <Route index element={<p>Landing</p>} />
            <Route path="/login" element={<p>Login</p>} />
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
    // Once in the header, once in the mobile dock; CSS shows one of them.
    const links = await screen.findAllByRole('link', { name: 'Sign in' })
    expect(links).toHaveLength(2)
    for (const link of links) expect(link).toHaveAttribute('href', '/login')
    expect(nav).not.toHaveTextContent('Dashboard')
  })

  it('links a signed-in visitor straight to the dashboard', async () => {
    renderWithMe(json({ userId: 'u1', tenantId: 't1', email: 'viewer@demo.prahari', role: 'VIEWER', canWrite: false }))
    for (const link of await screen.findAllByRole('link', { name: 'Dashboard' })) expect(link).toHaveAttribute('href', '/app')
    expect(screen.queryByRole('link', { name: 'Sign in' })).not.toBeInTheDocument()
  })

  it('lets keyboard users skip to the content, and opens Juno from the dock', async () => {
    renderWithMe(json({ title: 'Unauthorized' }, 401))
    await userEvent.click(screen.getByRole('link', { name: 'Skip to content' }))
    expect(screen.getByRole('main')).toHaveFocus()

    const dock = screen.getByRole('navigation', { name: 'Quick' })
    await userEvent.click(within(dock).getByRole('button', { name: 'Ask Juno about Prahari' }))
    expect(await screen.findByRole('dialog', { name: 'Juno' })).toBeInTheDocument()
  })

  it('keeps Juno off the sign-in page: no button and no shortcut', async () => {
    renderWithMe(json({ title: 'Unauthorized' }, 401), '/login')
    expect(screen.queryByRole('button', { name: /Ask Juno/ })).toBeNull()
    await userEvent.keyboard('{Control>}k{/Control}')
    expect(screen.queryByRole('dialog')).toBeNull()
  })

  it('closes an open Juno panel on the way to sign-in, and offers it again afterwards', async () => {
    renderWithMe(json({ title: 'Unauthorized' }, 401))
    await userEvent.keyboard('{Control>}k{/Control}')
    expect(await screen.findByRole('dialog', { name: 'Juno' })).toBeInTheDocument()
    await userEvent.click((await screen.findAllByRole('link', { name: 'Sign in' }))[0]!)
    expect(await screen.findByText('Login')).toBeInTheDocument()
    expect(screen.queryByRole('dialog')).toBeNull()

    await userEvent.click(screen.getAllByRole('link', { name: /Prahari/ })[0]!)
    expect(await screen.findByText('Landing')).toBeInTheDocument()
    expect(screen.queryByRole('dialog')).toBeNull()
    await userEvent.keyboard('{Control>}k{/Control}')
    expect(await screen.findByRole('dialog', { name: 'Juno' })).toBeInTheDocument()
  })
})
