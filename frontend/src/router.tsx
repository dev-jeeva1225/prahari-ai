import { createBrowserRouter } from 'react-router'
import { AppLayout } from '@/layouts/AppLayout'
import { PublicLayout } from '@/layouts/PublicLayout'
import { LandingPage } from '@/pages/LandingPage'
import { DemoPage } from '@/pages/DemoPage'
import { DocsPage } from '@/pages/DocsPage'
import { LoginPage } from '@/pages/LoginPage'
import { OverviewPage } from '@/pages/app/OverviewPage'
import { RequestsPage } from '@/pages/app/RequestsPage'
import { RequestDetailPage } from '@/pages/app/RequestDetailPage'
import { KeysPage } from '@/pages/app/KeysPage'
import { PoliciesPage } from '@/pages/app/PoliciesPage'
import { PlaygroundPage } from '@/pages/app/PlaygroundPage'
import { NotFoundPage } from '@/pages/NotFoundPage'

export const router = createBrowserRouter([
  {
    element: <PublicLayout />,
    children: [
      { path: '/', element: <LandingPage /> },
      { path: '/demo', element: <DemoPage /> },
      { path: '/docs', element: <DocsPage /> },
      { path: '/login', element: <LoginPage /> },
    ],
  },
  {
    path: '/app',
    element: <AppLayout />,
    children: [
      { index: true, element: <OverviewPage /> },
      { path: 'requests', element: <RequestsPage /> },
      { path: 'requests/:id', element: <RequestDetailPage /> },
      { path: 'keys', element: <KeysPage /> },
      { path: 'policies', element: <PoliciesPage /> },
      { path: 'playground', element: <PlaygroundPage /> },
    ],
  },
  { path: '*', element: <NotFoundPage /> },
])
