import { useRef, useState } from 'react'
import { Reveal, SplitWords } from '@/components/motion/Reveal'
import { stagger, useOnScrollFrame } from '@/components/motion/motion'
import { cn } from '@/lib/cn'

/**
 * One request travels through the eight gates as the page scrolls past. The page is never held: a
 * gate opens as it passes a line two thirds down the screen. Clicking a gate shows its card, and the
 * choice stays until the section has left the screen. The card is an illustration.
 */

type Tone = 'pass' | 'signal' | 'refuse'

const RAW = 'Transfer ₹5000 to Meera. My Aadhaar is 2345 6789 0124.'
const MASKED = 'Transfer ₹5000 to Meera. My Aadhaar is [AADHAAR_1].'

const gates: { name: string; note: string; stamp: string; tone: Tone; holder: string; text: string; detail: string }[] = [
  { name: 'Authenticate', note: 'Hashed key, constant-time check', stamp: 'Key valid', tone: 'pass', holder: 'From your app', text: RAW, detail: 'The key names the team, and the team names the policy.' },
  { name: 'Rate limit', note: 'Requests and tokens per minute', stamp: 'Within limit', tone: 'pass', holder: 'From your app', text: RAW, detail: 'One request taken from the bucket for this key.' },
  { name: 'Mask PII', note: 'Before anything is cached or sent', stamp: 'Masked', tone: 'pass', holder: 'Inside Prahari', text: MASKED, detail: 'The Aadhaar number stops here. A placeholder goes on.' },
  { name: 'Cache lookup', note: 'Exact, then meaning + entity guard', stamp: '₹500 ≠ ₹5000', tone: 'refuse', holder: 'Inside Prahari', text: MASKED, detail: 'A cached ₹500 answer looks similar. The guard refuses it.' },
  { name: 'Reserve budget', note: 'A hold, like a card payment', stamp: 'Held', tone: 'signal', holder: 'Inside Prahari', text: MASKED, detail: 'The estimated cost is set aside before the call.' },
  { name: 'Route + fallback', note: 'Circuit breaker per provider', stamp: 'Rerouted', tone: 'signal', holder: 'To the provider', text: MASKED, detail: 'The first provider returns 503. The next one answers.' },
  { name: 'Restore PII', note: 'Real values back, even mid-stream', stamp: 'Restored', tone: 'pass', holder: 'Back to your app', text: 'To send ₹5000 to Meera, confirm Aadhaar 2345 6789 0124.', detail: 'Your user sees the real number. The provider never did.' },
  { name: 'Log + metrics', note: 'Redacted, off the request path', stamp: 'On record', tone: 'pass', holder: 'In the request log', text: MASKED, detail: 'Only the masked text is stored.' },
]

const tones: Record<Tone, string> = {
  pass: 'text-brand-700 dark:text-brand-300',
  signal: 'text-signal-700 dark:text-signal-300',
  refuse: 'text-refuse-700 dark:text-refuse-400',
}

const LAST = gates.length - 1

export function GateJourney() {
  const section = useRef<HTMLElement>(null)
  const list = useRef<HTMLOListElement>(null)
  const [scrolled, setScrolled] = useState(0)
  const [picked, setPicked] = useState<number | null>(null)
  const step = picked ?? scrolled

  useOnScrollFrame(() => {
    if (!section.current || !list.current) return
    const box = section.current.getBoundingClientRect()
    if (box.top > window.innerHeight || box.top + box.height < 0) setPicked(null)
    const rows = list.current.getBoundingClientRect()
    const row = rows.height / gates.length
    const p = Math.min(1, Math.max(0, (window.innerHeight * 0.68 - rows.top - row / 2) / (rows.height - row)))
    // The rail follows the scroll through a CSS variable; React re-renders only when the gate changes.
    list.current.style.setProperty('--p', String((0.5 + p * LAST) / gates.length))
    setScrolled(Math.floor(p * LAST + 0.001))
  })

  return (
    <section ref={section} aria-labelledby="gates-title" className="mb-20 lg:mb-28">
        <div className="mx-auto grid w-full max-w-7xl gap-x-16 gap-y-8 px-4 sm:px-6 lg:grid-cols-[1fr_1.1fr] lg:px-8">
          <Reveal className="lg:col-start-1">
            <p className="label-mono reveal reveal-left text-brand-700 dark:text-brand-300">Eight gates, in this order</p>
            <h2 id="gates-title" className="mt-3 font-display text-5xl leading-[0.98] tracking-tight sm:text-6xl">
              <SplitWords text="Follow one request through." start={1} />
            </h2>
            <p className="reveal mt-3 text-stone-600 dark:text-stone-400" style={stagger(4)}>Scroll, or pick a gate.</p>
          </Reveal>

          <div className="sticky top-16 z-10 bg-paper pt-4 lg:top-28 lg:col-start-2 lg:row-span-2 lg:row-start-1 lg:self-start lg:bg-transparent lg:pt-0 dark:bg-night lg:dark:bg-transparent" id="gate-card">
            <RequestCard step={step} />
          </div>

          <ol ref={list} className="relative lg:col-start-1">
            <span className="absolute inset-y-0 left-[13px] w-px bg-stone-300 dark:bg-white/15" aria-hidden />
            <span className={cn('absolute inset-y-0 left-[12.5px] w-0.5 origin-top bg-brand-500', picked === null ? '[scale:1_var(--p,0)]' : 'transition-[scale] duration-300 ease-out-expo')}
              style={picked === null ? undefined : { scale: `1 ${(picked + 0.5) / gates.length}` }}
              aria-hidden
            />
            {gates.map((g, i) => {
              const open = i <= step
              return (
                <li key={g.name}>
                  <button
                    type="button"
                    onClick={() => setPicked(i)}
                    aria-current={i === step ? 'step' : undefined}
                    aria-controls="gate-card"
                    className="group relative flex w-full cursor-pointer scroll-mt-80 items-center gap-4 rounded-xl py-2.5 text-left lg:scroll-mt-24"
                  >
                  <span
                    className={cn(
                      'relative grid size-7 shrink-0 place-items-center rounded-full border font-mono text-[11px] tabular-nums transition-[background-color,border-color,color,scale] duration-300',
                      open
                        ? 'border-brand-600 bg-brand-600 text-white dark:border-brand-400 dark:bg-brand-400 dark:text-night'
                        : 'border-stone-300 bg-paper text-stone-500 dark:border-white/20 dark:bg-night dark:text-stone-400',
                      i === step && 'scale-125',
                    )}
                  >
                    {i + 1}
                  </span>
                  <span className={cn('transition-[translate] duration-300 ease-out-expo', i === step && 'translate-x-2')}>
                    <span className={cn('block text-sm font-medium transition-colors duration-300 group-hover:text-brand-700 dark:group-hover:text-brand-300', i === step && 'text-brand-700 dark:text-brand-300')}>{g.name}</span>
                    <span className="block text-xs text-stone-500 dark:text-stone-400">{g.note}</span>
                  </span>
                  </button>
                </li>
              )
            })}
          </ol>
        </div>
    </section>
  )
}

function RequestCard({ step }: { step: number }) {
  const gate = gates[step]!
  return (
    <div className="overflow-hidden rounded-xl border border-stone-300 bg-[#faf8f4] shadow-[0_24px_48px_-28px_rgb(28_25_23/0.45)] dark:border-white/10 dark:bg-night-2">
      <div className="flex items-center justify-between border-b border-dashed border-stone-300 px-4 py-2.5 sm:px-6 dark:border-white/10">
        <span className="label-mono text-[11px] text-stone-500 dark:text-stone-400">{gate.holder}</span>
        <span className="label-mono text-[11px] text-stone-400 tabular-nums">Gate {step + 1} / {gates.length}</span>
      </div>
      {/* The key restarts the entrance at every gate, in both scroll directions. */}
      <div key={step} className="px-4 py-4 sm:px-6 lg:py-8">
        <div className="flex items-start justify-between gap-4">
          <p className="animate-fade-up font-display text-3xl leading-none lg:text-6xl">{gate.name}</p>
          <span className={cn('stamp mt-1 animate-stamp-in lg:text-[13px]', tones[gate.tone])}>{gate.stamp}</span>
        </div>
        <p className="mt-4 rounded-md border border-stone-300 bg-white/70 px-3 py-2.5 font-mono text-xs leading-relaxed text-stone-800 lg:mt-8 lg:min-h-20 lg:px-4 lg:py-4 lg:text-sm dark:border-white/10 dark:bg-night dark:text-stone-100">
          {gate.text}
        </p>
        <p className="mt-3 animate-fade-up text-xs leading-relaxed text-stone-600 lg:mt-5 lg:text-sm dark:text-stone-400">{gate.detail}</p>
      </div>
      <p className="hidden border-t border-dashed border-stone-300 px-6 py-2.5 text-xs text-stone-500 lg:block dark:border-white/10 dark:text-stone-400">
        An illustration. The live demo runs real requests.
      </p>
    </div>
  )
}
