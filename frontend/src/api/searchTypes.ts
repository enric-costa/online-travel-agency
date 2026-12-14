export type ProviderId = string // 'ALPHA' | 'BETA' | 'GAMMA' today. Kept open so a new provider needs no change here.

export type Segment = {
  carrierCode: string
  carrierName: string
  flightNumber: string
  origin: string
  destination: string
  departure: string // ISO-8601 UTC instant
  arrival: string // ISO-8601 UTC instant
}

export type Offer = {
  provider: ProviderId
  offerId: string
  itineraryId: string
  price: { amount: number; currency: string }
  segments: Segment[]
}

export type ProviderStatusValue = 'SUCCESS' | 'FAILED' | 'TIMED_OUT'

export type ProviderStatus = {
  provider: ProviderId
  status: ProviderStatusValue
  elapsedMs: number
}

export type PageInfo = {
  size: number
  nextCursor: string | null
  previousCursor: string | null
  stale: boolean
  /** Number of offers that match the search and its filters on all pages. Only sent on a first page. */
  total?: number | null
}

export type SearchResponse = {
  offers: Offer[]
  providers: ProviderStatus[]
  page: PageInfo
}

export type ProblemResponse = {
  errors?: { parameter: string; code: string; message: string }[]
}
