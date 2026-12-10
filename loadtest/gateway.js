// k6 load test for the Prahari AI gateway.
//
//   PRAHARI_KEY=pk_live_... BASE_URL=http://localhost:8080 k6 run loadtest/gateway.js
//   # or without installing k6:
//   docker run --rm -i -e PRAHARI_KEY -e BASE_URL=http://host.docker.internal:8080 grafana/k6 run - < loadtest/gateway.js
//
// Scenarios run one after another:
//   cache_hit  – the same few prompts again and again: measures the exact-cache fast path.
//   cache_miss – a unique prompt per request: the full pipeline plus a (simulated) provider call.
//   mixed      – 70% repeated prompts, 20% unique, 10% with PII to redact.
//
// Use a key whose policy has high rate limits (for example rpmLimit 100000), or the run measures
// the rate limiter instead of the gateway. Every request is tagged with its scenario, so k6 reports
// latency per scenario.
import http from 'k6/http'
import { check } from 'k6'
import { Counter } from 'k6/metrics'

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080'
const KEY = __ENV.PRAHARI_KEY
const MODEL = __ENV.MODEL || 'prahari/fast'
const RUN_ID = Date.now().toString(36)

const cacheHits = new Counter('prahari_cache_hits')
const cacheMisses = new Counter('prahari_cache_misses')

export const options = {
  scenarios: {
    cache_hit: {
      executor: 'constant-vus', vus: 20, duration: '30s', exec: 'cacheHit', tags: { scenario: 'cache_hit' },
    },
    cache_miss: {
      executor: 'constant-vus', vus: 20, duration: '30s', exec: 'cacheMiss', startTime: '35s', tags: { scenario: 'cache_miss' },
    },
    mixed: {
      executor: 'ramping-vus', startVUs: 0, exec: 'mixed', startTime: '70s', tags: { scenario: 'mixed' },
      stages: [{ duration: '10s', target: 40 }, { duration: '30s', target: 40 }, { duration: '5s', target: 0 }],
    },
  },
  thresholds: {
    'http_req_failed': ['rate<0.01'],
    'http_req_duration{scenario:cache_hit}': ['p(95)<100'],
  },
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
}

const HOT_PROMPTS = [
  'How do I reset my password?',
  'What are your customer support hours?',
  'How long does a refund take?',
  'How do I enable two-factor authentication?',
  'What documents are needed for KYC?',
]

export function setup() {
  if (!KEY) {
    throw new Error('Set PRAHARI_KEY to an API key (pk_live_...)')
  }
  // Warm the cache so cache_hit measures hits from the first request.
  for (const p of HOT_PROMPTS) {
    chat(`${p} [${RUN_ID}]`)
  }
}

function chat(content) {
  const res = http.post(
    `${BASE_URL}/v1/chat/completions`,
    JSON.stringify({ model: MODEL, temperature: 0, messages: [{ role: 'user', content }] }),
    { headers: { Authorization: `Bearer ${KEY}`, 'Content-Type': 'application/json' } },
  )
  check(res, { 'status is 200': (r) => r.status === 200 })
  const cache = res.headers['X-Prahari-Cache'] || ''
  if (cache === 'exact' || cache === 'semantic') {
    cacheHits.add(1)
  } else {
    cacheMisses.add(1)
  }
  return res
}

function hot() {
  return `${HOT_PROMPTS[Math.floor(Math.random() * HOT_PROMPTS.length)]} [${RUN_ID}]`
}

function unique() {
  return `Summarise ticket ${RUN_ID}-${__VU}-${__ITER}-${Math.random().toString(36).slice(2)}`
}

function withPii() {
  return `Customer email ravi.kumar@example.org and phone +91 98765 43210 asked about refund ${__VU}-${__ITER}`
}

export function cacheHit() {
  chat(hot())
}

export function cacheMiss() {
  chat(unique())
}

export function mixed() {
  const r = Math.random()
  chat(r < 0.7 ? hot() : r < 0.9 ? unique() : withPii())
}
