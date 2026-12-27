import { lazy } from 'react'

/** Pages loaded on first visit, so the landing page ships a small bundle. */
export const DemoPage = lazy(() => import('@/pages/DemoPage').then((m) => ({ default: m.DemoPage })))
export const DocsPage = lazy(() => import('@/pages/DocsPage').then((m) => ({ default: m.DocsPage })))
export const GuidePage = lazy(() => import('@/pages/GuidePage').then((m) => ({ default: m.GuidePage })))
export const LoginPage = lazy(() => import('@/pages/LoginPage').then((m) => ({ default: m.LoginPage })))
export const OverviewPage = lazy(() => import('@/pages/app/OverviewPage').then((m) => ({ default: m.OverviewPage })))
export const RequestsPage = lazy(() => import('@/pages/app/RequestsPage').then((m) => ({ default: m.RequestsPage })))
export const RequestDetailPage = lazy(() => import('@/pages/app/RequestDetailPage').then((m) => ({ default: m.RequestDetailPage })))
export const KeysPage = lazy(() => import('@/pages/app/KeysPage').then((m) => ({ default: m.KeysPage })))
export const PoliciesPage = lazy(() => import('@/pages/app/PoliciesPage').then((m) => ({ default: m.PoliciesPage })))
export const PlaygroundPage = lazy(() => import('@/pages/app/PlaygroundPage').then((m) => ({ default: m.PlaygroundPage })))
export const NotFoundPage = lazy(() => import('@/pages/NotFoundPage').then((m) => ({ default: m.NotFoundPage })))
