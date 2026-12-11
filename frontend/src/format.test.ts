import { describe, expect, it } from 'vitest'
import type { Segment } from './api/searchTypes'
import { airlineNames, flightNumbers, formatPrice, formatUtc } from './format'

const segment = (carrierName: string, flightNumber: string): Segment => ({
  carrierCode: carrierName.slice(0, 2).toUpperCase(),
  carrierName,
  flightNumber,
  origin: 'MAD',
  destination: 'LHR',
  departure: '2026-01-01T10:00:00Z',
  arrival: '2026-01-01T12:00:00Z',
})

describe('airlineNames', () => {
  it('collapses adjacent identical carriers', () => {
    const segments = [segment('Iberia', 'IB1'), segment('Iberia', 'IB2'), segment('Vueling', 'VY3')]
    expect(airlineNames(segments)).toBe('Iberia / Vueling')
  })

  it('keeps non-adjacent repeated carriers', () => {
    const segments = [segment('Iberia', 'IB1'), segment('Vueling', 'VY2'), segment('Iberia', 'IB3')]
    expect(airlineNames(segments)).toBe('Iberia / Vueling / Iberia')
  })

  it('returns the single carrier for one segment', () => {
    expect(airlineNames([segment('Iberia', 'IB1')])).toBe('Iberia')
  })
})

describe('flightNumbers', () => {
  it('joins flight numbers in order with a comma and a space', () => {
    const segments = [segment('Iberia', 'IB1'), segment('Iberia', 'IB2')]
    expect(flightNumbers(segments)).toBe('IB1, IB2')
  })

  it('returns the flight number for one segment', () => {
    expect(flightNumbers([segment('Iberia', 'IB1')])).toBe('IB1')
  })
})

describe('formatUtc', () => {
  it('formats from the UTC fields at the date boundary', () => {
    expect(formatUtc('2026-01-01T23:59:00Z')).toBe('2026-01-01 23:59')
  })

  it('uses UTC even when the instant carries an offset', () => {
    expect(formatUtc('2026-01-02T00:30:00+02:00')).toBe('2026-01-01 22:30')
  })

  it('returns an unparsable instant unchanged', () => {
    expect(formatUtc('not-a-date')).toBe('not-a-date')
  })
})

describe('formatPrice', () => {
  it.each([
    [86.94, '86.94 EUR'],
    [100, '100.00 EUR'],
    [0.5, '0.50 EUR'],
  ])('formats %s with two decimals', (amount, expected) => {
    expect(formatPrice({ amount, currency: 'EUR' })).toBe(expected)
  })
})
