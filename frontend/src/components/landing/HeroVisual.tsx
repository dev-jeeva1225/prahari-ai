import { useEffect, useState } from 'react'
import { ArrowDown, Check, DatabaseZap, Fingerprint, Route, ShieldCheck, Zap } from 'lucide-react'
import { cn } from '@/lib/cn'

/**
 * An animated walk through one request: the prompt arrives with an Aadhaar number, Prahari
 * masks it, finds a safe cache hit and returns the answer with the value restored.
 * Pure JSX + CSS; holds on the final frame for users who prefer reduced motion.
 */
const PHASES = 4
const STAGES = [
  { icon: Fingerprint, label: 'Mask PII' },
  { icon: DatabaseZap, label: 'Cache' },
  { icon: Route, label: 'Route' },
] as const

function usePhase(): number {
  const reduced = typeof window !== 'undefined' && window.matchMedia?.('(prefers-reduced-motion: reduce)').matches
  const [phase, setPhase] = useState(reduced ? PHASES - 1 : 0)
  useEffect(() => {
    if (reduced) return
    const id = setInterval(() => setPhase((p) => (p + 1) % PHASES), 1800)
    return () => clearInterval(id)
  }, [reduced])
  return phase
}

export function HeroVisual() {
  const phase = usePhase()
  const masked = phase >= 1
  const cached = phase >= 2
  const answered = phase >= 3

  return (
    <div className="relative mx-auto w-full max-w-lg lg:max-w-none xl:text-[1.05rem]" aria-hidden>
      <div className="absolute -inset-6 -z-10 rounded-[2rem] bg-gradient-to-tr from-brand-500/20 via-accent-400/10 to-transparent blur-2xl" />

      {/* Incoming request */}
      <div className="rounded-2xl border border-zinc-200/80 bg-white/90 p-4 xl:p-5 shadow-lift backdrop-blur dark:border-zinc-800 dark:bg-zinc-900/80">
        <div className="flex items-center justify-between text-xs text-zinc-500">
          <span className="font-mono">POST /v1/chat/completions</span>
          <span className="inline-flex items-center gap-1.5">
            <span className="relative flex size-1.5">
              <span className="absolute inline-flex size-full animate-ping-slow rounded-full bg-brand-400" />
              <span className="relative inline-flex size-1.5 rounded-full bg-brand-500" />
            </span>
            live
          </span>
        </div>
        <p className="mt-3 text-[15px] leading-relaxed xl:text-base">
          My Aadhaar is{' '}
          <span
            className={cn(
              'rounded-md px-1.5 py-0.5 font-mono text-[13px] transition-all duration-500',
              masked
                ? 'bg-violet-100 text-violet-700 dark:bg-violet-500/15 dark:text-violet-300'
                : 'bg-amber-100 text-amber-800 dark:bg-amber-500/15 dark:text-amber-300',
            )}
          >
            {masked ? '[AADHAAR_1]' : '2345 6789 0124'}
          </span>
          . Why is my KYC pending?
        </p>
        <p className="mt-2 text-xs text-zinc-500">
          {masked ? 'The provider only ever sees the placeholder.' : 'Personal data, about to leave your app…'}
        </p>
      </div>

      {/* Pipeline */}
      <div className="my-3 flex items-center justify-center text-zinc-300 dark:text-zinc-700">
        <ArrowDown className="size-4" />
      </div>
      <div className="grid grid-cols-3 gap-2">
        {STAGES.map(({ icon: Icon, label }, i) => {
          // Mask and cache light up in turn; on a cache hit the provider route is skipped.
          const lit = i < 2 ? phase >= i + 1 : false
          const skipped = i === 2 && cached
          return (
            <div
              key={label}
              className={cn(
                'flex flex-col items-center gap-1.5 rounded-xl border px-2 py-3 text-xs font-medium transition-all xl:py-4 xl:text-sm duration-500',
                lit
                  ? 'border-brand-500/40 bg-brand-50 text-brand-700 shadow-glow dark:bg-brand-500/10 dark:text-brand-300'
                  : 'border-zinc-200 bg-white/70 text-zinc-500 dark:border-zinc-800 dark:bg-zinc-900/60',
                skipped && 'opacity-60',
              )}
            >
              <span className="relative">
                <Icon className="size-4" />
                {lit && (
                  <Check className="absolute -right-2.5 -top-2 size-3 rounded-full bg-brand-500 p-0.5 text-white" strokeWidth={3} />
                )}
              </span>
              {skipped ? 'Skipped' : label}
            </div>
          )
        })}
      </div>
      <div className="my-3 flex items-center justify-center text-zinc-300 dark:text-zinc-700">
        <ArrowDown className="size-4" />
      </div>

      {/* Response */}
      <div
        className={cn(
          'rounded-2xl border p-4 transition-all xl:p-5 duration-500',
          answered
            ? 'border-brand-500/30 bg-white/90 shadow-lift dark:bg-zinc-900/80'
            : 'border-dashed border-zinc-300 bg-white/40 dark:border-zinc-700 dark:bg-zinc-900/30',
        )}
      >
        <div className="flex flex-wrap items-center gap-2">
          <span
            className={cn(
              'inline-flex items-center gap-1 rounded-md px-2 py-0.5 text-xs font-medium ring-1 ring-inset transition-all duration-300',
              cached
                ? 'scale-100 bg-emerald-50 text-emerald-700 opacity-100 ring-emerald-600/20 dark:bg-emerald-500/10 dark:text-emerald-300'
                : 'scale-90 opacity-0 ring-transparent',
            )}
          >
            <Zap className="size-3" /> cache: semantic · 0.97
          </span>
          <span
            className={cn(
              'inline-flex items-center gap-1 rounded-md bg-zinc-100 px-2 py-0.5 font-mono text-xs text-zinc-600 transition-opacity duration-300 dark:bg-zinc-800 dark:text-zinc-300',
              answered ? 'opacity-100' : 'opacity-0',
            )}
          >
            14 ms · ₹0
          </span>
        </div>
        <p className={cn('mt-3 text-[15px] leading-relaxed xl:text-base transition-opacity duration-500', answered ? 'opacity-100' : 'opacity-30')}>
          KYC for <span className="rounded-md bg-emerald-100 px-1.5 py-0.5 font-mono text-[13px] text-emerald-800 dark:bg-emerald-500/15 dark:text-emerald-300">2345 6789 0124</span>{' '}
          usually completes within 24 hours.
        </p>
        <p className="mt-2 flex items-center gap-1.5 text-xs text-zinc-500">
          <ShieldCheck className="size-3.5 text-brand-500" /> Restored for the user. Never stored.
        </p>
      </div>
    </div>
  )
}
