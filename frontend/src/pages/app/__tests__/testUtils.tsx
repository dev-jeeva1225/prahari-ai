import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render } from '@testing-library/react'
import type { ReactElement } from 'react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { vi } from 'vitest'

/** Routes fetch calls to canned JSON responses by URL prefix; records every URL requested. */
export function mockFetch(routes: Record<string, unknown | ((url: string) => unknown)>) {
  const calls: string[] = []
  const fn = vi.fn(async (input: RequestInfo | URL) => {
    const url = typeof input === 'string' ? input : input.toString()
    calls.push(url)
    const key = Object.keys(routes)
      .sort((a, b) => b.length - a.length)
      .find((k) => url.startsWith(k))
    if (!key) return new Response(JSON.stringify({ title: 'not mocked' }), { status: 404 })
    const value = routes[key]
    const body = typeof value === 'function' ? (value as (u: string) => unknown)(url) : value
    return new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } })
  })
  vi.stubGlobal('fetch', fn)
  return calls
}

export function renderAt(element: ReactElement, { path = '/', route = '/' }: { path?: string; route?: string } = {}) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[route]}>
        <Routes>
          <Route path={path} element={element} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

export const sampleRequest = {
  id: '01a25f7f-ed25-78a7-9894-0d6e18099889',
  requestId: 'req_01a25f7fe8fe77eb93affb636fc16cce',
  modelAlias: 'prahari/fast',
  provider: 'simulated-primary',
  status: 'success',
  httpStatus: 200,
  errorCode: null,
  cacheOutcome: 'miss',
  similarity: 0.137,
  promptTokens: 13,
  completionTokens: 41,
  costInr: 0.009363,
  savedInr: 0,
  redactionCounts: { UPI: 1 },
  attempts: 1,
  latencyMs: 1059,
  streamed: true,
  createdAt: '2026-12-10T10:29:09.029592Z',
}
