import { Suspense, type ReactNode } from 'react'
import { createBrowserRouter } from 'react-router'
import { AppLayout } from '@/layouts/AppLayout'
import { PublicLayout } from '@/layouts/PublicLayout'
import { LandingPage } from '@/pages/LandingPage'
import { RouteErrorPage } from '@/pages/RouteErrorPage'
import { Skeleton } from '@/components/ui/primitives'
import {
  DemoPage,
  DocsPage,
  GuidePage,
  LoginPage,
  OverviewPage,
  RequestsPage,
  RequestDetailPage,
  KeysPage,
  PoliciesPage,
  PlaygroundPage,
  NotFoundPage,
} from '@/lazyPages'


/** Route-level code splitting: each page loads on first visit. */
function page(node: ReactNode) {
  return (
    <Suspense fallback={<div className="p-8"><Skeleton className="h-8 w-56" /></div>}>{node}</Suspense>
  )
}

export const router = createBrowserRouter([
  {
    element: <PublicLayout />,
    errorElement: <RouteErrorPage />,
    children: [
      { path: '/', element: <LandingPage /> },
      { path: '/demo', element: page(<DemoPage />) },
      { path: '/docs', element: page(<DocsPage />) },
      { path: '/guide', element: page(<GuidePage />) },
      { path: '/login', element: page(<LoginPage />) },
    ],
  },
  {
    path: '/app',
    element: <AppLayout />,
    errorElement: <RouteErrorPage />,
    children: [
      { index: true, element: page(<OverviewPage />) },
      { path: 'requests', element: page(<RequestsPage />) },
      { path: 'requests/:id', element: page(<RequestDetailPage />) },
      { path: 'keys', element: page(<KeysPage />) },
      { path: 'policies', element: page(<PoliciesPage />) },
      { path: 'playground', element: page(<PlaygroundPage />) },
    ],
  },
  { path: '*', element: page(<NotFoundPage />) },
])
