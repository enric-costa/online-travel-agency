import type { FormEvent } from 'react'

export type SearchFormValues = {
  origin: string
  destination: string
  date: string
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
      <div>
        <label htmlFor="search-origin">Origin</label>
        <input
          id="search-origin"
          type="text"
          autoComplete="off"
          value={values.origin}
          onChange={(event) => onChange({ ...values, origin: event.target.value })}
        />
      </div>
      <div>
        <label htmlFor="search-destination">Destination</label>
        <input
          id="search-destination"
          type="text"
          autoComplete="off"
          value={values.destination}
          onChange={(event) => onChange({ ...values, destination: event.target.value })}
        />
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
      <button type="submit" disabled={disabled}>
        Search
      </button>
    </form>
  )
}
