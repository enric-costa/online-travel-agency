import { render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import App from './App'

describe('App', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('renders the title and the health page', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({ ok: true, json: async () => ({ status: 'UP' }) }),
    )
    render(<App />)
    expect(screen.getByRole('heading', { name: 'Online Travel Agency' })).toBeInTheDocument()
    expect(await screen.findByText('Backend is healthy')).toBeInTheDocument()
  })
})
