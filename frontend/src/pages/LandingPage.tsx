import {
  Activity,
  ArrowRight,
  BadgeIndianRupee,
  Check,
  DatabaseZap,
  Fingerprint,
  Gauge,
  KeyRound,
  PlayCircle,
  ScanSearch,
  ServerCrash,
  Shuffle,
  Wallet,
} from 'lucide-react'
import type { CSSProperties, ReactNode } from 'react'
import { useEffect } from 'react'
import { Link, useLocation } from 'react-router'
import { CodeBlock } from '@/components/landing/CodeBlock'
import { HeroVisual } from '@/components/landing/HeroVisual'
import { VideoTour } from '@/components/landing/VideoTour'
import { TOUR_POSTER } from '@/components/landing/tour'
import { buttonVariants } from '@/components/ui/button-variants'
import { Card } from '@/components/ui/primitives'
import { cn } from '@/lib/cn'

const stagger = (i: number) => ({ '--i': i }) as CSSProperties

const metrics = [
  { value: '0', unit: 'wrong answers', label: 'served from cache on 216 near-duplicate pairs, vs 104 without the entity guard' },
  { value: '100%', unit: 'PII precision', label: 'on 674 synthetic values across 9 types, and on a hand-written held-out set' },
  { value: '33', unit: 'ms p95', label: 'for a cache hit, vs about 700 ms for a provider call' },
  { value: '218', unit: 'req/s', label: 'on a laptop load test with 0 errors' },
]

const problems = [
  {
    icon: BadgeIndianRupee,
    title: 'Bills that keep growing',
    body: 'Support bots answer the same questions all day, and every repeat is a paid LLM call.',
    fix: 'Exact and semantic caching, with a guard that refuses unsafe matches.',
  },
  {
    icon: Fingerprint,
    title: 'Personal data leaving the company',
    body: 'Users paste Aadhaar, PAN, phone numbers and UPI IDs into prompts that go to a third-party model.',
    fix: 'Masked before the call, restored in the reply. The provider never sees them.',
  },
  {
    icon: ServerCrash,
    title: 'Provider outages',
    body: 'When one provider returns 503s or rate limits, the AI feature goes down with it.',
    fix: 'Automatic fallback with circuit breakers, plus per-team budgets and rate limits.',
  },
]

const pipeline = ['Authenticate', 'Rate limit', 'Mask PII', 'Cache lookup', 'Reserve budget', 'Route + fallback', 'Restore PII', 'Log + metrics']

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
        {/* Full-bleed backdrop: a wide grid mask and side glows so wide screens never look empty. */}
        <div
          className="bg-grid pointer-events-none absolute inset-0 -z-10"
          style={{
            maskImage: 'radial-gradient(ellipse 100% 80% at 50% 0%, #000 50%, transparent 100%)',
            WebkitMaskImage: 'radial-gradient(ellipse 100% 80% at 50% 0%, #000 50%, transparent 100%)',
          }}
          aria-hidden
        />
        <div className="bg-glow pointer-events-none absolute inset-0 -z-10" aria-hidden />
        <div
          className="pointer-events-none absolute inset-0 -z-10"
          style={{
            background:
              'radial-gradient(40rem 28rem at 0% 30%, rgb(20 159 136 / 0.10), transparent 70%), radial-gradient(40rem 28rem at 100% 60%, rgb(6 182 212 / 0.10), transparent 70%)',
          }}
          aria-hidden
        />
        <div className="mx-auto grid max-w-7xl items-center gap-14 px-4 pb-16 pt-12 sm:px-6 sm:pt-20 lg:grid-cols-[1.05fr_1fr] lg:px-8 lg:pb-28 xl:gap-20">
          <div>
            <p
              className="inline-flex animate-in items-center gap-2 rounded-full border border-brand-500/20 bg-white/70 px-3 py-1 text-sm font-medium text-brand-700 shadow-sm backdrop-blur dark:bg-brand-500/10 dark:text-brand-300"
              style={stagger(0)}
            >
              <span className="relative flex size-2">
                <span className="absolute inline-flex size-full animate-ping-slow rounded-full bg-brand-400" />
                <span className="relative inline-flex size-2 rounded-full bg-brand-500" />
              </span>
              Open-source LLM gateway
            </p>
            <h1 className="mt-6 animate-in text-4xl font-semibold leading-[1.05] tracking-tight sm:text-6xl" style={stagger(1)}>
              The guard between <span className="text-gradient animate-gradient-x">your app and the LLM.</span>
            </h1>
            <p className="mt-6 max-w-xl animate-in text-lg leading-relaxed text-zinc-600 dark:text-zinc-400" style={stagger(2)}>
              Prahari AI cuts AI bills, stops personal-data leaks and survives provider outages. It speaks the OpenAI API, so
              teams change one line, the base URL, and every call is protected.
            </p>
            <div className="mt-8 flex animate-in flex-wrap gap-3" style={stagger(3)}>
              <Link to="/demo" className={cn(buttonVariants({ size: 'lg' }), 'group')}>
                Run the live demo <ArrowRight className="size-4 group-hover:translate-x-0.5" aria-hidden />
              </Link>
              <Link to="/login?demo=1" className={cn(buttonVariants({ size: 'lg', variant: 'secondary' }), 'group')}>
                Open the dashboard <ArrowRight className="size-4 text-zinc-400 group-hover:translate-x-0.5" aria-hidden />
              </Link>
            </div>
            <a
              href="#tour"
              className="group mt-6 flex max-w-md animate-in items-center gap-4 rounded-2xl border border-brand-500/25 bg-white/80 p-2.5 pr-5 shadow-sm backdrop-blur transition hover:border-brand-500/50 hover:shadow-md dark:bg-zinc-900/60"
              style={stagger(4)}
            >
              <span className="relative block aspect-video w-32 shrink-0 overflow-hidden rounded-xl bg-zinc-900">
                <img src={TOUR_POSTER} alt="" className="size-full object-cover opacity-80 transition group-hover:opacity-100" />
                <span className="absolute inset-0 grid place-items-center">
                  <PlayCircle className="size-9 fill-brand-600/90 text-white drop-shadow transition group-hover:scale-110" aria-hidden />
                </span>
              </span>
              <span>
                <span className="block font-semibold text-zinc-900 dark:text-white">New here? Watch the 5-minute tour</span>
                <span className="mt-0.5 block text-sm text-zinc-500">Every feature, end to end, on the live site.</span>
              </span>
            </a>
            <ul className="mt-8 flex animate-in flex-wrap gap-x-5 gap-y-2 text-sm text-zinc-500" style={stagger(4)}>
              {['OpenAI-compatible', 'Self-hostable', 'MIT licensed'].map((t) => (
                <li key={t} className="inline-flex items-center gap-1.5">
                  <Check className="size-4 text-brand-500" aria-hidden /> {t}
                </li>
              ))}
            </ul>
          </div>
          <div className="animate-in" style={stagger(3)}>
            <HeroVisual />
          </div>
        </div>
      </section>

      {/* Measured results */}
      <section aria-labelledby="metrics-title" className="border-y border-zinc-200/70 bg-white/60 dark:border-zinc-800/80 dark:bg-zinc-900/30">
        <h2 id="metrics-title" className="sr-only">
          Measured results
        </h2>
        <dl className="mx-auto grid max-w-7xl grid-cols-2 px-4 sm:px-6 lg:grid-cols-4 lg:px-8 lg:divide-x lg:divide-zinc-200/70 dark:lg:divide-zinc-800">
          {metrics.map((m, i) => (
            <div key={m.unit} className="animate-in px-2 py-8 sm:px-6" style={stagger(i)}>
              <dt className="sr-only">{m.unit}</dt>
              <dd>
                <p className="flex items-baseline gap-1.5">
                  <span className="text-3xl font-semibold tabular-nums tracking-tight sm:text-4xl">{m.value}</span>
                  <span className="text-sm font-medium text-brand-600 dark:text-brand-400">{m.unit}</span>
                </p>
                <p className="mt-1.5 text-sm leading-snug text-zinc-500">{m.label}</p>
              </dd>
            </div>
          ))}
        </dl>
        <p className="pb-5 text-center text-xs text-zinc-400">Measured with the evals and k6 load test in the repository.</p>
      </section>

      {/* Video tour */}
      <section id="tour" aria-labelledby="tour-title" className="mx-auto max-w-7xl scroll-mt-20 px-4 pt-20 sm:px-6 lg:px-8">
        <div className="mb-8 max-w-2xl">
          <Eyebrow>Product tour · 5 minutes</Eyebrow>
          <h2 id="tour-title" className="mt-2 text-3xl font-semibold tracking-tight">
            Curious what it does? Watch it end to end.
          </h2>
          <p className="mt-3 leading-relaxed text-zinc-600 dark:text-zinc-400">
            The safe cache, personal-data masking, a provider outage, a real chatbot and the dashboard, recorded on the live
            site. Jump to any part from the list.
          </p>
        </div>
        <VideoTour />
      </section>

      {/* Problems */}
      <Section eyebrow="Why a gateway" title="Three problems every AI feature hits">
        <div className="grid gap-4 md:grid-cols-3">
          {problems.map(({ icon: Icon, title, body, fix }, i) => (
            <Card key={title} interactive className="group flex animate-in flex-col p-6" style={stagger(i)}>
              <span className="grid size-10 place-items-center rounded-xl bg-brand-50 text-brand-600 ring-1 ring-inset ring-brand-500/15 transition-transform duration-300 group-hover:scale-110 dark:bg-brand-500/10 dark:text-brand-400">
                <Icon className="size-5" aria-hidden />
              </span>
              <h3 className="mt-5 font-semibold">{title}</h3>
              <p className="mt-2 flex-1 text-sm leading-relaxed text-zinc-600 dark:text-zinc-400">{body}</p>
              <p className="mt-5 flex gap-2 border-t border-zinc-100 pt-4 text-sm font-medium dark:border-zinc-800">
                <Check className="mt-0.5 size-4 shrink-0 text-brand-500" aria-hidden />
                {fix}
              </p>
            </Card>
          ))}
        </div>
      </Section>

      {/* Integration */}
      <section className="relative border-y border-zinc-200/70 bg-white py-20 dark:border-zinc-800/80 dark:bg-zinc-900/30">
        <div className="mx-auto grid max-w-7xl items-start gap-12 px-4 sm:px-6 lg:grid-cols-[1fr_1.15fr] lg:px-8 xl:gap-16">
          <div className="min-w-0">
            <Eyebrow>One-line integration</Eyebrow>
            <h2 className="mt-2 text-3xl font-semibold tracking-tight">Change the base URL. Keep everything else.</h2>
            <p className="mt-4 leading-relaxed text-zinc-600 dark:text-zinc-400">
              Works with the official OpenAI SDKs in Python, Node and Java, LangChain, and plain HTTP. Streaming, usage
              reporting and error shapes are unchanged, so existing retry logic keeps working.
            </p>
            <h3 className="mt-10 text-sm font-semibold">Every request runs the same pipeline</h3>
            <ol className="mt-5 flex flex-wrap gap-2.5">
              {pipeline.map((step, i) => (
                <li key={step} className="group animate-in" style={stagger(i)}>
                  <div className="flex items-center gap-2 rounded-lg border border-zinc-200 bg-zinc-50 px-2.5 py-2 text-xs font-medium transition-colors group-hover:border-brand-500/40 group-hover:bg-brand-50 dark:border-zinc-800 dark:bg-zinc-900 dark:group-hover:bg-brand-500/10">
                    <span className="grid size-5 shrink-0 place-items-center rounded-full bg-white text-[10px] font-semibold tabular-nums text-brand-700 ring-1 ring-brand-500/30 dark:bg-zinc-950 dark:text-brand-300">
                      {i + 1}
                    </span>
                    <span className="whitespace-nowrap">{step}</span>
                  </div>
                </li>
              ))}
            </ol>
            <div className="relative mt-4 h-1 overflow-hidden rounded-full bg-zinc-100 dark:bg-zinc-800" aria-hidden>
              <div className="absolute inset-0 bg-gradient-to-r from-brand-500/0 via-brand-500/70 to-brand-500/0 [animation:shimmer_2.4s_linear_infinite] [background-size:200%_100%]" />
            </div>
          </div>
          <CodeBlock tabs={integration} title="Integration language" className="min-w-0 lg:mt-2" />
        </div>
      </section>

      {/* Bento features */}
      <Section eyebrow="What you get" title="Production guardrails, not just a proxy">
        <div className="grid gap-4 md:grid-cols-3">
          <Bento className="md:col-span-2" icon={DatabaseZap} title="A semantic cache that knows ₹500 from ₹5000" i={0}>
            <p>
              A hit needs similar wording <em>and</em> identical amounts, names, dates, IDs and direction words. Near-duplicates
              with different details are refused and sent to the model.
            </p>
            <div className="mt-5 grid gap-2 font-mono text-xs sm:grid-cols-2">
              <div className="rounded-lg border border-emerald-500/25 bg-emerald-50 px-3 py-2 text-emerald-800 dark:bg-emerald-500/10 dark:text-emerald-300">
                <span>"reset my UPI PIN" ≈ "steps to reset UPI PIN"</span>
                <span className="mt-1 block font-sans font-semibold">Cache hit</span>
              </div>
              <div className="rounded-lg border border-amber-500/25 bg-amber-50 px-3 py-2 text-amber-800 dark:bg-amber-500/10 dark:text-amber-300">
                <span>"send ₹500 to Ravi" vs "send ₹5000 to Ravi"</span>
                <span className="mt-1 block font-sans font-semibold">Refused: amounts differ</span>
              </div>
            </div>
          </Bento>
          <Bento icon={ScanSearch} title="Indian PII with checksums" i={1}>
            Aadhaar is validated with Verhoeff and cards with Luhn, so random numbers are not flagged. Values are restored even
            mid-stream. Person names are opt-in, found by a small local model.
          </Bento>
          <Bento icon={Wallet} title="Budgets that cannot overspend" i={2}>
            Cost is reserved before each call and settled after, with one atomic SQL update, like a card authorization hold.
          </Bento>
          <Bento icon={Shuffle} title="Failover with circuit breakers" i={3}>
            Retryable errors fall through to the next provider before the first byte streams. Broken providers are skipped.
          </Bento>
          <Bento icon={KeyRound} title="Keys, policies and rate limits" i={4}>
            Hashed API keys per app, PII and cache policies per team, and atomic token-bucket rate limits.
          </Bento>
          <Bento className="md:col-span-2" icon={Activity} title="See every request" i={5}>
            A live feed, per-stage latency waterfalls, ₹ spent and saved, and Prometheus metrics. Prompts are stored redacted, so
            the logs never hold raw personal data.
          </Bento>
          <Bento icon={Gauge} title="Fast where it matters" i={6}>
            Java 21 virtual threads and Postgres with pgvector. A cache hit returns in tens of milliseconds.
          </Bento>
        </div>
      </Section>

      {/* CTA */}
      <section className="mx-auto max-w-7xl px-4 pb-24 sm:px-6 lg:px-8">
        <div className="relative overflow-hidden rounded-3xl bg-zinc-950 px-6 py-14 text-center text-white ring-1 ring-zinc-800 dark:bg-zinc-900/70 sm:px-12">
          <div className="bg-grid pointer-events-none absolute inset-0 opacity-40" aria-hidden />
          <div className="pointer-events-none absolute inset-x-0 -top-24 mx-auto h-64 w-[36rem] max-w-full rounded-full bg-brand-500/30 blur-3xl" aria-hidden />
          <h2 className="relative text-3xl font-semibold tracking-tight sm:text-4xl">See it guard real requests.</h2>
          <p className="relative mx-auto mt-3 max-w-xl text-zinc-400">
            Run the cache, PII and outage scenarios in your browser. No sign-up, no API keys, nothing to install.
          </p>
          <div className="relative mt-8 flex flex-wrap justify-center gap-3">
            <Link to="/demo" className={cn(buttonVariants({ size: 'lg' }), 'group')}>
              Run the live demo <ArrowRight className="size-4 group-hover:translate-x-0.5" aria-hidden />
            </Link>
            <Link
              to="/docs"
              className={cn(
                buttonVariants({ size: 'lg', variant: 'secondary' }),
                'border-white/15 bg-white/5 text-white hover:border-white/25 hover:bg-white/10 dark:bg-white/5 dark:hover:bg-white/10',
              )}
            >
              Read the quickstart
            </Link>
          </div>
        </div>
      </section>
    </div>
  )
}

function Eyebrow({ children }: { children: ReactNode }) {
  return <p className="text-sm font-semibold text-brand-600 dark:text-brand-400">{children}</p>
}

function Section({ eyebrow, title, children }: { eyebrow: string; title: string; children: ReactNode }) {
  return (
    <section className="mx-auto max-w-7xl px-4 py-20 sm:px-6 lg:px-8">
      <div className="mb-10 max-w-2xl">
        <Eyebrow>{eyebrow}</Eyebrow>
        <h2 className="mt-2 text-3xl font-semibold tracking-tight">{title}</h2>
      </div>
      {children}
    </section>
  )
}

function Bento({
  icon: Icon,
  title,
  children,
  className,
  i,
}: {
  icon: typeof DatabaseZap
  title: string
  children: ReactNode
  className?: string
  i: number
}) {
  return (
    <Card interactive className={cn('group relative animate-in overflow-hidden p-6', className)} style={stagger(i)}>
      <div
        className="pointer-events-none absolute -right-16 -top-16 size-40 rounded-full bg-brand-500/0 blur-2xl transition-colors duration-500 group-hover:bg-brand-500/15"
        aria-hidden
      />
      <Icon className="size-5 text-brand-600 dark:text-brand-400" aria-hidden />
      <h3 className="mt-4 font-semibold">{title}</h3>
      <div className="mt-2 text-sm leading-relaxed text-zinc-600 dark:text-zinc-400">{children}</div>
    </Card>
  )
}
