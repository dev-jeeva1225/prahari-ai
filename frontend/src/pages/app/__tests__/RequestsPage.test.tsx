import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { RequestDetailPage } from '../RequestDetailPage'
import { RequestsPage } from '../RequestsPage'
import { mockFetch, renderAt, sampleRequest } from './testUtils'

afterEach(() => vi.unstubAllGlobals())

describe('RequestsPage', () => {
  it('lists requests, links to detail, and loads the next page with the cursor', async () => {
    const calls = mockFetch({
      '/api/v1/demo/models': [{ id: 'prahari/fast', real: false }],
      '/api/v1/requests': (url: string) =>
        url.includes('cursor=abc')
          ? { items: [{ ...sampleRequest, id: 'second', cacheOutcome: 'exact' }], nextCursor: null }
          : { items: [sampleRequest], nextCursor: 'abc' },
    })
    renderAt(<RequestsPage />)

    const table = await screen.findByRole('table')
    expect(within(table).getByText('simulated-primary')).toBeInTheDocument()
    expect(within(table).getByText('Cache: miss')).toBeInTheDocument()
    expect(within(table).getByText('UPI ×1')).toBeInTheDocument()
    expect(within(table).getAllByRole('link')[0]).toHaveAttribute('href', `/app/requests/${sampleRequest.id}`)

    await userEvent.click(screen.getByRole('button', { name: 'Load more' }))

    expect(await within(table).findByText('Cache: exact')).toBeInTheDocument()
    expect(calls.some((c) => c.includes('cursor=abc'))).toBe(true)
    expect(screen.queryByRole('button', { name: 'Load more' })).not.toBeInTheDocument()
  })

  it('keeps the loaded rows when the next page fails', async () => {
    mockFetch({
      '/api/v1/demo/models': [{ id: 'prahari/fast', real: false }],
      '/api/v1/requests': (url: string) => {
        if (url.includes('cursor=abc')) throw new TypeError('network down')
        return { items: [sampleRequest], nextCursor: 'abc' }
      },
    })
    renderAt(<RequestsPage />)
    await screen.findByRole('table')
    await userEvent.click(screen.getByRole('button', { name: 'Load more' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not update')
    expect(screen.getByRole('table')).toBeInTheDocument()
    expect(screen.queryByText('Could not load this')).not.toBeInTheDocument()
  })

  it('sends filters to the API', async () => {
    const calls = mockFetch({
      '/api/v1/demo/models': [{ id: 'prahari/fast', real: false }],
      '/api/v1/requests': { items: [], nextCursor: null },
    })
    renderAt(<RequestsPage />)
    expect(await screen.findByText('No requests match')).toBeInTheDocument()

    await userEvent.selectOptions(screen.getByLabelText('Filter by cache result'), 'guard_blocked')
    await userEvent.selectOptions(screen.getByLabelText('Filter by status'), 'error')

    await vi.waitFor(() =>
      expect(calls.some((c) => c.includes('cache=guard_blocked') && c.includes('status=error'))).toBe(true),
    )
  })
})

describe('RequestDetailPage', () => {
  it('shows stage timings, attempts and redacted content', async () => {
    mockFetch({
      '/api/v1/requests/': {
        summary: { ...sampleRequest, attempts: 2, streamed: false },
        model: 'sim-fallback',
        fallbackChain: [
          { provider: 'simulated-primary', model: 'sim-primary', outcome: 'failed', status: 503, reason: 'upstream_error', latencyMs: 150 },
          { provider: 'simulated-fallback', model: 'sim-fallback', outcome: 'success', status: 200, reason: null, latencyMs: 480 },
        ],
        stageTimings: { auth: 0.4, rate_limit: 2.1, pii: 0.3, cache: 6.2, provider: 640, restore: 0.1 },
        promptRedacted: 'My UPI is [UPI_1]',
        responseRedacted: null,
        apiKeyId: null,
      },
    })
    renderAt(<RequestDetailPage />, { path: '/app/requests/:id', route: `/app/requests/${sampleRequest.id}` })

    expect(await screen.findByText(sampleRequest.requestId)).toBeInTheDocument()
    expect(screen.getByRole('list', { name: 'Pipeline stage timings' })).toBeInTheDocument()
    expect(screen.getByText('Provider call')).toBeInTheDocument()
    expect(screen.getByText(/simulated-primary · failed/)).toBeInTheDocument()
    expect(screen.getByText(/simulated-fallback · success/)).toBeInTheDocument()
    expect(screen.getByLabelText('My UPI is [UPI_1]')).toBeInTheDocument()
    expect(screen.getByText('[UPI_1]').tagName).toBe('MARK')
    expect(screen.getByText('Content storage disabled by policy.')).toBeInTheDocument()
  })

  it('shows not-found errors', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({ detail: 'Request not found' }), { status: 404 })))
    renderAt(<RequestDetailPage />, { path: '/app/requests/:id', route: '/app/requests/missing' })
    expect(await screen.findByText('Request not found')).toBeInTheDocument()
  })
})
