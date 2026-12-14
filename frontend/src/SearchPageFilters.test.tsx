import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { Offer, ProviderStatus, SearchResponse } from './api/searchTypes'
import SearchPage from './SearchPage'

// Filters, paging and page-level states of the search page (spec 014, task 8.5).

const allSuccess: ProviderStatus[] = [
  { provider: 'ALPHA', status: 'SUCCESS', elapsedMs: 10 },
  { provider: 'BETA', status: 'SUCCESS', elapsedMs: 12 },
]

const betaFailed: ProviderStatus[] = [
  { provider: 'ALPHA', status: 'SUCCESS', elapsedMs: 10 },
  { provider: 'BETA', status: 'FAILED', elapsedMs: 12 },
]

function offer(id: string): Offer {
  return {
    provider: 'ALPHA',
    offerId: id,
    itineraryId: `itinerary-${id}`,
    price: { amount: 100, currency: 'EUR' },
    segments: [
      {
        carrierCode: 'VY',
        carrierName: 'Vueling',
        flightNumber: 'VY1',
        origin: 'LIS',
        destination: 'FCO',
        departure: '2026-01-01T05:05:00Z',
        arrival: '2026-01-01T08:35:00Z',
      },
    ],
  }
}

function page(
  offers: Offer[],
  cursors: { next?: string; previous?: string } = {},
  providers: ProviderStatus[] = allSuccess,
): SearchResponse {
  return {
    offers,
    providers,
    page: { size: offers.length, nextCursor: cursors.next ?? null, previousCursor: cursors.previous ?? null, stale: false },
  }
}

function reply(body: unknown, status = 200) {
  return { ok: status >= 200 && status < 300, status, json: async () => body }
}

/** Stubs fetch with one reply per call, in order. */
function stubReplies(...replies: Array<ReturnType<typeof reply>>) {
  const queue = [...replies]
  const fetchMock = vi.fn(async (..._args: unknown[]) => queue.shift() ?? reply({}, 500))
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

/** Search params of the nth fetch call. */
function paramsOf(fetchMock: ReturnType<typeof stubReplies>, call: number): URLSearchParams {
  const url = String(fetchMock.mock.calls[call][0])
  expect(url.startsWith('/api/itineraries?')).toBe(true)
  return new URL(url, 'http://localhost').searchParams
}

type User = ReturnType<typeof userEvent.setup>

async function fill(user: User, label: string, text: string) {
  const input = screen.getByLabelText(label)
  if (input instanceof HTMLSelectElement) {
    await user.selectOptions(input, text)
    return
  }
  await user.clear(input)
  if (text) await user.type(input, text)
}

async function submit(user: User, filters: { maxPrice?: string; carriers?: string } = {}) {
  await fill(user, 'Origin', 'LIS')
  await fill(user, 'Destination', 'FCO')
  await fill(user, 'Date', '2026-01-01')
  await fill(user, 'Max price', filters.maxPrice ?? '')
  await fill(user, 'Carriers', filters.carriers ?? '')
  await user.click(screen.getByRole('button', { name: 'Search' }))
}

const next = () => screen.getByRole('button', { name: 'Next' })
const previous = () => screen.getByRole('button', { name: 'Previous' })

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('SearchPage filters and the request they produce', () => {
  it('sends maxPrice and one carrier parameter per code, split on commas and spaces', async () => {
    const fetchMock = stubReplies(reply(page([offer('a')])))
    const user = userEvent.setup()
    render(<SearchPage />)
    await submit(user, { maxPrice: ' 200.50 ', carriers: 'aa, ba  LH' })

    await screen.findByRole('table')
    const params = paramsOf(fetchMock, 0)
    expect(params.get('maxPrice')).toBe('200.50')
    expect(params.getAll('carrier')).toEqual(['aa', 'ba', 'LH'])
    expect(params.has('cursor')).toBe(false)
  })

  it('sends no filter parameter when the filters are blank', async () => {
    const fetchMock = stubReplies(reply(page([offer('a')])))
    const user = userEvent.setup()
    render(<SearchPage />)
    await submit(user, { maxPrice: '   ', carriers: ' , ' })

    await screen.findByRole('table')
    const params = paramsOf(fetchMock, 0)
    expect(params.has('maxPrice')).toBe(false)
    expect(params.has('carrier')).toBe(false)
    expect([...params.keys()].sort()).toEqual(['date', 'destination', 'origin'])
  })

  it('shows the messages of a 400 about the filters', async () => {
    stubReplies(
      reply(
        {
          errors: [
            { parameter: 'maxPrice', code: 'INVALID_MAX_PRICE', message: 'maxPrice is not valid' },
            { parameter: 'carrier', code: 'INVALID_CARRIER', message: 'carrier is not valid' },
          ],
        },
        400,
      ),
    )
    const user = userEvent.setup()
    render(<SearchPage />)
    await submit(user, { maxPrice: '-1', carriers: 'TOOLONG' })

    const alert = await screen.findByRole('alert')
    expect(within(alert).getByText('maxPrice is not valid')).toBeInTheDocument()
    expect(within(alert).getByText('carrier is not valid')).toBeInTheDocument()
    expect(screen.getByLabelText('Max price')).toHaveValue('-1')
  })

  it('shows only the offers it received, without filtering in the browser', async () => {
    stubReplies(reply(page([offer('a'), offer('b')])))
    const user = userEvent.setup()
    render(<SearchPage />)
    await submit(user, { maxPrice: '1', carriers: 'ZZ' })

    await screen.findByRole('table')
    expect(screen.getAllByRole('row')).toHaveLength(3) // header + both offers
  })
})

describe('SearchPage paging', () => {
  it('enables a control only when its cursor exists', async () => {
    stubReplies(reply(page([offer('a')], { next: 'N1' })))
    const user = userEvent.setup()
    render(<SearchPage />)
    await submit(user)

    await screen.findByRole('table')
    expect(next()).toBeEnabled()
    expect(previous()).toBeDisabled()
  })

  it('enables previous and disables next on a last page', async () => {
    stubReplies(reply(page([offer('a')], { previous: 'P1' })))
    const user = userEvent.setup()
    render(<SearchPage />)
    await submit(user)

    await screen.findByRole('table')
    expect(previous()).toBeEnabled()
    expect(next()).toBeDisabled()
  })

  it('enables both controls on a middle page and disables both on a single page', async () => {
    stubReplies(reply(page([offer('a')], { next: 'N1', previous: 'P1' })), reply(page([offer('b')])))
    const user = userEvent.setup()
    render(<SearchPage />)
    await submit(user)
    await screen.findByRole('table')
    expect(next()).toBeEnabled()
    expect(previous()).toBeEnabled()

    await user.click(screen.getByRole('button', { name: 'Search' }))
    await vi.waitFor(() => expect(next()).toBeDisabled())
    expect(previous()).toBeDisabled()
  })

  it('pages with the submitted query and the cursor after the form was edited', async () => {
    const fetchMock = stubReplies(
      reply(page([offer('a')], { next: 'N1' })),
      reply(page([offer('b')], { previous: 'P2' })),
    )
    const user = userEvent.setup()
    render(<SearchPage />)
    await submit(user, { maxPrice: '300', carriers: 'AA BB' })
    await screen.findByRole('table')

    await fill(user, 'Origin', 'MAD')
    await fill(user, 'Max price', '5')
    await fill(user, 'Carriers', 'ZZ')
    await user.click(next())

    await vi.waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2))
    const params = paramsOf(fetchMock, 1)
    expect(params.get('origin')).toBe('LIS')
    expect(params.get('destination')).toBe('FCO')
    expect(params.get('date')).toBe('2026-01-01')
    expect(params.get('maxPrice')).toBe('300')
    expect(params.getAll('carrier')).toEqual(['AA', 'BB'])
    expect(params.get('cursor')).toBe('N1')
    // The edits stay in the form.
    expect(screen.getByLabelText('Origin')).toHaveValue('MAD')
    await vi.waitFor(() => expect(previous()).toBeEnabled())
  })

  it('shows the total of results and the page number out of the total of pages', async () => {
    const first = page([offer('a'), offer('b')], { next: 'N1' })
    first.page.total = 5
    const second = page([offer('c'), offer('d')], { next: 'N2', previous: 'P2' })
    const third = page([offer('e')], { previous: 'P3' })
    stubReplies(reply(first), reply(second), reply(third), reply(second))
    const user = userEvent.setup()
    render(<SearchPage />)
    await submit(user)
    expect(await screen.findByText('5 results · Page 1 of 3')).toBeInTheDocument()
    await user.click(next())
    expect(await screen.findByText('5 results · Page 2 of 3')).toBeInTheDocument()
    await user.click(next())
    expect(await screen.findByText('5 results · Page 3 of 3')).toBeInTheDocument()
    await user.click(previous())
    expect(await screen.findByText('5 results · Page 2 of 3')).toBeInTheDocument()
  })

  it('shows one page of one result and falls back to the page count when no total is sent', async () => {
    const withTotal = page([offer('a')])
    withTotal.page.total = 1
    stubReplies(reply(withTotal), reply(page([offer('a')])))
    const user = userEvent.setup()
    render(<SearchPage />)
    await submit(user)
    expect(await screen.findByText('1 result · Page 1 of 1')).toBeInTheDocument()
    await submit(user)
    expect(await screen.findByText('1 offers on this page')).toBeInTheDocument()
  })

  it('goes back with the previous cursor', async () => {
    const fetchMock = stubReplies(reply(page([offer('a')], { previous: 'P1' })), reply(page([offer('b')])))
    const user = userEvent.setup()
    render(<SearchPage />)
    await submit(user)
    await screen.findByRole('table')

    await user.click(previous())
    await vi.waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2))
    expect(paramsOf(fetchMock, 1).get('cursor')).toBe('P1')
  })

  it('discards the cursors of the previous search on a new submit', async () => {
    const fetchMock = stubReplies(
      reply(page([offer('a')], { next: 'N1' })),
      reply(page([offer('b')], { next: 'N2' })),
      reply(page([offer('c')])),
    )
    const user = userEvent.setup()
    render(<SearchPage />)
    await submit(user)
    await screen.findByRole('table')

    await submit(user, { carriers: 'AA' })
    await vi.waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2))
    expect(paramsOf(fetchMock, 1).has('cursor')).toBe(false)
    await vi.waitFor(() => expect(next()).toBeEnabled())

    await user.click(next())
    await vi.waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(3))
    const params = paramsOf(fetchMock, 2)
    expect(params.get('cursor')).toBe('N2') // the cursor of the new search, not N1
    expect(params.getAll('carrier')).toEqual(['AA'])
  })

  it('disables the form and both controls while a page is loading', async () => {
    let resolve: (value: unknown) => void = () => {}
    const first = reply(page([offer('a')], { next: 'N1', previous: 'P1' }))
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(first)
      .mockImplementationOnce(() => new Promise((r) => (resolve = r)))
    vi.stubGlobal('fetch', fetchMock)
    const user = userEvent.setup()
    render(<SearchPage />)
    await submit(user)
    await screen.findByRole('table')

    await user.click(next())
    await screen.findByText('Searching…')
    expect(next()).toBeDisabled()
    expect(previous()).toBeDisabled()
    expect(screen.getByLabelText('Origin')).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Search' })).toBeDisabled()

    resolve(reply(page([offer('b')])))
    await vi.waitFor(() => expect(screen.getByLabelText('Origin')).toBeEnabled())
  })
})

describe('SearchPage page-level states', () => {
  it('tells the user the results expired on a 410 and shows no stale offers', async () => {
    stubReplies(reply(page([offer('a')], { next: 'N1' })), reply({}, 410))
    const user = userEvent.setup()
    render(<SearchPage />)
    await submit(user)
    await screen.findByRole('table')

    await user.click(next())
    expect(await screen.findByRole('alert')).toHaveTextContent('The results expired. Please search again.')
    expect(screen.queryByRole('table')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Next' })).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Search' })).toBeEnabled()
  })

  it('keeps the controls usable for a retry after a 400, 503 or network failure of a cursor request', async () => {
    const fetchMock = stubReplies(
      reply(page([offer('a')], { next: 'N1' })),
      reply({ errors: [{ parameter: 'cursor', code: 'INVALID_CURSOR', message: 'cursor is not valid' }] }, 400),
      reply({}, 503),
      reply(page([offer('b')])),
    )
    const user = userEvent.setup()
    render(<SearchPage />)
    await submit(user)
    await screen.findByRole('table')

    await user.click(next())
    expect(await screen.findByText('cursor is not valid')).toBeInTheDocument()
    expect(screen.getByRole('table')).toBeInTheDocument() // current page stays
    await vi.waitFor(() => expect(next()).toBeEnabled())

    await user.click(next())
    expect(await screen.findByText('The search failed. Please try again.')).toBeInTheDocument()
    await vi.waitFor(() => expect(next()).toBeEnabled())

    await user.click(next())
    await vi.waitFor(() => expect(screen.queryByRole('alert')).not.toBeInTheDocument())
    expect(paramsOf(fetchMock, 3).get('cursor')).toBe('N1') // retry of the same page
  })

  it('shows No results for an empty page when every provider succeeded', async () => {
    stubReplies(reply(page([])))
    const user = userEvent.setup()
    render(<SearchPage />)
    await submit(user, { maxPrice: '0' })

    expect(await screen.findByText('No results')).toBeInTheDocument()
    expect(next()).toBeDisabled()
    expect(previous()).toBeDisabled()
  })

  it('shows a generic error for a body without the page shape and no stale offers', async () => {
    const { page: _omitted, ...withoutPage } = page([offer('a')])
    stubReplies(reply(withoutPage))
    const user = userEvent.setup()
    render(<SearchPage />)
    await submit(user)

    expect(await screen.findByRole('alert')).toHaveTextContent('The answer from the backend was not understood.')
    expect(screen.queryByRole('table')).not.toBeInTheDocument()
  })

  it('shows the partial notice on the first page and on a later page', async () => {
    stubReplies(
      reply(page([offer('a')], { next: 'N1' }, betaFailed)),
      reply(page([offer('b')], { previous: 'P2' }, betaFailed)),
    )
    const user = userEvent.setup()
    render(<SearchPage />)
    await submit(user)

    expect(await screen.findByText(/Some providers did not answer/)).toHaveTextContent('BETA (failed)')
    await user.click(next())
    await screen.findByText('Some providers did not answer: BETA (failed).')
    await vi.waitFor(() => expect(previous()).toBeEnabled())
  })

  it('ignores the answer of a replaced paging request', async () => {
    const resolvers: Array<(value: unknown) => void> = []
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(reply(page([offer('a')], { next: 'N1' })))
      .mockImplementation(() => new Promise((r) => resolvers.push(r)))
    vi.stubGlobal('fetch', fetchMock)
    const user = userEvent.setup()
    render(<SearchPage />)
    await submit(user)
    await screen.findByRole('table')

    await user.click(next()) // request 2: paging, left pending
    await vi.waitFor(() => expect(resolvers).toHaveLength(1))
    // The form is disabled while loading, so replace the request through a submit event.
    const { fireEvent } = await import('@testing-library/react')
    fireEvent.submit(screen.getByLabelText('Origin').closest('form')!)
    await vi.waitFor(() => expect(resolvers).toHaveLength(2))

    resolvers[1](reply(page([{ ...offer('new'), provider: 'GAMMA' }])))
    await vi.waitFor(() => expect(screen.getByRole('table')).toHaveTextContent('GAMMA'))
    resolvers[0](reply(page([{ ...offer('old'), provider: 'BETA' }])))
    await new Promise((r) => setTimeout(r, 20))

    expect(screen.getByRole('table')).toHaveTextContent('GAMMA')
    expect(screen.getByRole('table')).not.toHaveTextContent('BETA')
  })
})
