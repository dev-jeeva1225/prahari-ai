import { AlertTriangle, Home, RotateCcw } from 'lucide-react'
import { isRouteErrorResponse, Link, useRouteError } from 'react-router'
import { buttonVariants } from '@/components/ui/button-variants'

/** Shown instead of a blank page or stack trace when a route throws. */
export function RouteErrorPage() {
  const error = useRouteError()
  const detail = isRouteErrorResponse(error)
    ? `${error.status} ${error.statusText}`
    : error instanceof Error
      ? error.message
      : 'Unknown error'
  if (import.meta.env.DEV) console.error(error)

  return (
    <div className="grid min-h-screen place-items-center bg-zinc-50 px-6 dark:bg-zinc-950">
      <div className="max-w-md animate-in text-center">
        <span className="mx-auto grid size-14 place-items-center rounded-2xl bg-amber-50 ring-1 ring-amber-200 dark:bg-amber-500/10 dark:ring-amber-500/20">
          <AlertTriangle className="size-6 text-amber-500" aria-hidden />
        </span>
        <h1 className="mt-5 text-2xl font-semibold tracking-tight">Something went wrong</h1>
        <p className="mt-2 text-sm text-zinc-500 dark:text-zinc-400">
          This page hit an unexpected error. Reloading usually fixes it. If it keeps happening, the details below help us find it.
        </p>
        <p className="mt-4 rounded-lg bg-zinc-100 px-3 py-2 font-mono text-xs text-zinc-600 dark:bg-zinc-900 dark:text-zinc-400">{detail}</p>
        <div className="mt-6 flex justify-center gap-3">
          <button type="button" onClick={() => window.location.reload()} className={buttonVariants()}>
            <RotateCcw className="size-4" aria-hidden /> Reload
          </button>
          <Link to="/" className={buttonVariants({ variant: 'secondary' })}>
            <Home className="size-4" aria-hidden /> Home
          </Link>
        </div>
      </div>
    </div>
  )
}
