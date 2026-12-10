import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { OverviewPage } from '../OverviewPage'
import { mockFetch, renderAt } from './testUtils'

const summary = {
  requests: 16,
  errors: 1,
  cacheHits: 3,
  guardBlocked: 1,
  cacheHitRate: 0.1875,
  costInr: 0.081056,
  savedInr: 0.030148,
  p50LatencyMs: 657.5,
  p95LatencyMs: 939.7,
  p95CacheHitMs: 10.6,
  p95ProviderMs: 963.6,
  redactions: 8,
  fallbacks: 6,
}

afterEach(() => vi.unstubAllGlobals())

describe('OverviewPage', () => {
  it('shows summary metrics for the selected range', async () => {
    mockFetch({ '/api/v1/metrics/summary': summary, '/api/v1/metrics/timeseries': [] })
    renderAt(<OverviewPage />)

    expect(await screen.findByText('18.8%')).toBeInTheDocument()
    expect(screen.getByText('16')).toBeInTheDocument()
    expect(screen.getByText('940 ms')).toBeInTheDocument()
    expect(screen.getByText('11 ms')).toBeInTheDocument()
    expect(screen.getAllByText('Estimated at list price')).toHaveLength(2)
    expect(screen.getByText(/1 unsafe matches refused/)).toBeInTheDocument()
  })

  it('refetches with the new range when the range changes', async () => {
    const calls = mockFetch({ '/api/v1/metrics/summary': summary, '/api/v1/metrics/timeseries': [] })
    renderAt(<OverviewPage />)
    await screen.findByText('18.8%')

    await userEvent.click(screen.getByRole('radio', { name: 'Last 7 days' }))

    expect(screen.getByRole('radio', { name: 'Last 7 days' })).toHaveAttribute('aria-checked', 'true')
    await vi.waitFor(() => expect(calls).toContain('/api/v1/metrics/summary?range=7d'))
    expect(calls).toContain('/api/v1/metrics/timeseries?range=7d')
  })

  it('shows empty states when there is no traffic', async () => {
    mockFetch({ '/api/v1/metrics/summary': { ...summary, requests: 0 }, '/api/v1/metrics/timeseries': [] })
    renderAt(<OverviewPage />)

    expect(await screen.findAllByText('No requests in this range')).toHaveLength(2)
    expect(screen.getByText('Waiting for traffic')).toBeInTheDocument()
  })

  it('shows an error with retry when metrics fail', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({ detail: 'Database unavailable' }), { status: 500 })))
    renderAt(<OverviewPage />)

    expect((await screen.findAllByText('Database unavailable')).length).toBeGreaterThan(0)
    expect(screen.getAllByRole('button', { name: 'Try again' }).length).toBeGreaterThan(0)
  })
})
