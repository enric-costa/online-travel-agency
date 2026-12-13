import { fireEvent, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { Offer, ProviderStatus, SearchResponse, Segment } from './api/searchTypes'
import SearchPage from './SearchPage'

// ---- Shared helpers (fixtures and fetch stub), reused by every describe block below ----

function segment(overrides: Partial<Segment> = {}): Segment {
  return {
    carrierCode: 'VY',
    carrierName: 'Vueling',
    flightNumber: 'VY1234',
    origin: 'LIS',
    destination: 'FCO',
    departure: '2026-01-01T05:05:00Z',
    arrival: '2026-01-01T08:35:00Z',
    ...overrides,
  }
}

function offer(overrides: Partial<Offer> = {}): Offer {
  return {
    provider: 'ALPHA',
    offerId: 'alpha-1',
    itineraryId: `itinerary-${overrides.offerId ?? 'alpha-1'}`,
    price: { amount: 86.94, currency: 'EUR' },
    segments: [segment()],
    ...overrides,
  }
}

const allSuccess: ProviderStatus[] = [
  { provider: 'ALPHA', status: 'SUCCESS', elapsedMs: 10 },
  { provider: 'BETA', status: 'SUCCESS', elapsedMs: 12 },
  { provider: 'GAMMA', status: 'SUCCESS', elapsedMs: 15 },
]

function searchResponse(offers: Offer[], providers: ProviderStatus[] = allSuccess): SearchResponse {
  return { offers, providers, page: { size: offers.length, nextCursor: null, previousCursor: null, stale: false } }
}

/** A minimal fetch Response stand-in: the API module only reads `status` and `json()`. */
function jsonResponse(body: unknown, status = 200) {
  return { ok: status >= 200 && status < 300, status, json: async () => body }
}

function stubFetch(body: unknown, status = 200) {
  const fetchMock = vi.fn(async (..._args: unknown[]) => jsonResponse(body, status))
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

async function fillForm(
  user: ReturnType<typeof userEvent.setup>,
  values: { origin?: string; destination?: string; date?: string },
) {
  if (values.origin) await user.type(screen.getByLabelText('Origin'), values.origin)
  if (values.destination) await user.type(screen.getByLabelText('Destination'), values.destination)
  if (values.date) await user.type(screen.getByLabelText('Date'), values.date)
}

const lisFco = { origin: 'LIS', destination: 'FCO', date: '2026-01-01' }

/** Cell texts of each body row, in document order. */
function bodyRows(): string[][] {
  const [, ...rows] = screen.getAllByRole('row')
  return rows.map((row) => within(row).getAllByRole('cell').map((cell) => cell.textContent ?? ''))
}

afterEach(() => {
  vi.unstubAllGlobals()
})

// ---- Success paths (task 5.1) ----

describe('SearchPage success paths', () => {
  it('renders three labelled inputs and a search button', () => {
    render(<SearchPage />)
    expect(screen.getByLabelText('Origin')).toBeInTheDocument()
    expect(screen.getByLabelText('Destination')).toBeInTheDocument()
    expect(screen.getByLabelText('Date')).toHaveAttribute('type', 'date')
    expect(screen.getByRole('button', { name: 'Search' })).toBeEnabled()
  })

  it('shows rows in API order with all seven columns and the offer count', async () => {
    stubFetch(
      searchResponse([
        offer({ provider: 'GAMMA', offerId: 'g-1', price: { amount: 120.5, currency: 'EUR' } }),
        offer({ provider: 'ALPHA', offerId: 'a-1', price: { amount: 86.94, currency: 'EUR' } }),
        offer({ provider: 'BETA', offerId: 'b-1', price: { amount: 100, currency: 'EUR' } }),
      ]),
    )
    const user = userEvent.setup()
    render(<SearchPage />)
    await fillForm(user, lisFco)
    await user.click(screen.getByRole('button', { name: 'Search' }))

    await screen.findByRole('table')
    expect(
      screen.getAllByRole('columnheader').map((header) => header.textContent),
    ).toEqual(['Route', 'Airline', 'Flight numbers', 'Departure (UTC)', 'Arrival (UTC)', 'Price', 'Provider'])
    expect(screen.getByText('3 offers on this page')).toBeInTheDocument()
    expect(bodyRows().map((row) => row[6])).toEqual(['GAMMA', 'ALPHA', 'BETA'])
    expect(bodyRows().map((row) => row[5])).toEqual(['120.50 EUR', '86.94 EUR', '100.00 EUR'])
    expect(bodyRows()[1]).toEqual([
      'LIS → FCO',
      'Vueling',
      'VY1234',
      '2026-01-01 05:05',
      '2026-01-01 08:35',
      '86.94 EUR',
      'ALPHA',
    ])
  })

  it('shows a connecting offer with several segments, first departure and last arrival', async () => {
    stubFetch(
      searchResponse([
        offer({
          segments: [
            segment({ origin: 'LIS', destination: 'AMS', carrierName: 'Vueling', flightNumber: 'VY100', departure: '2026-01-01T05:05:00Z', arrival: '2026-01-01T07:00:00Z' }),
            segment({ origin: 'AMS', destination: 'MAD', carrierName: 'Iberia', flightNumber: 'IB200', departure: '2026-01-01T08:00:00Z', arrival: '2026-01-01T10:00:00Z' }),
            segment({ origin: 'MAD', destination: 'FCO', carrierName: 'Ryanair', flightNumber: 'FR300', departure: '2026-01-01T11:00:00Z', arrival: '2026-01-01T23:59:00Z' }),
          ],
        }),
      ]),
    )
    const user = userEvent.setup()
    render(<SearchPage />)
    await fillForm(user, lisFco)
    await user.click(screen.getByRole('button', { name: 'Search' }))

    await screen.findByRole('table')
    expect(bodyRows()).toEqual([
      [
        'LIS → AMS → MAD → FCO',
        'Vueling / Iberia / Ryanair',
        'VY100, IB200, FR300',
        '2026-01-01 05:05',
        '2026-01-01 23:59',
        '86.94 EUR',
        'ALPHA',
      ],
    ])
    expect(screen.getByText('1 offers on this page')).toBeInTheDocument()
  })

  it('collapses an adjacent repeated carrier but keeps a non-adjacent one', async () => {
    stubFetch(
      searchResponse([
        offer({
          offerId: 'adjacent',
          segments: [
            segment({ carrierName: 'Vueling', flightNumber: 'VY1' }),
            segment({ carrierName: 'Vueling', flightNumber: 'VY2' }),
          ],
        }),
        offer({
          offerId: 'separated',
          segments: [
            segment({ carrierName: 'Vueling', flightNumber: 'VY1' }),
            segment({ carrierName: 'Iberia', flightNumber: 'IB2' }),
            segment({ carrierName: 'Vueling', flightNumber: 'VY3' }),
          ],
        }),
      ]),
    )
    const user = userEvent.setup()
    render(<SearchPage />)
    await fillForm(user, lisFco)
    await user.click(screen.getByRole('button', { name: 'Search' }))

    await screen.findByRole('table')
    const rows = bodyRows()
    expect(rows[0][1]).toBe('Vueling')
    expect(rows[0][2]).toBe('VY1, VY2')
    expect(rows[1][1]).toBe('Vueling / Iberia / Vueling')
  })

  it('shows times in UTC and prices with two decimals', async () => {
    stubFetch(
      searchResponse([
        offer({
          price: { amount: 0.5, currency: 'USD' },
          segments: [segment({ departure: '2026-01-01T23:59:00Z', arrival: '2026-01-02T00:05:00Z' })],
        }),
      ]),
    )
    const user = userEvent.setup()
    render(<SearchPage />)
    await fillForm(user, lisFco)
    await user.click(screen.getByRole('button', { name: 'Search' }))

    await screen.findByRole('table')
    const [row] = bodyRows()
    expect(row[3]).toBe('2026-01-01 23:59')
    expect(row[4]).toBe('2026-01-02 00:05')
    expect(row[5]).toBe('0.50 USD')
  })

  it('shows each row with the price returned by the API, unchanged', async () => {
    stubFetch(
      searchResponse([
        offer({ offerId: 'a-1', price: { amount: 95.5, currency: 'EUR' } }),
        offer({ provider: 'BETA', offerId: 'b-1', price: { amount: 103, currency: 'EUR' } }),
      ]),
    )
    const user = userEvent.setup()
    render(<SearchPage />)
    await fillForm(user, lisFco)
    await user.click(screen.getByRole('button', { name: 'Search' }))

    await screen.findByRole('table')
    expect(bodyRows().map((row) => row[5])).toEqual(['95.50 EUR', '103.00 EUR'])
  })

  it('sends exactly one request with encoded values and unchanged case', async () => {
    const fetchMock = stubFetch(searchResponse([offer()]))
    const user = userEvent.setup()
    render(<SearchPage />)
    await fillForm(user, { origin: 'lis & x', destination: 'FcO', date: '2026-01-01' })
    await user.click(screen.getByRole('button', { name: 'Search' }))

    await screen.findByRole('table')
    expect(fetchMock).toHaveBeenCalledTimes(1)
    expect(fetchMock.mock.calls[0][0]).toBe(
      '/api/itineraries?origin=lis+%26+x&destination=FcO&date=2026-01-01',
    )
  })

  it('submits the form when Enter is pressed in an input', async () => {
    const fetchMock = stubFetch(searchResponse([offer()]))
    const user = userEvent.setup()
    render(<SearchPage />)
    await fillForm(user, lisFco)
    await user.type(screen.getByLabelText('Destination'), '{Enter}')

    await screen.findByRole('table')
    expect(fetchMock).toHaveBeenCalledTimes(1)
    expect(fetchMock.mock.calls[0][0]).toBe('/api/itineraries?origin=LIS&destination=FCO&date=2026-01-01')
  })
})

// ---- Loading, empty and provider-problem states (task 5.2) ----

describe('SearchPage loading, empty and provider-problem states', () => {
  /** A fetch stub whose responses are resolved by the test, one call at a time. */
  function stubDeferredFetch() {
    const resolvers: Array<(body: unknown) => void> = []
    const fetchMock = vi.fn(
      (..._args: unknown[]) =>
        new Promise((resolve) => {
          resolvers.push((body) => resolve(jsonResponse(body)))
        }),
    )
    vi.stubGlobal('fetch', fetchMock)
    return { fetchMock, resolve: (call: number, body: unknown) => resolvers[call](body) }
  }

  async function search(user: ReturnType<typeof userEvent.setup>) {
    await user.click(screen.getByRole('button', { name: 'Search' }))
  }

  it('shows the loading text and a disabled button while pending, then enables the button again', async () => {
    const { resolve } = stubDeferredFetch()
    const user = userEvent.setup()
    render(<SearchPage />)
    await fillForm(user, lisFco)
    await search(user)

    expect(await screen.findByText('Searching…')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Search' })).toBeDisabled()

    resolve(0, searchResponse([offer()]))
    await screen.findByRole('table')
    expect(screen.queryByText('Searching…')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Search' })).toBeEnabled()
  })

  it('clears earlier results when a new search starts', async () => {
    const { resolve } = stubDeferredFetch()
    const user = userEvent.setup()
    render(<SearchPage />)
    await fillForm(user, lisFco)
    await search(user)
    resolve(0, searchResponse([offer()]))
    await screen.findByRole('table')

    await search(user)
    await screen.findByText('Searching…')
    expect(screen.queryByRole('table')).not.toBeInTheDocument()
    expect(screen.queryByText('1 offers on this page')).not.toBeInTheDocument()

    resolve(1, searchResponse([]))
    expect(await screen.findByText('No results')).toBeInTheDocument()
  })

  it('shows No results and no table when there are no offers and all providers succeed', async () => {
    stubFetch(searchResponse([]))
    const user = userEvent.setup()
    render(<SearchPage />)
    await fillForm(user, lisFco)
    await search(user)

    expect(await screen.findByText('No results')).toBeInTheDocument()
    expect(screen.queryByRole('table')).not.toBeInTheDocument()
    expect(screen.queryByText(/Some providers did not answer/)).not.toBeInTheDocument()
  })

  it('shows the warning and the table on a partial provider failure', async () => {
    stubFetch(
      searchResponse([offer()], [
        { provider: 'ALPHA', status: 'SUCCESS', elapsedMs: 10 },
        { provider: 'BETA', status: 'FAILED', elapsedMs: 12 },
        { provider: 'GAMMA', status: 'TIMED_OUT', elapsedMs: 2000 },
      ]),
    )
    const user = userEvent.setup()
    render(<SearchPage />)
    await fillForm(user, lisFco)
    await search(user)

    const warning = await screen.findByText(/Some providers did not answer/)
    expect(warning).toHaveTextContent('BETA (failed)')
    expect(warning).toHaveTextContent('GAMMA (timed out)')
    expect(warning).not.toHaveTextContent('ALPHA')
    expect(screen.getByRole('table')).toBeInTheDocument()
    expect(screen.queryByText('No results')).not.toBeInTheDocument()
  })

  it('shows the warning and no No results when every provider failed and there are no offers', async () => {
    stubFetch(
      searchResponse([], [
        { provider: 'ALPHA', status: 'FAILED', elapsedMs: 10 },
        { provider: 'BETA', status: 'TIMED_OUT', elapsedMs: 2000 },
        { provider: 'GAMMA', status: 'FAILED', elapsedMs: 15 },
      ]),
    )
    const user = userEvent.setup()
    render(<SearchPage />)
    await fillForm(user, lisFco)
    await search(user)

    expect(await screen.findByText(/Some providers did not answer/)).toBeInTheDocument()
    expect(screen.queryByText('No results')).not.toBeInTheDocument()
    expect(screen.queryByRole('table')).not.toBeInTheDocument()
  })

  it('shows no warning when every provider succeeds', async () => {
    stubFetch(searchResponse([offer()]))
    const user = userEvent.setup()
    render(<SearchPage />)
    await fillForm(user, lisFco)
    await search(user)

    await screen.findByRole('table')
    expect(screen.queryByText(/Some providers did not answer/)).not.toBeInTheDocument()
  })
})

// ---- Errors, validation and live regions (task 5.3) ----

describe('SearchPage errors and live regions', () => {
  async function searchWith(values: { origin?: string; destination?: string; date?: string }) {
    const user = userEvent.setup()
    render(<SearchPage />)
    await fillForm(user, values)
    await user.click(screen.getByRole('button', { name: 'Search' }))
  }

  function expectNoResultsUi() {
    expect(screen.queryByRole('table')).not.toBeInTheDocument()
    expect(screen.queryByText('No results')).not.toBeInTheDocument()
    expect(screen.queryByText(/Some providers did not answer/)).not.toBeInTheDocument()
  }

  it('sends no request and names only the empty fields', async () => {
    const fetchMock = stubFetch(searchResponse([offer()]))
    await searchWith({ origin: 'LIS', destination: '', date: '' })

    const alert = await screen.findByRole('alert')
    expect(fetchMock).not.toHaveBeenCalled()
    expect(alert).toHaveTextContent('destination')
    expect(alert).toHaveTextContent('date')
    expect(alert).not.toHaveTextContent('origin')
    expectNoResultsUi()
  })

  it('sends no request when all fields are empty and names all three', async () => {
    const fetchMock = stubFetch(searchResponse([offer()]))
    await searchWith({})

    const alert = await screen.findByRole('alert')
    expect(fetchMock).not.toHaveBeenCalled()
    expect(alert).toHaveTextContent('origin')
    expect(alert).toHaveTextContent('destination')
    expect(alert).toHaveTextContent('date')
  })

  it('lists each message of a 400 with an errors array and keeps the form values', async () => {
    stubFetch(
      {
        errors: [
          { parameter: 'origin', code: 'INVALID', message: 'Origin must be an IATA code' },
          { parameter: 'date', code: 'PAST', message: 'Date must not be in the past' },
        ],
      },
      400,
    )
    await searchWith(lisFco)

    const alert = await screen.findByRole('alert')
    expect(within(alert).getByText('Origin must be an IATA code')).toBeInTheDocument()
    expect(within(alert).getByText('Date must not be in the past')).toBeInTheDocument()
    expect(screen.getByLabelText('Origin')).toHaveValue('LIS')
    expect(screen.getByLabelText('Destination')).toHaveValue('FCO')
    expect(screen.getByLabelText('Date')).toHaveValue('2026-01-01')
    expect(screen.getByRole('button', { name: 'Search' })).toBeEnabled()
    expectNoResultsUi()
  })

  it('shows the generic failure message for a 400 without an errors array', async () => {
    stubFetch({ title: 'Bad Request' }, 400)
    await searchWith(lisFco)

    expect(await screen.findByRole('alert')).toHaveTextContent('The search failed. Please try again.')
    expectNoResultsUi()
  })

  it('shows the generic failure message for a 500', async () => {
    stubFetch({ title: 'Internal Server Error' }, 500)
    await searchWith(lisFco)

    expect(await screen.findByRole('alert')).toHaveTextContent('The search failed. Please try again.')
    expectNoResultsUi()
  })

  it('says the backend could not be reached when fetch rejects', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => Promise.reject(new TypeError('Failed to fetch'))))
    await searchWith(lisFco)

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('The backend could not be reached')
    expect(alert).not.toHaveTextContent('Failed to fetch')
    expect(screen.getByLabelText('Origin')).toHaveValue('LIS')
    expectNoResultsUi()
  })

  it('says the answer was not understood for an invalid 200 body', async () => {
    stubFetch({ offers: 'nope' })
    await searchWith(lisFco)

    expect(await screen.findByRole('alert')).toHaveTextContent('The answer from the backend was not understood.')
    expectNoResultsUi()
  })

  it('never shows raw body text, stack traces or exception names', async () => {
    stubFetch(
      {
        message: 'java.lang.NullPointerException at com.ota.Foo.bar(Foo.java:42)',
        trace: 'stack trace here',
      },
      500,
    )
    await searchWith(lisFco)

    await screen.findByRole('alert')
    const text = document.body.textContent ?? ''
    expect(text).not.toContain('NullPointerException')
    expect(text).not.toContain('stack trace here')
    expect(text).not.toContain('Foo.java')
  })

  it('announces loading in a status region and errors in an alert region', async () => {
    let resolve: (value: unknown) => void = () => {}
    vi.stubGlobal(
      'fetch',
      vi.fn(() => new Promise((r) => (resolve = r))),
    )
    const user = userEvent.setup()
    render(<SearchPage />)
    await fillForm(user, lisFco)
    await user.click(screen.getByRole('button', { name: 'Search' }))

    expect(await screen.findByRole('status')).toHaveTextContent('Searching…')
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()

    resolve(jsonResponse({}, 500))
    expect(await screen.findByRole('alert')).toHaveTextContent('The search failed')
  })

  it('announces the empty message in a status region', async () => {
    stubFetch(searchResponse([]))
    await searchWith(lisFco)

    const empty = await screen.findByText('No results')
    expect(empty).toHaveAttribute('role', 'status')
  })
})

// ---- Stale responses and unmount (task 5.4) ----

describe('SearchPage stale responses and unmount', () => {
  /** A fetch stub whose responses are resolved by the test; it ignores the abort signal on purpose. */
  function stubDeferredFetch() {
    const resolvers: Array<(body: unknown) => void> = []
    const fetchMock = vi.fn(
      (..._args: unknown[]) =>
        new Promise((resolve) => {
          resolvers.push((body) => resolve(jsonResponse(body)))
        }),
    )
    vi.stubGlobal('fetch', fetchMock)
    return { fetchMock, resolve: (call: number, body: unknown) => resolvers[call](body) }
  }

  it('keeps showing the second result when the first response arrives late', async () => {
    const { fetchMock, resolve } = stubDeferredFetch()
    const user = userEvent.setup()
    render(<SearchPage />)
    await fillForm(user, lisFco)

    await user.click(screen.getByRole('button', { name: 'Search' }))
    await vi.waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1))
    // The button is disabled while loading (and blocks Enter), so submit the form directly.
    fireEvent.submit(screen.getByLabelText('Origin').closest('form')!)
    await vi.waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2))

    resolve(1, searchResponse([offer({ provider: 'BETA', offerId: 'second' })]))
    await screen.findByRole('table')
    expect(bodyRows().map((row) => row[6])).toEqual(['BETA'])

    resolve(0, searchResponse([offer({ provider: 'GAMMA', offerId: 'first' })]))
    await new Promise((r) => setTimeout(r, 20))

    expect(bodyRows().map((row) => row[6])).toEqual(['BETA'])
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('ignores a response that arrives after unmount without an error or state update', async () => {
    const { resolve } = stubDeferredFetch()
    const consoleError = vi.spyOn(console, 'error').mockImplementation(() => {})
    const user = userEvent.setup()
    const { unmount, container } = render(<SearchPage />)
    await fillForm(user, lisFco)
    await user.click(screen.getByRole('button', { name: 'Search' }))
    await screen.findByText('Searching…')

    unmount()
    resolve(0, searchResponse([offer()]))
    await new Promise((r) => setTimeout(r, 20))

    expect(container).toBeEmptyDOMElement()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(consoleError).not.toHaveBeenCalled()
    consoleError.mockRestore()
  })
})
