import { QueryCache, QueryClient } from '@tanstack/react-query'
import { ApiError } from './api'

/**
 * The app's query client. A 401 from any dashboard query means the session expired or was revoked
 * elsewhere, so the cached user is cleared and the layout shows the sign-in page.
 */
export function createQueryClient(): QueryClient {
  const client: QueryClient = new QueryClient({
    queryCache: new QueryCache({
      onError: (error) => {
        if (error instanceof ApiError && error.status === 401 && client.getQueryData(['me'])) {
          client.setQueryData(['me'], null)
        }
      },
    }),
    defaultOptions: {
      queries: {
        staleTime: 15_000,
        refetchOnWindowFocus: false,
        // Retry network blips and cold starts, but never client errors.
        retry: (failures, error) => !(error instanceof ApiError && error.status < 500) && failures < 2,
      },
    },
  })
  return client
}
