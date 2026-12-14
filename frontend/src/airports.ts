export type Airport = {
  /** IATA code, the value sent to the API. */
  code: string
  /** City name shown to the user. */
  city: string
}

/** The airports the mock providers serve, sorted by city. Keep in step with the mock's airport list. */
export const AIRPORTS: readonly Airport[] = [
  { code: 'AMS', city: 'Amsterdam' },
  { code: 'BCN', city: 'Barcelona' },
  { code: 'CPH', city: 'Copenhagen' },
  { code: 'DUB', city: 'Dublin' },
  { code: 'FRA', city: 'Frankfurt' },
  { code: 'LIS', city: 'Lisbon' },
  { code: 'LHR', city: 'London' },
  { code: 'MAD', city: 'Madrid' },
  { code: 'CDG', city: 'Paris' },
  { code: 'FCO', city: 'Rome' },
  { code: 'VIE', city: 'Vienna' },
  { code: 'ZRH', city: 'Zurich' },
]

/** The label of an airport option: the city, with the code to tell airports of one city apart. */
export function airportLabel(airport: Airport): string {
  return `${airport.city} (${airport.code})`
}
