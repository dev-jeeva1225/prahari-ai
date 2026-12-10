import { ShieldCheck } from 'lucide-react'
import { Link } from 'react-router'

export function Logo({ to = '/' }: { to?: string }) {
  return (
    <Link to={to} className="group flex shrink-0 items-center gap-2.5 whitespace-nowrap font-semibold tracking-tight" aria-label="Prahari AI home">
      <span className="relative grid size-8 place-items-center rounded-lg bg-gradient-to-br from-brand-500 to-brand-700 text-white shadow-sm shadow-brand-700/30 ring-1 ring-inset ring-white/20 transition-transform duration-300 group-hover:rotate-[-6deg] group-hover:scale-105">
        <ShieldCheck className="size-[18px]" aria-hidden />
      </span>
      <span className="text-[15px]">
        Prahari <span className="text-brand-600 dark:text-brand-400">AI</span>
      </span>
    </Link>
  )
}
