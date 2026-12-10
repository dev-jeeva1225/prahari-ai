import { ArrowRight, DatabaseZap, Eye, Fingerprint, ServerCrash } from 'lucide-react'
import { useEffect, useRef, useState, type CSSProperties, type FormEvent } from 'react'
import { Link, Navigate, useNavigate, useSearchParams } from 'react-router'
import { useDemoLogin, useLogin, useMe } from '@/auth/useAuth'
import { Button } from '@/components/ui/button'
import { Card, Input, Label } from '@/components/ui/primitives'
import { ApiError } from '@/lib/api'

function errorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    if (error.status === 429) return 'Too many sign-in attempts. Wait a minute and try again.'
    if (error.status === 401) return 'Invalid email or password.'
    return error.message
  }
  return error instanceof Error ? error.message : 'Sign-in failed.'
}

export function LoginPage() {
  const me = useMe()
  const login = useLogin()
  const demo = useDemoLogin()
  const navigate = useNavigate()
  const [params] = useSearchParams()
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const autoDemoStarted = useRef(false)

  const wantsDemo = params.get('demo') === '1'
  // Only same-app paths, so the parameter cannot become an open redirect.
  const nextParam = params.get('next')
  const next = nextParam && /^\/app(\/[\w-]*)*$/.test(nextParam) ? nextParam : '/app'

  useEffect(() => {
    if (wantsDemo && me.data === null && !autoDemoStarted.current) {
      autoDemoStarted.current = true
      demo.mutate(undefined, { onSuccess: () => navigate(next, { replace: true }) })
    }
  }, [wantsDemo, me.data, demo, navigate, next])

  if (me.data) return <Navigate to={next} replace />

  function submit(e: FormEvent) {
    e.preventDefault()
    login.mutate({ email, password }, { onSuccess: () => navigate(next, { replace: true }) })
  }

  const error = login.error ?? demo.error

  return (
    <div className="mx-auto grid max-w-7xl items-stretch gap-10 px-4 py-12 sm:px-6 sm:py-16 lg:grid-cols-2 lg:px-8">
      <aside className="relative hidden overflow-hidden rounded-3xl bg-zinc-950 p-10 text-white ring-1 ring-zinc-800 lg:flex lg:flex-col">
        <div className="bg-grid pointer-events-none absolute inset-0 opacity-40" aria-hidden />
        <div className="pointer-events-none absolute -top-24 -left-24 size-80 rounded-full bg-brand-500/30 blur-3xl" aria-hidden />
        <div className="pointer-events-none absolute -right-24 -bottom-24 size-72 rounded-full bg-accent-500/20 blur-3xl" aria-hidden />
        <p className="relative text-sm font-semibold text-brand-300">Prahari AI dashboard</p>
        <h2 className="relative mt-3 text-3xl font-semibold tracking-tight">Every request, cache hit and masked value in one place.</h2>
        <ul className="relative mt-10 space-y-5">
          {[
            { icon: DatabaseZap, title: 'Spend and savings', body: 'Cost per request and rupees saved by the cache.' },
            { icon: Fingerprint, title: 'Redactions by type', body: 'What was masked, never the values themselves.' },
            { icon: ServerCrash, title: 'Provider health', body: 'Fallbacks, circuit breakers and latency per stage.' },
          ].map(({ icon: Icon, title, body }, i) => (
            <li key={title} className="flex animate-in gap-4" style={{ '--i': i + 1 } as CSSProperties}>
              <span className="grid size-10 shrink-0 place-items-center rounded-xl bg-white/5 text-brand-300 ring-1 ring-white/10">
                <Icon className="size-5" aria-hidden />
              </span>
              <div>
                <p className="font-medium">{title}</p>
                <p className="mt-0.5 text-sm text-zinc-400">{body}</p>
              </div>
            </li>
          ))}
        </ul>
        <p className="relative mt-auto pt-10 text-sm text-zinc-500">
          Demo data is synthetic. No real personal data is stored.
        </p>
      </aside>

      <div className="mx-auto flex w-full max-w-md flex-col justify-center">
        <h1 className="animate-in text-2xl font-semibold tracking-tight sm:text-3xl">Sign in to the dashboard</h1>
        <p className="mt-2 animate-in text-sm text-zinc-500" style={{ '--i': 1 } as CSSProperties}>
          Visitors can explore the shared demo tenant without an account.
        </p>

        <div className="mt-6 animate-in rounded-2xl border border-brand-500/25 bg-brand-50/60 p-4 dark:bg-brand-500/10" style={{ '--i': 2 } as CSSProperties}>
          <Button
            size="lg"
            className="group w-full"
            loading={demo.isPending}
            onClick={() => demo.mutate(undefined, { onSuccess: () => navigate(next, { replace: true }) })}
          >
            <Eye className="size-4" aria-hidden /> Continue as demo viewer (read-only)
            <ArrowRight className="size-4 group-hover:translate-x-0.5" aria-hidden />
          </Button>
          <p className="mt-2.5 text-center text-xs text-zinc-600 dark:text-zinc-400">No sign-up. You can look at everything but change nothing.</p>
        </div>

        <div className="my-6 flex items-center gap-3 text-xs text-zinc-400">
          <span className="h-px flex-1 bg-zinc-200 dark:bg-zinc-800" /> or sign in as an admin
          <span className="h-px flex-1 bg-zinc-200 dark:bg-zinc-800" />
        </div>

        <Card className="p-5">
          <form onSubmit={submit} className="space-y-4" noValidate>
            <div className="space-y-1.5">
              <Label htmlFor="email">Email</Label>
              <Input id="email" type="email" autoComplete="username" required value={email} onChange={(e) => setEmail(e.target.value)} />
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="password">Password</Label>
              <Input
                id="password"
                type="password"
                autoComplete="current-password"
                required
                value={password}
                onChange={(e) => setPassword(e.target.value)}
              />
            </div>
            {error && (
              <p role="alert" className="animate-scale-in rounded-lg bg-rose-50 px-3 py-2 text-sm text-rose-700 ring-1 ring-rose-600/15 ring-inset dark:bg-rose-950 dark:text-rose-300">
                {errorMessage(error)}
              </p>
            )}
            <Button type="submit" variant="secondary" className="w-full" loading={login.isPending} disabled={!email || !password}>
              Sign in
            </Button>
          </form>
        </Card>
        <p className="mt-6 text-center text-sm text-zinc-500">
          Just looking?{' '}
          <Link to="/demo" className="font-medium text-brand-700 underline-offset-4 hover:underline dark:text-brand-400">
            Run the live demo
          </Link>{' '}
          instead.
        </p>
      </div>
    </div>
  )
}
