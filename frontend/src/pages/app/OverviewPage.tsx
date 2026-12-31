import { useQuery } from '@tanstack/react-query'
import { Activity, ArrowRight, Gauge, IndianRupee, PiggyBank, Radio, ShieldCheck, Shuffle, Timer, Zap } from 'lucide-react'
import { useState, type CSSProperties, type ReactNode } from 'react'
import { Link } from 'react-router'
import { z } from 'zod'
import { CacheBadge, StatusBadge } from '@/components/badges'
import { TimeSeriesChart } from '@/components/charts/TimeSeriesChart'
import { Badge, Card, CardHeader, EmptyState, ErrorState, PageHeader, Segmented, Skeleton, StaleNotice, Stat } from '@/components/ui/primitives'
import { useLiveEvents, type LiveStatus } from '@/hooks/useLiveEvents'
import { api } from '@/lib/api'
import { cn } from '@/lib/cn'
import { count, inr, ms, pct, relativeTime } from '@/lib/format'
import { MetricsSummarySchema, PointSchema } from '@/lib/schemas'

type Range = '1h' | '24h' | '7d'
const ranges: { value: Range; label: string }[] = [
  { value: '1h', label: 'Last hour' },
  { value: '24h', label: 'Last 24 hours' },
  { value: '7d', label: 'Last 7 days' },
]

const st = (i: number) => ({ '--i': i }) as CSSProperties

export function OverviewPage() {
  const [range, setRange] = useState<Range>('24h')
  const summary = useQuery({
    queryKey: ['metrics', 'summary', range],
    queryFn: () => api.get(`/api/v1/metrics/summary?range=${range}`, MetricsSummarySchema),
  })
  const series = useQuery({
    queryKey: ['metrics', 'timeseries', range],
    queryFn: () => api.get(`/api/v1/metrics/timeseries?range=${range}`, z.array(PointSchema)),
  })
  const live = useLiveEvents([['metrics']])

  return (
    <div>
      <PageHeader
        title="Overview"
        description="Spend, savings, latency and protection across every request through the gateway."
        action={<Segmented label="Time range" value={range} onChange={setRange} options={ranges} />}
      />

      {summary.isRefetchError && <StaleNotice error={summary.error} onRetry={() => void summary.refetch()} />}
      {summary.isLoadingError ? (
        <Card>
          <ErrorState error={summary.error} onRetry={() => void summary.refetch()} />
        </Card>
      ) : summary.isPending ? (
        <div className="grid grid-cols-2 gap-3 sm:gap-4 lg:grid-cols-4">
          <Skeleton className="col-span-2 h-64 rounded-xl lg:row-span-2" />
          <Skeleton className="col-span-2 h-[7.5rem] rounded-xl" />
          {Array.from({ length: 6 }, (_, i) => (
            <Skeleton key={i} className="h-[7.5rem] rounded-xl" />
          ))}
        </div>
      ) : (
        <div className="grid grid-cols-2 gap-3 sm:gap-4 lg:grid-cols-4">
          {/* The headline figure gets the headline tile; everything else reads around it. */}
          <Card className="dark col-span-2 flex animate-in flex-col justify-between gap-10 border-0 bg-brand-900 p-6 text-brand-100 lg:row-span-2 dark:bg-brand-900" style={st(0)}>
            <p className="flex items-center justify-between text-sm font-medium">
              Saved
              <PiggyBank className="size-5" aria-hidden />
            </p>
            <div>
              <p className="font-display text-7xl leading-[0.85] tracking-tight text-white tabular-nums sm:text-8xl">{inr(summary.data.savedInr)}</p>
              <p className="mt-4 text-sm">Estimated at list price</p>
            </div>
          </Card>
          <Stat
            style={st(1)}
            className="col-span-2"
            icon={Zap}
            tone="brand"
            label="Cache hit rate"
            value={pct(summary.data.cacheHitRate)}
            hint={`${count(summary.data.cacheHits)} hits · ${count(summary.data.guardBlocked)} unsafe matches refused`}
            accent
          />
          <Stat style={st(2)} icon={Activity} tone="sky" label="Requests" value={count(summary.data.requests)} hint={`${count(summary.data.errors)} errors`} />
          <Stat style={st(3)} icon={IndianRupee} tone="rose" label="Spent" value={inr(summary.data.costInr)} hint="Estimated at list price" />
          <Stat style={st(4)} icon={Timer} tone="zinc" label="p95 latency" value={ms(summary.data.p95LatencyMs)} hint={`p50 ${ms(summary.data.p50LatencyMs)}`} />
          <Stat
            style={st(5)}
            icon={Gauge}
            tone="sky"
            label="p95 cache hit"
            value={ms(summary.data.p95CacheHitMs)}
            hint={`vs provider calls ${ms(summary.data.p95ProviderMs)}`}
          />
          <Stat style={st(6)} icon={ShieldCheck} tone="violet" label="PII values masked" value={count(summary.data.redactions)} hint="Never sent to a provider" />
          <Stat style={st(7)} icon={Shuffle} tone="amber" label="Failovers" value={count(summary.data.fallbacks)} hint="Saved by a fallback provider" />
        </div>
      )}

      <div className="mt-6 grid gap-6 xl:grid-cols-2">
        <Card className="animate-in" style={st(8)}>
          <CardHeader title="Requests and cache hits" description="The teal area is provider calls you did not pay for." />
          <div className="p-4">
            <ChartBody query={series} render={(data) => (
              <TimeSeriesChart
                ariaLabel="Requests and cache hits over time"
                range={range}
                xKey="bucket"
                data={data}
                series={[
                  { key: 'requests', label: 'Requests', color: '#38bdf8' },
                  { key: 'cacheHits', label: 'Cache hits', color: '#149f88' },
                ]}
              />
            )} />
          </div>
        </Card>
        <Card className="animate-in" style={st(9)}>
          <CardHeader title="Cost and savings (₹)" />
          <div className="p-4">
            <ChartBody query={series} render={(data) => (
              <TimeSeriesChart
                ariaLabel="Cost and savings over time"
                range={range}
                xKey="bucket"
                data={data}
                valueFormatter={(v) => (v >= 100 ? `₹${Math.round(v).toLocaleString('en-IN')}` : inr(v))}
                series={[
                  { key: 'costInr', label: 'Spent', color: '#fb7185' },
                  { key: 'savedInr', label: 'Saved', color: '#149f88' },
                ]}
              />
            )} />
          </div>
        </Card>
      </div>

      <Card className="mt-6 animate-in overflow-hidden" style={st(10)}>
        <CardHeader
          title="Live requests"
          description="Pushed by the gateway the moment each request finishes."
          action={<LiveIndicator status={live.status} />}
        />
        {live.events.length === 0 ? (
          <EmptyState
            icon={Radio}
            title="Waiting for traffic"
            description="Run a scenario on the live demo page or call the API, and requests appear here instantly."
            action={
              <Link className="mt-1 inline-flex items-center gap-1 text-sm font-medium text-brand-700 hover:underline dark:text-brand-400" to="/demo">
                Open the live demo <ArrowRight className="size-3.5" aria-hidden />
              </Link>
            }
          />
        ) : (
          <ul className="divide-y divide-zinc-100 dark:divide-zinc-800">
            {live.events.map((e) => {
              const masked = Object.values(e.redactionCounts).reduce((a, b) => a + b, 0)
              return (
                <li key={e.id} className="animate-[fade-up_0.45s_var(--ease-out-expo)_both]">
                  <Link
                    to={`/app/requests/${e.id}`}
                    className="group flex flex-wrap items-center gap-x-3 gap-y-1.5 px-5 py-3 text-sm transition-colors hover:bg-zinc-50 dark:hover:bg-zinc-800/40"
                  >
                    <span className="w-16 shrink-0 text-xs tabular-nums text-zinc-500">{relativeTime(e.createdAt)}</span>
                    <span className="font-mono text-xs font-medium">{e.modelAlias}</span>
                    <CacheBadge outcome={e.cacheOutcome} />
                    {masked > 0 && <Badge tone="violet">{masked} PII masked</Badge>}
                    {e.fallbackChain.length > 1 && <Badge tone="amber">failover</Badge>}
                    <span className="hidden font-mono text-xs text-zinc-500 sm:inline">{e.provider ?? '—'}</span>
                    <span className="ml-auto tabular-nums text-zinc-700 dark:text-zinc-300">{ms(e.latencyMs)}</span>
                    <StatusBadge status={e.status} httpStatus={e.httpStatus} />
                    <ArrowRight className="size-4 text-zinc-300 transition-transform group-hover:translate-x-0.5 group-hover:text-brand-500 dark:text-zinc-600" aria-hidden />
                  </Link>
                </li>
              )
            })}
          </ul>
        )}
      </Card>
    </div>
  )
}

type SeriesQuery = ReturnType<typeof useQuery<z.infer<typeof PointSchema>[]>>

function ChartBody({ query, render }: { query: SeriesQuery; render: (data: Record<string, number | string | null>[]) => ReactNode }) {
  if (query.isPending) return <Skeleton className="h-64 w-full" />
  if (query.isLoadingError) return <ErrorState error={query.error} onRetry={() => void query.refetch()} />
  if (query.data.length === 0) return <EmptyState icon={Activity} title="No requests in this range" description="Charts fill in as traffic arrives." />
  return <>{render(query.data)}</>
}

function LiveIndicator({ status }: { status: LiveStatus }) {
  const label = status === 'live' ? 'Live' : status === 'connecting' ? 'Connecting' : 'Reconnecting'
  const live = status === 'live'
  return (
    <span
      role="status"
      className={cn(
        'inline-flex items-center gap-2 rounded-full border px-2.5 py-1 text-xs font-medium',
        live
          ? 'border-emerald-200 bg-emerald-50 text-emerald-700 dark:border-emerald-500/20 dark:bg-emerald-500/10 dark:text-emerald-300'
          : 'border-amber-200 bg-amber-50 text-amber-700 dark:border-amber-500/20 dark:bg-amber-500/10 dark:text-amber-300',
      )}
    >
      <span className="relative flex size-2">
        {live && <span className="absolute inline-flex size-full animate-ping-slow rounded-full bg-emerald-500" aria-hidden />}
        <span className={cn('relative inline-flex size-2 rounded-full', live ? 'bg-emerald-500' : 'bg-amber-500')} aria-hidden />
      </span>
      {label}
    </span>
  )
}
