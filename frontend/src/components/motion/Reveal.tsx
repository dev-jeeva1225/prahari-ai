import { createElement, Fragment, useEffect, useRef, useState, type ElementType, type HTMLAttributes, type ReactNode } from 'react'
import { easeOutExpo, prefersReducedMotion, stagger, useInView, useReveal } from './motion'

/** Components for scroll motion; the observer and helpers live in motion.ts. */

type RevealProps = HTMLAttributes<HTMLElement> & { as?: ElementType; children?: ReactNode }

/**
 * A reveal group. Put `reveal` (and optionally a variant such as `reveal-left`, `reveal-scale`,
 * `reveal-stamp`) on the children to animate, with `style={stagger(i)}` for order. The entrance replays
 * each time the group comes back on screen. Do not nest groups.
 */
export function Reveal({ as = 'div', children, ...rest }: RevealProps) {
  const ref = useReveal<HTMLElement>()
  return createElement(as, { ...rest, ref, 'data-reveal': '' }, children)
}

/**
 * Splits a headline into words that rise out of a mask one after another. The words stay plain text,
 * so screen readers and search read the headline as usual. Use inside a `Reveal` group, or inside an
 * element with `data-shown` for the first screen.
 */
export function SplitWords({ text, start = 0 }: { text: string; start?: number }) {
  const words = text.split(' ')
  return words.map((w, i) => (
    <Fragment key={`${w}-${i}`}>
      <span className="word">
        <span style={stagger(start + i)}>{w}</span>
      </span>
      {i < words.length - 1 ? ' ' : null}
    </Fragment>
  ))
}

/**
 * A number that counts to its value each time it scrolls into view. `value` keeps any suffix ("100%").
 * `from` lets a figure count down, e.g. 104 wrong answers to 0. The final text is always what screen
 * readers and tests read.
 */
export function CountUp({ value, from = 0, duration = 1600, className }: { value: string; from?: number; duration?: number; className?: string }) {
  const match = /^(\d+(?:\.\d+)?)(.*)$/.exec(value)
  const target = match ? Number(match[1]) : NaN
  const suffix = match ? match[2] : ''
  const ref = useRef<HTMLSpanElement>(null)
  // Start at `from` only when the count will actually run; otherwise show the value from the first paint.
  const animates = !Number.isNaN(target) && typeof IntersectionObserver !== 'undefined' && !prefersReducedMotion()
  const [shown, setShown] = useState<number | null>(() => (animates ? from : null))

  const frame = useRef(0)
  useEffect(() => () => cancelAnimationFrame(frame.current), [])

  const count = () => {
    if (!animates) return
    cancelAnimationFrame(frame.current)
    const startAt = performance.now()
    const step = (now: number) => {
      const t = Math.min(1, (now - startAt) / duration)
      setShown(Math.round(from + (target - from) * easeOutExpo(t)))
      if (t < 1) frame.current = requestAnimationFrame(step)
      else setShown(null)
    }
    frame.current = requestAnimationFrame(step)
  }
  useInView(ref, count, () => {
    if (!animates) return
    cancelAnimationFrame(frame.current)
    setShown(from)
  })

  return (
    <span ref={ref} className={className}>
      <span className="sr-only">{value}</span>
      <span aria-hidden>{shown === null ? value : `${shown}${suffix}`}</span>
    </span>
  )
}

