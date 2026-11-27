import { useState, type FormEvent } from 'react'
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { ApiError } from '../../api/client'
import { reportsApi, semiExpendableApi } from '../../api/endpoints'
import type { SemiExpendableIssue } from '../../api/types'
import { useAuth } from '../../auth/AuthContext'
import { Modal } from '../../components/Modal'
import { ExcelButton } from '../../components/ExcelButton'
import { Pager } from '../../components/Pager'
import { useToast } from '../../components/toast-context'
import { formatDate, formatQty } from '../../lib/format'
import { useDebounced } from '../../lib/hooks'
import '../inventory/inventory.css'
import './issuance.css'
import { SearchSelect } from '../../components/SearchSelect'

const STATUS: Record<string, [string, string]> = {
  issued: ['With holder', 'st-pending'],
  partially_returned: ['Partly returned', 'st-partial'],
  returned: ['Returned', 'st-ok'],
  expired: ['Useful life ended', 'st-muted'],
}

/** COA Circular 2022-004: ₱5,000 or less a unit is low-valued (SPLV ICS), above it high-valued (SPHV ICS). */
const VALUE: Record<string, string> = { low: 'Low-valued', high: 'High-valued' }

/** Semi-expendable property under people's accountability (ICS), and returns. */
export function SemiExpendablePage() {
  const { can } = useAuth()
  const toast = useToast()
  const queryClient = useQueryClient()
  const [page, setPage] = useState(1)
  const [outstanding, setOutstanding] = useState(true)
  const [search, setSearch] = useState('')
  const [returning, setReturning] = useState<SemiExpendableIssue | null>(null)
  const [reporting, setReporting] = useState<SemiExpendableIssue | null>(null)
  const q = useDebounced(search.trim())
  const key = `${outstanding}|${q}`
  const [shownKey, setShownKey] = useState(key)
  if (shownKey !== key) {
    setShownKey(key)
    setPage(1)
  }

  const list = useQuery({
    queryKey: ['semi-expendable', page, outstanding, q],
    queryFn: () => semiExpendableApi.list({ page, outstanding, search: q || undefined }),
    placeholderData: keepPreviousData,
  })
  const canReturn = can('add_stock', 'manage_warehouse')
  const renew = useMutation({
    mutationFn: (id: number) => semiExpendableApi.renew(id),
    onSuccess: (s) => {
      toast(`ICS renewed as ${s.ics_number}.`, 'success')
      void queryClient.invalidateQueries({ queryKey: ['semi-expendable'] })
    },
    onError: (err) => toast(err instanceof ApiError ? err.message : 'Could not renew the ICS.', 'error'),
  })

  return (
    <div className="page page-wide">
      <h1 className="page-title">Semi-Expendable Property</h1>
      <p className="muted" style={{ marginBottom: '1rem' }}>
        Semi-expendable items are expensed when issued but stay under the holder's accountability (ICS) until they are returned. Under COA Circular
        2022-004, low-valued items (₱5,000 or less) leave it when their estimated useful life ends, and every ICS is renewed after three years.
      </p>
      <div className="toolbar">
        <input type="search" placeholder="Search holder or ICS no." value={search} onChange={(e) => setSearch(e.target.value)} aria-label="Search" />
        <label className="checkbox-line">
          <input type="checkbox" checked={outstanding} onChange={(e) => setOutstanding(e.target.checked)} /> Only still with holders
        </label>
      </div>
      {list.isError && <div className="alert alert-error">{(list.error as Error).message}</div>}
      <div className="table-wrap">
        <table className="table">
          <thead>
            <tr>
              <th>ICS no.</th>
              <th>Issued</th>
              <th>Item</th>
              <th>Value</th>
              <th>Holder</th>
              <th>Office</th>
              <th className="num">Issued</th>
              <th className="num">Returned</th>
              <th className="num">Outstanding</th>
              <th>Status</th>
              <th>Lapses / renew by</th>
              {canReturn && <th>Actions</th>}
            </tr>
          </thead>
          <tbody>
            {list.data?.data.map((s) => {
              const [label, cls] = STATUS[s.status] ?? [s.status, '']
              return (
                <tr key={s.id}>
                  <td className="mono">
                    {s.ics_number ?? '—'}
                    {s.previous_ics_number && <div className="muted small">was {s.previous_ics_number}</div>}
                  </td>
                  <td>{formatDate(s.issued_date)}</td>
                  <td>
                    <span className="mono">{s.item?.code}</span> {s.item?.name}
                    {s.justification && <div className="muted small">Second issue: {s.justification}</div>}
                  </td>
                  <td>{s.value_class ? VALUE[s.value_class] : '—'}</td>
                  <td>{s.custodian_name ?? s.holder?.name}</td>
                  <td>{s.department?.name}</td>
                  <td className="num">{formatQty(s.quantity)}</td>
                  <td className="num">{formatQty(s.quantity_returned)}</td>
                  <td className="num">
                    <strong>{formatQty(s.outstanding)}</strong>
                  </td>
                  <td>
                    <span className={`badge ${cls}`}>{label}</span>
                  </td>
                  <td>
                    {s.expires_on && <div className="small">Lapses {formatDate(s.expires_on)}</div>}
                    {s.renew_by && (
                      <div className={'small' + (s.renewal_due ? ' warn' : '')}>
                        Renew by {formatDate(s.renew_by)}
                        {s.renewal_due && ' — due'}
                      </div>
                    )}
                    {s.value_class === 'low' && !s.useful_life_years && s.outstanding > 0 && <div className="small warn">No useful life set on the item</div>}
                  </td>
                  {canReturn && (
                    <td>
                      <div className="row-actions">
                        {s.outstanding > 0 && (
                          <button className="btn btn-outline btn-sm" onClick={() => setReturning(s)}>
                            Record return
                          </button>
                        )}
                        {s.outstanding > 0 && (
                          <button className="btn btn-outline btn-sm" disabled={renew.isPending} onClick={() => renew.mutate(s.id)} title="Issue a new ICS for what is still held">
                            Renew ICS
                          </button>
                        )}
                        {s.outstanding > 0 && (
                          <button className="btn btn-outline btn-sm" onClick={() => setReporting(s)}>
                            Report loss
                          </button>
                        )}
                        {s.returns.map((r) => (
                          <ExcelButton key={r.id} path={`/semi-expendable/returns/${r.id}/export`} name={`RRSP_${r.rrsp_number}.xlsx`} label={`RRSP ${r.rrsp_number}`} />
                        ))}
                      </div>
                    </td>
                  )}
                </tr>
              )
            })}
            {list.data && list.data.data.length === 0 && (
              <tr>
                <td colSpan={12} className="empty">
                  {outstanding ? 'Nothing is outstanding.' : 'No semi-expendable issues yet.'}
                </td>
              </tr>
            )}
          </tbody>
        </table>
      </div>
      <Pager pagination={list.data?.pagination} onPage={setPage} />

      {reporting && <LossReport issue={reporting} onClose={() => setReporting(null)} />}
      {returning && (
        <ReturnForm
          issue={returning}
          onClose={() => setReturning(null)}
          onSaved={(message) => {
            toast(message, 'success')
            setReturning(null)
            for (const k of ['semi-expendable', 'items', 'item', 'stock-card']) void queryClient.invalidateQueries({ queryKey: [k] })
          }}
        />
      )}
    </div>
  )
}

function ReturnForm({ issue, onClose, onSaved }: { issue: SemiExpendableIssue; onClose: () => void; onSaved: (m: string) => void }) {
  const [qty, setQty] = useState(String(issue.outstanding))
  const [restock, setRestock] = useState(true)
  const [remarks, setRemarks] = useState('')
  const [error, setError] = useState<string | null>(null)
  const save = useMutation({
    mutationFn: () => semiExpendableApi.recordReturn(issue.id, { quantity: Number(qty), restock, remarks }),
    onSuccess: () => onSaved(`Return of ${qty} ${issue.item?.name} recorded${restock ? ' and put back in stock' : ''}.`),
    onError: (err) => setError(err instanceof ApiError ? err.message : 'Could not record the return.'),
  })
  const submit = (e: FormEvent) => {
    e.preventDefault()
    setError(null)
    save.mutate()
  }
  return (
    <Modal title={`Return — ${issue.item?.name}`} onClose={onClose} width={520}>
      <form onSubmit={submit}>
        {error && <div className="alert alert-error">{error}</div>}
        <p className="muted" style={{ marginBottom: '1rem' }}>
          {issue.custodian_name ?? issue.holder?.name} · ICS {issue.ics_number ?? '—'} · {issue.outstanding} outstanding
        </p>
        <div className="field" style={{ marginBottom: '1rem', maxWidth: 200 }}>
          <label htmlFor="ret-qty">Quantity returned *</label>
          <input id="ret-qty" type="number" min={1} max={issue.outstanding} value={qty} onChange={(e) => setQty(e.target.value)} required />
        </div>
        <fieldset className="radio-group">
          <legend>Condition</legend>
          <label className="checkbox-line">
            <input type="radio" name="cond" checked={restock} onChange={() => setRestock(true)} /> Serviceable — put back in stock
          </label>
          <label className="checkbox-line">
            <input type="radio" name="cond" checked={!restock} onChange={() => setRestock(false)} /> Unserviceable — record for disposal
          </label>
        </fieldset>
        <div className="field" style={{ marginTop: '1rem' }}>
          <label htmlFor="ret-rem">Remarks</label>
          <input id="ret-rem" value={remarks} onChange={(e) => setRemarks(e.target.value)} />
        </div>
        <div className="modal-footer">
          <button type="button" className="btn btn-secondary" onClick={onClose}>
            Cancel
          </button>
          <button type="submit" className="btn btn-primary" disabled={save.isPending}>
            {save.isPending ? 'Saving…' : 'Record return'}
          </button>
        </div>
      </form>
    </Modal>
  )
}

/** Report of Lost, Stolen, Damaged or Destroyed Semi-Expendable Property (Annex A.9), to print, sign and notarize. */
function LossReport({ issue, onClose }: { issue: SemiExpendableIssue; onClose: () => void }) {
  const [status, setStatus] = useState('lost')
  const [circumstances, setCircumstances] = useState('')
  const [police, setPolice] = useState<'' | 'yes' | 'no'>('')
  const [station, setStation] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const download = (format?: 'pdf') => {
    setError(null)
    if (!circumstances.trim()) return setError('Describe the circumstances.')
    setBusy(true)
    const params = {
      issue_id: issue.id,
      status,
      circumstances,
      police_notified: police === '' ? undefined : police === 'yes' ? 'true' : 'false',
      police_station: station || undefined,
      format,
    }
    reportsApi
      .exportFile('/reports/rlsddsp/export', params, `RLSDDSP_${issue.ics_number ?? issue.id}.${format === 'pdf' ? 'pdf' : 'xlsx'}`)
      .catch((e) => setError(e instanceof ApiError ? e.message : 'Could not make the report.'))
      .finally(() => setBusy(false))
  }
  return (
    <Modal title={`Report loss — ${issue.item?.name}`} onClose={onClose} width={560}>
      {error && <div className="alert alert-error">{error}</div>}
      <p className="muted" style={{ marginBottom: '1rem' }}>
        {issue.custodian_name ?? issue.holder?.name} · ICS {issue.ics_number ?? '—'}. The accountable officer files this within 30 days of the loss, signed and
        notarized; it supports the request for relief from accountability.
      </p>
      <div className="form-grid">
        <div className="field">
          <label htmlFor="ls-status">Status *</label>
          <SearchSelect id="ls-status" value={status} onChange={(e) => setStatus(e.target.value)}>
            <option value="lost">Lost</option>
            <option value="stolen">Stolen</option>
            <option value="damaged">Damaged</option>
            <option value="destroyed">Destroyed</option>
          </SearchSelect>
        </div>
        <div className="field">
          <label htmlFor="ls-police">Police notified</label>
          <SearchSelect id="ls-police" value={police} onChange={(e) => setPolice(e.target.value as '' | 'yes' | 'no')}>
            <option value="">Not stated</option>
            <option value="yes">Yes</option>
            <option value="no">No</option>
          </SearchSelect>
        </div>
        {police === 'yes' && (
          <div className="field span-2">
            <label htmlFor="ls-station">Police station</label>
            <input id="ls-station" value={station} onChange={(e) => setStation(e.target.value)} />
          </div>
        )}
        <div className="field span-2">
          <label htmlFor="ls-circ">Circumstances *</label>
          <textarea id="ls-circ" rows={4} maxLength={2000} value={circumstances} onChange={(e) => setCircumstances(e.target.value)} placeholder="Time, place, what happened and the witnesses" />
        </div>
      </div>
      <div className="modal-footer">
        <button type="button" className="btn btn-secondary" onClick={onClose}>
          Close
        </button>
        <button type="button" className="btn btn-outline" disabled={busy} onClick={() => download()}>
          Excel
        </button>
        <button type="button" className="btn btn-primary" disabled={busy} onClick={() => download('pdf')}>
          {busy ? 'Preparing…' : 'PDF'}
        </button>
      </div>
    </Modal>
  )
}
