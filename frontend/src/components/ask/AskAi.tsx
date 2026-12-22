import { Loader2, Sparkles } from 'lucide-react'
import { lazy, Suspense, use, useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { cn } from '@/lib/cn'
import { AskAiContext, shortcutLabel } from './askAiContext'
import { PanelHeader } from './PanelHeader'

/** The chat is a separate chunk: pages that never open the panel do not download it. */
const AskChat = lazy(() => import('./AskChat').then((m) => ({ default: m.AskChat })))

/**
 * Juno, the docs assistant (Ask Prahari in the backend and docs): AI answers about Prahari from its own docs, in a panel on the right of the public pages
 * (full screen on phones). Opened from the header button, the floating launcher, the docs page or
 * Cmd/Ctrl+K. It never opens by itself. Closing it ends the conversation; the next open starts fresh.
 *
 * `launcherOnDesktop={false}` hides the floating launcher from `lg` up, where the sticky header
 * already shows its own button. Narrower screens have no header button, so they always keep the launcher.
 */
export function AskAiProvider({
  children,
  showLauncher = true,
  launcherOnDesktop = true,
}: {
  children: ReactNode
  showLauncher?: boolean
  launcherOnDesktop?: boolean
}) {
  const [open, setOpen] = useState(false)
  const launcherRef = useRef<HTMLButtonElement>(null)
  const returnFocus = useRef<HTMLElement | null>(null)
  const restoreFocus = useRef(false)

  const show = useCallback(() => {
    returnFocus.current = document.activeElement instanceof HTMLElement ? document.activeElement : null
    setOpen(true)
  }, [])

  const close = useCallback(() => {
    restoreFocus.current = true
    setOpen(false)
  }, [])

  // After the panel closes, focus goes back to whatever opened it, or to the launcher.
  useEffect(() => {
    if (open || !restoreFocus.current) return
    restoreFocus.current = false
    const target = returnFocus.current?.isConnected ? returnFocus.current : launcherRef.current
    target?.focus()
  }, [open])

  // On phones the panel covers the page, so the page behind it should not scroll.
  useEffect(() => {
    if (!open || !window.matchMedia?.('(max-width: 639px)').matches) return
    const previous = document.body.style.overflow
    document.body.style.overflow = 'hidden'
    return () => {
      document.body.style.overflow = previous
    }
  }, [open])

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault()
        if (open) close()
        else show()
      } else if (e.key === 'Escape' && open) {
        close()
      }
    }
    document.addEventListener('keydown', onKey)
    return () => document.removeEventListener('keydown', onKey)
  }, [open, show, close])

  const api = useMemo(() => ({ open: show }), [show])

  return (
    <AskAiContext value={api}>
      {children}
      {showLauncher && (
        <button
          ref={launcherRef}
          type="button"
          onClick={show}
          hidden={open}
          aria-haspopup="dialog"
          className={cn(
            'group fixed right-4 bottom-4 z-40 inline-flex cursor-pointer items-center gap-2 rounded-full bg-linear-to-r from-brand-600 to-accent-500 py-2.5 pr-3 pl-3.5 text-sm font-medium text-white shadow-glow transition-transform hover:-translate-y-0.5 active:scale-95 sm:right-6 sm:bottom-6',
            !launcherOnDesktop && 'lg:hidden',
          )}
        >
          <Sparkles className="size-4 transition-transform group-hover:rotate-12" aria-hidden />
          Ask Juno about Prahari
          <kbd className="hidden rounded-md bg-white/20 px-1.5 py-0.5 font-sans text-[11px] font-medium sm:inline">{shortcutLabel()}</kbd>
        </button>
      )}
      {open && (
        <div
          role="dialog"
          aria-modal="false"
          aria-labelledby="ask-ai-title"
          className={cn(
            'fixed inset-0 z-50 flex flex-col bg-white dark:bg-zinc-950',
            'sm:inset-y-0 sm:right-0 sm:left-auto sm:w-[28rem] sm:border-l sm:border-zinc-200 sm:shadow-2xl sm:dark:border-zinc-800',
            'animate-fade-up sm:animate-slide-in-right motion-reduce:animate-none',
          )}
        >
          <Suspense fallback={<LoadingPanel onClose={close} />}>
            <AskChat onClose={close} />
          </Suspense>
        </div>
      )}
    </AskAiContext>
  )
}

/** The header button that opens the panel, with its keyboard shortcut. */
export function AskAiButton({ className }: { className?: string }) {
  const ask = use(AskAiContext)
  if (!ask) return null
  return (
    <button
      type="button"
      onClick={ask.open}
      aria-haspopup="dialog"
      className={cn(
        'inline-flex cursor-pointer items-center gap-2 whitespace-nowrap rounded-lg border border-zinc-200 bg-white/60 py-1.5 pr-1.5 pl-2.5 text-sm text-zinc-600 transition-colors hover:border-brand-400 hover:text-zinc-900 dark:border-zinc-800 dark:bg-zinc-900/60 dark:text-zinc-300 dark:hover:text-white',
        className,
      )}
    >
      <Sparkles className="size-4 text-brand-500" aria-hidden />
      Ask Juno about Prahari
      <kbd className="rounded border border-zinc-200 bg-zinc-50 px-1.5 py-px font-sans text-[11px] text-zinc-500 dark:border-zinc-700 dark:bg-zinc-800 dark:text-zinc-400">
        {shortcutLabel()}
      </kbd>
    </button>
  )
}

function LoadingPanel({ onClose }: { onClose: () => void }) {
  return (
    <>
      <PanelHeader onClose={onClose} />
      <p className="flex items-center gap-2 p-5 text-sm text-zinc-500">
        <Loader2 className="size-4 animate-spin" aria-hidden /> Loading…
      </p>
    </>
  )
}
