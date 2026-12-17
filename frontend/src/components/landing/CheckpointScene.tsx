import { useEffect, useState, type ReactNode } from 'react'
import { Link } from 'react-router'
import { ArrowRight } from 'lucide-react'
import { cn } from '@/lib/cn'

/**
 * The landing page's hero picture: three requests drive through Prahari's checkpoint.
 * Each lane loops through four phases: arrive, approach, inspection at the gate (a stamp is
 * pressed), and leave: on to the provider, or straight back to the app on a cache hit.
 * Pure JSX + CSS transitions; users who prefer reduced motion see the inspection frame only.
 */

type Tone = 'pass' | 'cache' | 'refuse'

type Lane = {
  index: string
  name: string
  tone: Tone
  stamp: string
  /** Text on the card while it approaches, at the gate, and after it leaves. */
  frames: [ReactNode, ReactNode, ReactNode]
  /** Small print under the card at the gate. */
  note: string
  /** A cache hit goes back to the app instead of on to the provider. */
  returns: boolean
}

const LANES: Lane[] = [
  {
    index: '01',
    name: 'Privacy',
    tone: 'pass',
    stamp: 'Masked',
    frames: [
      <>My Aadhaar is <Mark tone="raw">2345 6789 0124</Mark></>,
      <>My Aadhaar is <Mark tone="mask">[AADHAAR_1]</Mark></>,
      <>My Aadhaar is <Mark tone="mask">[AADHAAR_1]</Mark></>,
    ],
    note: 'The provider only ever sees the placeholder',
    returns: false,
  },
  {
    index: '02',
    name: 'Cost',
    tone: 'cache',
    stamp: 'Cache hit · ₹0',
    frames: [
      <>How do I reset my UPI PIN?</>,
      <>How do I reset my UPI PIN?</>,
      <>Open Profile, then UPI PIN… <Mark tone="ok">14 ms</Mark></>,
    ],
    note: 'Answered before it reaches the provider',
    returns: true,
  },
  {
    index: '03',
    name: 'Safety',
    tone: 'refuse',
    stamp: 'Refused · ₹500 ≠ ₹5000',
    frames: [
      <>Transfer <Mark tone="raw">₹5000</Mark> to Meera</>,
      <>Transfer <Mark tone="raw">₹5000</Mark> to Meera</>,
      <>Transfer <Mark tone="raw">₹5000</Mark> to Meera</>,
    ],
    note: '99.6% like a cached ₹500 question; not reused',
    returns: false,
  },
]

const PHASES = 4
const TICK_MS = 1500

function usePhase(): number | null {
  const reduced = typeof window !== 'undefined' && window.matchMedia?.('(prefers-reduced-motion: reduce)').matches
  const [tick, setTick] = useState(0)
  useEffect(() => {
    if (reduced) return
    const id = setInterval(() => setTick((t) => t + 1), TICK_MS)
    return () => clearInterval(id)
  }, [reduced])
  return reduced ? null : tick
}

export function CheckpointScene() {
  const tick = usePhase()
  return (
    <figure className="relative" aria-label="Three requests pass Prahari's checkpoint: an Aadhaar number is masked, a repeat question is answered from the cache, and a ₹5000 request is refused the cached ₹500 answer.">
      <div className="overflow-hidden rounded-xl border border-stone-300/80 bg-white/70 shadow-[0_1px_0_rgb(0_0_0/0.04),0_24px_48px_-28px_rgb(28_25_23/0.35)] dark:border-white/10 dark:bg-night-2/80">
        <div className="flex items-center justify-between border-b border-dashed border-stone-300 px-4 py-2.5 dark:border-white/10">
          <span className="label-mono text-stone-500 dark:text-stone-400">Checkpoint · live inspection</span>
          <span className="label-mono inline-flex items-center gap-2 text-brand-700 dark:text-brand-300">
            <span className="relative flex size-1.5">
              <span className="absolute inline-flex size-full animate-ping-slow rounded-full bg-brand-400" />
              <span className="relative inline-flex size-1.5 rounded-full bg-brand-500" />
            </span>
            Gate open
          </span>
        </div>

        <div className="hidden grid-cols-[6.5rem_1fr] px-4 pt-3 sm:grid">
          <span />
          <div className="label-mono grid grid-cols-3 text-[10px] text-stone-400 dark:text-stone-500">
            <span>Your app</span>
            <span className="text-center text-brand-700 dark:text-brand-300">Prahari</span>
            <span className="text-right">LLM provider</span>
          </div>
        </div>

        <ol className="px-4 pb-2">
          {LANES.map((lane, i) => (
            <LaneRow key={lane.index} lane={lane} phase={tick === null ? 2 : (tick + i * 1) % PHASES} still={tick === null} />
          ))}
        </ol>

        <div className="flex flex-wrap items-center justify-between gap-2 border-t border-dashed border-stone-300 px-4 py-2.5 dark:border-white/10">
          <span className="text-xs text-stone-500 dark:text-stone-400">An illustration. The live demo runs these cases on the real gateway.</span>
          <Link to="/demo" className="group label-mono inline-flex items-center gap-1 text-[10.5px] text-brand-700 hover:text-brand-900 dark:text-brand-300 dark:hover:text-brand-200">
            Run them <ArrowRight className="size-3 transition-transform group-hover:translate-x-0.5" aria-hidden />
          </Link>
        </div>
      </div>
    </figure>
  )
}

const toneStyles: Record<Tone, { card: string; stamp: string; gate: string }> = {
  pass: {
    card: 'border-brand-500/50 bg-brand-50/90 dark:border-brand-400/40 dark:bg-brand-500/10',
    stamp: 'text-brand-700 dark:text-brand-300',
    gate: 'bg-brand-500',
  },
  cache: {
    card: 'border-signal-500/50 bg-signal-300/20 dark:border-signal-400/40 dark:bg-signal-400/10',
    stamp: 'text-signal-700 dark:text-signal-300',
    gate: 'bg-signal-500',
  },
  refuse: {
    card: 'border-refuse-500/50 bg-refuse-400/10 dark:border-refuse-400/40 dark:bg-refuse-500/10',
    stamp: 'text-refuse-700 dark:text-refuse-400',
    gate: 'bg-refuse-500',
  },
}

function LaneRow({ lane, phase, still }: { lane: Lane; phase: number; still: boolean }) {
  const inspected = phase >= 2
  const style = toneStyles[lane.tone]
  // Left edge of the card on the track. The card is --w wide; the gate sits at 50%.
  const left =
    phase === 0 ? '0%' : phase === 1 || (phase === 3 && lane.returns) ? '2%' : phase === 2 ? 'calc(50% - var(--w) / 2)' : 'calc(98% - var(--w))'
  const frame = lane.frames[Math.max(0, phase - 1)]

  return (
    <li className="grid grid-cols-1 gap-1 border-b border-dashed border-stone-200 py-3 last:border-b-0 sm:grid-cols-[6.5rem_1fr] sm:items-center sm:gap-0 dark:border-white/5">
      <span className="label-mono text-[10.5px] text-stone-500 dark:text-stone-400">
        <span className="text-stone-400 dark:text-stone-600">{lane.index}</span> {lane.name}
      </span>
      <div className="relative h-[5.25rem] [--w:64%] sm:[--w:44%]">
        {/* the road and the gate */}
        <div className="absolute inset-x-0 top-1/2 border-t border-dashed border-stone-300 dark:border-white/10" aria-hidden />
        <div className="absolute inset-y-0 left-1/2 w-px -translate-x-1/2 bg-stone-300 dark:bg-white/15" aria-hidden>
          {inspected && (
            <span className={cn('absolute inset-x-[-1.5px] top-1/2 h-8 -translate-y-1/2 rounded-full opacity-80 blur-[1px]', style.gate, !still && 'animate-scan')} />
          )}
        </div>
        {phase === 0 && (
          <span className="label-mono absolute top-1/2 left-0 -translate-y-1/2 bg-white/70 pr-2 text-[10px] text-stone-400 dark:bg-night-2/80 dark:text-stone-500">
            Next request…
          </span>
        )}
        {/* the request */}
        <div
          className={cn(
            'absolute top-1/2 w-(--w) -translate-y-1/2 rounded-md border px-2.5 py-2 font-mono text-[11.5px] leading-snug shadow-sm sm:text-[12.5px]',
            phase === 0 ? 'opacity-0' : 'opacity-100 transition-[left,opacity,background-color,border-color] duration-[900ms] ease-[cubic-bezier(0.16,1,0.3,1)]',
            inspected ? style.card : 'border-stone-300 bg-white dark:border-white/15 dark:bg-night',
          )}
          style={{ left }}
        >
          <p className="truncate text-stone-800 dark:text-stone-100">{frame}</p>
          {inspected && (
            <p className="mt-1 truncate font-sans text-[10.5px] text-stone-500 dark:text-stone-400">
              {phase === 3 ? (lane.returns ? 'Back to the app, provider never called' : 'On to the provider') : lane.note}
            </p>
          )}
        </div>
        {/* the stamp, pressed at the gate */}
        {phase === 2 && (
          <span className={cn('stamp absolute -top-0.5 left-1/2 z-10 ml-2 bg-paper/90 dark:bg-night/90', style.stamp, !still && 'animate-stamp-in')}>
            {lane.stamp}
          </span>
        )}
      </div>
    </li>
  )
}

function Mark({ tone, children }: { tone: 'raw' | 'mask' | 'ok'; children: ReactNode }) {
  return (
    <span
      className={cn(
        'rounded px-1 py-px',
        tone === 'raw' && 'bg-signal-300/40 text-signal-700 dark:bg-signal-400/15 dark:text-signal-300',
        tone === 'mask' && 'bg-violet-100 text-violet-700 dark:bg-violet-500/15 dark:text-violet-300',
        tone === 'ok' && 'bg-brand-100 text-brand-800 dark:bg-brand-500/15 dark:text-brand-300',
      )}
    >
      {children}
    </span>
  )
}
