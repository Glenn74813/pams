import { useState, type FormEvent } from 'react'
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { ApiError } from '../../api/client'
import { mailApi, type MailInput, type MailSettings } from '../../api/mail'
import { Pager } from '../../components/Pager'
import { PasswordInput } from '../../components/PasswordInput'
import { SearchSelect } from '../../components/SearchSelect'
import { useToast } from '../../components/toast-context'
import { formatDateTime } from '../../lib/format'
import { useDebounced } from '../../lib/hooks'

const message = (err: unknown, fallback: string) => (err instanceof ApiError ? err.message : fallback)

const STATUS: Record<string, string> = { pending: 'Queued', sending: 'Sending', sent: 'Sent', failed: 'Failed' }
const STATUS_CLASS: Record<string, string> = { pending: 'st-pending', sending: 'st-pending', sent: 'st-ok', failed: 'st-bad' }

/** The SMTP account PAMS sends notification emails through, a test email, and what has been sent. */
export function EmailTab() {
  const q = useQuery({ queryKey: ['settings-mail'], queryFn: mailApi.settings })
  return (
    <>
      {q.data && <MailForm key={JSON.stringify(q.data)} initial={q.data} />}
      {q.isError && <div className="alert alert-error">{message(q.error, 'Could not load the email settings.')}</div>}
      <Outbox />
    </>
  )
}

function MailForm({ initial }: { initial: MailSettings }) {
  const toast = useToast()
  const queryClient = useQueryClient()
  const [f, setF] = useState<MailInput>({
    enabled: initial.enabled, host: initial.host, port: initial.port, security: initial.security, username: initial.username, password: '',
    from_address: initial.from_address, from_name: initial.from_name,
  })
  const [clear, setClear] = useState(false)
  const [testTo, setTestTo] = useState('')
  const [error, setError] = useState<string | null>(null)
  const save = useMutation({
    mutationFn: () => mailApi.update({ ...f, clear_password: clear }),
    onSuccess: () => {
      toast('Email settings saved.', 'success')
      setError(null)
      void queryClient.invalidateQueries({ queryKey: ['settings-mail'] })
    },
    onError: (e) => setError(message(e, 'Could not save the email settings.')),
  })
  const test = useMutation({
    mutationFn: () => mailApi.test(testTo.trim()),
    onSuccess: (r) => toast(r.message, 'success'),
    onError: (e) => toast(message(e, 'The test email was not sent.'), 'error'),
  })
  const set = (patch: Partial<MailInput>) => setF({ ...f, ...patch })
  return (
    <section className="settings-card">
      <h2>Email</h2>
      <p className="muted small">
        Every notification in the bell is also emailed to its person, with a link to the page in PAMS. People can turn the emails off for themselves under
        My account. Use an account your agency controls (its mail server, Microsoft 365 or Google Workspace); for Gmail, use an app password.
      </p>
      <p className="small">
        {initial.ready ? <span className="badge st-ok">On</span> : <span className="badge st-bad">Off</span>} · {initial.sent_today} sent today ·{' '}
        {initial.pending} queued · {initial.failed} failed
      </p>
      <form onSubmit={(e: FormEvent) => { e.preventDefault(); setError(null); save.mutate() }}>
        {error && <div className="alert alert-error">{error}</div>}
        <label className="checkbox-line" style={{ marginBottom: '0.75rem' }}>
          <input type="checkbox" checked={f.enabled} onChange={(e) => set({ enabled: e.target.checked })} /> Send notifications by email
        </label>
        <div className="form-grid three">
          <div className="field span-2">
            <label htmlFor="mail-host">SMTP server</label>
            <input id="mail-host" value={f.host} placeholder="e.g. smtp.office365.com" maxLength={255} onChange={(e) => set({ host: e.target.value })} />
          </div>
          <div className="field">
            <label htmlFor="mail-port">Port</label>
            <input id="mail-port" type="number" min={1} max={65535} value={f.port} onChange={(e) => set({ port: Number(e.target.value) })} />
          </div>
          <div className="field">
            <label htmlFor="mail-sec">Security</label>
            <SearchSelect id="mail-sec" value={f.security} onChange={(e) => set({ security: e.target.value })}>
              <option value="starttls">STARTTLS (port 587)</option>
              <option value="ssl">SSL/TLS (port 465)</option>
              <option value="none">None (internal relay only)</option>
            </SearchSelect>
          </div>
          <div className="field">
            <label htmlFor="mail-user">User name</label>
            <input id="mail-user" value={f.username} autoComplete="off" placeholder="Blank if the server needs no sign-in" maxLength={255} onChange={(e) => set({ username: e.target.value })} />
          </div>
          <div className="field">
            <label htmlFor="mail-pw">Password</label>
            <PasswordInput id="mail-pw" value={f.password ?? ''} autoComplete="new-password" placeholder={initial.has_password ? 'Saved — type to replace' : ''} onChange={(e) => set({ password: e.target.value })} />
            {initial.has_password && (
              <label className="checkbox-line small">
                <input type="checkbox" checked={clear} onChange={(e) => setClear(e.target.checked)} /> Remove the saved password
              </label>
            )}
          </div>
          <div className="field">
            <label htmlFor="mail-from">Sender address</label>
            <input id="mail-from" type="email" value={f.from_address} placeholder="e.g. pams@agency.gov.ph" maxLength={255} onChange={(e) => set({ from_address: e.target.value })} />
          </div>
          <div className="field span-2">
            <label htmlFor="mail-fromname">Sender name</label>
            <input id="mail-fromname" value={f.from_name} placeholder="e.g. PAMS — Procurement and Supply" maxLength={255} onChange={(e) => set({ from_name: e.target.value })} />
          </div>
        </div>
        <div className="modal-footer" style={{ justifyContent: 'flex-start' }}>
          <button type="submit" className="btn btn-primary" disabled={save.isPending}>
            {save.isPending ? 'Saving…' : 'Save'}
          </button>
        </div>
      </form>
      <h3 style={{ fontSize: '0.95rem', margin: '1rem 0 0.5rem' }}>Send a test email</h3>
      <div className="toolbar">
        <input type="email" placeholder="To (blank: your own address)" value={testTo} onChange={(e) => setTestTo(e.target.value)} aria-label="Test email address" />
        <button className="btn btn-outline" disabled={test.isPending || !initial.host} onClick={() => test.mutate()}>
          {test.isPending ? 'Sending…' : 'Send test'}
        </button>
      </div>
      <p className="hint">Uses the saved settings and sends at once, so a wrong server, port or password shows its error here.</p>
    </section>
  )
}

function Outbox() {
  const toast = useToast()
  const queryClient = useQueryClient()
  const [page, setPage] = useState(1)
  const [status, setStatus] = useState('')
  const [search, setSearch] = useState('')
  const q = useDebounced(search.trim())
  const list = useQuery({
    queryKey: ['mail-outbox', page, status, q],
    queryFn: () => mailApi.outbox({ page, status: status || undefined, search: q || undefined }),
    placeholderData: keepPreviousData,
    refetchInterval: 20000,
  })
  const retry = useMutation({
    mutationFn: mailApi.retry,
    onSuccess: (r) => {
      toast(r.message, 'success')
      void queryClient.invalidateQueries({ queryKey: ['mail-outbox'] })
      void queryClient.invalidateQueries({ queryKey: ['settings-mail'] })
    },
    onError: (e) => toast(message(e, 'Could not retry.'), 'error'),
  })
  return (
    <section className="settings-card">
      <h2>Sent and queued emails</h2>
      <div className="toolbar">
        <input type="search" placeholder="Search address or subject" value={search} onChange={(e) => { setSearch(e.target.value); setPage(1) }} aria-label="Search emails" />
        <SearchSelect value={status} onChange={(e) => { setStatus(e.target.value); setPage(1) }} aria-label="Status">
          <option value="">All</option>
          <option value="pending">Queued</option>
          <option value="sent">Sent</option>
          <option value="failed">Failed</option>
        </SearchSelect>
      </div>
      <div className="table-wrap">
        <table className="table table-compact">
          <thead>
            <tr>
              <th>Queued</th>
              <th>To</th>
              <th>Subject</th>
              <th>Status</th>
              <th />
            </tr>
          </thead>
          <tbody>
            {list.data?.data.map((m) => (
              <tr key={m.id}>
                <td>{formatDateTime(m.created_at)}</td>
                <td>
                  {m.to_name ? `${m.to_name} · ` : ''}
                  <span className="mono small">{m.to_address}</span>
                </td>
                <td className="clip" title={m.subject}>
                  {m.subject}
                  {m.attachment_name && <span className="muted small"> · 📎 {m.attachment_name}</span>}
                </td>
                <td>
                  <span className={`badge ${STATUS_CLASS[m.status]}`}>{STATUS[m.status]}</span>
                  {m.sent_at && <div className="muted small">{formatDateTime(m.sent_at)}</div>}
                  {m.last_error && (
                    <div className="muted small clip" title={m.last_error}>
                      {m.attempts} attempt(s): {m.last_error}
                    </div>
                  )}
                </td>
                <td>
                  {m.status === 'failed' && (
                    <button className="btn btn-outline btn-sm" disabled={retry.isPending} onClick={() => retry.mutate(m.id)}>
                      Retry
                    </button>
                  )}
                </td>
              </tr>
            ))}
            {list.data && list.data.data.length === 0 && (
              <tr>
                <td colSpan={5} className="empty">
                  No emails yet.
                </td>
              </tr>
            )}
          </tbody>
        </table>
      </div>
      <Pager pagination={list.data?.pagination} onPage={setPage} />
    </section>
  )
}
