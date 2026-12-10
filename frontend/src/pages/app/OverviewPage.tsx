import { useQuery } from '@tanstack/react-query'
import { Radio } from 'lucide-react'
import { useState, type ReactNode } from 'react'
import { Link } from 'react-router'
import { z } from 'zod'
import { CacheBadge, StatusBadge } from '@/components/badges'
import { TimeSeriesChart } from '@/components/charts/TimeSeriesChart'
import { Badge, Card, CardHeader, EmptyState, ErrorState, PageHeader, Skeleton, Stat } from '@/components/ui/primitives'
import { useLiveEvents, type LiveStatus } from '@/hooks/useLiveEvents'
import { api } from '@/lib/api'
import { cn } from '@/lib/cn'
import { count, inr, ms, pct, relativeTime } from '@/lib/format'
import { MetricsSummarySchema, PointSchema } from '@/lib/schemas'

type Range = '1h' | '24h' | '7d'
const ranges: { id: Range; label: string }[] = [
  { id: '1h', label: 'Last hour' },
  { id: '24h', label: 'Last 24 hours' },
  { id: '7d', label: 'Last 7 days' },
]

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
        action={
          <div role="radiogroup" aria-label="Time range" className="inline-flex rounded-lg border border-slate-200 bg-white p-1 dark:border-slate-800 dark:bg-slate-900">
            {ranges.map((r) => (
              <button
                key={r.id}
                role="radio"
                aria-checked={range === r.id}
                onClick={() => setRange(r.id)}
                className={cn(
                  'cursor-pointer rounded-md px-3 py-1.5 text-sm font-medium text-slate-600 dark:text-slate-300',
                  range === r.id && 'bg-brand-600 text-white dark:text-white',
                )}
              >
                {r.label}
              </button>
            ))}
          </div>
        }
      />

      {summary.isError ? (
        <Card>
          <ErrorState error={summary.error} onRetry={() => void summary.refetch()} />
        </Card>
      ) : summary.isPending ? (
        <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
          {Array.from({ length: 8 }, (_, i) => (
            <Skeleton key={i} className="h-28 rounded-xl" />
          ))}
        </div>
      ) : (
        <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
          <Stat label="Requests" value={count(summary.data.requests)} hint={`${count(summary.data.errors)} errors`} />
          <Stat
            label="Cache hit rate"
            value={pct(summary.data.cacheHitRate)}
            hint={`${count(summary.data.cacheHits)} hits · ${count(summary.data.guardBlocked)} unsafe matches refused`}
            accent
          />
          <Stat label="Saved" value={inr(summary.data.savedInr)} hint="Estimated at list price" accent />
          <Stat label="Spent" value={inr(summary.data.costInr)} hint="Estimated at list price" />
          <Stat
            label="p95 latency"
            value={ms(summary.data.p95LatencyMs)}
            hint={`p50 ${ms(summary.data.p50LatencyMs)}`}
          />
          <Stat
            label="p95 cache hit vs provider"
            value={ms(summary.data.p95CacheHitMs)}
            hint={`Provider calls: ${ms(summary.data.p95ProviderMs)}`}
          />
          <Stat label="PII values masked" value={count(summary.data.redactions)} hint="Never sent to a provider" />
          <Stat label="Failovers" value={count(summary.data.fallbacks)} hint="Requests saved by a fallback provider" />
        </div>
      )}

      <div className="mt-6 grid gap-6 xl:grid-cols-2">
        <Card>
          <CardHeader title="Requests and cache hits" description="Every bar of green is a provider call you did not pay for." />
          <div className="p-4">
            <ChartBody query={series} render={(data) => (
              <TimeSeriesChart
                ariaLabel="Requests and cache hits over time"
                range={range}
                xKey="bucket"
                data={data}
                series={[
                  { key: 'requests', label: 'Requests', color: '#0ea5e9' },
                  { key: 'cacheHits', label: 'Cache hits', color: '#149f88' },
                ]}
              />
            )} />
          </div>
        </Card>
        <Card>
          <CardHeader title="Cost and savings (₹)" description="Estimated at list price per model." />
          <div className="p-4">
            <ChartBody query={series} render={(data) => (
              <TimeSeriesChart
                ariaLabel="Cost and savings over time"
                range={range}
                xKey="bucket"
                data={data}
                valueFormatter={(v) => `₹${v.toFixed(v < 1 ? 3 : 2)}`}
                series={[
                  { key: 'costInr', label: 'Spent', color: '#f43f5e' },
                  { key: 'savedInr', label: 'Saved', color: '#149f88' },
                ]}
              />
            )} />
          </div>
        </Card>
      </div>

      <Card className="mt-6">
        <CardHeader
          title="Live requests"
          description="Pushed by the gateway as requests finish."
          action={<LiveIndicator status={live.status} />}
        />
        {live.events.length === 0 ? (
          <EmptyState
            title="Waiting for traffic"
            description="Run a scenario on the live demo page or call the API, and requests appear here instantly."
            action={<Link className="text-sm font-medium text-brand-700 underline dark:text-brand-400" to="/demo">Open the live demo</Link>}
          />
        ) : (
          <ul className="divide-y divide-slate-100 dark:divide-slate-800">
            {live.events.map((e) => (
              <li key={e.id} className="flex flex-wrap items-center gap-x-4 gap-y-1 px-5 py-3 text-sm">
                <span className="w-16 text-slate-500">{relativeTime(e.createdAt)}</span>
                <span className="font-medium">{e.modelAlias}</span>
                <CacheBadge outcome={e.cacheOutcome} />
                {Object.keys(e.redactionCounts).length > 0 && (
                  <Badge tone="violet">{Object.values(e.redactionCounts).reduce((a, b) => a + b, 0)} PII masked</Badge>
                )}
                {e.fallbackChain.length > 1 && <Badge tone="amber">failover</Badge>}
                <span className="text-slate-500">{e.provider ?? '—'}</span>
                <span className="ml-auto tabular-nums">{ms(e.latencyMs)}</span>
                <StatusBadge status={e.status} httpStatus={e.httpStatus} />
              </li>
            ))}
          </ul>
        )}
      </Card>
    </div>
  )
}

type SeriesQuery = ReturnType<typeof useQuery<z.infer<typeof PointSchema>[]>>

function ChartBody({ query, render }: { query: SeriesQuery; render: (data: Record<string, number | string | null>[]) => ReactNode }) {
  if (query.isPending) return <Skeleton className="h-64 w-full" />
  if (query.isError) return <ErrorState error={query.error} onRetry={() => void query.refetch()} />
  if (query.data.length === 0) return <EmptyState title="No requests in this range" description="Charts fill in as traffic arrives." />
  return <>{render(query.data)}</>
}

function LiveIndicator({ status }: { status: LiveStatus }) {
  const label = status === 'live' ? 'Live' : status === 'connecting' ? 'Connecting' : 'Reconnecting'
  return (
    <span className="inline-flex items-center gap-2 text-sm text-slate-500" role="status">
      <Radio className={cn('size-4', status === 'live' ? 'animate-pulse text-emerald-500' : 'text-amber-500')} aria-hidden />
      {label}
    </span>
  )
}
