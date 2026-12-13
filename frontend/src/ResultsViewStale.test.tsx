import { render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import type { SearchResponse } from './api/searchTypes'
import { ResultsView } from './ResultsView'

const NOTICE = /saved search/i

function response(stale: boolean): SearchResponse {
  return {
    offers: [],
    providers: [{ provider: 'ALPHA', status: 'FAILED', elapsedMs: 5 }],
    page: { size: 0, nextCursor: null, previousCursor: null, stale },
  }
}

const renderView = (stale: boolean) =>
  render(<ResultsView response={response(stale)} loading={false} onPage={vi.fn()} />)

describe('ResultsView stale notice', () => {
  it('shows the notice when the page is stale', () => {
    renderView(true)
    expect(screen.getByText(NOTICE)).toBeInTheDocument()
  })

  it('does not show the notice when the page is not stale', () => {
    renderView(false)
    expect(screen.queryByText(NOTICE)).not.toBeInTheDocument()
  })

  it('disables both pager controls on a stale page without cursors', () => {
    renderView(true)
    expect(screen.getByRole('button', { name: 'Previous' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Next' })).toBeDisabled()
  })
})
