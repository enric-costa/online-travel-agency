import type { Segment } from './api/searchTypes'

/** Carrier names in order; only adjacent identical names are collapsed. */
export function airlineNames(segments: Segment[]): string {
  return segments
    .map((segment) => segment.carrierName)
    .filter((name, index, names) => index === 0 || name !== names[index - 1])
    .join(' / ')
}

/** Flight numbers in order, joined by ', '. */
export function flightNumbers(segments: Segment[]): string {
  return segments.map((segment) => segment.flightNumber).join(', ')
}

const pad = (value: number): string => String(value).padStart(2, '0')

/** 'YYYY-MM-DD HH:mm' from the UTC fields. An unparsable instant is returned unchanged. */
export function formatUtc(instant: string): string {
  const date = new Date(instant)
  if (Number.isNaN(date.getTime())) {
    return instant
  }
  const day = `${date.getUTCFullYear()}-${pad(date.getUTCMonth() + 1)}-${pad(date.getUTCDate())}`
  return `${day} ${pad(date.getUTCHours())}:${pad(date.getUTCMinutes())}`
}

/** Amount with two decimals followed by the currency code. */
export function formatPrice(price: { amount: number; currency: string }): string {
  return `${price.amount.toFixed(2)} ${price.currency}`
}
