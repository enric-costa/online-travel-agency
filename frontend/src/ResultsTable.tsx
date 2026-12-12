import type { Offer } from './api/searchTypes'
import { airlineNames, flightNumbers, formatPrice, formatUtc, routeText } from './format'

type ResultsTableProps = {
  offers: Offer[]
}

/** Renders the offers exactly as received: no grouping, sorting or filtering. */
export function ResultsTable({ offers }: ResultsTableProps) {
  return (
    <table>
      <thead>
        <tr>
          <th scope="col">Route</th>
          <th scope="col">Airline</th>
          <th scope="col">Flight numbers</th>
          <th scope="col">Departure (UTC)</th>
          <th scope="col">Arrival (UTC)</th>
          <th scope="col">Price</th>
          <th scope="col">Provider</th>
        </tr>
      </thead>
      <tbody>
        {offers.map((offer) => (
          <tr key={offer.itineraryId}>
            <td>{routeText(offer.segments)}</td>
            <td>{airlineNames(offer.segments)}</td>
            <td>{flightNumbers(offer.segments)}</td>
            <td>{formatUtc(offer.segments[0].departure)}</td>
            <td>{formatUtc(offer.segments[offer.segments.length - 1].arrival)}</td>
            <td>{formatPrice(offer.price)}</td>
            <td>{offer.provider}</td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}
