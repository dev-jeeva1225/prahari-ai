import { MessageSquare, Moon, SquarePen, Sun, Trash2, X } from 'lucide-react'
import { chatTitle, MAX_PAST_CHATS, type PastChat } from './chatStorage.ts'
import { cn } from './cn.ts'

const when = new Intl.DateTimeFormat('en-IN', { hour: 'numeric', minute: '2-digit' })

export interface ChatSidebarProps {
  /** The open chat's first question, or null while it is empty. */
  current: string | null
  chats: PastChat[]
  pending: boolean
  canStartNew: boolean
  theme: 'light' | 'dark'
  onNew: () => void
  onOpen: (id: string) => void
  onDelete: (id: string) => void
  onClear: () => void
  onToggleTheme: () => void
  /** Shown in the phone drawer only. */
  onClose?: () => void
  className?: string
}

/**
 * The customer's side of the app: New chat, the chats of this tab and the theme. Prahari's
 * own view stays on the right, so each side has one job.
 */
export function ChatSidebar({
  current,
  chats,
  pending,
  canStartNew,
  theme,
  onNew,
  onOpen,
  onDelete,
  onClear,
  onToggleTheme,
  onClose,
  className,
}: ChatSidebarProps) {
  return (
    <nav
      aria-label="Chats"
      className={cn(
        'flex min-h-0 flex-col overflow-hidden rounded-2xl border border-zinc-200/80 bg-white/90 shadow-soft backdrop-blur dark:border-zinc-800 dark:bg-zinc-900/60 dark:shadow-none',
        className,
      )}
    >
      <div className="flex items-center gap-2 p-3">
        <button
          type="button"
          onClick={onNew}
          disabled={!canStartNew}
          aria-label="New chat"
          title="Start a new conversation"
          className="inline-flex h-10 flex-1 cursor-pointer items-center gap-2 rounded-xl bg-gradient-to-b from-brand-500 to-brand-600 px-3 text-sm font-medium text-white shadow-sm shadow-brand-700/30 ring-1 ring-inset ring-white/15 transition-all hover:brightness-110 active:scale-[0.98] disabled:cursor-not-allowed disabled:opacity-50 disabled:hover:brightness-100"
        >
          <SquarePen className="size-4" aria-hidden />
          New chat
        </button>
        {onClose && (
          <button
            type="button"
            onClick={onClose}
            aria-label="Close chats"
            className="grid size-10 shrink-0 cursor-pointer place-items-center rounded-xl text-zinc-500 hover:bg-zinc-100 hover:text-zinc-900 dark:hover:bg-zinc-800 dark:hover:text-white"
          >
            <X className="size-4" aria-hidden />
          </button>
        )}
      </div>

      <div className="min-h-0 flex-1 overflow-y-auto px-2 pb-2">
        <p className="px-2 pb-1.5 pt-1 text-[11px] font-semibold uppercase tracking-wider text-zinc-400">Chats</p>
        <ul className="space-y-0.5">
          {current && (
            <li>
              <span
                aria-current="true"
                className="flex items-center gap-2 rounded-lg bg-brand-50 px-2.5 py-2 text-sm font-medium text-brand-800 dark:bg-brand-500/15 dark:text-brand-200"
              >
                <span className="size-1.5 shrink-0 rounded-full bg-brand-500" aria-hidden />
                <span className="min-w-0 flex-1 truncate">{current}</span>
                {pending && <span className="text-[10px] font-normal text-brand-500">typing…</span>}
              </span>
            </li>
          )}
          {chats.map((c) => {
            const title = chatTitle(c.messages)
            const answers = c.messages.filter((m) => m.role === 'assistant' && !m.error).length
            return (
              <li key={c.id} className="group relative">
                <button
                  type="button"
                  onClick={() => onOpen(c.id)}
                  disabled={pending}
                  className="block w-full cursor-pointer rounded-lg px-2.5 py-2 pr-9 text-left transition-colors hover:bg-zinc-100 disabled:cursor-not-allowed disabled:opacity-60 dark:hover:bg-zinc-800/70"
                >
                  <span className="block truncate text-sm text-zinc-700 dark:text-zinc-200">{title}</span>
                  <span className="block text-[11px] text-zinc-400">
                    {answers} {answers === 1 ? 'answer' : 'answers'} · {when.format(new Date(c.updatedAt))}
                  </span>
                </button>
                <button
                  type="button"
                  onClick={() => onDelete(c.id)}
                  aria-label={`Delete chat: ${title}`}
                  className="absolute right-1.5 top-1/2 grid size-7 -translate-y-1/2 cursor-pointer place-items-center rounded-md text-zinc-400 transition-opacity hover:bg-rose-50 hover:text-rose-600 sm:opacity-0 sm:group-hover:opacity-100 sm:focus-visible:opacity-100 dark:hover:bg-rose-500/10 dark:hover:text-rose-400"
                >
                  <Trash2 className="size-3.5" aria-hidden />
                </button>
              </li>
            )
          })}
        </ul>
        {!current && chats.length === 0 && (
          <div className="px-3 py-8 text-center">
            <MessageSquare className="mx-auto size-5 text-zinc-300 dark:text-zinc-600" aria-hidden />
            <p className="mt-2 text-xs text-zinc-500 dark:text-zinc-400">Your chats appear here.</p>
          </div>
        )}
      </div>

      <div className="space-y-2 border-t border-zinc-100 p-3 dark:border-zinc-800">
        <p className="px-1 text-[11px] leading-relaxed text-zinc-500 dark:text-zinc-400">
          The last {MAX_PAST_CHATS} chats stay in this tab only. Closing the tab clears them.
          {chats.length > 0 && (
            <>
              {' '}
              <button type="button" onClick={onClear} className="cursor-pointer font-medium text-zinc-600 underline-offset-2 hover:text-rose-600 hover:underline dark:text-zinc-300 dark:hover:text-rose-400">
                Clear all
              </button>
            </>
          )}
        </p>
        <button
          type="button"
          onClick={onToggleTheme}
          aria-label={theme === 'dark' ? 'Switch to light theme' : 'Switch to dark theme'}
          className="flex w-full cursor-pointer items-center gap-2 rounded-lg px-2 py-1.5 text-sm text-zinc-600 transition-colors hover:bg-zinc-100 dark:text-zinc-300 dark:hover:bg-zinc-800/70"
        >
          <span key={theme} className="animate-scale-in">
            {theme === 'dark' ? <Sun className="size-4" aria-hidden /> : <Moon className="size-4" aria-hidden />}
          </span>
          {theme === 'dark' ? 'Light theme' : 'Dark theme'}
        </button>
      </div>
    </nav>
  )
}
