import { useInfiniteQuery, useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'
import { z } from 'zod'
import { CacheBadge, RedactionBadges, StatusBadge } from '@/components/badges'
import { Button } from '@/components/ui/button'
import { Card, EmptyState, ErrorState, PageHeader, Select, Skeleton } from '@/components/ui/primitives'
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

  const rows = requests.data?.pages.flatMap((p) => p.items) ?? []

  return (
    <div>
      <PageHeader title="Requests" description="Every call through the gateway. Content is stored redacted, and only when the policy allows it." />

      <div className="mb-4 flex flex-wrap gap-3">
        <Select aria-label="Filter by model" value={model} onChange={(e) => setModel(e.target.value)}>
          <option value="">All models</option>
          {models.data?.map((m) => (
            <option key={m.id} value={m.id}>
              {m.id}
            </option>
          ))}
        </Select>
        <Select aria-label="Filter by status" value={status} onChange={(e) => setStatus(e.target.value)}>
          <option value="">Any status</option>
          <option value="success">Success</option>
          <option value="error">Error</option>
        </Select>
        <Select aria-label="Filter by cache result" value={cache} onChange={(e) => setCache(e.target.value)}>
          {cacheOptions.map(([value, label]) => (
            <option key={value} value={value}>
              {label}
            </option>
          ))}
        </Select>
      </div>

      <Card className="overflow-hidden">
        {requests.isPending ? (
          <div className="space-y-2 p-5">
            {Array.from({ length: 6 }, (_, i) => (
              <Skeleton key={i} className="h-8 w-full" />
            ))}
          </div>
        ) : requests.isError ? (
          <ErrorState error={requests.error} onRetry={() => void requests.refetch()} />
        ) : rows.length === 0 ? (
          <EmptyState title="No requests match" description="Change the filters, or generate traffic from the live demo." />
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-left text-sm">
              <thead className="border-b border-slate-200 bg-slate-50 text-xs uppercase tracking-wide text-slate-500 dark:border-slate-800 dark:bg-slate-950">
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
              <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
                {rows.map((r) => (
                  <tr key={r.id} className="hover:bg-slate-50 dark:hover:bg-slate-800/50">
                    <td className="px-4 py-3 whitespace-nowrap">
                      <Link to={`/app/requests/${r.id}`} className="font-medium text-brand-700 hover:underline dark:text-brand-400" title={r.createdAt}>
                        {relativeTime(r.createdAt)}
                      </Link>
                    </td>
                    <td className="px-4 py-3 whitespace-nowrap">{r.modelAlias}</td>
                    <td className="px-4 py-3 whitespace-nowrap text-slate-600 dark:text-slate-300">{r.provider ?? '—'}</td>
                    <td className="px-4 py-3"><CacheBadge outcome={r.cacheOutcome} /></td>
                    <td className="px-4 py-3"><RedactionBadges counts={r.redactionCounts} /></td>
                    <td className="px-4 py-3 text-right tabular-nums">{r.attempts}</td>
                    <td className="px-4 py-3 text-right tabular-nums">{ms(r.latencyMs)}</td>
                    <td className="px-4 py-3 text-right tabular-nums">{inr(r.costInr)}</td>
                    <td className="px-4 py-3"><StatusBadge status={r.status} httpStatus={r.httpStatus} /></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Card>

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
