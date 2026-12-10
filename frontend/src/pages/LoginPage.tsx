import { Eye } from 'lucide-react'
import { useEffect, useRef, useState, type FormEvent } from 'react'
import { Navigate, useNavigate, useSearchParams } from 'react-router'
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
    <div className="mx-auto flex max-w-md flex-col px-4 py-16">
      <h1 className="text-2xl font-semibold tracking-tight">Sign in to the dashboard</h1>
      <p className="mt-2 text-sm text-slate-500">
        Visitors can explore the shared demo tenant without an account.
      </p>

      <Button
        size="lg"
        className="mt-6 w-full"
        loading={demo.isPending}
        onClick={() => demo.mutate(undefined, { onSuccess: () => navigate(next, { replace: true }) })}
      >
        <Eye className="size-4" aria-hidden /> Continue as demo viewer (read-only)
      </Button>

      <div className="my-6 flex items-center gap-3 text-xs text-slate-400">
        <span className="h-px flex-1 bg-slate-200 dark:bg-slate-800" /> or sign in as an admin
        <span className="h-px flex-1 bg-slate-200 dark:bg-slate-800" />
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
            <p role="alert" className="rounded-lg bg-rose-50 px-3 py-2 text-sm text-rose-700 dark:bg-rose-950 dark:text-rose-300">
              {errorMessage(error)}
            </p>
          )}
          <Button type="submit" variant="secondary" className="w-full" loading={login.isPending} disabled={!email || !password}>
            Sign in
          </Button>
        </form>
      </Card>
    </div>
  )
}
