import { api } from './client'
import type { Paged } from './types'

/** Settings → Email: the SMTP account notifications go out through. The password is never sent back. */
export interface MailSettings {
  enabled: boolean
  host: string
  port: number
  security: 'starttls' | 'ssl' | 'none'
  username: string
  has_password: boolean
  from_address: string
  from_name: string
  ready: boolean
  pending: number
  failed: number
  sent_today: number
}

export interface MailInput {
  enabled: boolean
  host: string
  port: number
  security: string
  username: string
  /** Empty keeps the stored password. */
  password?: string
  clear_password?: boolean
  from_address: string
  from_name: string
}

export interface OutboxEmail {
  id: number
  to_address: string
  to_name: string | null
  subject: string
  status: 'pending' | 'sending' | 'sent' | 'failed'
  attempts: number
  last_error: string | null
  created_at: string
  sent_at: string | null
  attachment_name: string | null
}

export interface RfqEmail {
  id: number
  to_address: string
  to_name: string | null
  status: OutboxEmail['status']
  last_error: string | null
  queued_at: string
  sent_at: string | null
}

export const mailApi = {
  settings: () => api<MailSettings>('GET', '/settings/mail'),
  update: (input: MailInput) => api<MailSettings>('PUT', '/settings/mail', input),
  test: (to?: string) => api<{ message: string }>('POST', '/settings/mail/test', { to: to || null }),
  outbox: (f: { page: number; status?: string; search?: string }) => api<Paged<OutboxEmail>>('GET', '/settings/mail/outbox', undefined, { params: f }),
  retry: (id: number) => api<{ message: string }>('POST', `/settings/mail/outbox/${id}/retry`),
  optIn: (enabled: boolean) => api<{ message: string; email_notifications: boolean }>('PUT', '/auth/email-notifications', { enabled }),
  emailRfq: (id: number, supplier_ids: number[], message?: string) =>
    api<{ message: string; queued: number }>('POST', `/rfq/${id}/email-suppliers`, { supplier_ids, message: message || null }),
  rfqEmails: (id: number) => api<RfqEmail[]>('GET', `/rfq/${id}/emails`),
  rfqRecipients: (id: number) =>
    api<{ id: number; name: string; email: string | null; invited: boolean; blocked: string | null }[]>('GET', `/rfq/${id}/email-recipients`),
}
