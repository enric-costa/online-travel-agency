import type { ProviderStatus, ProviderStatusValue, SearchResponse } from './api/searchTypes'
import { ResultsTable } from './ResultsTable'

type ResultsViewProps = {
  response: SearchResponse
}

const STATUS_TEXT: Record<Exclude<ProviderStatusValue, 'SUCCESS'>, string> = {
  FAILED: 'failed',
  TIMED_OUT: 'timed out',
}

function describe(provider: ProviderStatus): string {
  const text = STATUS_TEXT[provider.status as Exclude<ProviderStatusValue, 'SUCCESS'>]
  return `${provider.provider} (${text ?? provider.status})`
}

/** Renders a successful search: provider warning, offer count and table, or the empty message. */
export function ResultsView({ response }: ResultsViewProps) {
  const { offers, providers } = response
  const problems = providers.filter((provider) => provider.status !== 'SUCCESS')

  const warning =
    problems.length > 0 ? (
      <p>{`Some providers did not answer: ${problems.map(describe).join(', ')}.`}</p>
    ) : null

  if (offers.length === 0) {
    return (
      <>
        {warning}
        {problems.length === 0 && <p role="status">No results</p>}
      </>
    )
  }

  return (
    <>
      {warning}
      <p>{`${offers.length} offers`}</p>
      <ResultsTable offers={offers} />
    </>
  )
}
