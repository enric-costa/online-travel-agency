import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import SearchForm, { parseCarriers } from './SearchForm'

describe('parseCarriers', () => {
  it('splits on commas and whitespace and drops empties', () => {
    expect(parseCarriers(' aa, ba  ,,LH\tIB\n')).toEqual(['aa', 'ba', 'LH', 'IB'])
    expect(parseCarriers('  ,, ')).toEqual([])
    expect(parseCarriers('')).toEqual([])
  })
})

describe('SearchForm filters', () => {
  it('renders labelled Max price and Carriers inputs and reports changes', async () => {
    const onChange = vi.fn()
    const values = { origin: '', destination: '', date: '', maxPrice: '', carriers: '' }
    render(<SearchForm values={values} onChange={onChange} onSubmit={() => {}} />)
    await userEvent.type(screen.getByLabelText('Max price'), '2')
    expect(onChange).toHaveBeenLastCalledWith({ ...values, maxPrice: '2' })
    await userEvent.type(screen.getByLabelText('Carriers'), 'A')
    expect(onChange).toHaveBeenLastCalledWith({ ...values, carriers: 'A' })
  })
})
