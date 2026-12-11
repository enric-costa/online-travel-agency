import { useEffect, useRef, useState } from 'react'
import { searchItineraries } from './api/searchApi'
import type { SearchResult } from './api/searchApi'
import type { SearchResponse } from './api/searchTypes'
import { ResultsView } from './ResultsView'
import SearchForm from './SearchForm'
import type { SearchFormValues } from './SearchForm'

type PageState =
  | { phase: 'idle' }
  | { phase: 'loading' }
  | { phase: 'success'; response: SearchResponse }
  | { phase: 'failure'; messages: string[] }

const SERVER_MESSAGE = 'The search failed. Please try again.'
const NETWORK_MESSAGE = 'The backend could not be reached. Please try again.'
const INVALID_MESSAGE = 'The answer from the backend was not understood.'

/** Maps a finished search to the next page state. `aborted` is handled by the caller. */
function toPageState(result: Exclude<SearchResult, { kind: 'aborted' }>): PageState {
  switch (result.kind) {
    case 'success':
      return { phase: 'success', response: result.response }
    case 'validation':
      return { phase: 'failure', messages: result.messages }
    case 'server':
      return { phase: 'failure', messages: [SERVER_MESSAGE] }
    case 'network':
      return { phase: 'failure', messages: [NETWORK_MESSAGE] }
    case 'invalid':
      return { phase: 'failure', messages: [INVALID_MESSAGE] }
    default: {
      const unhandled: never = result
      return unhandled
    }
  }
}

/** Owns the form values and the page state, and runs the search. */
export default function SearchPage() {
  const [origin, setOrigin] = useState('')
  const [destination, setDestination] = useState('')
  const [date, setDate] = useState('')
  const [state, setState] = useState<PageState>({ phase: 'idle' })
  const controllerRef = useRef<AbortController | null>(null)

  useEffect(() => () => controllerRef.current?.abort(), [])

  const values: SearchFormValues = { origin, destination, date }

  const handleChange = (next: SearchFormValues) => {
    setOrigin(next.origin)
    setDestination(next.destination)
    setDate(next.date)
  }

  const handleSubmit = async () => {
    const emptyFields = Object.entries(values)
      .filter(([, value]) => value.trim() === '')
      .map(([name]) => name)
    if (emptyFields.length > 0) {
      setState({ phase: 'failure', messages: [`Please fill in: ${emptyFields.join(', ')}.`] })
      return
    }

    controllerRef.current?.abort()
    const controller = new AbortController()
    controllerRef.current = controller
    setState({ phase: 'loading' })

    const result = await searchItineraries({ origin, destination, date }, controller.signal)
    if (result.kind === 'aborted' || controllerRef.current !== controller) {
      return
    }
    setState(toPageState(result))
  }

  const loading = state.phase === 'loading'

  return (
    <section>
      <SearchForm values={values} onChange={handleChange} onSubmit={handleSubmit} disabled={loading} />
      <div role="status" aria-live="polite">
        {loading && 'Searching…'}
      </div>
      {state.phase === 'failure' && (
        <div role="alert">
          {state.messages.map((message) => (
            <p key={message}>{message}</p>
          ))}
        </div>
      )}
      {state.phase === 'success' && <ResultsView response={state.response} />}
    </section>
  )
}
