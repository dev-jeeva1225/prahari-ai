import { Loader2, Sparkles } from 'lucide-react'
import { lazy, Suspense, use, useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { cn } from '@/lib/cn'
import { AskAiContext, shortcutLabel } from './askAiContext'
import { PanelHeader } from './PanelHeader'

/** The chat is a separate chunk: pages that never open the panel do not download it. */
const AskChat = lazy(() => import('./AskChat').then((m) => ({ default: m.AskChat })))

/**
 * Juno, the docs assistant (Ask Prahari in the backend and docs): AI answers about Prahari from its own docs, in a panel on the right of the public pages
 * (full screen on phones). Opened from the header button, the mobile dock or
 * Cmd/Ctrl+K. It never opens by itself. Closing it ends the conversation; the next open starts fresh.
 * With `enabled` false (the sign-in page) the shortcut does nothing, and an open panel closes.
 */
export function AskAiProvider({ children, enabled = true }: { children: ReactNode; enabled?: boolean }) {
  const [open, setOpen] = useState(false)
  if (!enabled && open) setOpen(false)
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

  // After the panel closes, focus goes back to whatever opened it.
  useEffect(() => {
    if (open || !restoreFocus.current) return
    restoreFocus.current = false
    if (returnFocus.current?.isConnected) returnFocus.current.focus()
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
    if (!enabled) return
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
  }, [enabled, open, show, close])

  const api = useMemo(() => ({ open: show }), [show])

  return (
    <AskAiContext value={api}>
      {children}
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
        'inline-flex cursor-pointer items-center gap-2 whitespace-nowrap rounded-full border border-zinc-200 bg-white/60 py-2 pr-2.5 pl-3 text-sm text-zinc-600 transition-colors hover:border-brand-400 hover:text-zinc-900 dark:border-zinc-800 dark:bg-zinc-900/60 dark:text-zinc-300 dark:hover:text-white',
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
