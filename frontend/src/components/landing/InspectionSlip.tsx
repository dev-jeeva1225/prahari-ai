import { useEffect, useState, type CSSProperties, type ReactNode } from 'react'
import { Shuffle } from 'lucide-react'
import { cn } from '@/lib/cn'

/**
 * A small deck of printed inspection slips, one per thing the guard does: refuse an unsafe cache
 * match, mask personal data, reroute around a failing provider. Every few seconds the top slip is
 * shuffled to the back and the next one gets its stamp. Hover pauses; a click shuffles. Figures come
 * from the evals and the live outage demo. Reduced motion: no auto-shuffle, no stamp animation.
 */

type Slip = {
  gate: string
  stamp: string
  tone: 'refuse' | 'pass' | 'signal'
  fields: { label: string; value: ReactNode }[]
  rows: { label: string; value: string; strong?: boolean }[]
  verdict: [string, string]
  footer: string
}

const SLIPS: Slip[] = [
  {
    gate: 'Gate 04 · cache',
    stamp: 'Refused',
    tone: 'refuse',
    fields: [
      { label: 'Cached', value: '“Transfer ₹500 to Meera”' },
      { label: 'Incoming', value: <>“Transfer <Hi>₹5000</Hi> to Meera”</> },
    ],
    rows: [
      { label: 'Meaning match', value: '99.6%' },
      { label: 'Amount', value: '₹500 ≠ ₹5000', strong: true },
      { label: 'Recipient', value: 'Meera = Meera' },
    ],
    verdict: ['Cached answer withheld.', 'Sent to the model.'],
    footer: '0 wrong answers on 216 near-duplicate pairs',
  },
  {
    gate: 'Gate 03 · privacy',
    stamp: 'Masked',
    tone: 'pass',
    fields: [
      { label: 'User typed', value: <>“My Aadhaar is <Hi>2345 6789 0124</Hi>”</> },
      { label: 'Model saw', value: '“My Aadhaar is [AADHAAR_1]”' },
    ],
    rows: [
      { label: 'Type', value: 'Aadhaar' },
      { label: 'Checksum', value: 'Verhoeff ✓', strong: true },
      { label: 'In the reply', value: 'restored' },
    ],
    verdict: ['Real number never left.', 'Logs keep the mask.'],
    footer: '100% precision on 674 synthetic values',
  },
  {
    gate: 'Gate 06 · routing',
    stamp: 'Rerouted',
    tone: 'signal',
    fields: [
      { label: 'Primary', value: <>provider-a → <Hi>503</Hi></> },
      { label: 'Fallback', value: 'provider-b → 200 OK' },
    ],
    rows: [
      { label: 'Retry', value: 'before first byte' },
      { label: 'Circuit', value: 'opened', strong: true },
      { label: 'User saw', value: 'an answer' },
    ],
    verdict: ['Outage absorbed.', 'Broken provider skipped.'],
    footer: '6 of 6 answered in the outage demo',
  },
]

const TICK_MS = 4200

const toneText: Record<Slip['tone'], string> = {
  refuse: 'text-refuse-700',
  pass: 'text-brand-700',
  signal: 'text-signal-700',
}

// Resting places in the deck: front, behind-right, behind-left.
const SPOTS: CSSProperties[] = [
  { transform: 'translate(0, 0) rotate(1.25deg)', zIndex: 30 },
  { transform: 'translate(14px, 12px) rotate(-3deg) scale(0.97)', zIndex: 20 },
  { transform: 'translate(-12px, 22px) rotate(4.5deg) scale(0.94)', zIndex: 10 },
]

export function InspectionSlip() {
  const reduced = typeof window !== 'undefined' && window.matchMedia?.('(prefers-reduced-motion: reduce)').matches
  const [top, setTop] = useState(0)
  const [paused, setPaused] = useState(false)

  const next = () => setTop((t) => (t + 1) % SLIPS.length)

  useEffect(() => {
    if (reduced || paused) return
    const id = setTimeout(() => setTop((t) => (t + 1) % SLIPS.length), TICK_MS)
    return () => clearTimeout(id)
  }, [top, paused, reduced])

  return (
    <div className="mx-auto w-full max-w-[23.5rem]">
      <button
        type="button"
        onClick={next}
        tabIndex={-1}
        onMouseEnter={() => setPaused(true)}
        onMouseLeave={() => setPaused(false)}
        aria-hidden
        className="relative block h-[26.5rem] w-full cursor-pointer text-left [perspective:1200px]"
      >
        {SLIPS.map((slip, i) => {
          const spot = (i - top + SLIPS.length) % SLIPS.length
          return (
            <div
              key={slip.gate}
              className={cn(
                'absolute inset-x-0 top-0 transition-[transform,filter] duration-700 ease-[cubic-bezier(0.16,1,0.3,1)]',
                spot !== 0 && 'brightness-[0.92] dark:brightness-[0.7]',
                spot === SLIPS.length - 1 && !reduced && 'animate-[shuffle-back_0.8s_cubic-bezier(0.16,1,0.3,1)]',
              )}
              style={SPOTS[spot]}
              aria-hidden
            >
              <SlipCard slip={slip} front={spot === 0} animateStamp={!reduced} />
            </div>
          )
        })}
      </button>
      <div className="mt-4 flex items-center justify-center gap-2" aria-hidden>
        {SLIPS.map((s, i) => (
          <span
            key={s.gate}
            className={cn(
              'h-1 rounded-full transition-all duration-500',
              i === top ? 'w-6 bg-brand-500' : 'w-1.5 bg-stone-300 dark:bg-white/20',
            )}
          />
        ))}
      </div>
      <div className="mt-3 flex justify-center">
        <button
          type="button"
          onClick={next}
          className="group label-mono inline-flex cursor-pointer items-center gap-2 rounded-full bg-brand-500/15 px-3.5 py-1.5 text-[10.5px] text-brand-800 ring-1 ring-brand-500/40 transition-colors hover:bg-brand-500 hover:text-white dark:text-brand-200 dark:hover:text-night"
        >
          <Shuffle className="size-3.5 transition-transform duration-500 group-hover:rotate-180" aria-hidden />
          Click to shuffle
        </button>
      </div>
    </div>
  )
}

function SlipCard({ slip, front, animateStamp }: { slip: Slip; front: boolean; animateStamp: boolean }) {
  return (
    <div
      className="bg-white px-6 pt-7 pb-5 font-mono text-[12px] leading-relaxed text-stone-700 shadow-[0_1px_0_rgb(0_0_0/0.04),0_28px_50px_-24px_rgb(28_25_23/0.45)] ring-1 ring-stone-300/70 dark:bg-paper dark:shadow-[0_30px_60px_-24px_rgb(0_0_0/0.9)] dark:ring-0"
      style={{
        // A perforated top edge, like a slip torn from a printer.
        maskImage: 'radial-gradient(circle at 6px 0, transparent 4px, #000 4.5px) top left / 12px 100% repeat-x',
        WebkitMaskImage: 'radial-gradient(circle at 6px 0, transparent 4px, #000 4.5px) top left / 12px 100% repeat-x',
      }}
    >
      <div className="flex items-baseline justify-between">
        <span className="label-mono text-[10px] text-stone-900">Inspection slip</span>
        <span className="text-[10.5px] text-stone-400">{slip.gate}</span>
      </div>
      <Rule />
      {slip.fields.map((f) => (
        <div key={f.label} className="mt-1.5">
          <p className="label-mono text-[9.5px] text-stone-400">{f.label}</p>
          <p className="truncate text-stone-900">{f.value}</p>
        </div>
      ))}
      <Rule />
      {slip.rows.map((r) => (
        <p key={r.label} className="flex items-baseline gap-2">
          <span>{r.label}</span>
          <span className="flex-1 translate-y-[-3px] border-b border-dotted border-stone-300" />
          <span className={r.strong ? cn('font-semibold', toneText[slip.tone]) : 'text-stone-900'}>{r.value}</span>
        </p>
      ))}
      <Rule />
      <div className="flex min-h-[3.25rem] items-end justify-between gap-4">
        <div>
          <p className="label-mono text-[9.5px] text-stone-400">Verdict</p>
          <p className="mt-1 text-[11.5px] text-stone-600">
            {slip.verdict[0]}
            <br />
            {slip.verdict[1]}
          </p>
        </div>
        {front && (
          <span
            className={cn(
              'stamp rotate-[-8deg] border-2 px-2.5 py-1 text-[13px]',
              toneText[slip.tone],
              animateStamp && 'animate-stamp-in [animation-delay:0.45s]',
            )}
          >
            {slip.stamp}
          </span>
        )}
      </div>
      <p className="mt-4 border-t border-dashed border-stone-300 pt-3 text-center text-[10px] tracking-wider text-stone-400">{slip.footer}</p>
    </div>
  )
}

function Rule() {
  return <div className="my-3 border-t border-dashed border-stone-300" />
}

function Hi({ children }: { children: ReactNode }) {
  return <span className="bg-signal-300/60 px-0.5 text-stone-950">{children}</span>
}
