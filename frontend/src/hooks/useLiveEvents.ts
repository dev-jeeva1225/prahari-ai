import { useQueryClient } from '@tanstack/react-query'
import { useEffect, useRef, useState } from 'react'
import { z } from 'zod'
import { AttemptSchema, CacheOutcomeSchema } from '@/lib/schemas'

/** One request summary pushed by the gateway over server-sent events (RequestLogEntry). */
export const LiveEventSchema = z.object({
  id: z.string(),
  requestId: z.string(),
  modelAlias: z.string(),
  provider: z.string().nullable(),
  model: z.string().nullable(),
  status: z.string(),
  httpStatus: z.number(),
  errorCode: z.string().nullable(),
  cacheOutcome: CacheOutcomeSchema,
  similarity: z.number().nullable(),
  promptTokens: z.number(),
  completionTokens: z.number(),
  costInr: z.number(),
  savedInr: z.number(),
  redactionCounts: z.record(z.string(), z.number()),
  fallbackChain: z.array(AttemptSchema),
  latencyMs: z.number(),
  streamed: z.boolean(),
  createdAt: z.string(),
})
export type LiveEvent = z.infer<typeof LiveEventSchema>

export type LiveStatus = 'connecting' | 'live' | 'reconnecting'

const MAX_EVENTS = 20
const INVALIDATE_EVERY_MS = 5000

/**
 * Subscribes to the tenant's live request feed. Keeps the latest events, reconnects with
 * exponential backoff, and refreshes the metric queries at most every few seconds.
 */
export function useLiveEvents(invalidateKeys: readonly (readonly unknown[])[] = []) {
  const [events, setEvents] = useState<LiveEvent[]>([])
  const [status, setStatus] = useState<LiveStatus>('connecting')
  const qc = useQueryClient()
  const keysRef = useRef(invalidateKeys)
  useEffect(() => {
    keysRef.current = invalidateKeys
  }, [invalidateKeys])

  useEffect(() => {
    if (typeof EventSource === 'undefined') return
    let source: EventSource | null = null
    let retryTimer: ReturnType<typeof setTimeout> | undefined
    let flushTimer: ReturnType<typeof setTimeout> | undefined
    let attempt = 0
    let closed = false
    let pendingInvalidate = false

    const scheduleInvalidate = () => {
      if (pendingInvalidate) return
      pendingInvalidate = true
      flushTimer = setTimeout(() => {
        pendingInvalidate = false
        for (const key of keysRef.current) void qc.invalidateQueries({ queryKey: [...key] })
      }, INVALIDATE_EVERY_MS)
    }

    const connect = () => {
      if (closed) return
      source = new EventSource('/api/v1/events/stream', { withCredentials: true })
      source.addEventListener('ready', () => {
        attempt = 0
        setStatus('live')
      })
      source.addEventListener('request', (e) => {
        try {
          const parsed = LiveEventSchema.safeParse(JSON.parse((e as MessageEvent<string>).data))
          if (!parsed.success) return
          setEvents((prev) => [parsed.data, ...prev].slice(0, MAX_EVENTS))
          scheduleInvalidate()
        } catch {
          // ignore malformed event
        }
      })
      source.onerror = () => {
        source?.close()
        if (closed) return
        setStatus('reconnecting')
        const delay = Math.min(30_000, 1000 * 2 ** attempt)
        attempt++
        retryTimer = setTimeout(connect, delay)
      }
    }
    connect()

    return () => {
      closed = true
      source?.close()
      clearTimeout(retryTimer)
      clearTimeout(flushTimer)
    }
  }, [qc])

  return { events, status }
}
