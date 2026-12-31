import { ArrowRight } from 'lucide-react'
import type { ReactNode } from 'react'
import { useEffect } from 'react'
import { Link, useLocation } from 'react-router'
import { CodeBlock } from '@/components/landing/CodeBlock'
import { GateJourney } from '@/components/landing/GateJourney'
import { InspectionSlip } from '@/components/landing/InspectionSlip'
import { CountUp, Reveal, SplitWords } from '@/components/motion/Reveal'
import { stagger } from '@/components/motion/motion'
import { VideoTour } from '@/components/landing/VideoTour'
import { cn } from '@/lib/cn'

const metrics = [
  { value: '0', from: 104, unit: 'wrong answers', label: 'served from cache on 216 near-duplicate pairs, vs 104 without the entity guard' },
  { value: '99.9%', unit: 'PII precision', label: 'on 770 synthetic values across 9 types, and 100% on a hand-written held-out set' },
  { value: '33', unit: 'ms p95', label: 'for a cache hit, vs about 700 ms for a provider call' },
  { value: '218', unit: 'req/s', label: 'on a laptop load test with 0 errors' },
]

type Check = { tag: string; title: string; body: string; tile: string; visual: ReactNode; span?: string }

/** Bento tiles. Each is a flat block of one brand colour with a small picture of the check at work. */
const checks: Check[] = [
  {
    tag: 'Entity guard',
    title: 'A cache that knows ₹500 from ₹5000',
    body: 'A hit needs similar wording and identical amounts, names, dates, IDs and direction words. Near-duplicates with different details go to the model.',
    tile: 'bg-signal-400 text-night',
    span: 'md:col-span-2',
    visual: (
      <p className="font-display text-[clamp(3.5rem,9vw,8.5rem)] leading-[0.85] tracking-tight whitespace-nowrap">
        ₹500 ≠ ₹5000
      </p>
    ),
  },
  {
    tag: 'Checksums',
    title: 'Indian PII, validated',
    body: 'Aadhaar with Verhoeff, cards with Luhn, PAN by holder type. Restored even mid-stream. Names are opt-in, found by a small local model.',
    tile: 'dark bg-brand-900 text-brand-100',
    visual: (
      <div className="flex flex-wrap gap-2 font-mono text-sm">
        {['[AADHAAR_1]', '[PAN_1]', '[UPI_1]', '[PHONE_1]'].map((t) => (
          <span key={t} className="rounded-full bg-brand-300 px-3 py-1.5 text-night">{t}</span>
        ))}
      </div>
    ),
  },
  {
    tag: 'Atomic',
    title: 'Budgets that cannot overspend',
    body: 'Cost is reserved before each call and settled after, in one conditional SQL update.',
    tile: 'bg-white dark:bg-night-2',
    visual: (
      <div className="flex h-10 overflow-hidden rounded-full bg-stone-200 font-mono text-xs dark:bg-white/10">
        <span className="grid w-[62%] place-items-center bg-brand-700 text-white">Spent</span>
        <span className="grid w-[23%] place-items-center bg-signal-400 text-night">Held</span>
      </div>
    ),
  },
  {
    tag: 'Failover',
    title: 'Providers fail, answers do not',
    body: 'Retryable errors fall through to the next provider before the first byte streams. Broken providers are skipped.',
    tile: 'bg-refuse-400 text-night',
    visual: (
      <p className="flex items-center gap-3 font-display text-6xl leading-none">
        <s className="decoration-[0.06em]">503</s>
        <ArrowRight className="size-9" />
        200
      </p>
    ),
  },
  {
    tag: 'Per team',
    title: 'Keys, policies, rate limits',
    body: 'Hashed API keys per app, PII and cache policies per team, token-bucket limits.',
    tile: 'bg-paper-2 dark:bg-white/[0.07]',
    visual: <p className="truncate rounded-full border-2 border-current px-4 py-2 font-mono text-sm">pk_live_••••••••••••</p>,
  },
  {
    tag: 'Observable',
    title: 'Every request on the record',
    body: 'Live feed, per-stage waterfalls, ₹ spent and saved, Prometheus metrics. Prompts are stored redacted.',
    tile: 'dark bg-night text-stone-100 ring-1 ring-inset ring-white/10',
    span: 'md:col-span-3',
    visual: (
      <div className="space-y-2 font-mono text-xs">
        {[
          ['Mask PII', 'ml-0 w-[8%]', 'bg-brand-300'],
          ['Cache', 'ml-[8%] w-[14%]', 'bg-signal-400'],
          ['Provider', 'ml-[22%] w-[68%]', 'bg-refuse-400'],
          ['Restore', 'ml-[90%] w-[6%]', 'bg-brand-300'],
        ].map(([name, place, colour]) => (
          <div key={name} className="grid grid-cols-[5rem_1fr] items-center">
            <span className="text-stone-300">{name}</span>
            <span className={cn('h-4 rounded-full', place, colour)} />
          </div>
        ))}
      </div>
    ),
  },
]

/** The closing challenge: each opens the live demo with that scenario selected. */
const attacks = [
  { scenario: 'cache', title: 'Pass ₹5000 off as ₹500', sends: '“Transfer ₹5000”', stamp: 'Refused', tone: 'text-refuse-400' },
  { scenario: 'pii', title: 'Sneak an Aadhaar number out', sends: '2345 6789 0124', stamp: 'Masked', tone: 'text-brand-300' },
  { scenario: 'outage', title: 'Take the AI provider down', sends: '503, 503, 503', stamp: 'Rerouted', tone: 'text-signal-400' },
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

/** Pill-shaped calls to action for the public pages (larger than the dashboard's buttons). */
const pill = {
  primary:
    'shine group inline-flex items-center gap-3 rounded-full bg-stone-900 py-2 pr-2 pl-5 text-[15px] font-medium text-paper transition-colors hover:bg-brand-800 dark:bg-paper dark:text-night dark:hover:bg-brand-200',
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
        <div className="bg-lanes scroll-drift pointer-events-none absolute inset-x-0 top-0 -z-10 h-[34rem]" aria-hidden />
        <div className="mx-auto max-w-7xl px-4 pt-6 pb-12 sm:px-6 sm:pt-16 sm:pb-16 lg:px-8 lg:pb-24">
          <div className="scroll-recede grid gap-8 sm:gap-12 lg:grid-cols-[1fr_25rem] lg:gap-10 xl:gap-16">
            <div className="min-w-0">
              <p className="label-mono animate-in inline-flex items-center gap-3 text-stone-500 dark:text-stone-400" style={stagger(0)}>
                <span className="stamp rotate-0 text-brand-700 dark:text-brand-300">Open source</span>
                <span className="max-sm:hidden">OpenAI-compatible</span> LLM gateway
              </p>
              {/* First screen: the words rise on load, no scroll needed. */}
              <h1
                data-reveal=""
                data-shown=""
                className="mt-5 text-[2.6rem] leading-[1.02] font-semibold tracking-[-0.045em] text-stone-950 sm:mt-7 sm:text-6xl xl:text-[4.6rem] dark:text-white"
              >
                <SplitWords text="The guard between your app" start={2} />{' '}
                <em className="font-display text-[1.12em] font-normal tracking-[-0.01em] text-brand-700 dark:text-brand-300">
                  <SplitWords text="and the LLM." start={7} />
                </em>
              </h1>
              <p className="mt-5 max-w-xl animate-in leading-relaxed sm:mt-8 sm:text-lg text-stone-600 dark:text-stone-300" style={stagger(6)}>
                Every request stops at Prahari before it reaches the model. Personal data is masked, repeat questions are
                answered from a cache that knows ₹500 from ₹5000, and a failing provider is routed around. Teams change one
                line, the base URL.
              </p>
              <div className="mt-6 flex animate-in flex-wrap items-center gap-2 sm:mt-8 sm:gap-3" style={stagger(8)}>
                <Link to="/demo" viewTransition className={pill.primary}>
                  Run the live demo
                  <span className="grid size-8 place-items-center rounded-full bg-brand-500 text-white transition-transform group-hover:translate-x-0.5">
                    <ArrowRight className="size-4" aria-hidden />
                  </span>
                </Link>
                <Link to="/login?demo=1" viewTransition className={pill.secondary}>
                  Open the dashboard
                </Link>
              </div>
            </div>
            {/* Only beside the headline. Narrower screens skip the slips: the gates section below shows the same checks. */}
            <div className="hidden animate-in items-center lg:flex" style={stagger(7)}>
              <InspectionSlip />
            </div>
          </div>
        </div>
      </section>

      {/* Measured results */}
      <section aria-labelledby="metrics-title" className="border-y border-stone-300/70 dark:border-white/10">
        <div className="mx-auto max-w-7xl px-4 sm:px-6 lg:px-8">
          <Reveal className="flex flex-wrap items-center justify-between gap-3 border-b border-dashed border-stone-300 py-4 dark:border-white/10">
            <h2 id="metrics-title" className="reveal reveal-left font-display text-3xl">
              The receipts
            </h2>
            <p className="reveal text-sm text-stone-500 dark:text-stone-400" style={stagger(2)}>Measured in the repository’s evals and k6 load test</p>
          </Reveal>
          <Reveal as="dl" className="grid grid-cols-2 lg:grid-cols-4 lg:divide-x lg:divide-dashed lg:divide-stone-300 dark:lg:divide-white/10">
            {metrics.map((m, i) => (
              <div key={m.unit} className="reveal px-1 py-8 sm:px-6 lg:first:pl-0" style={stagger(i)}>
                <dt className="label-mono text-[11px] text-brand-700 dark:text-brand-300">{m.unit}</dt>
                <dd>
                  <p className="mt-2 font-display text-7xl leading-[0.9] tabular-nums xl:text-8xl text-stone-950 dark:text-white">
                    <CountUp value={m.value} from={m.from} duration={1800 + i * 150} />
                  </p>
                  <p className="mt-3 text-sm leading-snug text-stone-500 dark:text-stone-400">{m.label}</p>
                </dd>
              </div>
            ))}
          </Reveal>
        </div>
      </section>

      {/* Video tour */}
      <section id="tour" aria-labelledby="tour-title" className="mx-auto max-w-7xl scroll-mt-20 px-4 py-20 sm:px-6 lg:px-8">
        <Reveal className="mb-8 max-w-3xl">
          <Eyebrow>Product tour · 6 minutes</Eyebrow>
          <h2 id="tour-title" className="mt-3 font-display text-5xl leading-[0.98] tracking-tight sm:text-6xl lg:text-7xl">
            <SplitWords text="Three ways to break an AI app, and how Prahari stops each." start={1} />
          </h2>
          <p className="reveal mt-3 leading-relaxed text-stone-600 dark:text-stone-400" style={stagger(4)}>
            Recorded in the real product with made-up data. Jump to any part from the list.
          </p>
        </Reveal>
        <div className="scroll-tilt">
          <VideoTour />
        </div>
      </section>

      {/* One request, gate by gate, driven by the scroll */}
      <GateJourney />

      {/* Integration */}
      <section className="border-y border-stone-300/70 bg-paper-2/60 py-20 dark:border-white/10 dark:bg-night-2/60">
        <div className="mx-auto grid max-w-7xl items-start gap-12 px-4 sm:px-6 lg:grid-cols-[1fr_1.15fr] lg:px-8 xl:gap-16">
          <div className="min-w-0">
            <Reveal>
              <Eyebrow>One-line integration</Eyebrow>
              <h2 className="mt-3 font-display text-5xl leading-[0.98] tracking-tight sm:text-6xl lg:text-7xl">
                <SplitWords text="Change the base URL. Keep everything else." start={1} />
              </h2>
              <p className="reveal mt-4 leading-relaxed text-stone-600 dark:text-stone-400" style={stagger(5)}>
                Works with the official OpenAI SDKs in Python, Node and Java, LangChain, and plain HTTP. Streaming, usage
                reporting and error shapes are unchanged, so existing retry logic keeps working.
              </p>
            </Reveal>
          </div>
          <Reveal className="min-w-0 lg:mt-2">
            <CodeBlock tabs={integration} title="Integration language" className="reveal reveal-scale" />
          </Reveal>
        </div>
      </section>

      {/* What the guard checks */}
      <Section eyebrow="What you get" title="Production guardrails, not just a proxy">
        <div className="grid gap-3 sm:gap-4 md:grid-cols-3">
          {checks.map((c) => (
            // Each tile is its own group, so on a phone each one plays as it is reached.
            <Reveal key={c.title} className={cn('flex min-h-80 flex-col overflow-hidden rounded-3xl p-6 sm:p-7', c.tile, c.span)}>
              <p className="label-mono reveal reveal-left">{c.tag}</p>
              <div className="reveal reveal-scale my-auto py-8" style={stagger(1)} aria-hidden>
                {c.visual}
              </div>
              <h3 className="font-display text-3xl leading-[1.05]">
                <SplitWords text={c.title} start={2} />
              </h3>
              <p className="reveal mt-2 max-w-lg text-[15px] leading-relaxed opacity-85" style={stagger(4)}>{c.body}</p>
            </Reveal>
          ))}
        </div>
      </Section>

      {/* CTA */}
      <section className="mx-auto max-w-7xl px-4 pb-24 sm:px-6 lg:px-8">
        <Reveal className="scroll-open relative overflow-hidden rounded-3xl bg-brand-900 px-5 pt-14 pb-5 text-paper sm:px-8 sm:pt-20 sm:pb-8">
          <div className="flex flex-wrap items-end justify-between gap-x-10 gap-y-5">
            <h2 className="font-display text-7xl leading-[0.9] tracking-tight sm:text-8xl lg:text-[9.5rem]">
              <SplitWords text="Try to get" />{' '}
              <em className="text-brand-300">
                <SplitWords text="past it." start={3} />
              </em>
            </h2>
            <p className="reveal max-w-xs text-lg leading-snug lg:pb-4" style={stagger(4)}>
              Pick an attack and run it in your browser. No sign-up, no API keys.
            </p>
          </div>
          <ul className="mt-10 grid gap-3 sm:mt-14 md:grid-cols-3">
            {attacks.map((a, i) => (
              <li key={a.scenario} className="reveal" style={stagger(i + 5)}>
                <Link
                  to={`/demo?scenario=${a.scenario}`}
                  viewTransition
                  className="group dark relative flex h-full min-h-48 flex-col justify-between gap-8 rounded-2xl bg-night p-6 text-paper transition-[translate] duration-300 ease-out-expo hover:-translate-y-1.5 focus-visible:outline-brand-300"
                >
                  <span className="flex items-start justify-between gap-4">
                    <span className="font-display text-3xl leading-[1.05]">{a.title}</span>
                    <span className="grid size-10 shrink-0 place-items-center rounded-full bg-paper text-night transition-colors group-hover:bg-brand-300">
                      <ArrowRight className="size-5 transition-transform group-hover:translate-x-0.5" aria-hidden />
                    </span>
                  </span>
                  <span className="flex flex-wrap items-end justify-between gap-3 font-mono text-[13px] text-stone-300">
                    {a.sends}
                    <span className={cn('stamp reveal reveal-stamp', a.tone)} style={stagger(i * 2 + 6)}>{a.stamp}</span>
                  </span>
                </Link>
              </li>
            ))}
          </ul>
        </Reveal>
      </section>
    </div>
  )
}

function Eyebrow({ children }: { children: ReactNode }) {
  return <p className="label-mono reveal reveal-left text-brand-700 dark:text-brand-300">{children}</p>
}

function Section({ eyebrow, title, children }: { eyebrow: string; title: string; children: ReactNode }) {
  return (
    <section className="mx-auto max-w-7xl px-4 py-20 sm:px-6 lg:px-8">
      <Reveal className="mb-10 max-w-3xl">
        <Eyebrow>{eyebrow}</Eyebrow>
        <h2 className="mt-3 font-display text-5xl leading-[0.98] tracking-tight sm:text-6xl lg:text-7xl">
          <SplitWords text={title} start={1} />
        </h2>
      </Reveal>
      {children}
    </section>
  )
}
