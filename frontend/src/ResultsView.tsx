import type { ProviderStatus, ProviderStatusValue, SearchResponse } from './api/searchTypes'
import { Pager } from './Pager'
import { totalPages } from './paging'
import type { Paging } from './paging'
import { ResultsTable } from './ResultsTable'
import { StaleNotice } from './StaleNotice'

type ResultsViewProps = {
  response: SearchResponse
  loading: boolean
  paging?: Paging
  onPage: (cursor: string) => void
}

const STATUS_TEXT: Record<Exclude<ProviderStatusValue, 'SUCCESS'>, string> = {
  FAILED: 'failed',
  TIMED_OUT: 'timed out',
}

function describe(provider: ProviderStatus): string {
  const text = STATUS_TEXT[provider.status as Exclude<ProviderStatusValue, 'SUCCESS'>]
  return `${provider.provider} (${text ?? provider.status})`
}

/** Renders one page: partial notice, offer count and table or the empty state, and the pager. */
export function ResultsView({ response, loading, paging, onPage }: ResultsViewProps) {
  const { offers, providers, page } = response
  const problems = providers.filter((provider) => provider.status !== 'SUCCESS')

  return (
    <>
      {page.stale && <StaleNotice />}
      {problems.length > 0 && <p>{`Some providers did not answer: ${problems.map(describe).join(', ')}.`}</p>}
      {offers.length > 0 ? (
        <>
          {paging && paging.total !== null ? (
            <p>{`${paging.total.toLocaleString('en-US')} ${paging.total === 1 ? 'result' : 'results'} · Page ${paging.index} of ${totalPages(paging)}`}</p>
          ) : (
            <p>{`${offers.length} offers on this page`}</p>
          )}
          <ResultsTable offers={offers} />
        </>
      ) : (
        problems.length === 0 && <p role="status">No results</p>
      )}
      <Pager
        previousCursor={page.previousCursor}
        nextCursor={page.nextCursor}
        loading={loading}
        onPrevious={onPage}
        onNext={onPage}
      />
    </>
  )
}
