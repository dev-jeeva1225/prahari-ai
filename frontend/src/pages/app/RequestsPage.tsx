import { useInfiniteQuery, useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link, useNavigate } from 'react-router'
import { Activity, FilterX } from 'lucide-react'
import { z } from 'zod'
import { CacheBadge, RedactionBadges, StatusBadge } from '@/components/badges'
import { Button } from '@/components/ui/button'
import { Badge, Card, EmptyState, ErrorState, PageHeader, Select, Skeleton, StaleNotice } from '@/components/ui/primitives'
import { useLiveEvents } from '@/hooks/useLiveEvents'
import { cn } from '@/lib/cn'
import { api } from '@/lib/api'
import { inr, ms, relativeTime } from '@/lib/format'
import { DemoModelSchema, RequestPageSchema } from '@/lib/schemas'

const cacheOptions = [
  ['', 'Any cache result'],
  ['exact', 'Exact hit'],
  ['semantic', 'Semantic hit'],
  ['miss', 'Miss'],
  ['guard_blocked', 'Guard refused'],
  ['bypass', 'No cache'],
] as const

/** Refetch the request list when the gateway pushes a new request over the live feed. */
const LIVE_REFRESH_KEYS = [['requests']] as const

export function RequestsPage() {
  const [model, setModel] = useState('')
  const [status, setStatus] = useState('')
  const [cache, setCache] = useState('')

  const models = useQuery({
    queryKey: ['demo-models'],
    queryFn: () => api.get('/api/v1/demo/models', z.array(DemoModelSchema)),
    staleTime: 5 * 60_000,
  })

  const requests = useInfiniteQuery({
    queryKey: ['requests', { model, status, cache }],
    initialPageParam: null as string | null,
    queryFn: ({ pageParam }) => {
      const params = new URLSearchParams({ limit: '50' })
      if (pageParam) params.set('cursor', pageParam)
      if (model) params.set('model', model)
      if (status) params.set('status', status)
      if (cache) params.set('cache', cache)
      return api.get(`/api/v1/requests?${params}`, RequestPageSchema)
    },
    getNextPageParam: (last) => last.nextCursor,
  })
  useLiveEvents(LIVE_REFRESH_KEYS)

  const rows = requests.data?.pages.flatMap((p) => p.items) ?? []
  const navigate = useNavigate()
  const filtered = Boolean(model || status || cache)
  const clearFilters = () => {
    setModel('')
    setStatus('')
    setCache('')
  }

  return (
    <div>
      <PageHeader title="Requests" description="Every call through the gateway. Content is stored redacted, and only when the policy allows it." />

      <div className="mb-4 flex animate-in flex-wrap items-center gap-2 rounded-xl border border-zinc-200/80 bg-white/60 p-2 dark:border-zinc-800 dark:bg-zinc-900/40" style={{ '--i': 1 } as React.CSSProperties}>
        <Select className="h-9" aria-label="Filter by model" value={model} onChange={(e) => setModel(e.target.value)}>
          <option value="">All models</option>
          {models.data?.map((m) => (
            <option key={m.id} value={m.id}>
              {m.id}
            </option>
          ))}
        </Select>
        <Select className="h-9" aria-label="Filter by status" value={status} onChange={(e) => setStatus(e.target.value)}>
          <option value="">Any status</option>
          <option value="success">Success</option>
          <option value="error">Error</option>
        </Select>
        <Select className="h-9" aria-label="Filter by cache result" value={cache} onChange={(e) => setCache(e.target.value)}>
          {cacheOptions.map(([value, label]) => (
            <option key={value} value={value}>
              {label}
            </option>
          ))}
        </Select>
        {filtered && (
          <Button variant="ghost" size="sm" onClick={clearFilters} className="ml-auto">
            <FilterX className="size-4" aria-hidden /> Clear filters
          </Button>
        )}
        {requests.data && (
          <span className={cn('text-xs text-zinc-500 tabular-nums', !filtered && 'ml-auto')} aria-live="polite">
            {rows.length}
            {requests.hasNextPage ? '+' : ''} shown
          </span>
        )}
      </div>

      <Card className="animate-in overflow-hidden" style={{ '--i': 2 } as React.CSSProperties}>
        {requests.isPending ? (
          <div className="divide-y divide-zinc-100 dark:divide-zinc-800" aria-label="Loading requests">
            {Array.from({ length: 8 }, (_, i) => (
              <div key={i} className="flex items-center gap-6 px-4 py-3.5">
                <Skeleton className="h-4 w-16" />
                <Skeleton className="h-4 w-24" />
                <Skeleton className="h-5 w-24 rounded-md" />
                <Skeleton className="ml-auto h-4 w-14" />
                <Skeleton className="h-5 w-12 rounded-md" />
              </div>
            ))}
          </div>
        ) : requests.isLoadingError ? (
          <ErrorState error={requests.error} onRetry={() => void requests.refetch()} />
        ) : rows.length === 0 ? (
          <EmptyState
            icon={Activity}
            title="No requests match"
            description="Change the filters, or generate traffic from the live demo."
            action={
              filtered ? (
                <Button variant="secondary" size="sm" onClick={clearFilters} className="mt-2">
                  <FilterX className="size-4" aria-hidden /> Clear filters
                </Button>
              ) : (
                <Link to="/demo" className="mt-1 text-sm font-medium text-brand-700 hover:underline dark:text-brand-400">
                  Open the live demo
                </Link>
              )
            }
          />
        ) : (
          <>
          {/* Phones: one card per request, so nothing hides behind a sideways scroll. */}
          <ul className="divide-y divide-zinc-100 md:hidden dark:divide-zinc-800">
            {rows.map((r) => (
              <li key={r.id}>
                <Link to={`/app/requests/${r.id}`} className="block space-y-2.5 px-4 py-4 active:bg-zinc-50 dark:active:bg-zinc-800/40">
                  <span className="flex items-center justify-between gap-3">
                    <span className="font-mono text-sm font-medium">{r.modelAlias}</span>
                    <StatusBadge status={r.status} httpStatus={r.httpStatus} />
                  </span>
                  <span className="flex flex-wrap items-center gap-1.5">
                    <CacheBadge outcome={r.cacheOutcome} />
                    {Object.keys(r.redactionCounts).length > 0 && <RedactionBadges counts={r.redactionCounts} />}
                    {r.attempts > 1 && <Badge tone="amber">{r.attempts} attempts</Badge>}
                  </span>
                  <span className="flex justify-between gap-3 text-xs text-zinc-500 tabular-nums">
                    <span>{relativeTime(r.createdAt)} · {r.provider ?? 'no provider'}</span>
                    <span>{ms(r.latencyMs)} · {inr(r.costInr)}</span>
                  </span>
                </Link>
              </li>
            ))}
          </ul>
          <div className="hidden max-h-[70vh] overflow-auto md:block">
            <table className="w-full text-left text-sm">
              <thead className="sticky top-0 z-10 border-b border-zinc-200 bg-zinc-50/95 text-[11px] uppercase tracking-wider text-zinc-500 backdrop-blur dark:border-zinc-800 dark:bg-zinc-900/95">
                <tr>
                  <th scope="col" className="px-4 py-3 font-medium">Time</th>
                  <th scope="col" className="px-4 py-3 font-medium">Model</th>
                  <th scope="col" className="px-4 py-3 font-medium">Provider</th>
                  <th scope="col" className="px-4 py-3 font-medium">Cache</th>
                  <th scope="col" className="px-4 py-3 font-medium">PII masked</th>
                  <th scope="col" className="px-4 py-3 text-right font-medium">Attempts</th>
                  <th scope="col" className="px-4 py-3 text-right font-medium">Latency</th>
                  <th scope="col" className="px-4 py-3 text-right font-medium">Cost</th>
                  <th scope="col" className="px-4 py-3 font-medium">Status</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-zinc-100 dark:divide-zinc-800">
                {rows.map((r) => (
                  <tr
                    key={r.id}
                    onClick={(e) => {
                      if ((e.target as HTMLElement).closest('a')) return
                      navigate(`/app/requests/${r.id}`)
                    }}
                    className="group cursor-pointer transition-colors hover:bg-brand-50/50 dark:hover:bg-brand-500/[0.06]"
                  >
                    <td className="px-4 py-3 whitespace-nowrap">
                      <Link
                        to={`/app/requests/${r.id}`}
                        className="font-medium text-zinc-900 decoration-brand-500/50 underline-offset-4 group-hover:text-brand-700 group-hover:underline dark:text-zinc-100 dark:group-hover:text-brand-400"
                        title={new Date(r.createdAt).toLocaleString('en-IN')}
                      >
                        {relativeTime(r.createdAt)}
                      </Link>
                    </td>
                    <td className="px-4 py-3 whitespace-nowrap"><Badge tone="neutral" className="font-mono">{r.modelAlias}</Badge></td>
                    <td className="px-4 py-3 whitespace-nowrap font-mono text-xs text-zinc-600 dark:text-zinc-400">{r.provider ?? '—'}</td>
                    <td className="px-4 py-3"><CacheBadge outcome={r.cacheOutcome} /></td>
                    <td className="px-4 py-3"><RedactionBadges counts={r.redactionCounts} /></td>
                    <td className={cn('px-4 py-3 text-right tabular-nums', r.attempts > 1 && 'font-medium text-amber-700 dark:text-amber-400')}>{r.attempts}</td>
                    <td className={cn('px-4 py-3 text-right tabular-nums', r.latencyMs < 100 && 'text-emerald-700 dark:text-emerald-400')}>{ms(r.latencyMs)}</td>
                    <td className="px-4 py-3 text-right tabular-nums text-zinc-600 dark:text-zinc-400">{inr(r.costInr)}</td>
                    <td className="px-4 py-3"><StatusBadge status={r.status} httpStatus={r.httpStatus} /></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          </>
        )}
      </Card>

      {/* Rows already loaded stay on screen; only the update failed. */}
      {requests.isRefetchError && !requests.isFetching && <StaleNotice error={requests.error} onRetry={() => void requests.refetch()} />}
      {requests.isFetchNextPageError && !requests.isFetching && <StaleNotice error={requests.error} onRetry={() => void requests.fetchNextPage()} />}

      {requests.hasNextPage && (
        <div className="mt-4 flex justify-center">
          <Button variant="secondary" loading={requests.isFetchingNextPage} onClick={() => void requests.fetchNextPage()}>
            Load more
          </Button>
        </div>
      )}
    </div>
  )
}
