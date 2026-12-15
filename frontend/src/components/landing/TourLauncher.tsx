import { Play, X } from 'lucide-react'
import { useEffect, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { TOUR_LENGTH, TOUR_POSTER, TOUR_PREVIEW } from './tour'
import { VideoTour } from './VideoTour'

const reducedMotion = () =>
  typeof window !== 'undefined' && (window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? false)

/**
 * The hero's way into the tour: a thumbnail that previews a silent highlight loop on hover,
 * and opens the full tour in a theater view on click, playing at once.
 */
export function TourLauncher() {
  const [open, setOpen] = useState(false)
  const [hover, setHover] = useState(false)
  const preview = hover && !reducedMotion()

  return (
    <>
      <button
        type="button"
        onClick={() => setOpen(true)}
        onMouseEnter={() => setHover(true)}
        onMouseLeave={() => setHover(false)}
        onFocus={() => setHover(true)}
        onBlur={() => setHover(false)}
        className="group flex w-full max-w-md items-center gap-4 rounded-2xl border border-zinc-200 bg-white/70 p-2 pr-4 text-left backdrop-blur transition-colors hover:border-brand-500/40 hover:bg-white dark:border-white/10 dark:bg-white/[0.03] dark:hover:border-brand-400/40 dark:hover:bg-white/[0.06]"
      >
        <span className="relative block aspect-video w-32 shrink-0 overflow-hidden rounded-xl bg-brand-950">
          <img src={TOUR_POSTER} alt="" className="size-full object-cover" />
          {preview && (
            <video src={TOUR_PREVIEW} className="absolute inset-0 size-full object-cover" autoPlay muted loop playsInline aria-hidden />
          )}
          <span className="absolute bottom-1.5 left-1.5 grid size-6 place-items-center rounded-full bg-white text-brand-700 shadow transition-transform group-hover:scale-110">
            <Play className="ml-px size-3 fill-current" aria-hidden />
          </span>
        </span>
        <span className="min-w-0">
          <span className="block text-xs font-medium text-zinc-500">
            5-minute tour <span aria-hidden>·</span> {TOUR_LENGTH}
          </span>
          <span className="mt-1 block font-semibold leading-snug text-zinc-900 dark:text-white">Three ways to break an AI app</span>
          <span className="mt-0.5 block text-sm text-zinc-500 dark:text-zinc-400">And how Prahari stops each one.</span>
        </span>
      </button>
      {/* Portal: the hero's entrance animation uses a transform, which would trap a fixed overlay inside it. */}
      {open && createPortal(<TourTheater onClose={() => setOpen(false)} />, document.body)}
    </>
  )
}

/** Full-screen player: labelled, closes on Escape or backdrop click, locks page scroll, and returns focus. */
function TourTheater({ onClose }: { onClose: () => void }) {
  const close = useRef<HTMLButtonElement>(null)

  useEffect(() => {
    const previous = document.activeElement as HTMLElement | null
    close.current?.focus()
    const overflow = document.body.style.overflow
    document.body.style.overflow = 'hidden'
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && onClose()
    document.addEventListener('keydown', onKey)
    return () => {
      document.removeEventListener('keydown', onKey)
      document.body.style.overflow = overflow
      previous?.focus()
    }
  }, [onClose])

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center p-4 sm:p-8">
      <div className="absolute inset-0 animate-fade-in bg-zinc-950/80 backdrop-blur-md" onClick={onClose} aria-hidden />
      <div
        role="dialog"
        aria-modal="true"
        aria-label="Prahari AI product tour"
        className="relative max-h-full w-full max-w-6xl animate-scale-in overflow-y-auto rounded-3xl bg-white p-4 shadow-2xl sm:p-6 dark:bg-zinc-900"
      >
        <div className="mb-4 flex items-center justify-between gap-4">
          <p className="font-semibold">Three ways to break an AI app, and how Prahari stops each</p>
          <button
            ref={close}
            type="button"
            onClick={onClose}
            aria-label="Close the tour"
            className="grid size-9 place-items-center rounded-full text-zinc-500 transition-colors hover:bg-zinc-100 hover:text-zinc-900 dark:hover:bg-zinc-800 dark:hover:text-white"
          >
            <X className="size-4" />
          </button>
        </div>
        <VideoTour autoPlay />
      </div>
    </div>
  )
}
