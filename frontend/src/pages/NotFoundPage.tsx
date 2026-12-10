import { Link } from 'react-router'
import { Logo } from '@/components/Logo'
import { buttonVariants } from '@/components/ui/button-variants'

export function NotFoundPage() {
  return (
    <div className="flex min-h-screen flex-col items-center justify-center gap-6 px-4 text-center">
      <Logo />
      <div>
        <p className="text-sm font-semibold text-brand-600">404</p>
        <h1 className="mt-2 text-3xl font-semibold tracking-tight">Page not found</h1>
        <p className="mt-2 text-slate-500">The page you are looking for does not exist or has moved.</p>
      </div>
      <Link to="/" className={buttonVariants()}>
        Back to home
      </Link>
    </div>
  )
}
