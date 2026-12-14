import type { FormEvent } from 'react'
import { AIRPORTS, airportLabel } from './airports'

export type SearchFormValues = {
  origin: string
  destination: string
  date: string
  maxPrice: string
  carriers: string
}

/** Splits free text on commas and whitespace and drops empty parts. Normalising and validating are the backend's job. */
export function parseCarriers(text: string): string[] {
  return text.split(/[\s,]+/).filter((part) => part.length > 0)
}

type SearchFormProps = {
  values: SearchFormValues
  onChange: (values: SearchFormValues) => void
  onSubmit: () => void
  disabled?: boolean
}

export default function SearchForm({ values, onChange, onSubmit, disabled = false }: SearchFormProps) {
  const handleSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    onSubmit()
  }

  return (
    <form noValidate onSubmit={handleSubmit}>
      <fieldset disabled={disabled}>
      <div>
        <label htmlFor="search-origin">Origin</label>
        <select
          id="search-origin"
          value={values.origin}
          onChange={(event) => onChange({ ...values, origin: event.target.value })}
        >
          <option value="">Select an airport</option>
          {AIRPORTS.map((airport) => (
            <option key={airport.code} value={airport.code}>
              {airportLabel(airport)}
            </option>
          ))}
        </select>
      </div>
      <div>
        <label htmlFor="search-destination">Destination</label>
        <select
          id="search-destination"
          value={values.destination}
          onChange={(event) => onChange({ ...values, destination: event.target.value })}
        >
          <option value="">Select an airport</option>
          {AIRPORTS.map((airport) => (
            <option key={airport.code} value={airport.code}>
              {airportLabel(airport)}
            </option>
          ))}
        </select>
      </div>
      <div>
        <label htmlFor="search-date">Date</label>
        <input
          id="search-date"
          type="date"
          autoComplete="off"
          value={values.date}
          onChange={(event) => onChange({ ...values, date: event.target.value })}
        />
      </div>
      <div>
        <label htmlFor="search-max-price">Max price</label>
        <input
          id="search-max-price"
          type="text"
          inputMode="decimal"
          autoComplete="off"
          value={values.maxPrice}
          onChange={(event) => onChange({ ...values, maxPrice: event.target.value })}
        />
      </div>
      <div>
        <label htmlFor="search-carriers">Carriers</label>
        <input
          id="search-carriers"
          type="text"
          autoComplete="off"
          aria-describedby="search-carriers-hint"
          value={values.carriers}
          onChange={(event) => onChange({ ...values, carriers: event.target.value })}
        />
        <small id="search-carriers-hint">Comma or space separated, for example AA, BA</small>
      </div>
      <button type="submit" disabled={disabled}>
        Search
      </button>
      </fieldset>
    </form>
  )
}
