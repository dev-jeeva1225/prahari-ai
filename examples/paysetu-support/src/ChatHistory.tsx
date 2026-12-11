import { useEffect, useRef, useState } from 'react'
import { History, MessageSquare, Trash2, X } from 'lucide-react'
import { chatTitle, MAX_PAST_CHATS, type PastChat } from './chatStorage.ts'
import { cn } from './cn.ts'

const when = new Intl.DateTimeFormat('en-IN', { hour: 'numeric', minute: '2-digit' })

/**
 * Header button with the list of previous chats in this tab. Opening one swaps it with the open
 * chat, which goes to the top of the list.
 */
export function ChatHistory({
  chats,
  onOpen,
  onDelete,
  onClear,
}: {
  chats: PastChat[]
  onOpen: (id: string) => void
  onDelete: (id: string) => void
  onClear: () => void
}) {
  const [open, setOpen] = useState(false)
  const root = useRef<HTMLDivElement>(null)

  useEffect(() => {
    if (!open) return
    const onPointer = (e: PointerEvent) => {
      if (!root.current?.contains(e.target as Node)) setOpen(false)
    }
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setOpen(false)
    }
    document.addEventListener('pointerdown', onPointer)
    document.addEventListener('keydown', onKey)
    return () => {
      document.removeEventListener('pointerdown', onPointer)
      document.removeEventListener('keydown', onKey)
    }
  }, [open])

  return (
    <div ref={root} className="relative">
      <button
        type="button"
        onClick={() => setOpen((v) => !v)}
        aria-expanded={open}
        aria-haspopup="dialog"
        aria-label={`Previous chats (${chats.length})`}
        title="Previous chats in this tab"
        className="relative inline-flex h-9 min-w-9 cursor-pointer items-center justify-center gap-1.5 rounded-lg border border-zinc-200 bg-white px-2.5 text-sm font-medium text-zinc-700 shadow-sm transition-all hover:border-zinc-300 hover:bg-zinc-50 active:scale-[0.97] dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-200 dark:hover:border-zinc-700 dark:hover:bg-zinc-800"
      >
        <History className="size-4" aria-hidden />
        <span className="hidden sm:inline">Chats</span>
        {chats.length > 0 && (
          <span className="grid min-w-4 place-items-center rounded-full bg-brand-600 px-1 font-mono text-[10px] font-semibold leading-4 text-white">{chats.length}</span>
        )}
      </button>

      {open && (
        <div
          role="dialog"
          aria-label="Previous chats"
          className="absolute right-0 top-full z-30 mt-2 w-[min(22rem,calc(100vw-2rem))] origin-top-right animate-scale-in overflow-hidden rounded-xl border border-zinc-200 bg-white shadow-xl shadow-zinc-900/10 dark:border-zinc-800 dark:bg-zinc-900 dark:shadow-black/40"
        >
          <div className="flex items-center justify-between border-b border-zinc-100 px-4 py-3 dark:border-zinc-800">
            <div>
              <p className="text-sm font-semibold">Previous chats</p>
              <p className="text-[11px] text-zinc-500 dark:text-zinc-400">
                Last {MAX_PAST_CHATS}, in this tab only. Closing the tab clears them.
              </p>
            </div>
            <button
              type="button"
              onClick={() => setOpen(false)}
              aria-label="Close"
              className="grid size-7 cursor-pointer place-items-center rounded-md text-zinc-500 hover:bg-zinc-100 hover:text-zinc-900 dark:hover:bg-zinc-800 dark:hover:text-white"
            >
              <X className="size-4" aria-hidden />
            </button>
          </div>

          {chats.length === 0 ? (
            <div className="px-4 py-8 text-center">
              <MessageSquare className="mx-auto size-6 text-zinc-300 dark:text-zinc-600" aria-hidden />
              <p className="mt-2 text-sm font-medium">No previous chats yet</p>
              <p className="mt-1 text-xs text-zinc-500 dark:text-zinc-400">When you start a new chat, the current one is kept here.</p>
            </div>
          ) : (
            <>
              <ul className="max-h-80 divide-y divide-zinc-100 overflow-y-auto dark:divide-zinc-800">
                {chats.map((c) => {
                  const answers = c.messages.filter((m) => m.role === 'assistant' && !m.error).length
                  return (
                    <li key={c.id} className="group flex items-center gap-1 pr-2 hover:bg-zinc-50 dark:hover:bg-zinc-800/60">
                      <button
                        type="button"
                        onClick={() => {
                          onOpen(c.id)
                          setOpen(false)
                        }}
                        className="min-w-0 flex-1 cursor-pointer px-4 py-2.5 text-left"
                      >
                        <span className="block truncate text-sm font-medium">{chatTitle(c.messages)}</span>
                        <span className="block text-[11px] text-zinc-500 dark:text-zinc-400">
                          {answers} {answers === 1 ? 'answer' : 'answers'} · {when.format(new Date(c.updatedAt))}
                        </span>
                      </button>
                      <button
                        type="button"
                        onClick={() => onDelete(c.id)}
                        aria-label={`Delete chat: ${chatTitle(c.messages)}`}
                        className={cn(
                          'grid size-7 shrink-0 cursor-pointer place-items-center rounded-md text-zinc-400 transition-opacity hover:bg-rose-50 hover:text-rose-600 dark:hover:bg-rose-500/10 dark:hover:text-rose-400',
                          'opacity-100 sm:opacity-0 sm:group-hover:opacity-100 sm:focus-visible:opacity-100',
                        )}
                      >
                        <Trash2 className="size-3.5" aria-hidden />
                      </button>
                    </li>
                  )
                })}
              </ul>
              <div className="border-t border-zinc-100 px-4 py-2 text-right dark:border-zinc-800">
                <button
                  type="button"
                  onClick={onClear}
                  className="cursor-pointer text-xs font-medium text-zinc-500 hover:text-rose-600 dark:text-zinc-400 dark:hover:text-rose-400"
                >
                  Clear all
                </button>
              </div>
            </>
          )}
        </div>
      )}
    </div>
  )
}
