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

/**
 * Route as airport codes. Joined segments give 'A → B → C'; if any segment does not start where
 * the previous one ended, each segment is shown as its own pair: 'A → B, C → D'.
 * Expects at least one segment.
 */
export function routeText(segments: Segment[]): string {
  const joined = segments.every((s, i) => i === 0 || s.origin === segments[i - 1].destination)
  return joined
    ? [segments[0].origin, ...segments.map((s) => s.destination)].join(' → ')
    : segments.map((s) => `${s.origin} → ${s.destination}`).join(', ')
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
