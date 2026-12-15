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
        className="group flex w-full max-w-md items-center gap-4 rounded-2xl border border-brand-500/25 bg-white/80 p-2.5 pr-5 text-left shadow-sm backdrop-blur transition hover:-translate-y-0.5 hover:border-brand-500/50 hover:shadow-lg hover:shadow-brand-500/10 dark:bg-zinc-900/60"
      >
        <span className="relative block aspect-video w-36 shrink-0 overflow-hidden rounded-xl bg-zinc-900 ring-1 ring-black/5">
          <img src={TOUR_POSTER} alt="" className="size-full object-cover" />
          {preview && (
            <video src={TOUR_PREVIEW} className="absolute inset-0 size-full object-cover" autoPlay muted loop playsInline aria-hidden />
          )}
          <span className="absolute inset-0 grid place-items-center bg-zinc-950/10 transition group-hover:bg-transparent">
            <span className="relative grid size-10 place-items-center rounded-full bg-brand-600 text-white shadow-lg transition group-hover:scale-110">
              <span className="absolute inset-0 animate-ping-slow rounded-full bg-brand-500/60 motion-reduce:hidden" aria-hidden />
              <Play className="relative ml-0.5 size-4 fill-current" aria-hidden />
            </span>
          </span>
          <span className="absolute bottom-1 right-1 rounded bg-zinc-950/75 px-1.5 py-0.5 font-mono text-[10px] font-medium text-white">
            {TOUR_LENGTH}
          </span>
        </span>
        <span>
          <span className="block text-xs font-semibold uppercase tracking-wide text-brand-600 dark:text-brand-400">5-minute tour</span>
          <span className="mt-0.5 block font-semibold text-zinc-900 dark:text-white">We tried to break it. Watch what happened.</span>
          <span className="mt-0.5 block text-sm text-zinc-500">A lookalike payment, a leaked Aadhaar, a dead AI provider.</span>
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
          <p className="font-semibold">Trying to break Prahari, in 5 minutes</p>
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
