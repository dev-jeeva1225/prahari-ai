import { useEffect, useRef, useState, type CSSProperties, type ReactNode } from 'react'
import { ArrowLeft, ArrowRight } from 'lucide-react'
import { prefersReducedMotion, useInView } from '@/components/motion/motion'
import { cn } from '@/lib/cn'

/**
 * A small deck of printed inspection slips, one per thing the guard does: refuse an unsafe cache
 * match, mask personal data, reroute around a failing provider. The visitor moves
 * through it with the arrows, a swipe or a tap on the deck. It moves itself once when first seen, to
 * show that it can; it never loops, so it needs no pause control. Figures come from the evals and the live outage demo.
 * Reduced motion: no self-move, no stamp animation.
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
    footer: '99.9% precision on 770 synthetic values',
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

/** Wait before the one self-move. With the move itself it ends within 5 seconds (WCAG 2.2.2). */
const HINT_MS = 2200

/** Sideways finger travel, in pixels, that counts as a swipe. */
const SWIPE_PX = 40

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

const arrow =
  'grid size-11 cursor-pointer place-items-center rounded-full bg-brand-500/15 text-brand-800 ring-1 ring-brand-500/40 transition-colors hover:bg-brand-500 hover:text-night active:scale-95 dark:text-brand-200 dark:hover:text-night'

export function InspectionSlip() {
  const reduced = prefersReducedMotion()
  const [{ top, back, byVisitor }, setDeck] = useState({ top: 0, back: false, byVisitor: false })
  const touchX = useRef<number | null>(null)
  const deck = useRef<HTMLDivElement>(null)
  const hint = useRef<number | undefined>(undefined)
  const hinted = useRef(false)

  const move = (step: 1 | -1, visitor = true) => {
    // The deck moves itself at most once, and never after the visitor has.
    hinted.current = true
    clearTimeout(hint.current)
    setDeck((d) => ({ top: (d.top + step + SLIPS.length) % SLIPS.length, back: step < 0, byVisitor: visitor }))
  }

  useInView(
    deck,
    () => {
      if (!reduced && !hinted.current) hint.current = window.setTimeout(() => move(1, false), HINT_MS)
    },
    () => clearTimeout(hint.current),
  )
  useEffect(() => () => clearTimeout(hint.current), [])

  const slip = SLIPS[top]

  return (
    <div ref={deck} className="mx-auto w-full max-w-[23.5rem]">
      <button
        type="button"
        onClick={() => move(1)}
        onTouchStart={(e) => (touchX.current = e.touches[0]?.clientX ?? null)}
        onTouchEnd={(e) => {
          const end = e.changedTouches[0]?.clientX
          const dx = touchX.current === null || end === undefined ? 0 : end - touchX.current
          touchX.current = null
          if (Math.abs(dx) > SWIPE_PX) move(dx < 0 ? 1 : -1)
        }}
        tabIndex={-1}
        aria-hidden
        className="relative block touch-pan-y h-[26.5rem] w-full cursor-pointer text-left [perspective:1200px]"
      >
        {SLIPS.map((slip, i) => {
          const spot = (i - top + SLIPS.length) % SLIPS.length
          return (
            <div
              key={slip.gate}
              className={cn(
                'absolute inset-x-0 top-0 transition-[transform,filter] duration-700 ease-[cubic-bezier(0.16,1,0.3,1)]',
                spot !== 0 && 'brightness-[0.92] dark:brightness-[0.7]',
                !back && spot === SLIPS.length - 1 && !reduced && 'animate-[shuffle-back_0.8s_cubic-bezier(0.16,1,0.3,1)]',
                back && spot === 0 && !reduced && 'animate-[shuffle-front_0.8s_cubic-bezier(0.16,1,0.3,1)]',
              )}
              style={SPOTS[spot]}
              aria-hidden
            >
              <SlipCard slip={slip} front={spot === 0} animateStamp={!reduced} />
            </div>
          )
        })}
      </button>
      <div className="mt-4 flex items-center justify-center gap-4">
        <button type="button" onClick={() => move(-1)} aria-label="Previous slip" className={arrow}>
          <ArrowLeft className="size-4" aria-hidden />
        </button>
        <div className="flex items-center gap-2" aria-hidden>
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
        <button type="button" onClick={() => move(1)} aria-label="Next slip" className={arrow}>
          <ArrowRight className="size-4" aria-hidden />
        </button>
      </div>
      {/* The drawn slips are hidden from screen readers; say which one is on top once the visitor moves. */}
      <p className="sr-only" role="status">
        {byVisitor && slip && `Slip ${top + 1} of ${SLIPS.length}. ${slip.stamp}: ${slip.verdict.join(' ')}`}
      </p>
    </div>
  )
}

function SlipCard({ slip, front, animateStamp }: { slip: Slip; front: boolean; animateStamp: boolean }) {
  return (
    <div
      className="on-paper bg-white px-6 pt-7 pb-5 font-mono text-[12px] leading-relaxed text-stone-700 shadow-[0_1px_0_rgb(0_0_0/0.04),0_28px_50px_-24px_rgb(28_25_23/0.45)] ring-1 ring-stone-300/70 dark:bg-paper dark:shadow-[0_30px_60px_-24px_rgb(0_0_0/0.9)] dark:ring-0"
      style={{
        // A perforated top edge, like a slip torn from a printer.
        maskImage: 'radial-gradient(circle at 6px 0, transparent 4px, #000 4.5px) top left / 12px 100% repeat-x',
        WebkitMaskImage: 'radial-gradient(circle at 6px 0, transparent 4px, #000 4.5px) top left / 12px 100% repeat-x',
      }}
    >
      <div className="flex items-baseline justify-between">
        <span className="label-mono text-[11px] text-stone-900">Inspection slip</span>
        <span className="text-[11px] text-stone-400">{slip.gate}</span>
      </div>
      <Rule />
      {slip.fields.map((f) => (
        <div key={f.label} className="mt-1.5">
          <p className="label-mono text-[11px] text-stone-400">{f.label}</p>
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
          <p className="label-mono text-[11px] text-stone-400">Verdict</p>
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
      <p className="mt-4 border-t border-dashed border-stone-300 pt-3 text-center text-[11px] tracking-wider text-stone-400">{slip.footer}</p>
    </div>
  )
}

function Rule() {
  return <div className="my-3 border-t border-dashed border-stone-300" />
}

function Hi({ children }: { children: ReactNode }) {
  return <span className="bg-signal-300/60 px-0.5 text-stone-950">{children}</span>
}
