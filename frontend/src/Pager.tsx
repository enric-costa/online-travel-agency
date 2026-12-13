type PagerProps = {
  previousCursor: string | null
  nextCursor: string | null
  loading: boolean
  onPrevious: (cursor: string) => void
  onNext: (cursor: string) => void
}

/** Previous and next controls. A control is enabled only when its cursor exists and no request is running. */
export function Pager({ previousCursor, nextCursor, loading, onPrevious, onNext }: PagerProps) {
  return (
    <nav aria-label="Pages">
      <button type="button" disabled={loading || previousCursor === null} onClick={() => previousCursor && onPrevious(previousCursor)}>
        Previous
      </button>
      <button type="button" disabled={loading || nextCursor === null} onClick={() => nextCursor && onNext(nextCursor)}>
        Next
      </button>
    </nav>
  )
}
