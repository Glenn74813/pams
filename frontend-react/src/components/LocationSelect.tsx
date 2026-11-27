import { useQuery } from '@tanstack/react-query'
import { inventoryApi } from '../api/endpoints'
import { locationsApi } from '../api/tor'
import { SearchSelect } from './SearchSelect'

interface Props {
  id?: string
  value: string
  onChange: (value: string) => void
  required?: boolean
  disabled?: boolean
  placeholder?: string
  'aria-label'?: string
  /** A location to leave out (e.g. the one stock is moving from). */
  exclude?: string | null
}

/**
 * A storage location, chosen from the locations kept in Settings → Locations and the stockrooms
 * already holding stock. A new location is added in Settings first.
 */
export function LocationSelect({ id, value, onChange, required, disabled, placeholder, exclude, ...rest }: Props) {
  const master = useQuery({ queryKey: ['locations', 'active'], queryFn: () => locationsApi.list(true) })
  const used = useQuery({ queryKey: ['stock-locations'], queryFn: inventoryApi.locations })
  const names = new Map<string, string>()
  for (const n of [...(master.data ?? []).map((l) => l.name), ...(used.data ?? []), value]) {
    const t = n?.trim()
    if (t && !names.has(t.toLowerCase()) && t.toLowerCase() !== exclude?.trim().toLowerCase()) names.set(t.toLowerCase(), t)
  }
  const options = [...names.values()].sort((a, b) => a.localeCompare(b)).map((n) => ({ value: n, label: n }))
  return (
    <SearchSelect
      id={id}
      aria-label={rest['aria-label']}
      value={value}
      required={required}
      disabled={disabled}
      placeholder={placeholder ?? 'Choose a location — add new ones in Settings → Locations'}
      options={required ? options : [{ value: '', label: '— none —' }, ...options]}
      onChange={(e) => onChange(e.target.value)}
    />
  )
}
