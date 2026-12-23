import { Sparkles, X } from 'lucide-react'
import type { ReactNode } from 'react'

/** Title bar shared by the chat and its loading state. */
export function PanelHeader({ onClose, actions }: { onClose: () => void; actions?: ReactNode }) {
  return (
    <div className="flex items-center gap-3 border-b border-zinc-200 px-4 py-3 dark:border-zinc-800">
      <span className="grid size-8 shrink-0 place-items-center rounded-lg bg-linear-to-br from-brand-500 to-accent-500 text-white shadow-sm">
        <Sparkles className="size-4" aria-hidden />
      </span>
      <div className="min-w-0 flex-1">
        <h2 id="ask-ai-title" className="text-sm leading-tight font-semibold">
          Juno
        </h2>
        <p className="text-xs text-zinc-500">AI guide to Prahari. Answers from the docs</p>
      </div>
      {actions}
      <button
        type="button"
        onClick={onClose}
        aria-label="Close Juno"
        title="Close (Esc)"
        className="grid size-8 cursor-pointer place-items-center rounded-lg text-zinc-500 transition-colors hover:bg-zinc-100 hover:text-zinc-900 dark:hover:bg-zinc-800 dark:hover:text-white"
      >
        <X className="size-4" aria-hidden />
      </button>
    </div>
  )
}
