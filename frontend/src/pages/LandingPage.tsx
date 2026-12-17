import { ArrowRight } from 'lucide-react'
import type { CSSProperties, ReactNode } from 'react'
import { useEffect } from 'react'
import { Link, useLocation } from 'react-router'
import { CheckpointScene } from '@/components/landing/CheckpointScene'
import { CodeBlock } from '@/components/landing/CodeBlock'
import { InspectionSlip } from '@/components/landing/InspectionSlip'
import { TourLauncher } from '@/components/landing/TourLauncher'
import { VideoTour } from '@/components/landing/VideoTour'
import { cn } from '@/lib/cn'

const stagger = (i: number) => ({ '--i': i }) as CSSProperties

const metrics = [
  { value: '0', unit: 'wrong answers', label: 'served from cache on 216 near-duplicate pairs, vs 104 without the entity guard' },
  { value: '100%', unit: 'PII precision', label: 'on 674 synthetic values across 9 types, and on a hand-written held-out set' },
  { value: '33', unit: 'ms p95', label: 'for a cache hit, vs about 700 ms for a provider call' },
  { value: '218', unit: 'req/s', label: 'on a laptop load test with 0 errors' },
]

const incidents = [
  {
    title: 'Bills that keep growing',
    body: 'Support bots answer the same questions all day, and every repeat is a paid LLM call.',
    stamp: 'Cached',
    fix: 'Exact and semantic caching, with a guard that refuses unsafe matches.',
  },
  {
    title: 'Personal data leaving the company',
    body: 'Users paste Aadhaar, PAN, phone numbers and UPI IDs into prompts that go to a third-party model.',
    stamp: 'Masked',
    fix: 'Masked before the call, restored in the reply. The provider never sees them.',
  },
  {
    title: 'Provider outages',
    body: 'When one provider returns 503s or rate limits, the AI feature goes down with it.',
    stamp: 'Rerouted',
    fix: 'Automatic fallback with circuit breakers, plus per-team budgets and rate limits.',
  },
]

const gates = [
  { name: 'Authenticate', note: 'Hashed key, constant-time check' },
  { name: 'Rate limit', note: 'Requests and tokens per minute' },
  { name: 'Mask PII', note: 'Before anything is cached or sent' },
  { name: 'Cache lookup', note: 'Exact, then meaning + entity guard' },
  { name: 'Reserve budget', note: 'A hold, like a card payment' },
  { name: 'Route + fallback', note: 'Circuit breaker per provider' },
  { name: 'Restore PII', note: 'Real values back, even mid-stream' },
  { name: 'Log + metrics', note: 'Redacted, off the request path' },
]

const checks = [
  {
    tag: 'Entity guard',
    title: 'A cache that knows ₹500 from ₹5000',
    body: 'A hit needs similar wording and identical amounts, names, dates, IDs and direction words. Near-duplicates with different details go to the model.',
    wide: true,
  },
  { tag: 'Checksums', title: 'Indian PII, validated', body: 'Aadhaar with Verhoeff, cards with Luhn, PAN by holder type. Restored even mid-stream. Names are opt-in, found by a small local model.' },
  { tag: 'Atomic', title: 'Budgets that cannot overspend', body: 'Cost is reserved before each call and settled after, in one conditional SQL update.' },
  { tag: 'Failover', title: 'Providers fail; answers do not', body: 'Retryable errors fall through to the next provider before the first byte streams. Broken providers are skipped.' },
  { tag: 'Per team', title: 'Keys, policies, rate limits', body: 'Hashed API keys per app, PII and cache policies per team, token-bucket limits.' },
  { tag: 'Observable', title: 'Every request on the record', body: 'Live feed, per-stage waterfalls, ₹ spent and saved, Prometheus metrics. Prompts are stored redacted.', wide: true },
  { tag: 'Fast', title: 'Fast where it matters', body: 'Java 21 virtual threads and Postgres with pgvector. A cache hit returns in tens of milliseconds.' },
]

const integration = [
  {
    id: 'python',
    label: 'Python',
    code: `from openai import OpenAI

client = OpenAI(
    base_url="https://<your-prahari-host>/v1",  # the only change
    api_key="pk_live_...",                      # a Prahari key
)

reply = client.chat.completions.create(
    model="prahari/smart",
    messages=[{"role": "user", "content": "How do I reset my UPI PIN?"}],
)`,
  },
  {
    id: 'node',
    label: 'Node.js',
    code: `import OpenAI from "openai";

const client = new OpenAI({
  baseURL: "https://<your-prahari-host>/v1", // the only change
  apiKey: process.env.PRAHARI_API_KEY,
});

const reply = await client.chat.completions.create({
  model: "prahari/smart",
  messages: [{ role: "user", content: "How do I reset my UPI PIN?" }],
});`,
  },
  {
    id: 'curl',
    label: 'curl',
    code: `curl https://<your-prahari-host>/v1/chat/completions \\
  -H "Authorization: Bearer $PRAHARI_API_KEY" \\
  -H "Content-Type: application/json" \\
  -d '{"model": "prahari/smart",
       "messages": [{"role": "user", "content": "How do I reset my UPI PIN?"}]}'`,
  },
]

/** Pill-shaped calls to action for the public pages (the dashboard keeps its square buttons). */
const pill = {
  primary:
    'group inline-flex items-center gap-3 rounded-full bg-stone-900 py-2 pr-2 pl-5 text-[15px] font-medium text-paper transition-colors hover:bg-brand-800 dark:bg-paper dark:text-night dark:hover:bg-brand-200',
  secondary:
    'group inline-flex items-center gap-2 rounded-full border border-stone-400/70 px-5 py-2.5 text-[15px] font-medium text-stone-800 transition-colors hover:border-stone-900 hover:text-stone-950 dark:border-white/25 dark:text-stone-200 dark:hover:border-white dark:hover:text-white',
}

export function LandingPage() {
  const { hash } = useLocation()
  // Arriving at /#tour from another page: the layout scrolls to the top on navigation, so wait a frame, then scroll.
  useEffect(() => {
    if (hash !== '#tour') return
    const id = requestAnimationFrame(() => document.getElementById('tour')?.scrollIntoView({ behavior: 'smooth' }))
    return () => cancelAnimationFrame(id)
  }, [hash])

  return (
    <div className="overflow-x-clip">
      {/* Hero */}
      <section className="relative">
        <div className="bg-lanes pointer-events-none absolute inset-x-0 top-0 -z-10 h-[34rem]" aria-hidden />
        <div className="mx-auto max-w-7xl px-4 pt-12 pb-16 sm:px-6 sm:pt-16 lg:px-8 lg:pb-24">
          <div className="grid gap-12 lg:grid-cols-[1fr_25rem] lg:gap-10 xl:gap-16">
            <div className="min-w-0">
              <p className="label-mono animate-in inline-flex items-center gap-3 text-stone-500 dark:text-stone-400" style={stagger(0)}>
                <span className="stamp rotate-0 text-brand-700 dark:text-brand-300">Open source</span>
                OpenAI-compatible LLM gateway
              </p>
              <h1
                className="mt-7 animate-in text-[2.6rem] leading-[1.02] font-semibold tracking-[-0.045em] text-stone-950 sm:text-6xl xl:text-[4.6rem] dark:text-white"
                style={stagger(1)}
              >
                The guard between your app{' '}
                <em className="font-display text-[1.12em] font-normal tracking-[-0.01em] text-brand-700 dark:text-brand-300">and the LLM.</em>
              </h1>
              <p className="mt-8 max-w-xl animate-in text-lg leading-relaxed text-stone-600 dark:text-stone-300" style={stagger(2)}>
                Every request stops at Prahari before it reaches the model. Personal data is masked, repeat questions are
                answered from a cache that knows ₹500 from ₹5000, and a failing provider is routed around. Teams change one
                line, the base URL.
              </p>
              <div className="mt-8 flex animate-in flex-wrap items-center gap-3" style={stagger(3)}>
                <Link to="/demo" className={pill.primary}>
                  Run the live demo
                  <span className="grid size-8 place-items-center rounded-full bg-brand-500 text-white transition-transform group-hover:translate-x-0.5">
                    <ArrowRight className="size-4" aria-hidden />
                  </span>
                </Link>
                <Link to="/login?demo=1" className={pill.secondary}>
                  Open the dashboard
                </Link>
              </div>
            </div>
            {/* Wide screens: the slip deck fills the column (the tour is in the header and its own section).
                Narrow screens: the deck is hidden, so the tour card sits under the buttons. */}
            <div className="animate-in" style={stagger(3)}>
              <div className="hidden h-full items-center lg:flex">
                <InspectionSlip />
              </div>
              <div className="lg:hidden">
                <TourLauncher />
              </div>
            </div>
          </div>

          <div className="mt-12 animate-in" style={stagger(4)}>
            <CheckpointScene />
          </div>
        </div>
      </section>

      {/* Measured results */}
      <section aria-labelledby="metrics-title" className="border-y border-stone-300/70 dark:border-white/10">
        <div className="mx-auto max-w-7xl px-4 sm:px-6 lg:px-8">
          <div className="flex flex-wrap items-center justify-between gap-3 border-b border-dashed border-stone-300 py-4 dark:border-white/10">
            <h2 id="metrics-title" className="label-mono text-stone-500 dark:text-stone-400">
              Inspection record
            </h2>
            <span className="stamp text-signal-700 dark:text-signal-300">Measured, not estimated</span>
          </div>
          <dl className="grid grid-cols-2 lg:grid-cols-4 lg:divide-x lg:divide-dashed lg:divide-stone-300 dark:lg:divide-white/10">
            {metrics.map((m, i) => (
              <div key={m.unit} className="animate-in px-1 py-8 sm:px-6 lg:first:pl-0" style={stagger(i)}>
                <dt className="label-mono text-[10.5px] text-brand-700 dark:text-brand-300">{m.unit}</dt>
                <dd>
                  <p className="mt-2 font-display text-6xl leading-none tabular-nums text-stone-950 dark:text-white">{m.value}</p>
                  <p className="mt-3 text-sm leading-snug text-stone-500 dark:text-stone-400">{m.label}</p>
                </dd>
              </div>
            ))}
          </dl>
          <p className="pb-5 text-xs text-stone-400">From the evals and the k6 load test in the repository.</p>
        </div>
      </section>

      {/* Video tour */}
      <section id="tour" aria-labelledby="tour-title" className="mx-auto max-w-7xl scroll-mt-20 px-4 pt-20 sm:px-6 lg:px-8">
        <div className="mb-8 max-w-3xl">
          <Eyebrow>Product tour · 5 minutes</Eyebrow>
          <h2 id="tour-title" className="mt-3 font-display text-4xl leading-tight tracking-tight sm:text-5xl">
            Three ways to break an AI app, and how Prahari stops each.
          </h2>
          <p className="mt-3 leading-relaxed text-stone-600 dark:text-stone-400">
            A ₹5000 request that looks like a ₹500 one, an Aadhaar number pasted into a chat, an AI provider that goes down.
            Recorded on the live site; jump to any part from the list.
          </p>
        </div>
        <VideoTour />
      </section>

      {/* Incidents */}
      <Section eyebrow="Why a gateway" title="Three incidents every AI feature meets">
        <ol className="grid gap-5 md:grid-cols-3">
          {incidents.map((it, i) => (
            <li
              key={it.title}
              className="group relative flex animate-in flex-col rounded-lg border border-stone-300 bg-white/60 p-6 transition-colors hover:border-stone-500 dark:border-white/10 dark:bg-white/[0.03] dark:hover:border-white/30"
              style={stagger(i)}
            >
              <div className="flex items-center justify-between">
                <span className="label-mono text-[10.5px] text-stone-400">Incident {String(i + 1).padStart(2, '0')}</span>
                <span className="stamp text-refuse-700 transition-transform duration-300 group-hover:rotate-[-6deg] dark:text-refuse-400">
                  {it.stamp}
                </span>
              </div>
              <h3 className="mt-6 font-display text-[1.75rem] leading-tight">{it.title}</h3>
              <p className="mt-3 flex-1 text-sm leading-relaxed text-stone-600 dark:text-stone-400">{it.body}</p>
              <p className="mt-6 border-t border-dashed border-stone-300 pt-4 text-sm font-medium text-stone-800 dark:border-white/10 dark:text-stone-200">
                {it.fix}
              </p>
            </li>
          ))}
        </ol>
      </Section>

      {/* Integration */}
      <section className="border-y border-stone-300/70 bg-paper-2/60 py-20 dark:border-white/10 dark:bg-night-2/60">
        <div className="mx-auto grid max-w-7xl items-start gap-12 px-4 sm:px-6 lg:grid-cols-[1fr_1.15fr] lg:px-8 xl:gap-16">
          <div className="min-w-0">
            <Eyebrow>One-line integration</Eyebrow>
            <h2 className="mt-3 font-display text-4xl leading-tight tracking-tight sm:text-5xl">Change the base URL. Keep everything else.</h2>
            <p className="mt-4 leading-relaxed text-stone-600 dark:text-stone-400">
              Works with the official OpenAI SDKs in Python, Node and Java, LangChain, and plain HTTP. Streaming, usage
              reporting and error shapes are unchanged, so existing retry logic keeps working.
            </p>
            <h3 className="label-mono mt-10 text-stone-500 dark:text-stone-400">Eight gates, in this order</h3>
            <ol className="mt-4 grid gap-x-6 sm:grid-cols-2">
              {gates.map((g, i) => (
                <li key={g.name} className="flex animate-in gap-3 border-b border-dashed border-stone-300 py-2.5 dark:border-white/10" style={stagger(i)}>
                  <span className="font-mono text-xs text-brand-700 tabular-nums dark:text-brand-300">{String(i + 1).padStart(2, '0')}</span>
                  <span>
                    <span className="block text-sm font-medium">{g.name}</span>
                    <span className="block text-xs text-stone-500 dark:text-stone-400">{g.note}</span>
                  </span>
                </li>
              ))}
            </ol>
          </div>
          <CodeBlock tabs={integration} title="Integration language" className="min-w-0 lg:mt-2" />
        </div>
      </section>

      {/* What the guard checks */}
      <Section eyebrow="What you get" title="Production guardrails, not just a proxy">
        <div className="grid gap-px overflow-hidden rounded-lg border border-stone-300 bg-stone-300 md:grid-cols-3 dark:border-white/10 dark:bg-white/10">
          {checks.map((c, i) => (
            <div key={c.title} className={cn('animate-in bg-paper p-6 dark:bg-night', c.wide && 'md:col-span-2')} style={stagger(i)}>
              <span className="label-mono text-[10.5px] text-brand-700 dark:text-brand-300">{c.tag}</span>
              <h3 className="mt-3 font-display text-2xl leading-tight">{c.title}</h3>
              <p className="mt-2 text-sm leading-relaxed text-stone-600 dark:text-stone-400">{c.body}</p>
              {i === 0 && (
                <div className="mt-5 grid gap-3 font-mono text-xs sm:grid-cols-2">
                  <div className="rounded-md border border-brand-500/40 px-3 py-2.5">
                    <span className="text-stone-700 dark:text-stone-300">"reset my UPI PIN" ≈ "steps to reset UPI PIN"</span>
                    <span className="stamp mt-2 text-brand-700 dark:text-brand-300">Cache hit</span>
                  </div>
                  <div className="rounded-md border border-refuse-500/40 px-3 py-2.5">
                    <span className="text-stone-700 dark:text-stone-300">"send ₹500 to Meera" vs "send ₹5000 to Meera"</span>
                    <span className="stamp mt-2 text-refuse-700 dark:text-refuse-400">Refused</span>
                  </div>
                </div>
              )}
            </div>
          ))}
        </div>
      </Section>

      {/* CTA */}
      <section className="mx-auto max-w-7xl px-4 pb-24 sm:px-6 lg:px-8">
        <div className="relative overflow-hidden rounded-2xl bg-night px-6 py-16 text-center text-stone-100 ring-1 ring-white/10 sm:px-12">
          <div className="bg-lanes pointer-events-none absolute inset-0 opacity-60" aria-hidden />
          <span className="stamp absolute top-6 left-6 hidden text-refuse-400 sm:inline-flex">Refused · ₹500 ≠ ₹5000</span>
          <span className="stamp absolute right-6 bottom-6 hidden rotate-3 text-brand-300 sm:inline-flex">Masked · [AADHAAR_1]</span>
          <h2 className="relative font-display text-5xl leading-none tracking-tight sm:text-6xl">
            Try to get <em className="text-signal-400">past it.</em>
          </h2>
          <p className="relative mx-auto mt-4 max-w-xl text-stone-400">
            Run the cache, PII and outage scenarios in your browser. No sign-up, no API keys, nothing to install.
          </p>
          <div className="relative mt-8 flex flex-wrap justify-center gap-3">
            <Link to="/demo" className={cn(pill.primary, 'bg-paper text-night hover:bg-brand-200')}>
              Run the live demo
              <span className="grid size-8 place-items-center rounded-full bg-brand-500 text-white transition-transform group-hover:translate-x-0.5">
                <ArrowRight className="size-4" aria-hidden />
              </span>
            </Link>
            <Link to="/docs" className={cn(pill.secondary, 'border-white/25 text-stone-200 hover:border-white hover:text-white')}>
              Read the quickstart
            </Link>
          </div>
        </div>
      </section>
    </div>
  )
}

function Eyebrow({ children }: { children: ReactNode }) {
  return <p className="label-mono text-brand-700 dark:text-brand-300">{children}</p>
}

function Section({ eyebrow, title, children }: { eyebrow: string; title: string; children: ReactNode }) {
  return (
    <section className="mx-auto max-w-7xl px-4 py-20 sm:px-6 lg:px-8">
      <div className="mb-10 max-w-3xl">
        <Eyebrow>{eyebrow}</Eyebrow>
        <h2 className="mt-3 font-display text-4xl leading-tight tracking-tight sm:text-5xl">{title}</h2>
      </div>
      {children}
    </section>
  )
}
