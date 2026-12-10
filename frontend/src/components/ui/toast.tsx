import { useCallback, useMemo, useRef, useState, type ReactNode } from 'react'
import { CheckCircle2, Info, X, XCircle } from 'lucide-react'
import { cn } from '@/lib/cn'

import { ToastContext, type ToastApi, type ToastTone } from './use-toast'

interface ToastItem {
  id: number
  tone: ToastTone
  title: string
  description?: string
}
const icons = { success: CheckCircle2, error: XCircle, info: Info }
const iconTone = { success: 'text-emerald-500', error: 'text-rose-500', info: 'text-sky-500' }

/** Lightweight toasts: bottom-right, auto-dismiss after 4 s, announced to screen readers. */
export function ToastProvider({ children }: { children: ReactNode }) {
  const [items, setItems] = useState<ToastItem[]>([])
  const nextId = useRef(1)

  const dismiss = useCallback((id: number) => setItems((all) => all.filter((t) => t.id !== id)), [])
  const toast = useCallback<ToastApi['toast']>(
    ({ title, description, tone = 'success' }) => {
      const id = nextId.current++
      setItems((all) => [...all.slice(-3), { id, title, description, tone }])
      setTimeout(() => dismiss(id), 4000)
    },
    [dismiss],
  )
  const api = useMemo(() => ({ toast }), [toast])

  return (
    <ToastContext.Provider value={api}>
      {children}
      <div aria-live="polite" className="pointer-events-none fixed inset-x-4 bottom-4 z-50 flex flex-col items-end gap-2 sm:inset-x-auto sm:right-6">
        {items.map((t) => {
          const Icon = icons[t.tone]
          return (
            <div
              key={t.id}
              role="status"
              className="pointer-events-auto flex w-full max-w-sm animate-[scale-in_0.2s_var(--ease-out-expo)_both] items-start gap-3 rounded-xl border border-zinc-200 bg-white p-4 shadow-lift dark:border-zinc-800 dark:bg-zinc-900"
            >
              <Icon className={cn('mt-0.5 size-5 shrink-0', iconTone[t.tone])} aria-hidden />
              <div className="min-w-0 flex-1">
                <p className="text-sm font-medium">{t.title}</p>
                {t.description && <p className="mt-0.5 text-sm text-zinc-500 dark:text-zinc-400">{t.description}</p>}
              </div>
              <button type="button" onClick={() => dismiss(t.id)} aria-label="Dismiss" className="cursor-pointer rounded p-0.5 text-zinc-400 hover:text-zinc-700 dark:hover:text-zinc-200">
                <X className="size-4" aria-hidden />
              </button>
            </div>
          )
        })}
      </div>
    </ToastContext.Provider>
  )
}
