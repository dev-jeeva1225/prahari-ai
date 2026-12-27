import { useQueryClient } from '@tanstack/react-query'
import { useEffect, useState } from 'react'
import { Loader2 } from 'lucide-react'

/**
 * The free backend sleeps when idle and takes up to a minute to wake. This pings it on load and,
 * if the answer is slow, tells the visitor what is happening instead of showing a broken page.
 */
export function WakeUpBanner() {
  const [state, setState] = useState<'checking' | 'slow' | 'ready' | 'down'>('checking')
  const qc = useQueryClient()

  useEffect(() => {
    let cancelled = false
    let wasSlow = false
    const slowTimer = setTimeout(() => {
      if (cancelled) return
      wasSlow = true
      setState((s) => (s === 'checking' ? 'slow' : s))
    }, 2500)
    // A cold start on the free tier's fractional CPU can take longer than a minute.
    const deadline = Date.now() + 180_000

    async function ping() {
      while (!cancelled && Date.now() < deadline) {
        try {
          const res = await fetch('/api/v1/auth/options', { cache: 'no-store' })
          // 401: a backend from before this endpoint existed. It is awake.
          if (res.ok || res.status === 401) {
            if (cancelled) return
            setState('ready')
            // Queries that failed while the backend slept have given up: load them again.
            if (wasSlow) void qc.invalidateQueries()
            return
          }
        } catch {
          // still waking up
        }
        await new Promise((r) => setTimeout(r, 3000))
      }
      if (!cancelled) setState('down')
    }
    void ping()
    return () => {
      cancelled = true
      clearTimeout(slowTimer)
    }
  }, [qc])

  if (state === 'slow') {
    return (
      <div role="status" className="flex items-center justify-center gap-2 bg-amber-50 px-4 py-2 text-sm text-amber-900 dark:bg-amber-950 dark:text-amber-200">
        <Loader2 className="size-4 animate-spin" aria-hidden />
        The free-tier backend is waking up. This takes up to a minute after a quiet period.
      </div>
    )
  }
  if (state === 'down') {
    return (
      <div role="alert" className="bg-rose-50 px-4 py-2 text-center text-sm text-rose-900 dark:bg-rose-950 dark:text-rose-200">
        The backend is not responding right now. The README has a recorded demo.
      </div>
    )
  }
  return null
}
