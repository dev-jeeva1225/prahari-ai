import { ArrowLeft, Compass, FileQuestion, ShieldCheck } from 'lucide-react'
import { Link } from 'react-router'
import { Logo } from '@/components/Logo'
import { buttonVariants } from '@/components/ui/button-variants'
import { cn } from '@/lib/cn'

export function NotFoundPage() {
  return (
    <div className="relative flex min-h-screen flex-col items-center justify-center gap-8 overflow-hidden px-4 text-center">
      <div className="bg-grid pointer-events-none absolute inset-0 -z-10" aria-hidden />
      <div className="bg-glow pointer-events-none absolute inset-0 -z-10" aria-hidden />
      <Logo />
      <div className="relative grid size-36 place-items-center" aria-hidden>
        <div className="absolute inset-0 rounded-full border border-dashed border-zinc-300 dark:border-zinc-700" />
        <div className="absolute inset-5 rounded-full bg-brand-500/10 blur-xl" />
        <span className="relative grid size-16 animate-float place-items-center rounded-2xl bg-white text-brand-600 shadow-lift ring-1 ring-zinc-200 dark:bg-zinc-900 dark:text-brand-400 dark:ring-zinc-800">
          <FileQuestion className="size-8" />
        </span>
        <span className="absolute -top-1 right-2 grid size-9 place-items-center rounded-xl bg-white text-zinc-400 shadow-soft ring-1 ring-zinc-200 dark:bg-zinc-900 dark:ring-zinc-800">
          <Compass className="size-4" />
        </span>
        <span className="absolute bottom-1 left-0 grid size-9 place-items-center rounded-xl bg-white text-zinc-400 shadow-soft ring-1 ring-zinc-200 dark:bg-zinc-900 dark:ring-zinc-800">
          <ShieldCheck className="size-4" />
        </span>
      </div>
      <div className="animate-in">
        <p className="font-mono text-sm font-semibold text-brand-600 dark:text-brand-400">404</p>
        <h1 className="mt-2 text-3xl font-semibold tracking-tight">Page not found</h1>
        <p className="mt-2 text-zinc-500">The page you are looking for does not exist or has moved.</p>
      </div>
      <div className="flex flex-wrap justify-center gap-3">
        <Link to="/" className={cn(buttonVariants(), 'group')}>
          <ArrowLeft className="size-4 group-hover:-translate-x-0.5" aria-hidden /> Back to home
        </Link>
        <Link to="/demo" className={buttonVariants({ variant: 'secondary' })}>
          Run the live demo
        </Link>
      </div>
    </div>
  )
}
