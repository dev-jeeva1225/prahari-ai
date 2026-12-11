import type { Attempt, DemoStep, DemoTrace } from '@/lib/schemas'

const ok = (provider: string, latencyMs = 600): Attempt => ({ provider, model: 'sim', outcome: 'success', status: 200, reason: null, latencyMs })

export function step(over: Partial<DemoStep>): DemoStep {
  return {
    label: 'step',
    prompt: 'How do I reset my password?',
    providerSaw: null,
    providerReplied: null,
    userSaw: 'Open Settings, then Security.',
    cacheOutcome: 'miss',
    similarity: null,
    comparedWith: null,
    latencyMs: 700,
    provider: 'simulated-primary',
    attempts: [ok('simulated-primary')],
    redactions: {},
    costInr: '0.010',
    savedInr: '0',
    requestId: `req_${Math.random().toString(36).slice(2)}`,
    note: null,
    ...over,
  }
}

export const cacheTrace: DemoTrace = {
  scenario: 'cache',
  summary: '2 of 5 requests were answered from cache; the risky near-duplicate was refused.',
  steps: [
    step({ note: 'Nothing cached yet.' }),
    step({ cacheOutcome: 'exact', similarity: 1, comparedWith: 'How do I reset my password?', latencyMs: 8, attempts: [], costInr: '0', savedInr: '0.010' }),
    step({ prompt: 'how do I reset my password', cacheOutcome: 'semantic', similarity: 0.994, comparedWith: 'How do I reset my password?', latencyMs: 11, attempts: [], costInr: '0', savedInr: '0.010' }),
    step({ prompt: 'Please transfer ₹500 to Ravi today' }),
    step({ prompt: 'Please transfer ₹5000 to Ravi today', cacheOutcome: 'guard_blocked', similarity: 0.996, comparedWith: 'Please transfer ₹500 to Ravi today' }),
  ],
}

const failed: Attempt = { provider: 'simulated-primary', model: 'sim', outcome: 'failed', status: 503, reason: 'upstream_error', latencyMs: 150 }
const skipped: Attempt = { provider: 'simulated-primary', model: 'sim', outcome: 'skipped', status: 503, reason: 'circuit_open', latencyMs: 0 }

export const outageTrace: DemoTrace = {
  scenario: 'outage',
  summary: 'All 6 requests succeeded although the primary provider was down.',
  steps: [
    ...[1, 2, 3, 4].map((n) => step({ prompt: `Support hours? (${n})`, cacheOutcome: 'bypass', attempts: [failed, ok('simulated-fallback')], note: 'Circuit: CLOSED.' })),
    step({ prompt: 'Support hours? (5)', cacheOutcome: 'bypass', attempts: [failed, ok('simulated-fallback')], note: 'Circuit: OPEN.' }),
    step({ prompt: 'Support hours? (6)', cacheOutcome: 'bypass', attempts: [skipped, ok('simulated-fallback')], note: 'Circuit is OPEN.' }),
  ],
}

export const piiTrace: DemoTrace = {
  scenario: 'pii',
  summary: '4 personal data values were masked before leaving the gateway.',
  steps: [
    step({
      prompt: 'Please update my KYC. Aadhaar 2345 6789 0124, PAN ABCPE1234F, phone +91 98765 43210, refund to UPI ravi.kumar@okaxis.',
      providerSaw: 'Please update my KYC. Aadhaar [AADHAAR_1], PAN [PAN_1], phone [PHONE_1], refund to UPI [UPI_1].',
      providerReplied: 'Noted: [AADHAAR_1], [PAN_1], [PHONE_1], [UPI_1].',
      userSaw: 'Noted: 2345 6789 0124, ABCPE1234F, +91 98765 43210, ravi.kumar@okaxis.',
      cacheOutcome: 'bypass',
      redactions: { AADHAAR: 1, PAN: 1, PHONE: 1, UPI: 1 },
    }),
  ],
}
