import { headline, pipeline } from '../describe.ts'
import type { GatewayMeta } from '../../shared/types.ts'

const base: GatewayMeta = {
  requestId: 'req_1',
  cache: 'miss',
  similarity: null,
  provider: 'gemini',
  redactions: 0,
  redactionTypes: {},
  costInr: 0.012,
  fallbacks: 0,
  latencyMs: 800,
  dashboardUrl: null,
}

describe('headline', () => {
  it('says in plain words what happened to the message', () => {
    expect(headline(base, null)).toEqual({ text: 'New question, answered by Google Gemini', tone: 'miss' })
    expect(headline({ ...base, cache: 'exact', provider: 'cache' }, null).text).toBe('Answered from cache: no AI call')
    expect(headline({ ...base, cache: 'guard_blocked', provider: 'groq' }, null)).toEqual({
      text: 'Cache refused a near-match, asked Groq',
      tone: 'guard',
    })
    expect(headline(base, 'Budget reached').tone).toBe('error')
  })
})

describe('pipeline', () => {
  it('marks the AI step as not needed on a cache hit and the values as put back', () => {
    const stages = pipeline({ ...base, cache: 'semantic', provider: 'cache', redactions: 2, redactionTypes: { PAN: 1, AADHAAR: 1 } }, null)
    expect(stages.map((s) => `${s.label}: ${s.status}`)).toEqual(['Mask: 2 masked', 'Cache: Hit, same meaning', 'AI: Not needed', 'Restore: Put back'])
  })

  it('shows the provider after a refused match and flags a failover', () => {
    const stages = pipeline({ ...base, cache: 'guard_blocked', provider: 'simulated-fallback', fallbacks: 1 }, null)
    expect(stages[1]).toMatchObject({ status: 'Refused', tone: 'guard' })
    expect(stages[2]).toMatchObject({ status: 'Backup AI', tone: 'guard' })
    expect(stages[3]!.status).toBe('—')
  })

  it('shows a stopped request', () => {
    expect(pipeline(base, 'Blocked by policy')[2]).toMatchObject({ status: 'Stopped', tone: 'error' })
  })
})
