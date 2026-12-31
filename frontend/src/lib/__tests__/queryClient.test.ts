import { ApiError } from '../api'
import { createQueryClient } from '../queryClient'

describe('createQueryClient', () => {
  it('clears the signed-in user when any query gets a 401, and only then', async () => {
    const client = createQueryClient()
    client.setQueryData(['me'], { email: 'a@b.c' })
    const fail = (status: number) =>
      client.fetchQuery({ queryKey: ['x', status], queryFn: () => Promise.reject(new ApiError(status, 'failed')), retry: false }).catch(() => {})

    await fail(403)
    expect(client.getQueryData(['me'])).toEqual({ email: 'a@b.c' })
    await fail(401)
    expect(client.getQueryData(['me'])).toBeNull()
  })
})
