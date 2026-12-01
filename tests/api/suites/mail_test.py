"""Email: SMTP settings, test email, every notification emailed through the outbox, opt-out, retries, RFQs emailed to suppliers.
Runs a small SMTP server of its own on 127.0.0.1:18766 (18768 for SQL Server). Start the test backend with PAMS_MAIL_POLL_MS=1000 so the queue drains quickly."""
import json, urllib.request, urllib.error, time, datetime, uuid, socketserver, threading, email, email.policy
from pams_db import sql
TODAY = datetime.date.today()
B = __import__('os').environ['PAMS_API']
RUN = uuid.uuid4().hex[:6]
# Separate ports for the two databases, so their runs can go side by side.
PORT = 18768 if __import__('os').environ.get('PAMS_DB') == 'mssql' else 18766
INBOX = []

class Smtp(socketserver.StreamRequestHandler):
    """Just enough SMTP to accept mail: EHLO, MAIL, RCPT, DATA, QUIT."""
    def handle(self):
        w = lambda s: self.wfile.write((s + '\r\n').encode())
        w('220 zz-smtp ready'); frm, rcpt = None, []
        while True:
            line = self.rfile.readline()
            if not line: return
            cmd = line.decode(errors='replace').strip(); up = cmd.upper()
            if up.startswith('EHLO') or up.startswith('HELO'): w('250 zz-smtp')
            elif up.startswith('MAIL FROM'): frm = cmd[10:].strip(); rcpt = []; w('250 OK')
            elif up.startswith('RCPT TO'): rcpt.append(cmd[8:].strip().strip('<>')); w('250 OK')
            elif up == 'DATA':
                w('354 go ahead'); data = b''
                while True:
                    l = self.rfile.readline()
                    if l in (b'.\r\n', b'.\n', b''): break
                    data += l[1:] if l.startswith(b'..') else l
                INBOX.append({'from': frm, 'to': rcpt, 'msg': email.message_from_bytes(data, policy=email.policy.default)}); w('250 queued')
            elif up == 'QUIT': w('221 bye'); return
            elif up in ('RSET', 'NOOP'): w('250 OK')
            else: w('502 not here')

class Server(socketserver.ThreadingTCPServer):
    allow_reuse_address = True
    daemon_threads = True
srv = Server(('127.0.0.1', PORT), Smtp)
threading.Thread(target=srv.serve_forever, daemon=True).start()

def call(m, p, body=None, tok=None):
    h = {'Content-Type': 'application/json', 'Accept': 'application/json'}
    if tok: h['Authorization'] = 'Bearer ' + tok
    r = urllib.request.Request(B + p, data=json.dumps(body).encode() if body is not None else None, headers=h, method=m)
    try:
        with urllib.request.urlopen(r) as x: return x.status, json.loads(x.read() or b'{}')
    except urllib.error.HTTPError as e: return e.code, json.loads(e.read() or b'{}')
def login(e, pw):
    for _ in range(8):
        s, d = call('POST', '/auth/login', {'email': e, 'password': pw})
        if s == 200: return d['access_token']
        time.sleep(15)
    raise SystemExit((e, s, d))
fails = 0
def ok(label, cond, extra=''):
    global fails
    if not cond: fails += 1
    print(('PASS ' if cond else 'FAIL ') + label, '' if cond else extra, flush=True)
def must(s, d, code=200):
    assert s == code, (s, d); return d
def wait(cond, secs=60):
    end = time.time() + secs
    while time.time() < end:
        v = cond()
        if v: return v
        time.sleep(1)
    return cond()
def mail_to(addr, subject_part):
    return [m for m in INBOX if addr in m['to'] and subject_part in m['msg']['subject']]
iso = lambda n=0: (TODAY + datetime.timedelta(days=n)).isoformat()
SA = login('superadmin@inventory.com', 'admin123')
CFG = {'enabled': True, 'host': '127.0.0.1', 'port': PORT, 'security': 'none', 'username': '', 'from_address': 'pams@test.local', 'from_name': 'PAMS Test'}

print('--- settings')
d = must(*call('GET', '/settings/mail', tok=SA)); ok('email starts off', d['enabled'] is False and d['ready'] is False, d)
eu = must(*call('POST', '/users', {'name': 'ZZ Mail ' + RUN, 'email': f'zz.mail.{RUN}@test.local', 'password': 'Zz#Test2026', 'password_confirmation': 'Zz#Test2026', 'role_id': 15, 'department_id': 1}, SA), 201)['user']
EU = login(eu['email'], 'Zz#Test2026')
s, d = call('GET', '/settings/mail', tok=EU); ok('only administrators see the email settings', s == 403, d)
s, d = call('PUT', '/settings/mail', {**CFG, 'host': ''}, SA); ok('a server is needed to turn email on', s == 422, d)
s, d = call('PUT', '/settings/mail', {**CFG, 'from_address': 'not-an-address'}, SA); ok('the sender must be an address', s == 422, d)
s, d = call('PUT', '/settings/mail', {**CFG, 'security': 'tls13'}, SA); ok('security is STARTTLS, SSL or none', s == 422, d)
s, d = call('PUT', '/settings/mail', {**CFG, 'username': 'mailer', 'password': 'S3cret-mail-pw'}, SA)
ok('saved with a password', s == 200 and d['has_password'] and d['ready'] and 'password' not in d, d)
stored = sql("select value from settings where \"key\" = 'mail_password_cipher'")
ok('the password is stored encrypted', stored and 'S3cret' not in stored, stored)
s, d = call('PUT', '/settings/mail', {**CFG, 'username': 'mailer'}, SA); ok('saving without a password keeps it', s == 200 and d['has_password'], d)
s, d = call('PUT', '/settings/mail', {**CFG, 'clear_password': True}, SA); ok('the password can be removed', s == 200 and not d['has_password'], d)
must(*call('PUT', '/settings/mail', CFG, SA))

print('--- test email')
s, d = call('POST', '/settings/mail/test', {'to': 'zz.admin@test.local'}, SA)
ok('test email sent at once', s == 200 and mail_to('zz.admin@test.local', 'Test email'), (s, d))
m = mail_to('zz.admin@test.local', 'Test email')[0]['msg'] if mail_to('zz.admin@test.local', 'Test email') else None
ok('from the configured sender', m is not None and 'pams@test.local' in m['from'] and 'PAMS Test' in m['from'], m and m['from'])
must(*call('PUT', '/settings/mail', {**CFG, 'port': PORT + 1}, SA))
s, d = call('POST', '/settings/mail/test', {}, SA); ok('a wrong port shows the server error', s == 502 and 'did not accept' in json.dumps(d), d)
must(*call('PUT', '/settings/mail', CFG, SA))

print('--- notifications by email')
def submit_pr(tok):
    d = must(*call('POST', '/purchase-requests', {'purpose': 'Mail test ' + RUN, 'priority': 'medium', 'items': [
        {'general_description': 'Paper', 'unit': 'ream', 'quantity': 2, 'estimated_unit_cost': 250, 'procurement_mode': 'Small Value Procurement'}]}, tok), 201)
    must(*call('POST', f"/purchase-requests/{d['id']}/submit", tok=tok)); return d
before = len(INBOX)
pr = submit_pr(EU)
got = wait(lambda: mail_to('superadmin@inventory.com', 'Purchase Request awaiting approval'))
ok('an approver gets the notification by email', bool(got), [x['msg']['subject'] for x in INBOX[before:]])
if got:
    body = got[0]['msg'].get_body(preferencelist=('plain',)).get_content()
    ok('it links to the page in PAMS', '/purchase-requests' in body, body)
    ok('and says how to turn it off', 'My account' in body, body)
n = sql("select count(*) from email_outbox where status = 'sent' and to_address = 'superadmin@inventory.com'")
ok('the outbox records it as sent', int(n) >= 1, n)
d = must(*call('GET', '/settings/mail/outbox?status=sent', tok=SA)); ok('Settings → Email lists it', d['pagination']['total'] >= 1, d)

print('--- opting out')
s, d = call('PUT', '/auth/email-notifications', {'enabled': False}, SA); ok('a person turns their emails off', s == 200 and d['email_notifications'] is False, d)
me = must(*call('GET', '/auth/me', tok=SA)); ok('their profile says so', me.get('email_notifications') is False, me)
q0 = int(sql("select count(*) from email_outbox where to_address = 'superadmin@inventory.com'"))
submit_pr(EU)
ok('no email is queued for them', int(sql("select count(*) from email_outbox where to_address = 'superadmin@inventory.com'")) == q0)
must(*call('PUT', '/auth/email-notifications', {'enabled': True}, SA))

print('--- email off')
must(*call('PUT', '/settings/mail', {**CFG, 'enabled': False}, SA))
q0 = int(sql('select count(*) from email_outbox'))
submit_pr(EU)
ok('nothing is queued while email is off', int(sql('select count(*) from email_outbox')) == q0)
must(*call('PUT', '/settings/mail', CFG, SA))

print('--- retries')
must(*call('PUT', '/settings/mail', {**CFG, 'port': PORT + 1}, SA))
submit_pr(EU)
row = wait(lambda: sql("select id from email_outbox where status = 'pending' and attempts > 0 order by id desc limit 1"), 40)
ok('a refused email waits for another try', bool(row), row)
if row:
    oid = row
    ok('with the error kept', sql(f'select last_error from email_outbox where id = {oid}') != '')
    sql(f"update email_outbox set attempts = 4, next_attempt_at = now() where id = {oid}")
    st = wait(lambda: sql(f"select status from email_outbox where id = {oid}") == 'failed', 40)
    ok('after five tries it is marked failed', st)
    must(*call('PUT', '/settings/mail', CFG, SA))
    s, d = call('POST', f'/settings/mail/outbox/{oid}/retry', tok=SA); ok('a failed email can be retried', s == 200, d)
    ok('and then goes out', wait(lambda: sql(f"select status from email_outbox where id = {oid}") == 'sent', 40))
    s, d = call('POST', f'/settings/mail/outbox/{oid}/retry', tok=SA); ok('only failed emails are retried', s == 409, d)
else:
    must(*call('PUT', '/settings/mail', CFG, SA))

print('--- RFQ to suppliers (TPB TOR B 3.7)')
def sup(name, mail):
    return must(*call('POST', '/suppliers', {'name': f'{name} {RUN}', 'email': mail, 'address': 'Manila', 'tin': '{:03d}-{:03d}-{:03d}-000'.format(*[uuid.uuid4().int % 1000 for _ in range(3)]), 'contact_person': 'ZZ'}, SA), 201)
S1 = sup('ZZ Mail Alpha', f'alpha.{RUN}@supplier.test'); S2 = sup('ZZ Mail Beta', f'beta.{RUN}@supplier.test'); S3 = sup('ZZ Mail NoEmail', None)
d = must(*call('POST', '/purchase-requests', {'purpose': 'RFQ mail ' + RUN, 'priority': 'medium', 'items': [
    {'general_description': 'Toner', 'unit': 'pc', 'quantity': 4, 'estimated_unit_cost': 4000, 'procurement_mode': 'Small Value Procurement'}]}, SA), 201)
pid = d['id']
call('POST', f'/purchase-requests/{pid}/submit', tok=SA); call('POST', f'/purchase-requests/{pid}/approve-step', {}, SA)
call('POST', f'/purchase-requests/{pid}/certify-funds', {}, SA)
for _ in range(3): s, d = call('POST', f'/purchase-requests/{pid}/approve-step', {}, SA)
rfq = must(*call('POST', '/rfq', {'title': 'Toner ' + RUN, 'documents_stage': 'offer', 'procurement_method': 'Small Value Procurement', 'purchase_request_id': pid,
                                  'deadline': iso(10) + 'T10:00:00', 'delivery_lead_days': 7, 'items': [{'purchase_request_item_id': i['id']} for i in d['items']]}, SA), 201)
s, d = call('POST', f"/rfq/{rfq['id']}/email-suppliers", {'supplier_ids': [S1['id']]}, SA); ok('a draft RFQ is not emailed', s == 409, d)
must(*call('POST', f"/rfq/{rfq['id']}/issue", tok=SA))
rec = must(*call('GET', f"/rfq/{rfq['id']}/email-recipients", tok=SA))
nr = [x for x in rec if x['id'] == S3['id']]
ok('a supplier without an address is listed but blocked', nr and nr[0]['blocked'] == 'no email address', nr)
s, d = call('POST', f"/rfq/{rfq['id']}/email-suppliers", {'supplier_ids': [S3['id']]}, SA); ok('and cannot be chosen', s == 422 and 'no email' in json.dumps(d), d)
s, d = call('POST', f"/rfq/{rfq['id']}/email-suppliers", {'supplier_ids': []}, SA); ok('someone must be chosen', s == 422, d)
s, d = call('POST', f"/rfq/{rfq['id']}/email-suppliers", {'supplier_ids': [S1['id']]}, EU); ok('only RFQ makers send it', s == 403, d)
s, d = call('POST', f"/rfq/{rfq['id']}/email-suppliers", {'supplier_ids': [S1['id'], S2['id']], 'message': 'Please quote by the deadline.'}, SA)
ok('RFQ queued for two suppliers', s == 200 and d['queued'] == 2, d)
got = wait(lambda: len(mail_to(S1['email'], rfq['rfq_number'])) and len(mail_to(S2['email'], rfq['rfq_number'])))
ok('both suppliers receive it', got)
m = mail_to(S1['email'], rfq['rfq_number'])
if m:
    msg = m[0]['msg']
    att = [p for p in msg.iter_attachments()]
    ok('with the RFQ form attached as PDF', att and att[0].get_content_type() == 'application/pdf' and att[0].get_content()[:4] == b'%PDF', [a.get_content_type() for a in att])
    body = msg.get_body(preferencelist=('plain',)).get_content()
    ok('the message carries the note and the deadline', 'Please quote by the deadline.' in body and 'Deadline for quotations' in body, body)
e = must(*call('GET', f"/rfq/{rfq['id']}/emails", tok=SA))
ok('the RFQ shows who it was sent to', len(e) == 2 and all(x['status'] == 'sent' for x in e), e)
must(*call('PUT', '/settings/mail', {**CFG, 'enabled': False}, SA))
s, d = call('POST', f"/rfq/{rfq['id']}/email-suppliers", {'supplier_ids': [S1['id']]}, SA); ok('not while email is off', s == 409, d)

srv.shutdown()
print(f'\n{fails} failed')
raise SystemExit(1 if fails else 0)
