import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { LoginPage } from '@/pages/LoginPage'

const me = { userId: 'u1', tenantId: 't1', email: 'viewer@demo.prahari', role: 'VIEWER', canWrite: false }

function json(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
}

function setup(path = '/login', handler?: (url: string, init?: RequestInit) => Response) {
  const calls: { url: string; method: string; body?: string }[] = []
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = input.toString()
      calls.push({ url, method: init?.method ?? 'GET', body: init?.body as string | undefined })
      if (handler) return handler(url, init)
      if (url.endsWith('/auth/me')) return json(401, { title: 'Unauthorized' })
      if (url.endsWith('/auth/csrf')) return json(200, { headerName: 'X-XSRF-TOKEN', token: 't' })
      if (url.endsWith('/auth/demo')) return json(200, me)
      return json(404, {})
    }),
  )
  const router = createMemoryRouter(
    [
      { path: '/login', element: <LoginPage /> },
      { path: '/app', element: <p>dashboard home</p> },
    ],
    { initialEntries: [path] },
  )
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  return { calls }
}

afterEach(() => vi.unstubAllGlobals())

describe('LoginPage', () => {
  it('signs in as the demo viewer and goes to the dashboard', async () => {
    const { calls } = setup()
    await userEvent.click(await screen.findByRole('button', { name: /continue as demo viewer/i }))
    expect(await screen.findByText('dashboard home')).toBeInTheDocument()
    expect(calls.some((c) => c.url.endsWith('/auth/demo') && c.method === 'POST')).toBe(true)
  })

  it('starts the demo login automatically with ?demo=1', async () => {
    const { calls } = setup('/login?demo=1')
    expect(await screen.findByText('dashboard home')).toBeInTheDocument()
    expect(calls.filter((c) => c.url.endsWith('/auth/demo'))).toHaveLength(1)
  })

  it('hides the demo button when the server has the demo turned off', async () => {
    setup('/login', (url) =>
      url.endsWith('/auth/options') ? json(200, { demoEnabled: false }) : json(401, { title: 'Unauthorized' }),
    )
    await waitFor(() => expect(screen.queryByRole('button', { name: /demo viewer/i })).not.toBeInTheDocument())
    expect(screen.queryByText(/demo data is synthetic/i)).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Sign in' })).toBeInTheDocument()
  })

  it('shows a clear message for wrong credentials', async () => {
    setup('/login', (url) => {
      if (url.endsWith('/auth/me')) return json(401, {})
      if (url.endsWith('/auth/csrf')) return json(200, {})
      if (url.endsWith('/auth/login')) return json(401, { title: 'Invalid email or password' })
      return json(404, {})
    })
    await userEvent.type(await screen.findByLabelText('Email'), 'admin@example.com')
    await userEvent.type(screen.getByLabelText('Password'), 'wrong-password')
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Invalid email or password.')
  })

  it('shows and hides the password, and hides it again on submit', async () => {
    setup()
    const password = await screen.findByLabelText('Password')
    await userEvent.type(screen.getByLabelText('Email'), 'admin@example.com')
    await userEvent.type(password, 'secret-123')
    expect(password).toHaveAttribute('type', 'password')

    await userEvent.click(screen.getByRole('button', { name: 'Show password' }))
    expect(password).toHaveAttribute('type', 'text')
    expect(password).toHaveValue('secret-123')

    await userEvent.click(screen.getByRole('button', { name: 'Hide password' }))
    expect(password).toHaveAttribute('type', 'password')

    await userEvent.click(screen.getByRole('button', { name: 'Show password' }))
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }))
    expect(password).toHaveAttribute('type', 'password')
  })

  it('explains rate limiting on too many attempts', async () => {
    setup('/login', (url) => {
      if (url.endsWith('/auth/me')) return json(401, {})
      if (url.endsWith('/auth/csrf')) return json(200, {})
      if (url.endsWith('/auth/login')) return json(429, { title: 'Too many login attempts' })
      return json(404, {})
    })
    await userEvent.type(await screen.findByLabelText('Email'), 'admin@example.com')
    await userEvent.type(screen.getByLabelText('Password'), 'whatever-123')
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }))
    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent(/too many sign-in attempts/i))
  })

  it('redirects to the dashboard when already signed in', async () => {
    setup('/login', (url) => (url.endsWith('/auth/me') ? json(200, me) : json(404, {})))
    expect(await screen.findByText('dashboard home')).toBeInTheDocument()
  })
})
