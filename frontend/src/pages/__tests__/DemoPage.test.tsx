import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { cacheTrace, outageTrace } from '@/components/demo/__tests__/fixtures'
import { DemoPage } from '../DemoPage'

function renderPage(route = '/demo') {
  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter initialEntries={[route]}>
        <DemoPage />
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

function stubRun(trace: unknown) {
  vi.stubGlobal(
    'fetch',
    vi.fn(async () => new Response(JSON.stringify(trace), { status: 200, headers: { 'Content-Type': 'application/json' } })),
  )
}

beforeEach(() => {
  Element.prototype.scrollIntoView = () => {}
  // Reduced motion: the walkthrough shows every result at once, so tests need no timers.
  vi.stubGlobal('matchMedia', (query: string) => ({ matches: query.includes('reduce'), media: query, addEventListener: () => {}, removeEventListener: () => {} }))
})

afterEach(() => vi.unstubAllGlobals())

describe('DemoPage', () => {
  it('shows the plan before anything runs', () => {
    renderPage()
    expect(screen.getByText('What will happen when you run it')).toBeInTheDocument()
    expect(screen.getByText('Ask the exact same question')).toBeInTheDocument()
    expect(screen.getByText(/A plain cache would reuse the ₹500 answer/)).toBeInTheDocument()
  })

  it('opens the scenario named in the link, and ignores unknown ones', () => {
    renderPage('/demo?scenario=pii')
    expect(screen.getByRole('tab', { name: /Personal data never leaves/ })).toHaveAttribute('aria-selected', 'true')
    cleanup()
    renderPage('/demo?scenario=nope')
    expect(screen.getByRole('tab', { name: /Cache that knows/ })).toHaveAttribute('aria-selected', 'true')
  })

  it('turns the plan into measured results and a summary', async () => {
    stubRun(cacheTrace)
    renderPage()
    await userEvent.click(screen.getByRole('button', { name: /Run scenario/ }))

    expect(await screen.findByText('Answered from the cache: identical question')).toBeInTheDocument()
    expect(screen.getByText('Cache refused: ₹500 ≠ ₹5000')).toBeInTheDocument()
    expect(screen.getByText('What this run proved')).toBeInTheDocument()
    expect(screen.getByText(cacheTrace.summary)).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /See these requests in the dashboard/ })).toHaveAttribute(
      'href',
      '/login?demo=1&next=%2Fapp%2Frequests',
    )
  })

  it('shows the circuit breaker opening in the outage scenario', async () => {
    stubRun(outageTrace)
    renderPage()
    await userEvent.click(screen.getByRole('tab', { name: /Survive a provider outage/ }))
    await userEvent.click(screen.getByRole('button', { name: /Run scenario/ }))

    expect(await screen.findByText('Open: calls to the primary are blocked')).toBeInTheDocument()
    expect(screen.getByText('5 of 5 failures')).toBeInTheDocument()
  })
})
