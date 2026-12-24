import { useMutation } from '@tanstack/react-query'
import { ArrowRight, CheckCircle2, DatabaseZap, FastForward, Fingerprint, Play, RotateCcw, ServerCrash } from 'lucide-react'
import { useRef, useState, type CSSProperties } from 'react'
import { Link, useSearchParams } from 'react-router'
import { CircuitMeter, PiiPhase, ResultSummary, StepResult, StepRow, type RowState } from '@/components/demo/DemoViews'
import { describeStep, PLANS, revealDelay, type Scenario } from '@/components/demo/story'
import { usePlayback } from '@/components/demo/usePlayback'
import { Button } from '@/components/ui/button'
import { buttonVariants } from '@/components/ui/button-variants'
import { Card, ErrorState } from '@/components/ui/primitives'
import { api } from '@/lib/api'
import { cn } from '@/lib/cn'
import { ms } from '@/lib/format'
import { DemoTraceSchema, type DemoTrace } from '@/lib/schemas'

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
  // /demo?scenario=pii opens with that scenario selected; it still waits for the visitor to run it.
  const [params] = useSearchParams()
  const [active, setActive] = useState<Scenario>(() => scenarios.find((s) => s.id === params.get('scenario'))?.id ?? 'cache')
  const run = useMutation({
    mutationFn: (s: Scenario) => api.post(`/api/v1/demo/scenarios/${s}/run`, DemoTraceSchema, {}),
  })
  const current = scenarios.find((s) => s.id === active)!
  const trace = run.data && !run.isPending ? run.data : undefined
  const plan = PLANS[active]
  // The first row waited for the network already; later rows take their measured latency.
  const delays = trace ? (trace.scenario === 'pii' ? [300, 1100, 1100, 1100] : trace.steps.map((s, i) => (i === 0 ? 300 : revealDelay(s)))) : []
  const playback = usePlayback(trace, delays)
  const walkthrough = useRef<HTMLDivElement>(null)

  const start = () => {
    run.mutate(active)
    walkthrough.current?.scrollIntoView({ behavior: 'smooth', block: 'start' })
  }

  return (
    <div className="relative">
      <div className="bg-lanes pointer-events-none absolute inset-x-0 top-0 -z-10 h-96" aria-hidden />
      <div className="mx-auto max-w-7xl px-4 py-12 sm:px-6 lg:px-8 sm:py-16">
        <p className="label-mono animate-in text-brand-700 dark:text-brand-300">Live demo</p>
        <h1 className="mt-2 animate-in font-display text-5xl leading-none tracking-tight sm:text-7xl" style={stagger(1)}>
          Watch the gateway work
        </h1>
        <p className="mt-3 max-w-3xl animate-in leading-relaxed text-zinc-600 dark:text-zinc-400" style={stagger(2)}>
          Pick a scenario and run it. Real requests go through the real gateway, one step at a time, and you see what Prahari did
          at each step. Simulated AI providers answer, so no API quota is spent; every latency is measured.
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
                disabled={run.isPending}
                onClick={() => {
                  setActive(id)
                  run.reset()
                }}
                style={stagger(i + 2)}
                className={cn(
                  'group relative flex animate-in cursor-pointer flex-col justify-start rounded-xl border p-5 text-left transition-all duration-200 disabled:cursor-not-allowed',
                  selected
                    ? 'border-brand-500 bg-brand-50/70 shadow-glow dark:bg-brand-500/10'
                    : 'border-zinc-200 bg-white hover:-translate-y-0.5 hover:border-zinc-300 hover:shadow-lift disabled:opacity-60 disabled:hover:translate-y-0 dark:border-zinc-800 dark:bg-zinc-900/60 dark:hover:border-zinc-700',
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
                  <span className="flex items-center gap-2 text-xs text-zinc-500">
                    {steps}
                    {selected && <CheckCircle2 className="size-5 animate-scale-in text-brand-600 dark:text-brand-400" aria-hidden />}
                  </span>
                </div>
                <p className="mt-4 font-semibold">{title}</p>
                <p className="mt-1.5 text-sm leading-relaxed text-zinc-600 dark:text-zinc-400">{body}</p>
              </button>
            )
          })}
        </div>

        <div className="mt-6 flex flex-wrap items-center gap-3">
          <Button size="lg" loading={run.isPending} disabled={playback.playing} onClick={start}>
            {trace ? <RotateCcw className="size-4" aria-hidden /> : <Play className="size-4" aria-hidden />}
            {trace ? 'Run again' : 'Run scenario'}
          </Button>
          <Link to="/login?demo=1" className={cn(buttonVariants({ variant: 'secondary', size: 'lg' }), 'group')}>
            Watch it in the dashboard <ArrowRight className="size-4 group-hover:translate-x-0.5" aria-hidden />
          </Link>
        </div>

        <div ref={walkthrough} className="mt-10 scroll-mt-24">
          <WalkthroughHeader
            title={current.title}
            trace={trace}
            pending={run.isPending}
            revealed={playback.revealed}
            total={plan.length}
            playing={playback.playing}
            onSkip={playback.skip}
          />

          {run.isError ? (
            <Card className="mt-4">
              <ErrorState error={run.error} onRetry={start} />
            </Card>
          ) : (
            <>
              {active === 'outage' && trace?.scenario === 'outage' && <CircuitMeter steps={trace.steps} revealed={playback.revealed} />}
              <ol className="relative mt-4 space-y-3 pl-11 before:absolute before:top-6 before:bottom-6 before:left-[15px] before:w-px before:bg-zinc-200 dark:before:bg-zinc-800">
                {plan.map((p, i) => {
                  const state: RowState =
                    trace && i < playback.revealed
                      ? 'done'
                      : (run.isPending && i === 0) || (trace && playback.playing && i === playback.revealed)
                        ? 'running'
                        : 'planned'
                  const step = trace && trace.scenario !== 'pii' ? trace.steps[i] : undefined
                  return (
                    <StepRow key={`${active}-${i}`} index={i} plan={p} state={state} tone={step ? describeStep(step).tone : rowTone(i)}>
                      {trace?.scenario === 'pii' && trace.steps[0] ? <PiiPhase step={trace.steps[0]} phase={i} /> : step ? <StepResult step={step} plan={p} /> : null}
                    </StepRow>
                  )
                })}
              </ol>
              {trace && playback.done && <ResultSummary trace={trace} onRunAgain={start} />}
            </>
          )}
        </div>
      </div>
    </div>
  )
}

/** Bubble colours for the PII phases: customer, Prahari, AI, customer. */
function rowTone(i: number) {
  return (['provider', 'skip', 'fallback', 'cache'] as const)[i] ?? 'provider'
}

function WalkthroughHeader({
  title,
  trace,
  pending,
  revealed,
  total,
  playing,
  onSkip,
}: {
  title: string
  trace: DemoTrace | undefined
  pending: boolean
  revealed: number
  total: number
  playing: boolean
  onSkip: () => void
}) {
  let status: string
  if (pending) status = 'Sending the requests through the gateway…'
  else if (trace && playing) status = `Step ${Math.min(revealed + 1, total)} of ${total}`
  else if (trace) status = `Done: ${trace.steps.length} ${trace.steps.length === 1 ? 'request' : 'requests'}, total ${ms(trace.steps.reduce((n, s) => n + s.latencyMs, 0))}`
  else status = 'What will happen when you run it'
  const progress = trace ? revealed / total : 0
  return (
    <div>
      <div className="flex flex-wrap items-end justify-between gap-3">
        <div>
          <h2 className="sr-only">{title}</h2>
          <p className="font-display text-3xl tracking-tight" role="status" aria-live="polite">
            {status}
          </p>
        </div>
        {playing && (
          <Button variant="ghost" size="sm" onClick={onSkip}>
            <FastForward className="size-4" aria-hidden /> Show all steps
          </Button>
        )}
      </div>
      <div className="mt-3 h-1 overflow-hidden rounded-full bg-zinc-200 dark:bg-zinc-800" aria-hidden>
        <div
          className={cn('h-full rounded-full bg-brand-500 transition-[width] duration-500 ease-out', pending && 'w-1/12 animate-pulse')}
          style={pending ? undefined : { width: `${progress * 100}%` }}
        />
      </div>
    </div>
  )
}
