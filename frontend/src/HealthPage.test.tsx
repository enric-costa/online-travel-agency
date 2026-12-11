import { render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import HealthPage from './HealthPage'

function stubFetch(impl: () => Promise<unknown>) {
  const fetchMock = vi.fn(impl)
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

describe('HealthPage', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('shows the loading message while the request is pending', () => {
    const fetchMock = stubFetch(() => new Promise(() => {}))
    render(<HealthPage />)
    expect(screen.getByRole('status')).toHaveTextContent('Checking backend...')
    expect(fetchMock).toHaveBeenCalledWith('/api/health')
  })

  it('shows the healthy message when the backend reports UP', async () => {
    stubFetch(async () => ({ ok: true, json: async () => ({ status: 'UP' }) }))
    render(<HealthPage />)
    expect(await screen.findByText('Backend is healthy')).toBeInTheDocument()
  })

  it('shows the unavailable message when the request is rejected', async () => {
    stubFetch(async () => {
      throw new TypeError('Failed to fetch')
    })
    render(<HealthPage />)
    expect(await screen.findByText('Backend is unavailable')).toBeInTheDocument()
  })

  it('shows the unavailable message on a non-OK response', async () => {
    stubFetch(async () => ({ ok: false, status: 503, json: async () => ({ status: 'UP' }) }))
    render(<HealthPage />)
    expect(await screen.findByText('Backend is unavailable')).toBeInTheDocument()
  })

  it('shows the unavailable message when the status is not UP', async () => {
    stubFetch(async () => ({ ok: true, json: async () => ({ status: 'DOWN' }) }))
    render(<HealthPage />)
    expect(await screen.findByText('Backend is unavailable')).toBeInTheDocument()
  })
})
