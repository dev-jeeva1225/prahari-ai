import { useMutation } from '@tanstack/react-query'
import { ArrowRight, CheckCircle2, DatabaseZap, Fingerprint, Play, RotateCcw, ServerCrash } from 'lucide-react'
import { useState, type CSSProperties, type ReactNode } from 'react'
import { Link } from 'react-router'
import { AttemptBadge, CacheBadge, RedactionBadges } from '@/components/badges'
import { Button } from '@/components/ui/button'
import { buttonVariants } from '@/components/ui/button-variants'
import { Card, ErrorState, Skeleton } from '@/components/ui/primitives'
import { api } from '@/lib/api'
import { cn } from '@/lib/cn'
import { ms } from '@/lib/format'
import { DemoTraceSchema, type DemoStep, type DemoTrace } from '@/lib/schemas'

type Scenario = 'cache' | 'pii' | 'outage'

const stagger = (i: number) => ({ '--i': i }) as CSSProperties

const scenarios: { id: Scenario; icon: typeof DatabaseZap; title: string; body: string; steps: string }[] = [
  {
    id: 'cache',
    icon: DatabaseZap,
    title: 'Cache that knows ₹500 from ₹5000',
    body: 'Ask, ask again, reword, then change only the amount. Watch the exact hit, the semantic hit, and the entity guard refusing an unsafe match.',
    steps: '5 requests',
  },
  {
    id: 'pii',
    icon: Fingerprint,
    title: 'Personal data never leaves',
    body: 'A message with Aadhaar, PAN, phone and UPI ID. See what the provider received and what the user got back.',
    steps: '1 request',
  },
  {
    id: 'outage',
    icon: ServerCrash,
    title: 'Survive a provider outage',
    body: 'The primary provider fails for this run only. Requests fall back, then the circuit breaker opens and stops calling it.',
    steps: '6 requests',
  },
]

export function DemoPage() {
  const [active, setActive] = useState<Scenario>('cache')
  const run = useMutation({
    mutationFn: (s: Scenario) => api.post(`/api/v1/demo/scenarios/${s}/run`, DemoTraceSchema, {}),
  })
  const current = scenarios.find((s) => s.id === active)!

  return (
    <div className="relative">
      <div className="bg-grid pointer-events-none absolute inset-x-0 top-0 -z-10 h-96" aria-hidden />
      <div className="mx-auto max-w-7xl px-4 py-12 sm:px-6 lg:px-8 sm:py-16">
        <p className="animate-in text-sm font-semibold text-brand-600 dark:text-brand-400">Live demo</p>
        <h1 className="mt-2 animate-in text-3xl font-semibold tracking-tight sm:text-4xl" style={stagger(1)}>
          Watch the gateway work
        </h1>
        <p className="mt-3 max-w-3xl animate-in leading-relaxed text-zinc-600 dark:text-zinc-400" style={stagger(2)}>
          Each scenario sends real requests through the real gateway pipeline. The demo uses simulated providers, so it never
          spends API quota, and the latencies you see are measured, not scripted.
        </p>

        <div className="mt-8 grid gap-4 md:grid-cols-3" role="tablist" aria-label="Scenarios">
          {scenarios.map(({ id, icon: Icon, title, body, steps }, i) => {
            const selected = active === id
            return (
              <button
                key={id}
                type="button"
                role="tab"
                aria-selected={selected}
                onClick={() => {
                  setActive(id)
                  run.reset()
                }}
                style={stagger(i + 2)}
                className={cn(
                  'group relative animate-in cursor-pointer rounded-xl border p-5 text-left transition-all duration-200',
                  selected
                    ? 'border-brand-500 bg-brand-50/70 shadow-glow dark:bg-brand-500/10'
                    : 'border-zinc-200 bg-white hover:-translate-y-0.5 hover:border-zinc-300 hover:shadow-lift dark:border-zinc-800 dark:bg-zinc-900/60 dark:hover:border-zinc-700',
                )}
              >
                <div className="flex items-start justify-between">
                  <span
                    className={cn(
                      'grid size-9 place-items-center rounded-lg ring-1 ring-inset transition-colors',
                      selected
                        ? 'bg-brand-500 text-white ring-brand-500 dark:text-zinc-950'
                        : 'bg-zinc-50 text-brand-600 ring-zinc-200 group-hover:bg-brand-50 dark:bg-zinc-800 dark:text-brand-400 dark:ring-zinc-700',
                    )}
                  >
                    <Icon className="size-4.5" aria-hidden />
                  </span>
                  {selected ? (
                    <CheckCircle2 className="size-5 animate-scale-in text-brand-600 dark:text-brand-400" aria-hidden />
                  ) : (
                    <span className="text-xs text-zinc-400">{steps}</span>
                  )}
                </div>
                <p className="mt-4 font-semibold">{title}</p>
                <p className="mt-1.5 text-sm leading-relaxed text-zinc-600 dark:text-zinc-400">{body}</p>
              </button>
            )
          })}
        </div>

        <div className="mt-6 flex flex-wrap items-center gap-3">
          <Button size="lg" loading={run.isPending} onClick={() => run.mutate(active)}>
            {run.data ? <RotateCcw className="size-4" aria-hidden /> : <Play className="size-4" aria-hidden />}
            {run.data ? 'Run again' : 'Run scenario'}
          </Button>
          <Link to="/login?demo=1" className={cn(buttonVariants({ variant: 'secondary', size: 'lg' }), 'group')}>
            Watch it in the dashboard <ArrowRight className="size-4 group-hover:translate-x-0.5" aria-hidden />
          </Link>
          {run.isPending && (
            <span className="text-sm text-zinc-500" role="status">
              Sending {current.steps} through the pipeline…
            </span>
          )}
        </div>

        <div className="mt-8" aria-live="polite">
          {run.isPending && <RunSkeleton />}
          {run.isError && (
            <Card>
              <ErrorState error={run.error} onRetry={() => run.mutate(active)} />
            </Card>
          )}
          {run.data && !run.isPending && <TraceView trace={run.data} />}
          {run.isIdle && (
            <div className="rounded-xl border border-dashed border-zinc-300 px-6 py-12 text-center text-sm text-zinc-500 dark:border-zinc-700">
              Pick a scenario and press <span className="font-medium text-zinc-700 dark:text-zinc-300">Run scenario</span>. Each
              step appears with its cache outcome, provider attempts and measured latency.
            </div>
          )}
        </div>
      </div>
    </div>
  )
}

function RunSkeleton() {
  return (
    <div className="space-y-3">
      <Skeleton className="h-14 w-full" />
      {[0, 1, 2].map((i) => (
        <Skeleton key={i} className="h-28 w-full" />
      ))}
    </div>
  )
}

function TraceView({ trace }: { trace: DemoTrace }) {
  return (
    <div className="space-y-5">
      <div className="flex animate-in items-start gap-3 rounded-xl border border-brand-500/25 bg-brand-50/70 px-5 py-4 dark:bg-brand-500/10">
        <CheckCircle2 className="mt-0.5 size-5 shrink-0 text-brand-600 dark:text-brand-400" aria-hidden />
        <p className="font-medium text-brand-900 dark:text-brand-100">{trace.summary}</p>
      </div>
      {trace.scenario === 'pii' ? (
        trace.steps.map((s) => <PiiStep key={s.requestId} step={s} />)
      ) : (
        <ol className="relative space-y-3 pl-10 before:absolute before:top-4 before:bottom-4 before:left-[15px] before:w-px before:bg-zinc-200 dark:before:bg-zinc-800">
          {trace.steps.map((s, i) => (
            <li key={s.requestId} className="relative animate-in" style={stagger(i + 1)}>
              <span className="absolute top-5 -left-10 grid size-8 place-items-center rounded-full border border-zinc-200 bg-white text-xs font-semibold tabular-nums text-zinc-600 shadow-soft dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-300">
                {i + 1}
              </span>
              <StepCard step={s} scenario={trace.scenario} />
            </li>
          ))}
        </ol>
      )}
    </div>
  )
}

function StepCard({ step, scenario }: { step: DemoStep; scenario: string }) {
  const fromCache = step.cacheOutcome === 'exact' || step.cacheOutcome === 'semantic'
  return (
    <Card interactive className="p-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="font-medium">{step.label}</p>
        <div className="flex flex-wrap items-center gap-2">
          {scenario === 'cache' ? (
            <CacheBadge outcome={step.cacheOutcome} />
          ) : (
            step.attempts.map((a, i) => <AttemptBadge key={i} attempt={a} />)
          )}
          <span
            className={cn(
              'rounded-md px-2 py-0.5 font-mono text-sm font-semibold tabular-nums',
              fromCache
                ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-500/10 dark:text-emerald-300'
                : 'bg-zinc-100 text-zinc-700 dark:bg-zinc-800 dark:text-zinc-300',
            )}
          >
            {ms(step.latencyMs)}
          </span>
        </div>
      </div>
      <p className="mt-3 rounded-lg border border-zinc-100 bg-zinc-50 px-3 py-2 font-mono text-sm dark:border-zinc-800 dark:bg-zinc-950">
        “{step.prompt}”
      </p>
      {scenario === 'cache' && step.similarity != null && step.cacheOutcome !== 'exact' && (
        <div className="mt-3 flex flex-wrap items-center gap-x-3 gap-y-1.5 text-sm text-zinc-500">
          <span>
            Closest cached prompt: <span className="font-mono">“{step.comparedWith ?? '—'}”</span>
          </span>
          <span className="inline-flex items-center gap-2">
            <span className="h-1.5 w-20 overflow-hidden rounded-full bg-zinc-200 dark:bg-zinc-800" aria-hidden>
              <span
                className="block h-full rounded-full bg-brand-500"
                style={{ width: `${Math.max(0, Math.min(1, step.similarity)) * 100}%` }}
              />
            </span>
            similarity <span className="font-semibold tabular-nums text-zinc-700 dark:text-zinc-300">{step.similarity.toFixed(3)}</span>
          </span>
        </div>
      )}
      {step.note && <p className="mt-2 text-sm text-zinc-600 dark:text-zinc-400">{step.note}</p>}
    </Card>
  )
}

function Panel({ title, children, tone, i }: { title: string; children: ReactNode; tone: 'warn' | 'ok'; i: number }) {
  return (
    <div
      style={stagger(i)}
      className={cn(
        'animate-in rounded-xl border p-4',
        tone === 'warn'
          ? 'border-violet-200 bg-violet-50/60 dark:border-violet-900 dark:bg-violet-950/30'
          : 'border-emerald-200 bg-emerald-50/60 dark:border-emerald-900 dark:bg-emerald-950/30',
      )}
    >
      <p className="text-xs font-semibold tracking-wide text-zinc-500 uppercase">{title}</p>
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
      <Panel title="1. User sent" tone="ok" i={0}>
        {step.prompt}
      </Panel>
      <div className="grid gap-4 md:grid-cols-2">
        <Panel title="2. Provider received" tone="warn" i={1}>
          {step.providerSaw}
        </Panel>
        <Panel title="3. Provider replied" tone="warn" i={2}>
          {step.providerReplied}
        </Panel>
      </div>
      <Panel title="4. User received (restored by Prahari)" tone="ok" i={3}>
        {step.userSaw}
      </Panel>
    </Card>
  )
}
