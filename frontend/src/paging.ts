/** Where the user is in the results of one search. The total comes with the first page and is kept from then on. */
export type Paging = {
  /** Offers that match the search on all pages, or null when the backend did not report it. */
  total: number | null
  /** Offers per page, taken from the first page. */
  pageSize: number
  /** Number of the page on screen, starting at 1. */
  index: number
}

/** The pages needed for `total` offers. There is always at least one page, even for no results. */
export function totalPages(paging: Paging): number {
  if (paging.total === null || paging.pageSize <= 0) return 1
  return Math.max(1, Math.ceil(paging.total / paging.pageSize))
}
