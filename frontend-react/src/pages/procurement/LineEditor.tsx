import type { ProcurementOptions } from '../../api/types'
import { ItemPicker } from '../../components/ItemPicker'
import { formatPeso } from '../../lib/format'
import { QUARTER_LABEL } from './labels'
import { lineTotal, type EditLine } from './lines'
import { SearchSelect } from '../../components/SearchSelect'

interface Props {
  lines: EditLine[]
  onChange: (lines: EditLine[]) => void
  options?: ProcurementOptions
  /** PPMP lines carry an accounting code and a schedule, and must name their mode. */
  planning?: boolean
  /** For lines drawn on an APP line: what is still left of it (quantity and pesos). */
  caps?: Map<number, { quantity: number; amount: number }>
}

/** One card per line, so the form stays usable on a phone. */
export function LineEditor({ lines, onChange, options, planning, caps }: Props) {
  const set = (key: string, patch: Partial<EditLine>) => onChange(lines.map((l) => (l.key === key ? { ...l, ...patch } : l)))
  return (
    <div className="line-cards">
      {lines.map((l, i) => {
        const id = (f: string) => `ln-${l.key}-${f}`
        const ceiling = l.procurement_mode ? options?.ceilings[l.procurement_mode] : undefined
        const over = ceiling !== undefined && lineTotal(l) > ceiling
        const cap = l.app_item_id ? caps?.get(l.app_item_id) : undefined
        const overBudget = !!cap && lineTotal(l) > cap.amount + 0.005
        return (
          <div key={l.key} className="line-card">
            <div className="line-card-head">
              <strong>Line {i + 1}</strong>
              {l.app_hint && <span className="muted small">{l.app_hint}</span>}
              <span className="line-total">{formatPeso(lineTotal(l))}</span>
              <button type="button" className="icon-btn delete" title={`Remove line ${i + 1}`} onClick={() => onChange(lines.filter((x) => x.key !== l.key))}>
                ×
              </button>
            </div>
            <div className="form-grid four">
              {planning && (
                <div className="field span-4">
                  <label htmlFor={id('item')}>Catalogue item</label>
                  {l.item ? (
                    <div className="chosen">
                      <span>
                        <span className="mono">{l.item.code}</span> {l.item.name}
                      </span>
                      <button type="button" className="link-btn" onClick={() => set(l.key, { item: null })}>
                        Change
                      </button>
                    </div>
                  ) : (
                    <ItemPicker
                      id={id('item')}
                      placeholder="For a stocked item, so its reorder can draw on this line"
                      onPick={(it) =>
                        set(l.key, {
                          item: { id: it.id, code: it.code, name: it.name },
                          general_description: l.general_description || it.name,
                          unit: l.unit || it.unit_of_measure,
                          estimated_unit_cost: l.estimated_unit_cost || (it.weighted_average_cost ? String(it.weighted_average_cost) : ''),
                        })
                      }
                    />
                  )}
                </div>
              )}
              <div className="field span-4">
                <label htmlFor={id('desc')}>Description *</label>
                <input id={id('desc')} value={l.general_description} maxLength={255} required onChange={(e) => set(l.key, { general_description: e.target.value })} />
              </div>
              <div className="field">
                <label htmlFor={id('qty')}>Quantity *</label>
                <input id={id('qty')} type="number" min={1} max={cap?.quantity} value={l.quantity} required onChange={(e) => set(l.key, { quantity: e.target.value })} />
                {cap && Number(l.quantity) > cap.quantity && <span className="hint warn">Only {cap.quantity} left on the APP line.</span>}
              </div>
              <div className="field">
                <label htmlFor={id('unit')}>Unit</label>
                <input id={id('unit')} value={l.unit} maxLength={50} placeholder="pc, box, lot" onChange={(e) => set(l.key, { unit: e.target.value })} />
              </div>
              <div className="field">
                <label htmlFor={id('cost')}>Est. unit cost (₱) *</label>
                <input id={id('cost')} type="number" min={0} step="0.01" value={l.estimated_unit_cost} required onChange={(e) => set(l.key, { estimated_unit_cost: e.target.value })} />
                {overBudget && <span className="hint warn">Over the {formatPeso(cap!.amount)} left of its APP budget.</span>}
              </div>
              <div className="field">
                <label htmlFor={id('mode')}>Mode of procurement{planning ? ' *' : ''}</label>
                <SearchSelect id={id('mode')} value={l.procurement_mode} required={planning} onChange={(e) => set(l.key, { procurement_mode: e.target.value })}>
                  <option value="">{planning ? 'Choose' : l.app_item_id ? 'As planned in the APP' : 'Not set'}</option>
                  {options?.modes.map((m) => (
                    <option key={m}>{m}</option>
                  ))}
                </SearchSelect>
                {over && <span className="hint warn">Over the ₱{ceiling!.toLocaleString()} ceiling for this mode.</span>}
              </div>
              <div className="field">
                <label htmlFor={id('cat')}>Category</label>
                <SearchSelect id={id('cat')} value={l.procurement_category} onChange={(e) => set(l.key, { procurement_category: e.target.value })}>
                  {options?.categories.map((c) => (
                    <option key={c}>{c}</option>
                  ))}
                </SearchSelect>
              </div>
              <div className="field span-2">
                <label htmlFor={id('fund')}>Source of funds</label>
                <SearchSelect id={id('fund')} value={l.fund_source} onChange={(e) => set(l.key, { fund_source: e.target.value })}>
                  <option value="">{l.app_item_id ? 'As planned in the APP' : 'Not set'}</option>
                  {options?.fund_sources.map((f) => (
                    <option key={f}>{f}</option>
                  ))}
                </SearchSelect>
              </div>
              {planning && (
                <>
                  <div className="field">
                    <label htmlFor={id('sched')}>Schedule</label>
                    <SearchSelect id={id('sched')} value={l.schedule} onChange={(e) => set(l.key, { schedule: e.target.value })}>
                      <option value="">Not scheduled</option>
                      {options?.quarters.map((q) => (
                        <option key={q} value={q}>
                          {QUARTER_LABEL[q]}
                        </option>
                      ))}
                    </SearchSelect>
                  </div>
                  <div className="field">
                    <label htmlFor={id('code')}>Accounting code</label>
                    <input id={id('code')} value={l.code} maxLength={100} placeholder="UACS object code" onChange={(e) => set(l.key, { code: e.target.value })} />
                  </div>
                </>
              )}
              <div className={'field ' + (planning ? 'span-2' : 'span-4')}>
                <label htmlFor={id('spec')}>Technical specifications</label>
                <input id={id('spec')} value={l.specifications} onChange={(e) => set(l.key, { specifications: e.target.value })} />
              </div>
              <label className="checkbox-line span-4">
                <input type="checkbox" checked={l.is_sustainable} onChange={(e) => set(l.key, { is_sustainable: e.target.checked })} /> Green / sustainable procurement
              </label>
            </div>
          </div>
        )
      })}
    </div>
  )
}
