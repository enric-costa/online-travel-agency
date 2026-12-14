import { useEffect, useRef, useState } from 'react'
import { searchItineraries } from './api/searchApi'
import type { SearchQuery, SearchResult } from './api/searchApi'
import type { SearchResponse } from './api/searchTypes'
import type { Paging } from './paging'
import { ResultsView } from './ResultsView'
import SearchForm, { parseCarriers } from './SearchForm'
import type { SearchFormValues } from './SearchForm'

type PageState =
  | { phase: 'idle' }
  | { phase: 'loading'; shown?: SearchResponse } // `shown` is the page that stays visible while paging
  | { phase: 'success'; response: SearchResponse; messages: string[] } // messages: error of a failed paging request
  | { phase: 'failure'; messages: string[] }

const SERVER_MESSAGE = 'The search failed. Please try again.'
const EXPIRED_MESSAGE = 'The results expired. Please search again.'
const NETWORK_MESSAGE = 'The backend could not be reached. Please try again.'
const INVALID_MESSAGE = 'The answer from the backend was not understood.'

/** The user-facing messages of a failed search. */
function failureMessages(result: Exclude<SearchResult, { kind: 'success' | 'aborted' }>): string[] {
  switch (result.kind) {
    case 'validation':
      return result.messages
    case 'expired':
      return [EXPIRED_MESSAGE]
    case 'server':
      return [SERVER_MESSAGE]
    case 'network':
      return [NETWORK_MESSAGE]
    case 'invalid':
      return [INVALID_MESSAGE]
    default: {
      const unhandled: never = result
      return unhandled
    }
  }
}

/**
 * Maps a finished request to the next page state. `aborted` is handled by the caller.
 * A failed paging request keeps the previous page, except on 410 where it is stale.
 */
function toPageState(result: Exclude<SearchResult, { kind: 'aborted' }>, previous?: SearchResponse): PageState {
  if (result.kind === 'success') return { phase: 'success', response: result.response, messages: [] }
  const messages = failureMessages(result)
  if (previous && result.kind !== 'expired') return { phase: 'success', response: previous, messages }
  return { phase: 'failure', messages }
}

function toQuery(values: SearchFormValues): SearchQuery {
  const maxPrice = values.maxPrice.trim()
  const carriers = parseCarriers(values.carriers)
  return {
    origin: values.origin,
    destination: values.destination,
    date: values.date,
    ...(maxPrice !== '' && { maxPrice }),
    ...(carriers.length > 0 && { carriers }),
  }
}

/** Owns the form values, the submitted query and the page state, and runs the search. */
export default function SearchPage() {
  const [origin, setOrigin] = useState('')
  const [destination, setDestination] = useState('')
  const [date, setDate] = useState('')
  const [maxPrice, setMaxPrice] = useState('')
  const [carriers, setCarriers] = useState('')
  // The search that produced the current results. Editing the form does not change it.
  const [submitted, setSubmitted] = useState<SearchQuery | null>(null)
  const [state, setState] = useState<PageState>({ phase: 'idle' })
  // Total, page size and page number of the current search. The cursors only move one page, so a counter is exact.
  const [paging, setPaging] = useState<Paging | undefined>(undefined)
  const controllerRef = useRef<AbortController | null>(null)

  useEffect(() => () => controllerRef.current?.abort(), [])

  const values: SearchFormValues = { origin, destination, date, maxPrice, carriers }

  const handleChange = (next: SearchFormValues) => {
    setOrigin(next.origin)
    setDestination(next.destination)
    setDate(next.date)
    setMaxPrice(next.maxPrice)
    setCarriers(next.carriers)
  }

  /** Runs one request, ignoring its answer when a newer request replaced it. */
  const run = async (query: SearchQuery, previous?: SearchResponse, step?: number) => {
    controllerRef.current?.abort()
    const controller = new AbortController()
    controllerRef.current = controller
    setState({ phase: 'loading', shown: previous })

    const result = await searchItineraries(query, controller.signal)
    if (result.kind === 'aborted' || controllerRef.current !== controller) {
      return
    }
    if (result.kind === 'success') {
      const { total, size } = result.response.page
      setPaging((current) =>
        step === undefined || !current
          ? { total: total ?? null, pageSize: size, index: 1 }
          : { ...current, index: current.index + step },
      )
    }
    setState(toPageState(result, previous))
  }

  const handleSubmit = async () => {
    const emptyFields = (['origin', 'destination', 'date'] as const).filter((name) => values[name].trim() === '')
    if (emptyFields.length > 0) {
      setState({ phase: 'failure', messages: [`Please fill in: ${emptyFields.join(', ')}.`] })
      return
    }

    const query = toQuery(values)
    setSubmitted(query) // replaces the query and so discards the cursors of the previous search
    await run(query)
  }

  const handlePage = async (cursor: string, current: SearchResponse) => {
    const step = cursor === current.page.previousCursor ? -1 : 1
    if (submitted) await run({ ...submitted, cursor }, current, step)
  }

  const loading = state.phase === 'loading'
  const shown = state.phase === 'success' ? state.response : state.phase === 'loading' ? state.shown : undefined

  return (
    <section>
      <SearchForm values={values} onChange={handleChange} onSubmit={handleSubmit} disabled={loading} />
      <div role="status" aria-live="polite">
        {loading && 'Searching…'}
      </div>
      {(state.phase === 'failure' || (state.phase === 'success' && state.messages.length > 0)) && (
        <div role="alert">
          {state.messages.map((message) => (
            <p key={message}>{message}</p>
          ))}
        </div>
      )}
      {shown && (
        <ResultsView response={shown} loading={loading} paging={paging} onPage={(cursor) => handlePage(cursor, shown)} />
      )}
    </section>
  )
}
