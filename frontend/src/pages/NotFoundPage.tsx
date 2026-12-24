import { ArrowLeft } from 'lucide-react'
import { Link, useLocation } from 'react-router'
import { Logo } from '@/components/Logo'
import { buttonVariants } from '@/components/ui/button-variants'
import { cn } from '@/lib/cn'
import { usePageTitle } from '@/lib/usePageTitle'

export function NotFoundPage() {
  usePageTitle(useLocation().pathname)
  return (
    <div className="flex min-h-screen flex-col bg-paper text-stone-900 dark:bg-night dark:text-stone-100">
      <header className="mx-auto w-full max-w-7xl px-4 py-4 sm:px-6 lg:px-8">
        <Logo />
      </header>
      <main className="relative isolate flex flex-1 flex-col items-center justify-center px-4 pb-24 text-center">
        <div className="bg-lanes pointer-events-none absolute inset-0 -z-10" aria-hidden />
        <div className="relative" aria-hidden>
          <p className="font-display text-[11rem] leading-[0.8] tracking-tight sm:text-[18rem]">404</p>
          <span className="stamp absolute top-1/2 left-1/2 -translate-x-1/2 rotate-[-8deg] animate-stamp-in border-2 bg-paper px-4 py-2 text-xl text-refuse-700 [animation-delay:0.3s] sm:text-3xl dark:bg-night dark:text-refuse-400">
            Refused
          </span>
        </div>
        <h1 className="mt-10 font-display text-4xl tracking-tight sm:text-5xl">This page did not make it through</h1>
        <p className="mt-3 text-stone-600 dark:text-stone-400">It does not exist, or it has moved.</p>
        <div className="mt-8 flex flex-wrap justify-center gap-3">
          <Link to="/" className={cn(buttonVariants({ size: 'lg' }), 'group')}>
            <ArrowLeft className="size-4 group-hover:-translate-x-0.5" aria-hidden /> Back to home
          </Link>
          <Link to="/demo" className={buttonVariants({ variant: 'secondary', size: 'lg' })}>
            Run the live demo
          </Link>
        </div>
      </main>
    </div>
  )
}
