import { cn } from './cn.ts'

/** PaySetu mark: a "P" on an indigo gradient tile. */
export function PaySetuMark({ className }: { className?: string }) {
  return (
    <span
      className={cn(
        'grid shrink-0 place-items-center rounded-xl bg-gradient-to-br from-brand-500 to-brand-700 text-white shadow-sm shadow-brand-700/30 ring-1 ring-inset ring-white/20',
        className ?? 'size-9',
      )}
      aria-hidden
    >
      <svg viewBox="0 0 24 24" className="size-[55%]" fill="none" stroke="currentColor" strokeWidth="2.6" strokeLinecap="round" strokeLinejoin="round">
        <path d="M7 19V5h6.5a4.5 4.5 0 0 1 0 9H7" />
      </svg>
    </span>
  )
}
