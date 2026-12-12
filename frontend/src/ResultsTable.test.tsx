import { render, screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import type { Offer, Segment } from './api/searchTypes'
import { ResultsTable } from './ResultsTable'

function segment(overrides: Partial<Segment>): Segment {
  return {
    carrierCode: 'VY',
    carrierName: 'Vueling',
    flightNumber: 'VY1',
    origin: 'LIS',
    destination: 'FCO',
    departure: '2026-01-01T05:05:00Z',
    arrival: '2026-01-01T08:35:00Z',
    ...overrides,
  }
}

const connecting: Offer = {
  provider: 'ALPHA',
  offerId: 'a-1',
  itineraryId: 'i-1',
  price: { amount: 86.94, currency: 'EUR' },
  segments: [
    segment({ origin: 'LIS', destination: 'AMS', flightNumber: 'VY100', arrival: '2026-01-01T07:00:00Z' }),
    segment({
      origin: 'AMS',
      destination: 'FCO',
      carrierName: 'Iberia',
      flightNumber: 'IB200',
      departure: '2026-01-01T08:00:00Z',
      arrival: '2026-01-01T10:00:00Z',
    }),
  ],
}

describe('ResultsTable', () => {
  it('shows Route first, followed by the six existing columns', () => {
    render(<ResultsTable offers={[connecting]} />)
    expect(screen.getAllByRole('columnheader').map((h) => h.textContent)).toEqual([
      'Route',
      'Airline',
      'Flight numbers',
      'Departure (UTC)',
      'Arrival (UTC)',
      'Price',
      'Provider',
    ])
  })

  it('shows the route with the connection and the other cells of the offer', () => {
    render(<ResultsTable offers={[connecting]} />)
    const [, row] = screen.getAllByRole('row')
    expect(within(row).getAllByRole('cell').map((c) => c.textContent)).toEqual([
      'LIS → AMS → FCO',
      'Vueling / Iberia',
      'VY100, IB200',
      '2026-01-01 05:05',
      '2026-01-01 10:00',
      '86.94 EUR',
      'ALPHA',
    ])
  })
})
