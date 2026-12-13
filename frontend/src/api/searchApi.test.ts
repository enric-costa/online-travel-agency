import { afterEach, describe, expect, it, vi } from 'vitest'
import { searchItineraries } from './searchApi'

const query = { origin: 'LIS', destination: 'FCO', date: '2026-01-01' }

const segment = {
  carrierCode: 'VY',
  carrierName: 'Vueling',
  flightNumber: 'VY1234',
  origin: 'LIS',
  destination: 'FCO',
  departure: '2026-01-01T05:05:00Z',
  arrival: '2026-01-01T08:35:00Z',
}

const offer = {
  provider: 'ALPHA',
  offerId: 'alpha-1',
  itineraryId: 'itinerary-1',
  price: { amount: 86.94, currency: 'EUR' },
  segments: [segment],
}

const validBody = {
  offers: [offer],
  providers: [{ provider: 'ALPHA', status: 'SUCCESS', elapsedMs: 12 }],
  page: { size: 1, nextCursor: 'next-1', previousCursor: null, stale: false },
}

function stubFetch(impl: (url: string, init?: RequestInit) => Promise<unknown>) {
  const fetchMock = vi.fn(impl)
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

function respondWith(status: number, body: unknown) {
  return stubFetch(async () => new Response(JSON.stringify(body), { status }))
}

const run = () => searchItineraries(query, new AbortController().signal)

describe('searchItineraries', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('returns success with the parsed response for a valid body', async () => {
    respondWith(200, validBody)
    expect(await run()).toEqual({ kind: 'success', response: validBody })
  })

  it('sends a relative, encoded query string with the values unchanged', async () => {
    const fetchMock = respondWith(200, validBody)
    const signal = new AbortController().signal
    await searchItineraries({ origin: 'Lis bon', destination: 'fco&x=1', date: '2026-01-01' }, signal)
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/itineraries?origin=Lis+bon&destination=fco%26x%3D1&date=2026-01-01',
      { signal },
    )
  })

  it('sends maxPrice, one carrier per code and the cursor only when present', async () => {
    const fetchMock = respondWith(200, validBody)
    const signal = new AbortController().signal
    await searchItineraries({ ...query, maxPrice: '200.50', carriers: ['VY', 'TP'], cursor: 'abc=' }, signal)
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/itineraries?origin=LIS&destination=FCO&date=2026-01-01&maxPrice=200.50&carrier=VY&carrier=TP&cursor=abc%3D',
      { signal },
    )
  })

  it('omits empty filter values and an empty carrier list', async () => {
    const fetchMock = respondWith(200, validBody)
    const signal = new AbortController().signal
    await searchItineraries({ ...query, maxPrice: '', carriers: [], cursor: undefined }, signal)
    expect(fetchMock).toHaveBeenCalledWith('/api/itineraries?origin=LIS&destination=FCO&date=2026-01-01', { signal })
  })

  it('returns expired for a 410', async () => {
    respondWith(410, { error: 'gone' })
    expect(await run()).toEqual({ kind: 'expired' })
  })

  it.each([
    ['is missing', undefined],
    ['has a non-numeric size', { size: '1', nextCursor: null, previousCursor: null, stale: false }],
    ['has a numeric cursor', { size: 1, nextCursor: 5, previousCursor: null, stale: false }],
    ['lacks previousCursor', { size: 1, nextCursor: null, stale: false }],
  ])('returns invalid when page %s', async (_name, page) => {
    respondWith(200, { ...validBody, page })
    expect(await run()).toEqual({ kind: 'invalid' })
  })

  it.each([
    ['is missing', undefined],
    ['is a string', 'true'],
    ['is null', null],
  ])('returns invalid when page.stale %s', async (_name, stale) => {
    respondWith(200, { ...validBody, page: { ...validBody.page, stale } })
    expect(await run()).toEqual({ kind: 'invalid' })
  })

  it('returns success with stale true', async () => {
    const body = { ...validBody, page: { ...validBody.page, nextCursor: null, stale: true } }
    respondWith(200, body)
    expect(await run()).toEqual({ kind: 'success', response: body })
  })

  it('returns validation with every message for a 400 with errors', async () => {
    respondWith(400, {
      errors: [
        { parameter: 'origin', code: 'INVALID', message: 'origin must be an IATA code' },
        { parameter: 'date', code: 'INVALID', message: 'date must be yyyy-MM-dd' },
      ],
    })
    expect(await run()).toEqual({
      kind: 'validation',
      messages: ['origin must be an IATA code', 'date must be yyyy-MM-dd'],
    })
  })

  it('returns server for a 400 without errors', async () => {
    respondWith(400, { message: 'bad' })
    expect(await run()).toEqual({ kind: 'server' })
  })

  it('returns server for a 400 whose body is not JSON', async () => {
    stubFetch(async () => new Response('<html>oops</html>', { status: 400 }))
    expect(await run()).toEqual({ kind: 'server' })
  })

  it('returns server for a 500', async () => {
    respondWith(500, { error: 'boom' })
    expect(await run()).toEqual({ kind: 'server' })
  })

  it('returns network when fetch rejects', async () => {
    stubFetch(async () => {
      throw new TypeError('Failed to fetch')
    })
    expect(await run()).toEqual({ kind: 'network' })
  })

  it('returns aborted when fetch rejects with an AbortError after the signal is aborted', async () => {
    const controller = new AbortController()
    stubFetch(async () => {
      controller.abort()
      throw new DOMException('The operation was aborted.', 'AbortError')
    })
    expect(await searchItineraries(query, controller.signal)).toEqual({ kind: 'aborted' })
  })

  it('returns invalid when a 2xx body is not valid JSON', async () => {
    stubFetch(async () => new Response('not json', { status: 200 }))
    expect(await run()).toEqual({ kind: 'invalid' })
  })

  it('returns invalid when a segment field is missing', async () => {
    const { flightNumber: _omitted, ...incompleteSegment } = segment
    respondWith(200, { ...validBody, offers: [{ ...offer, segments: [incompleteSegment] }] })
    expect(await run()).toEqual({ kind: 'invalid' })
  })

  it('returns invalid when an offer has no itineraryId', async () => {
    const { itineraryId: _omitted, ...withoutItineraryId } = offer
    respondWith(200, { ...validBody, offers: [withoutItineraryId] })
    expect(await run()).toEqual({ kind: 'invalid' })
  })

  it('returns invalid when an offer has an empty segments array', async () => {
    respondWith(200, { ...validBody, offers: [{ ...offer, segments: [] }] })
    expect(await run()).toEqual({ kind: 'invalid' })
  })
})
