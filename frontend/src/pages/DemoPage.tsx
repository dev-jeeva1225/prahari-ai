import { useMutation } from '@tanstack/react-query'
import { ArrowRight, DatabaseZap, Fingerprint, Play, ServerCrash } from 'lucide-react'
import { useState, type ReactNode } from 'react'
import { Link } from 'react-router'
import { AttemptBadge, CacheBadge, RedactionBadges } from '@/components/badges'
import { Button } from '@/components/ui/button'
import { buttonVariants } from '@/components/ui/button-variants'
import { Card, ErrorState } from '@/components/ui/primitives'
import { api } from '@/lib/api'
import { ms } from '@/lib/format'
import { DemoTraceSchema, type DemoStep, type DemoTrace } from '@/lib/schemas'

type Scenario = 'cache' | 'pii' | 'outage'

const scenarios: { id: Scenario; icon: typeof DatabaseZap; title: string; body: string }[] = [
  {
    id: 'cache',
    icon: DatabaseZap,
    title: 'Cache that knows ₹500 from ₹5000',
    body: 'Ask, ask again, reword, then change only the amount. Watch the exact hit, the semantic hit, and the entity guard refusing an unsafe match.',
  },
  {
    id: 'pii',
    icon: Fingerprint,
    title: 'Personal data never leaves',
    body: 'A message with Aadhaar, PAN, phone and UPI ID. See what the provider received and what the user got back.',
  },
  {
    id: 'outage',
    icon: ServerCrash,
    title: 'Survive a provider outage',
    body: 'The primary provider fails for this run only. Requests fall back, then the circuit breaker opens and stops calling it.',
  },
]

export function DemoPage() {
  const [active, setActive] = useState<Scenario>('cache')
  const run = useMutation({
    mutationFn: (s: Scenario) => api.post(`/api/v1/demo/scenarios/${s}/run`, DemoTraceSchema, {}),
  })

  return (
    <div className="mx-auto max-w-6xl px-4 py-12 sm:px-6">
      <h1 className="text-3xl font-semibold tracking-tight">Live demo</h1>
      <p className="mt-2 max-w-3xl text-slate-600 dark:text-slate-400">
        Each scenario sends real requests through the real gateway pipeline. The demo uses simulated providers, so it
        never spends API quota, and the latencies you see are measured, not scripted.
      </p>

      <div className="mt-8 grid gap-4 md:grid-cols-3" role="tablist" aria-label="Scenarios">
        {scenarios.map(({ id, icon: Icon, title, body }) => (
          <button
            key={id}
            role="tab"
            aria-selected={active === id}
            onClick={() => {
              setActive(id)
              run.reset()
            }}
            className={`cursor-pointer rounded-xl border p-5 text-left transition-colors ${
              active === id
                ? 'border-brand-500 bg-brand-50 ring-1 ring-brand-500 dark:bg-brand-900/30'
                : 'border-slate-200 bg-white hover:border-slate-300 dark:border-slate-800 dark:bg-slate-900'
            }`}
          >
            <Icon className="size-5 text-brand-600 dark:text-brand-400" aria-hidden />
            <p className="mt-3 font-semibold">{title}</p>
            <p className="mt-1 text-sm text-slate-600 dark:text-slate-400">{body}</p>
          </button>
        ))}
      </div>

      <div className="mt-6 flex flex-wrap items-center gap-3">
        <Button size="lg" loading={run.isPending} onClick={() => run.mutate(active)}>
          <Play className="size-4" aria-hidden /> Run scenario
        </Button>
        <Link to="/login?demo=1" className={buttonVariants({ variant: 'secondary', size: 'lg' })}>
          Watch it in the dashboard <ArrowRight className="size-4" aria-hidden />
        </Link>
      </div>

      <div className="mt-8" aria-live="polite">
        {run.isError && (
          <Card>
            <ErrorState error={run.error} onRetry={() => run.mutate(active)} />
          </Card>
        )}
        {run.data && <TraceView trace={run.data} />}
      </div>
    </div>
  )
}

function TraceView({ trace }: { trace: DemoTrace }) {
  return (
    <div className="space-y-4">
      <div className="rounded-xl bg-brand-600 px-5 py-4 font-medium text-white">{trace.summary}</div>
      {trace.scenario === 'pii' ? (
        trace.steps.map((s) => <PiiStep key={s.requestId} step={s} />)
      ) : (
        <ol className="space-y-3">
          {trace.steps.map((s, i) => (
            <li key={s.requestId}>
              <StepCard index={i + 1} step={s} scenario={trace.scenario} />
            </li>
          ))}
        </ol>
      )}
    </div>
  )
}

function StepCard({ index, step, scenario }: { index: number; step: DemoStep; scenario: string }) {
  const fromCache = step.cacheOutcome === 'exact' || step.cacheOutcome === 'semantic'
  return (
    <Card className="p-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="font-medium">
          <span className="mr-2 text-slate-400">{index}.</span>
          {step.label}
        </p>
        <div className="flex flex-wrap items-center gap-2">
          {scenario === 'cache' ? <CacheBadge outcome={step.cacheOutcome} /> : step.attempts.map((a, i) => <AttemptBadge key={i} attempt={a} />)}
          <span className={`text-sm tabular-nums font-semibold ${fromCache ? 'text-emerald-600' : 'text-slate-600 dark:text-slate-300'}`}>
            {ms(step.latencyMs)}
          </span>
        </div>
      </div>
      <p className="mt-3 rounded-lg bg-slate-50 px-3 py-2 font-mono text-sm dark:bg-slate-950">“{step.prompt}”</p>
      {scenario === 'cache' && step.similarity != null && step.cacheOutcome !== 'exact' && (
        <p className="mt-2 text-sm text-slate-500">
          Closest cached prompt: <span className="font-mono">“{step.comparedWith ?? '—'}”</span> · similarity{' '}
          <span className="font-semibold tabular-nums">{step.similarity.toFixed(3)}</span>
        </p>
      )}
      {step.note && <p className="mt-2 text-sm text-slate-600 dark:text-slate-400">{step.note}</p>}
    </Card>
  )
}

function Panel({ title, children, tone }: { title: string; children: ReactNode; tone: 'warn' | 'ok' }) {
  return (
    <div className={`rounded-xl border p-4 ${tone === 'warn' ? 'border-violet-200 bg-violet-50/60 dark:border-violet-900 dark:bg-violet-950/40' : 'border-emerald-200 bg-emerald-50/60 dark:border-emerald-900 dark:bg-emerald-950/40'}`}>
      <p className="text-xs font-semibold tracking-wide text-slate-500 uppercase">{title}</p>
      <div className="mt-2 font-mono text-sm leading-relaxed break-words">{children}</div>
    </div>
  )
}

function PiiStep({ step }: { step: DemoStep }) {
  return (
    <Card className="space-y-4 p-5">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <p className="font-medium">What each side saw</p>
        <RedactionBadges counts={step.redactions} />
      </div>
      <Panel title="1. User sent" tone="ok">{step.prompt}</Panel>
      <div className="grid gap-4 md:grid-cols-2">
        <Panel title="2. Provider received" tone="warn">{step.providerSaw}</Panel>
        <Panel title="3. Provider replied" tone="warn">{step.providerReplied}</Panel>
      </div>
      <Panel title="4. User received (restored by Prahari)" tone="ok">{step.userSaw}</Panel>
    </Card>
  )
}
