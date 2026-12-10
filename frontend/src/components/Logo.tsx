import { ShieldCheck } from 'lucide-react'
import { Link } from 'react-router'

export function Logo({ to = '/' }: { to?: string }) {
  return (
    <Link to={to} className="flex items-center gap-2 font-semibold tracking-tight">
      <span className="grid size-8 place-items-center rounded-lg bg-brand-600 text-white">
        <ShieldCheck className="size-5" aria-hidden />
      </span>
      <span>
        Prahari <span className="text-brand-600 dark:text-brand-400">AI</span>
      </span>
    </Link>
  )
}
