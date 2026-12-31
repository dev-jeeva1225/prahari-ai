import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { MemoryRouter } from 'react-router'
import { PoliciesPage } from '@/pages/app/PoliciesPage'

const policy = {
  id: 'p1', tenantId: 't1', name: 'default', piiMode: 'REDACT',
  piiTypes: ['EMAIL', 'AADHAAR', 'PAN', 'CARD', 'UPI', 'IFSC', 'PHONE', 'ACCOUNT', 'ADDRESS', 'CUSTOM'],
  customTerms: [],
  cacheEnabled: true, semanticCacheEnabled: true, similarityThreshold: 0.9, cacheTtlSeconds: 86400,
  allowedModels: [], rpmLimit: 120, tpmLimit: 200000, storeContent: true,
}

function json(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

function setup(canWrite: boolean, names: 'OFF' | 'LOADING' | 'READY' | 'FAILED' = 'OFF', purgeStatus = 200) {
  const calls: { url: string; method: string; body?: string }[] = []
  document.cookie = 'XSRF-TOKEN=test-token'
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = input.toString()
      const method = init?.method ?? 'GET'
      calls.push({ url, method, body: init?.body as string | undefined })
      if (url.endsWith('/auth/me')) {
        return json(200, { userId: 'u', tenantId: 't1', email: 'a@b.c', role: canWrite ? 'ADMIN' : 'VIEWER', canWrite })
      }
      if (url.endsWith('/api/v1/policies') && method === 'GET') return json(200, [policy])
      if (url.endsWith('/api/v1/policies/p1') && method === 'PUT') return json(200, { ...policy, ...JSON.parse(init!.body as string) })
      if (url.endsWith('/api/v1/audit-events')) {
        return json(200, [{ id: 'a1', actorUserId: 'u', action: 'key.created', targetType: 'api_key', targetId: 'k1', details: '{"name":"x"}', createdAt: new Date().toISOString() }])
      }
      if (url.endsWith('/api/v1/demo/models')) return json(200, [{ id: 'prahari/fast', real: false }])
      if (url.endsWith('/api/v1/pii/status')) return json(200, { names })
      if (url.endsWith('/api/v1/cache') && method === 'DELETE') return json(purgeStatus, purgeStatus === 200 ? { purged: 7 } : { title: 'Error', detail: 'Purge failed.' })
      return json(404, {})
    }),
  )
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter>
        <PoliciesPage />
      </MemoryRouter>
    </QueryClientProvider>,
  )
  return { calls }
}

afterEach(() => vi.unstubAllGlobals())

describe('PoliciesPage', () => {
  it('summarises policies and shows the audit trail', async () => {
    setup(false)
    expect(await screen.findByText('default')).toBeInTheDocument()
    expect(screen.getByText('Exact + semantic')).toBeInTheDocument()
    expect(screen.getByText('All except passwords and keys, names')).toBeInTheDocument()
    expect(await screen.findByText('key.created')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Edit' })).not.toBeInTheDocument()
  })

  it('edits a policy and sends the full policy body', async () => {
    const { calls } = setup(true)
    await userEvent.click(await screen.findByRole('button', { name: 'Edit' }))
    const dialog = await screen.findByRole('dialog')
    await userEvent.click(within(dialog).getByRole('radio', { name: /block/i }))
    await userEvent.click(within(dialog).getByRole('checkbox', { name: 'Email' }))
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save policy' }))

    const put = calls.find((c) => c.method === 'PUT')
    const body = JSON.parse(put!.body!)
    expect(body.piiMode).toBe('BLOCK')
    expect(body.piiTypes).not.toContain('EMAIL')
    expect(body).not.toHaveProperty('id')
    expect(body).not.toHaveProperty('tenantId')
    expect(body.rpmLimit).toBe(120)
  })

  it('sends deny-list terms as a clean list and rejects one-letter terms', async () => {
    const { calls } = setup(true)
    await userEvent.click(await screen.findByRole('button', { name: 'Edit' }))
    const dialog = await screen.findByRole('dialog')
    const terms = within(dialog).getByRole('textbox', { name: /deny-list terms/i })

    await userEvent.type(terms, 'x')
    expect(within(dialog).getByRole('button', { name: 'Save policy' })).toBeDisabled()

    await userEvent.clear(terms)
    await userEvent.type(terms, ' Project Orion , Acme{enter}Acme')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save policy' }))

    const body = JSON.parse(calls.find((c) => c.method === 'PUT')!.body!)
    expect(body.customTerms).toEqual(['Project Orion', 'Acme'])
  })

  it('sends banned answer phrases with the chosen action and safe reply', async () => {
    const { calls } = setup(true)
    await userEvent.click(await screen.findByRole('button', { name: 'Edit' }))
    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).queryByRole('radio', { name: /replace the answer/i })).not.toBeInTheDocument()

    await userEvent.type(within(dialog).getByRole('textbox', { name: /banned phrases in answers/i }), 'guaranteed returns, risk-free')
    await userEvent.click(within(dialog).getByRole('radio', { name: /replace the answer/i }))
    await userEvent.type(within(dialog).getByRole('textbox', { name: /safe reply/i }), 'Please speak to an advisor.')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save policy' }))

    const body = JSON.parse(calls.find((c) => c.method === 'PUT')!.body!)
    expect(body.outputRules).toEqual({ bannedTerms: ['guaranteed returns', 'risk-free'], action: 'REPLACE', replacement: 'Please speak to an advisor.' })
  })

  it('purges the cache after confirmation', async () => {
    setup(true)
    await userEvent.click(await screen.findByRole('button', { name: /purge cache/i }))
    const dialog = await screen.findByRole('dialog')
    await userEvent.click(within(dialog).getByRole('button', { name: /purge cache/i }))
    expect(await screen.findByText(/purged 7 cache entries/i)).toBeInTheDocument()
  })

  it('keeps the purge dialog open with the error when the purge fails', async () => {
    const { calls } = setup(true, 'OFF', 500)
    await userEvent.click(await screen.findByRole('button', { name: /purge cache/i }))
    const dialog = await screen.findByRole('dialog')
    const buttons = within(dialog).getAllByRole('button', { name: /purge/i })
    await userEvent.click(buttons.at(-1)!)
    expect(await within(dialog).findByText(/Purge failed/)).toBeInTheDocument()
    expect(calls.some((c) => c.method === 'DELETE')).toBe(true)
  })

  it('offers passwords and keys as an opt-in type', async () => {
    const { calls } = setup(true)
    await userEvent.click(await screen.findByRole('button', { name: 'Edit' }))
    const dialog = await screen.findByRole('dialog')
    const secrets = within(dialog).getByRole('checkbox', { name: 'Passwords and keys' })
    expect(secrets).not.toBeChecked()
    await userEvent.click(secrets)
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save policy' }))

    const body = JSON.parse(calls.find((c) => c.method === 'PUT')!.body!)
    expect(body.piiTypes).toContain('SECRET')
  })

  it('keeps person names unavailable while the server has them off', async () => {
    setup(true, 'OFF')
    await userEvent.click(await screen.findByRole('button', { name: 'Edit' }))
    const dialog = await screen.findByRole('dialog')
    const names = await within(dialog).findByRole('checkbox', { name: 'Person names' })
    expect(await within(dialog).findByText(/PRAHARI_PII_NAMES_ENABLED=true/)).toBeInTheDocument()
    expect(names).toBeDisabled()
  })

  it('turns person names on when the server has the model ready', async () => {
    const { calls } = setup(true, 'READY')
    await userEvent.click(await screen.findByRole('button', { name: 'Edit' }))
    const dialog = await screen.findByRole('dialog')
    expect(await within(dialog).findByText(/small AI model/)).toBeInTheDocument()
    await userEvent.click(within(dialog).getByRole('checkbox', { name: 'Person names' }))
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save policy' }))

    const body = JSON.parse(calls.find((c) => c.method === 'PUT')!.body!)
    expect(body.piiTypes).toContain('PERSON')
  })

  it('asks to remove person names before saving when the model failed', async () => {
    policy.piiTypes.push('PERSON')
    try {
      setup(true, 'FAILED')
      await userEvent.click(await screen.findByRole('button', { name: 'Edit' }))
      const dialog = await screen.findByRole('dialog')
      expect(await within(dialog).findByText(/Remove Person names to save/)).toBeInTheDocument()
      expect(within(dialog).getByRole('button', { name: 'Save policy' })).toBeDisabled()
      await userEvent.click(within(dialog).getByRole('checkbox', { name: 'Person names' }))
      expect(within(dialog).getByRole('button', { name: 'Save policy' })).toBeEnabled()
    } finally {
      policy.piiTypes.pop()
    }
  })
})
