import { describe, expect, it } from 'vitest'
import type { Segment } from './api/searchTypes'
import { airlineNames, flightNumbers, formatPrice, formatUtc, routeText } from './format'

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

const AIRPORTS = ['LIS', 'FCO', 'AMS', 'MAD', 'LHR', 'CDG', 'BCN', 'FRA', 'MUC', 'VIE']
const RUNS = 100

/** Small deterministic PRNG (mulberry32) so generated cases are reproducible. */
function seededRandom(seed: number): () => number {
  let state = seed
  return () => {
    state = (state + 0x6d2b79f5) | 0
    let t = Math.imul(state ^ (state >>> 15), 1 | state)
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296
  }
}

const pick = (random: () => number, count: number): number => Math.floor(random() * count)

const leg = (origin: string, destination: string): Segment => ({
  ...segment('Iberia', 'IB1'),
  origin,
  destination,
})

/** A chain of 1..5 segments where each origin equals the previous destination. */
function joinedChain(random: () => number): Segment[] {
  const size = 1 + pick(random, 5)
  const stops = Array.from({ length: size + 1 }, () => AIRPORTS[pick(random, AIRPORTS.length)])
  return stops.slice(0, size).map((origin, i) => leg(origin, stops[i + 1]))
}

/** A chain of 2..5 segments with at least one consecutive pair that does not join. */
function brokenChain(random: () => number): Segment[] {
  const chain = joinedChain(random)
  const padded = chain.length < 2 ? [...chain, leg(chain[0].destination, AIRPORTS[pick(random, AIRPORTS.length)])] : chain
  const breakAt = 1 + pick(random, padded.length - 1)
  const previous = padded[breakAt - 1].destination
  const others = AIRPORTS.filter((code) => code !== previous)
  return padded.map((s, i) => (i === breakAt ? leg(others[pick(random, others.length)], s.destination) : s))
}

describe('routeText', () => {
  it('shows a direct itinerary as one pair', () => {
    expect(routeText([leg('LIS', 'FCO')])).toBe('LIS → FCO')
  })

  it('shows one connection as a single chain', () => {
    expect(routeText([leg('LIS', 'AMS'), leg('AMS', 'FCO')])).toBe('LIS → AMS → FCO')
  })

  it('shows non-joining segments as separate pairs', () => {
    expect(routeText([leg('LIS', 'AMS'), leg('MAD', 'FCO')])).toBe('LIS → AMS, MAD → FCO')
  })

  // Feature: 011_route_column, Property 1: Route text of joined segments
  // **Validates: Requirements 1.1, 1.2, 1.3**
  it('Property 1: joined segments give the first origin followed by every destination', () => {
    const random = seededRandom(1101)
    Array.from({ length: RUNS }, () => joinedChain(random)).forEach((segments) => {
      const expected = [segments[0].origin, ...segments.map((s) => s.destination)]
      const text = routeText(segments)
      expect(text).toBe(expected.join(' → '))
      expect(text.split(' → ')).toHaveLength(segments.length + 1)
    })
  })

  // Feature: 011_route_column, Property 2: Route text of non-joined segments
  // **Validates: Requirements 1.4**
  it('Property 2: non-joined segments give one origin → destination pair each', () => {
    const random = seededRandom(1102)
    Array.from({ length: RUNS }, () => brokenChain(random)).forEach((segments) => {
      expect(routeText(segments)).toBe(segments.map((s) => `${s.origin} → ${s.destination}`).join(', '))
    })
  })
})
