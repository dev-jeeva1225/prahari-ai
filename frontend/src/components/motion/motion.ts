import { useEffect, useRef, type CSSProperties, type RefObject } from 'react'

/**
 * Scroll-triggered motion for the public pages.
 *
 * Two shared IntersectionObservers watch every revealed group. When a group scrolls into view it gets
 * `data-shown`, and the CSS in index.css plays the entrance of each `.reveal` child (staggered with
 * `--i`). Once the group is completely off screen it is re-armed, so the entrance plays again on the
 * next pass; `data-from` records the side it left by, so it comes back in from that side. Nothing
 * re-renders. Without IntersectionObserver (old browsers, jsdom) groups show at once, and users who
 * prefer reduced motion never see content hidden in the first place.
 */

type Listener = (entry: IntersectionObserverEntry) => void
type Watcher = { io: IntersectionObserver; listeners: WeakMap<Element, Listener> }

function watcher(options: IntersectionObserverInit): Watcher {
  const listeners = new WeakMap<Element, Listener>()
  const io = new IntersectionObserver((entries) => {
    for (const entry of entries) listeners.get(entry.target)?.(entry)
  }, options)
  return { io, listeners }
}

let shared: { enter: Watcher; leave: Watcher } | null = null

function watchers() {
  if (typeof IntersectionObserver === 'undefined') return null
  shared ??= {
    // Enter a little after the edge of the screen, so the motion is seen; leave only when fully gone,
    // so nothing disappears while any of it is still visible.
    enter: watcher({ rootMargin: '0px 0px -12% 0px', threshold: 0.12 }),
    leave: watcher({ threshold: 0 }),
  }
  return shared
}

/** Calls `onEnter` each time the element scrolls into view, and `onLeave` once it is fully off screen again. */
export function useInView<T extends Element>(ref: RefObject<T | null>, onEnter: () => void, onLeave?: (side: 'above' | 'below') => void) {
  const callbacks = useRef({ onEnter, onLeave })
  useEffect(() => {
    callbacks.current = { onEnter, onLeave }
  })
  useEffect(() => {
    const el = ref.current
    if (!el) return
    const w = watchers()
    if (!w) {
      callbacks.current.onEnter()
      return
    }
    let inside = false
    w.enter.listeners.set(el, (entry) => {
      if (!entry.isIntersecting || inside) return
      inside = true
      callbacks.current.onEnter()
    })
    w.leave.listeners.set(el, (entry) => {
      if (entry.isIntersecting) return
      inside = false
      callbacks.current.onLeave?.(entry.boundingClientRect.top < 0 ? 'above' : 'below')
    })
    w.enter.io.observe(el)
    w.leave.io.observe(el)
    return () => {
      for (const { io, listeners } of [w.enter, w.leave]) {
        io.unobserve(el)
        listeners.delete(el)
      }
    }
  }, [ref])
}

/** Returns a ref; the element has `data-shown` while it is in view. */
export function useReveal<T extends HTMLElement>() {
  const ref = useRef<T>(null)
  useInView(
    ref,
    () => ref.current?.setAttribute('data-shown', ''),
    (side) => {
      ref.current?.removeAttribute('data-shown')
      ref.current?.setAttribute('data-from', side)
    },
  )
  return ref
}

/** Calls `update` at most once per frame while the page scrolls or resizes, and once at the start. */
export function useOnScrollFrame(update: () => void) {
  const callback = useRef(update)
  useEffect(() => {
    callback.current = update
  })
  useEffect(() => {
    let frame = 0
    const schedule = () => {
      frame ||= requestAnimationFrame(() => {
        frame = 0
        callback.current()
      })
    }
    schedule()
    window.addEventListener('scroll', schedule, { passive: true })
    window.addEventListener('resize', schedule)
    return () => {
      cancelAnimationFrame(frame)
      window.removeEventListener('scroll', schedule)
      window.removeEventListener('resize', schedule)
    }
  }, [])
}

/** Staggers siblings: their entrance waits `--i` steps. */
export const stagger = (i: number) => ({ '--i': i }) as CSSProperties

export function prefersReducedMotion() {
  return typeof window !== 'undefined' && Boolean(window.matchMedia?.('(prefers-reduced-motion: reduce)').matches)
}

export const easeOutExpo = (t: number) => (t >= 1 ? 1 : 1 - 2 ** (-10 * t))
