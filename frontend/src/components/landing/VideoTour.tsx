import { Play, PlayCircle } from 'lucide-react'
import { useRef, useState } from 'react'
import { cn } from '@/lib/cn'
import { TOUR_POSTER, TOUR_VIDEO, chapters } from './tour'

const clock = (s: number) => `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`

export function VideoTour({ autoPlay = false }: { autoPlay?: boolean }) {
  const video = useRef<HTMLVideoElement>(null)
  const [current, setCurrent] = useState(0)
  const [started, setStarted] = useState(autoPlay)

  const jump = (at: number) => {
    const v = video.current
    if (!v) return
    v.currentTime = at
    void v.play().catch(() => {})
  }

  const onTime = () => {
    const t = video.current?.currentTime ?? 0
    setCurrent(Math.max(0, chapters.findLastIndex((c) => c.at <= t)))
  }

  return (
    <div className="grid gap-6 lg:grid-cols-[1fr_17rem]">
      <div className="relative overflow-hidden rounded-2xl bg-zinc-950 shadow-xl ring-1 ring-zinc-200 dark:ring-zinc-800">
        <video
          ref={video}
          className="aspect-video w-full"
          src={TOUR_VIDEO}
          poster={TOUR_POSTER}
          controls
          playsInline
          preload={autoPlay ? 'auto' : 'none'}
          autoPlay={autoPlay}
          onTimeUpdate={onTime}
          onPlay={() => setStarted(true)}
          aria-label="Prahari AI product tour, 5 minutes, with captions"
        />
        {!started && (
          <button
            type="button"
            onClick={() => jump(0)}
            className="group absolute inset-x-0 bottom-14 mx-auto flex w-fit items-center gap-2.5 rounded-full bg-white py-2 pl-2 pr-5 text-sm font-semibold text-zinc-900 shadow-xl transition hover:scale-105"
          >
            <span className="grid size-8 place-items-center rounded-full bg-brand-600 text-white">
              <Play className="ml-0.5 size-3.5 fill-current" aria-hidden />
            </span>
            Play the tour
          </button>
        )}
      </div>
      <nav aria-label="Tour chapters">
        <p className="mb-2 text-xs font-semibold uppercase tracking-wide text-zinc-500">Jump to</p>
        <ol className="space-y-1">
          {chapters.map((c, i) => (
            <li key={c.at}>
              <button
                type="button"
                onClick={() => jump(c.at)}
                aria-current={i === current ? 'true' : undefined}
                className={cn(
                  'flex w-full items-center gap-2.5 rounded-lg px-2.5 py-1.5 text-left text-sm transition-colors',
                  i === current
                    ? 'bg-brand-50 font-medium text-brand-800 dark:bg-brand-500/10 dark:text-brand-300'
                    : 'text-zinc-600 hover:bg-zinc-100 dark:text-zinc-400 dark:hover:bg-zinc-800/60',
                )}
              >
                <span className="w-9 shrink-0 font-mono text-xs tabular-nums text-zinc-400">{clock(c.at)}</span>
                <span>{c.title}</span>
              </button>
            </li>
          ))}
        </ol>
        <p className="mt-4 flex items-start gap-1.5 text-xs leading-relaxed text-zinc-400">
          <PlayCircle className="mt-0.5 size-3.5 shrink-0" aria-hidden />
          Recorded on the live site. Narrated by a computer voice, with captions.
        </p>
      </nav>
    </div>
  )
}
