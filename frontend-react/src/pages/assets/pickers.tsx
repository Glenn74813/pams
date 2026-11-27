import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { assetsApi, peopleApi } from '../../api/endpoints'
import type { Asset } from '../../api/types'
import { useDebounced } from '../../lib/hooks'
import { STATUS_LABEL } from './labels'
import { SearchSelect } from '../../components/SearchSelect'

export function Badge({ map, value }: { map: Record<string, [string, string]>; value: string }) {
  const [label, cls] = map[value] ?? [value, '']
  return <span className={`badge ${cls}`}>{label}</span>
}

export function PersonSelect({ id, value, onChange, exclude, required }: { id: string; value: string; onChange: (v: string) => void; exclude?: number | null; required?: boolean }) {
  const people = useQuery({ queryKey: ['people'], queryFn: peopleApi.all })
  return (
    <SearchSelect id={id} value={value} onChange={(e) => onChange(e.target.value)} required={required}>
      <option value="">Choose a person</option>
      {people.data?.data
        .filter((p) => p.id !== exclude)
        .map((p) => (
          <option key={p.id} value={p.id}>
            {p.name} ({p.email})
          </option>
        ))}
    </SearchSelect>
  )
}

/** The asset register as a dropdown: assets are listed on open, and typing searches by tag, serial or item name. */
export function AssetPicker({ id, onPick, filter }: { id: string; onPick: (a: Asset) => void; filter?: (a: Asset) => string | null }) {
  const [text, setText] = useState('')
  const q = useDebounced(text.trim())
  const list = useQuery({ queryKey: ['asset-pick', q], queryFn: () => assetsApi.list({ page: 1, search: q || undefined, per_page: 200 }) })
  const options = (list.data?.data ?? []).map((a) => {
    const why = filter?.(a) ?? null
    return {
      value: String(a.id),
      label: `${a.tag_number} ${a.item?.name ?? ''} · ${STATUS_LABEL[a.status]?.[0] ?? a.status} · ${a.holder?.name ?? 'property office'}${why ? ` · ${why}` : ''}`,
      disabled: !!why,
    }
  })
  return (
    <SearchSelect
      id={id}
      value=""
      placeholder="Choose an asset — type a tag no., serial no. or item name to search"
      options={options}
      onQuery={setText}
      total={list.data?.pagination.total}
      loading={list.isFetching}
      onChange={(e) => {
        const a = list.data?.data.find((x) => String(x.id) === e.target.value)
        if (a) onPick(a)
      }}
    />
  )
}
