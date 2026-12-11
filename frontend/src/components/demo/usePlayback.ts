import { useCallback, useEffect, useState } from 'react'

const prefersReducedMotion = () =>
  typeof window !== 'undefined' && (window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? false)

/**
 * Reveals measured results one row at a time, so a visitor can follow each step instead of
 * reading every result at once. `delays[i]` is how long row i shows as "running" before its
 * result appears. Starts over whenever `runKey` changes (a new run); reduced motion shows all.
 */
export function usePlayback(runKey: object | undefined, delays: readonly number[]) {
  const total = delays.length
  const delayKey = delays.join(',')
  // Progress belongs to one run: a new runKey starts from zero without a reset effect.
  const [progress, setProgress] = useState<{ key: object | undefined; revealed: number }>({ key: undefined, revealed: 0 })

  useEffect(() => {
    if (!runKey || total === 0 || prefersReducedMotion()) return
    const timers: ReturnType<typeof setTimeout>[] = []
    let at = 0
    for (let i = 0; i < total; i++) {
      at += delays[i]!
      timers.push(
        setTimeout(
          () => setProgress((p) => ({ key: runKey, revealed: p.key === runKey ? Math.max(p.revealed, i + 1) : i + 1 })),
          at,
        ),
      )
    }
    return () => timers.forEach(clearTimeout)
    // delayKey stands in for the delays array, which is rebuilt on every render.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [runKey, total, delayKey])

  let revealed = 0
  if (runKey) revealed = prefersReducedMotion() ? total : progress.key === runKey ? progress.revealed : 0
  const skip = useCallback(() => setProgress({ key: runKey, revealed: total }), [runKey, total])
  return { revealed, done: Boolean(runKey) && revealed >= total, playing: Boolean(runKey) && revealed < total, skip }
}
