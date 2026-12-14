import type { ProblemResponse, SearchResponse } from './searchTypes'

export type SearchQuery = {
  origin: string
  destination: string
  date: string
  maxPrice?: string
  carriers?: string[]
  cursor?: string
}

export type SearchResult =
  | { kind: 'success'; response: SearchResponse }
  | { kind: 'validation'; messages: string[] } // HTTP 400 with an errors array
  | { kind: 'expired' } // HTTP 410: the result set behind the cursor is gone
  | { kind: 'server' } // any other non-2xx status
  | { kind: 'network' } // fetch rejected (not an abort)
  | { kind: 'invalid' } // 2xx with a body that is not a SearchResponse
  | { kind: 'aborted' } // the request was cancelled by the page

const PROVIDER_STATUSES = ['SUCCESS', 'FAILED', 'TIMED_OUT']

type UnknownRecord = Record<string, unknown>

const isRecord = (value: unknown): value is UnknownRecord =>
  typeof value === 'object' && value !== null && !Array.isArray(value)

const isString = (value: unknown): value is string => typeof value === 'string'

const isSegment = (value: unknown): boolean =>
  isRecord(value) &&
  ['carrierCode', 'carrierName', 'flightNumber', 'origin', 'destination', 'departure', 'arrival'].every((field) =>
    isString(value[field]),
  )

const isOffer = (value: unknown): boolean =>
  isRecord(value) &&
  isString(value.provider) &&
  isString(value.offerId) &&
  isString(value.itineraryId) &&
  isRecord(value.price) &&
  typeof value.price.amount === 'number' &&
  Number.isFinite(value.price.amount) &&
  isString(value.price.currency) &&
  Array.isArray(value.segments) &&
  value.segments.length > 0 && // the table reads the first and last segment
  value.segments.every(isSegment)

const isProviderStatus = (value: unknown): boolean =>
  isRecord(value) && isString(value.provider) && isString(value.status) && PROVIDER_STATUSES.includes(value.status)

const isCursor = (value: unknown): boolean => value === null || isString(value)

const isPageInfo = (value: unknown): boolean =>
  isRecord(value) &&
  typeof value.size === 'number' &&
  Number.isFinite(value.size) &&
  isCursor(value.nextCursor) &&
  isCursor(value.previousCursor) &&
  typeof value.stale === 'boolean' &&
  (value.total === undefined || value.total === null || (typeof value.total === 'number' && Number.isFinite(value.total)))

// Checks only the fields the page reads.
function isSearchResponse(value: unknown): value is SearchResponse {
  return (
    isRecord(value) &&
    Array.isArray(value.offers) &&
    value.offers.every(isOffer) &&
    Array.isArray(value.providers) &&
    value.providers.every(isProviderStatus) &&
    isPageInfo(value.page)
  )
}

function validationMessages(body: unknown): string[] | null {
  if (!isRecord(body) || !Array.isArray((body as ProblemResponse).errors)) return null
  const messages = (body.errors as unknown[])
    .map((entry) => (isRecord(entry) ? entry.message : undefined))
    .filter(isString)
  return messages.length > 0 ? messages : null
}

async function readJson(response: Response): Promise<unknown> {
  try {
    return await response.json()
  } catch {
    return undefined
  }
}

export async function searchItineraries(query: SearchQuery, signal: AbortSignal): Promise<SearchResult> {
  const params = new URLSearchParams({
    origin: query.origin,
    destination: query.destination,
    date: query.date,
  })
  if (query.maxPrice) params.set('maxPrice', query.maxPrice)
  query.carriers?.forEach((code) => params.append('carrier', code))
  if (query.cursor) params.set('cursor', query.cursor)

  try {
    let response: Response
    try {
      response = await fetch(`/api/itineraries?${params.toString()}`, { signal })
    } catch {
      return signal.aborted ? { kind: 'aborted' } : { kind: 'network' }
    }

    if (response.status === 400) {
      const messages = validationMessages(await readJson(response))
      if (signal.aborted) return { kind: 'aborted' }
      return messages ? { kind: 'validation', messages } : { kind: 'server' }
    }
    if (response.status === 410) return { kind: 'expired' }
    if (response.status < 200 || response.status > 299) return { kind: 'server' }

    const body = await readJson(response)
    if (signal.aborted) return { kind: 'aborted' }
    return isSearchResponse(body) ? { kind: 'success', response: body } : { kind: 'invalid' }
  } catch {
    return signal.aborted ? { kind: 'aborted' } : { kind: 'network' }
  }
}
