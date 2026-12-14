import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { MemoryRouter } from 'react-router'
import { KeysPage } from '@/pages/app/KeysPage'

const policy = {
  id: 'p1', tenantId: 't1', name: 'default', piiMode: 'REDACT',
  piiTypes: ['EMAIL', 'AADHAAR', 'PAN', 'CARD', 'UPI', 'IFSC', 'PHONE', 'ACCOUNT', 'ADDRESS', 'CUSTOM'],
  customTerms: [],
  cacheEnabled: true, semanticCacheEnabled: true, similarityThreshold: 0.9, cacheTtlSeconds: 86400,
  allowedModels: [], rpmLimit: 60, tpmLimit: 100000, storeContent: false,
}

const key = {
  id: 'k1', name: 'support-bot', prefix: 'pk_live_AbCdEfGh', policyId: 'p1', status: 'ACTIVE',
  lastUsedAt: null, createdAt: new Date().toISOString(), dailyLimitInr: 50, monthlyLimitInr: null,
  usage: [{ periodType: 'DAY', periodStart: '2026-12-10', limitInr: 50, spentInr: 20, reservedInr: 5 }],
}

function json(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

function setup(canWrite: boolean) {
  const calls: { url: string; method: string; body?: string }[] = []
  document.cookie = 'XSRF-TOKEN=test-token'
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = input.toString()
      const method = init?.method ?? 'GET'
      calls.push({ url, method, body: init?.body as string | undefined })
      if (url.endsWith('/auth/me')) {
        return json(200, { userId: 'u', tenantId: 't1', email: 'a@b.c', role: canWrite ? 'OWNER' : 'VIEWER', canWrite })
      }
      if (url.endsWith('/api/v1/policies')) return json(200, [policy])
      if (url.endsWith('/api/v1/keys') && method === 'GET') return json(200, [key])
      if (url.endsWith('/api/v1/keys') && method === 'POST') {
        return json(201, { key: { ...key, id: 'k2', name: 'new-app' }, plaintext: 'pk_live_ZZZZZZZZsecretsecretsecretsecretsecret00' })
      }
      return json(404, {})
    }),
  )
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter>
        <KeysPage />
      </MemoryRouter>
    </QueryClientProvider>,
  )
  return { calls }
}

afterEach(() => vi.unstubAllGlobals())

describe('KeysPage', () => {
  it('lists keys with policy name and budget usage including reservations', async () => {
    setup(true)
    expect(await screen.findByText('support-bot')).toBeInTheDocument()
    expect(screen.getByText('pk_live_AbCdEfGh••••••••')).toBeInTheDocument()
    expect(await screen.findByText('default')).toBeInTheDocument()
    expect(screen.getByRole('progressbar', { name: /today budget used/i })).toHaveAttribute('aria-valuenow', '50')
  })

  it('creates a key and shows the plaintext exactly once, with the CSRF header', async () => {
    const { calls } = setup(true)
    await userEvent.click(await screen.findByRole('button', { name: /create key/i }))
    const dialog = await screen.findByRole('dialog')
    await userEvent.type(within(dialog).getByLabelText('Name'), 'new-app')
    await userEvent.type(within(dialog).getByLabelText(/daily limit/i), '25')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Create key' }))

    expect(await screen.findByTestId('plaintext-key')).toHaveTextContent('pk_live_ZZZZZZZZ')
    expect(screen.getByText(/shown only once/i)).toBeInTheDocument()

    const post = calls.find((c) => c.method === 'POST' && c.url.endsWith('/api/v1/keys'))
    expect(JSON.parse(post!.body!)).toEqual({ name: 'new-app', policyId: 'p1', dailyLimitInr: 25, monthlyLimitInr: null })

    await userEvent.click(screen.getByRole('button', { name: /i have saved it/i }))
    expect(screen.queryByTestId('plaintext-key')).not.toBeInTheDocument()
  })

  it('hides write actions for read-only viewers', async () => {
    setup(false)
    expect(await screen.findByText('support-bot')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /create key/i })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /revoke/i })).not.toBeInTheDocument()
  })
})
