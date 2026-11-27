import { useQuery } from '@tanstack/react-query'
import { inventoryApi } from '../api/endpoints'
import type { Item } from '../api/types'
import { SearchSelect } from './SearchSelect'

interface Props {
  id: string
  onPick: (item: Item) => void
  /** Items already chosen, shown as unavailable. */
  exclude?: number[]
  /** Disable items with nothing on hand (PPE stays pickable: it is issued per unit). */
  requireStock?: boolean
  /** Why an item cannot be picked in this form, or null when it can. */
  block?: (item: Item) => string | null
  placeholder?: string
  required?: boolean
}

/** The item catalogue as a dropdown: every item is listed, typing narrows the list. */
export function ItemPicker({ id, onPick, exclude = [], requireStock, block, placeholder = 'Choose an item — type a code or name to search', required }: Props) {
  const items = useQuery({ queryKey: ['item-options', ''], queryFn: () => inventoryApi.itemOptions() })
  const why = (i: Item) => (exclude.includes(i.id) ? 'already added' : block?.(i) ?? (requireStock && !i.is_available ? 'out of stock' : null))
  // Items this form accepts come first; the rest stay listed, greyed out with the reason.
  const options = (items.data ?? [])
    .map((i) => {
      const reason = why(i)
      return { value: String(i.id), label: `${i.code} ${i.name} · ${i.current_stock} ${i.unit_of_measure}${reason ? ` · ${reason}` : ''}`, disabled: !!reason }
    })
    .sort((a, b) => Number(a.disabled) - Number(b.disabled))
  return (
    <SearchSelect
      id={id}
      value=""
      required={required}
      placeholder={items.isLoading ? 'Loading items…' : placeholder}
      options={options}
      onChange={(e) => {
        const item = items.data?.find((i) => String(i.id) === e.target.value)
        if (item) onPick(item)
      }}
    />
  )
}
