"""TOR quick wins: invoice and OR numbers, password history, voided PAR/ICS, job orders, PR type, and the added reports."""
import json, urllib.request, urllib.error, urllib.parse, time, datetime, uuid
from pams_db import sql
TODAY = datetime.date.today()
B = __import__('os').environ['PAMS_API']
RUN = uuid.uuid4().hex[:6]
def raw(m, p, body=None, tok=None):
    h = {'Content-Type': 'application/json', 'Accept': 'application/json'}
    if tok: h['Authorization'] = 'Bearer ' + tok
    r = urllib.request.Request(B + p, data=json.dumps(body).encode() if body is not None else None, headers=h, method=m)
    try:
        with urllib.request.urlopen(r) as x: return x.status, x.read(), dict(x.headers)
    except urllib.error.HTTPError as e: return e.code, e.read(), dict(e.headers)
def call(m, p, body=None, tok=None):
    s, b, _ = raw(m, p, body, tok)
    try: return s, json.loads(b or b'{}')
    except ValueError: return s, b
def login(e, pw):
    for _ in range(8):
        s, d = call('POST', '/auth/login', {'email': e, 'password': pw})
        if s == 200: return d['access_token']
        if s == 422 or s == 401: return None
        time.sleep(15)
    raise SystemExit((e, s, d))
fails = 0
def ok(label, cond, extra=''):
    global fails
    if not cond: fails += 1
    print(('PASS ' if cond else 'FAIL ') + label, '' if cond else extra, flush=True)
def must(s, d, code=200):
    assert s == code, (s, d); return d
iso = lambda n=0: (TODAY + datetime.timedelta(days=n)).isoformat()
SA = login('superadmin@inventory.com', 'admin123')
ME = call('GET', '/auth/me', tok=SA)[1]
ME = (ME.get('user') or ME)['id']

print('--- password history (TOR General 10.6)')
settings = must(*call('GET', '/settings', tok=SA))
ok('history defaults to 5 passwords', settings.get('password_history_count') == 5, settings)
base = {k: settings[k] for k in ('capitalization_threshold', 'idle_timeout_minutes', 'password_min_length', 'password_expiry_days')}
s, d = call('PUT', '/settings', {**base, 'password_history_count': 30}, SA); ok('history is at most 24', s == 422, d)
email = f'zz.pw.{RUN}@test.local'
P0, P1, P2, P3 = 'Zz#Start2026', 'Kq!Second77', 'Mw$Third88', 'Rt%Fourth99'
uid = must(*call('POST', '/users', {'name': 'ZZ Password', 'email': email, 'password': P0, 'password_confirmation': P0, 'role_id': 15, 'department_id': 1}, SA), 201)['user']['id']
U = login(email, P0)
chg = lambda cur, new: call('POST', '/auth/change-password', {'current_password': cur, 'password': new, 'password_confirmation': new}, U)
s, d = chg(P0, P1); ok('first change', s == 200, d)
s, d = chg(P1, P0); ok('cannot go back to the previous password', s == 422 and 'used recently' in json.dumps(d), d)
s, d = chg(P1, P2); ok('a new one is fine', s == 200, d)
s, d = chg(P2, P1); ok('nor to one two back', s == 422, d)
s, d = call('PUT', f'/users/{uid}', {'password': P0, 'password_confirmation': P0}, SA); ok('an admin reset to an old password is refused too', s == 422 and 'used recently' in json.dumps(d), d)
s, d = call('PUT', f'/users/{uid}', {'password': P3, 'password_confirmation': P3}, SA); ok('an admin reset to a fresh one works', s == 200, d)
ok('old hashes are kept', int(sql(f'select count(*) from password_histories where user_id = {uid}')) == 3)
must(*call('PUT', '/settings', {**base, 'password_history_count': 0}, SA))
U = login(email, P3)
s, d = chg(P3, P1); ok('with history off, an old password is allowed again', s == 200, d)
must(*call('PUT', '/settings', {**base, 'password_history_count': 5}, SA))
s, d = call('DELETE', f'/users/{uid}', tok=SA); ok('a user with password history can still be deleted', s == 200, d)
ok('their history goes with them', sql(f'select count(*) from password_histories where user_id = {uid}') == '0')

print('--- PR type (TOR B 1.1d)')
def pr(lines, **kw):
    return call('POST', '/purchase-requests', {'purpose': 'Quick wins ' + RUN, 'priority': 'medium', 'items': lines, **kw}, SA)
CONS = {'general_description': 'Design review', 'unit': 'lot', 'quantity': 1, 'estimated_unit_cost': 90000, 'procurement_mode': 'Small Value Procurement', 'procurement_category': 'Consulting Services'}
GOODS = {'general_description': 'Paper', 'unit': 'ream', 'quantity': 10, 'estimated_unit_cost': 250, 'procurement_mode': 'Small Value Procurement'}
s, d = pr([CONS]); ok('the type follows the lines when not given', s == 201 and d['pr_type'] == 'consulting', d)
s, d = pr([CONS], pr_type='goods'); ok('a consulting line does not fit a goods PR', s == 422 and 'Consulting' in json.dumps(d), d)
s, d = pr([GOODS], pr_type='general_services'); ok('general support services hold goods lines', s == 201 and d['pr_type'] == 'general_services', d)
s, d = pr([GOODS], pr_type='nope'); ok('unknown type refused', s == 422, d)
s, d = pr([GOODS]); ok('goods by default', s == 201 and d['pr_type'] == 'goods', d); DRAFT = d['id']

print('--- invoice on the IAR, OR on the payment (TOR B 5.5)')
def approved_pr(lines):
    d = must(*pr(lines), 201); pid = d['id']
    call('POST', f'/purchase-requests/{pid}/submit', tok=SA); call('POST', f'/purchase-requests/{pid}/approve-step', {}, SA)
    call('POST', f'/purchase-requests/{pid}/certify-funds', {}, SA)
    for _ in range(3): s, d = call('POST', f'/purchase-requests/{pid}/approve-step', {}, SA)
    assert d['status'] == 'approved', d; return d
p = approved_pr([{'general_description': 'Toner', 'unit': 'pc', 'quantity': 4, 'estimated_unit_cost': 4000, 'procurement_mode': 'Small Value Procurement'}])
rfq = must(*call('POST', '/rfq', {'title': 'Toner ' + RUN, 'documents_stage': 'offer', 'procurement_method': 'Small Value Procurement', 'purchase_request_id': p['id'],
                                  'deadline': iso(10) + 'T10:00:00', 'delivery_lead_days': 7, 'items': [{'purchase_request_item_id': i['id']} for i in p['items']]}, SA), 201)
must(*call('POST', f"/rfq/{rfq['id']}/issue", tok=SA)); TI = rfq['items'][0]['id']
for n, a in [('ZZ QW Alpha', 3500), ('ZZ QW Beta', 3800), ('ZZ QW Gamma', 3900)]:
    must(*call('POST', f"/rfq/{rfq['id']}/quotations", {'supplier_name': n + ' ' + RUN, 'items': [{'rfq_item_id': TI, 'unit_price': a}]}, SA), 201)
sql(f"update rfqs set deadline = now() - interval '1 hour' where id = {rfq['id']}")
d = must(*call('POST', f"/rfq/{rfq['id']}/close", tok=SA)); win = [q for q in d['quotations'] if q['supplier']['name'].startswith('ZZ QW Alpha')][0]['id']
r = must(*call('POST', '/bac/resolutions', {'title': 'Award', 'resolution_type': 'resolution_to_award', 'purchase_request_id': p['id'], 'content': 'Award.'}, SA), 201)
call('POST', f"/bac/resolutions/{r['id']}/submit", tok=SA); must(*call('POST', f"/bac/resolutions/{r['id']}/approve", tok=SA))
must(*call('POST', f"/rfq/{rfq['id']}/award", {'quotation_id': win, 'bac_resolution_id': r['id']}, SA))
must(*call('POST', f"/rfq/{rfq['id']}/noa", {}, SA)); must(*call('POST', f"/rfq/{rfq['id']}/ntp", {}, SA))
po = must(*call('POST', '/procurement/purchase-orders', {'source_type': 'rfq', 'source_id': rfq['id'], 'delivery_date': iso(0)}, SA), 201)
must(*call('POST', f"/procurement/purchase-orders/{po['id']}/send", tok=SA)); must(*call('POST', f"/procurement/purchase-orders/{po['id']}/confirm", tok=SA))
line = po['items'][0]['id']
iar = lambda **kw: call('POST', '/receiving/inspection-reports', {'purchase_order_id': po['id'], 'delivery_date': iso(0), 'inspection_date': iso(0),
                                                                  'items': [{'purchase_order_item_id': line, 'quantity_received': 4, 'quantity_accepted': 4}], **kw}, SA)
s, d = iar(invoice_number='SI-1', invoice_date=iso(1)); ok('an invoice cannot be dated in the future', s == 422 and 'invoice_date' in json.dumps(d), d)
s, d = iar(invoice_date=iso(0)); ok('an invoice date needs its number', s == 422 and 'invoice_number' in json.dumps(d), d)
s, d = iar(invoice_number='  SI-00451 ', invoice_date=iso(0)); ok('invoice recorded on the IAR', s == 201 and d['invoice_number'] == 'SI-00451' and d['invoice_date'] == iso(0), d)
IR = d['id']
s, b, h = raw('GET', f'/receiving/inspection-reports/{IR}/export', tok=SA); ok('IAR form still exports', s == 200 and b[:2] == b'PK', s)
s, b, h = raw('GET', f'/reports/coa-rfi/{IR}/export?place=Supply%20Office', tok=SA); ok('COA request for inspection exports', s == 200 and b[:2] == b'PK', (s, b[:200]))
s, b, h = raw('GET', f'/reports/coa-rfi/{IR}/export?format=pdf', tok=SA); ok('and as PDF', s == 200 and b[:4] == b'%PDF', s)
s, d = call('GET', '/reports/coa-rfi/999999/export', tok=SA); ok('unknown IAR', s == 404, d)
cat = must(*call('POST', '/inventory/categories', {'name': 'ZZ QW IT Supplies ' + RUN, 'account_code': '10404990', 'account_title': 'Other Supplies and Materials Inventory'}, SA), 201)
ok('a category carries its account code', cat['account_code'] == '10404990' and cat['account_title'].startswith('Other'), cat)
s, d = call('PUT', f"/inventory/categories/{cat['id']}", {'name': cat['name'], 'account_code': 'abc'}, SA); ok('account codes are digits', s == 422, d)
s, d = call('PUT', f"/inventory/categories/{cat['id']}", {'name': cat['name']}, SA); ok('a rename keeps the account code', s == 200 and d['account_code'] == '10404990', d)
ton = must(*call('POST', '/inventory/items', {'name': 'ZZ QW Toner', 'category_id': cat['id'], 'unit_of_measure': 'pc', 'classification': 'consumable'}, SA), 201)
il = must(*call('GET', f'/receiving/inspection-reports/{IR}', tok=SA))['items'][0]['id']
must(*call('POST', f'/receiving/inspection-reports/{IR}/accept', {'lines': [{'iar_item_id': il, 'item_id': ton['id']}]}, SA))
sc = must(*call('POST', '/payments/tranches', {'type': 'purchase_order', 'id': po['id'], 'description': 'Full payment', 'amount': 14000}, SA), 201)
T = sc['tranches'][0]['id']
s, d = call('PUT', f'/payments/tranches/{T}/receipt', {'or_number': 'OR-1'}, SA); ok('no OR before the payment', s == 409, d)
must(*call('POST', f'/payments/tranches/{T}/for-payment', {}, SA))
s, d = call('POST', f'/payments/tranches/{T}/pay', {'payment_method': 'check', 'payment_reference': 'CHK-1', 'or_date': iso(0)}, SA); ok('an OR date needs its number', s == 422, d)
s, d = call('POST', f'/payments/tranches/{T}/pay', {'payment_method': 'check', 'payment_reference': 'CHK-1'}, SA); ok('paid without the OR yet', s == 200 and d['tranches'][0]['or_number'] is None and d['tranches'][0]['can_record_receipt'], d)
s, d = call('PUT', f'/payments/tranches/{T}/receipt', {'or_number': 'OR-77810', 'or_date': iso(-1)}, SA); ok('the OR cannot predate the payment', s == 422, d)
s, d = call('PUT', f'/payments/tranches/{T}/receipt', {'or_number': ''}, SA); ok('the OR number is required', s == 422, d)
s, d = call('PUT', f'/payments/tranches/{T}/receipt', {'or_number': 'OR-77810', 'or_date': iso(0)}, SA); ok('OR recorded when it arrives', s == 200 and d['tranches'][0]['or_number'] == 'OR-77810', d)

print('--- voided PAR / ICS (TOR C 16.3-16.4, 17.3-17.4)')
holder = must(*call('POST', '/users', {'name': 'ZZ Holder ' + RUN, 'email': f'zz.h.{RUN}@test.local', 'password': 'Zz#Test2026', 'password_confirmation': 'Zz#Test2026', 'role_id': 15, 'department_id': 1}, SA), 201)['user']['id']
other = must(*call('POST', '/users', {'name': 'ZZ Other ' + RUN, 'email': f'zz.o.{RUN}@test.local', 'password': 'Zz#Test2026', 'password_confirmation': 'Zz#Test2026', 'role_id': 15, 'department_id': 1}, SA), 201)['user']['id']
lap = must(*call('POST', '/inventory/items', {'name': 'ZZ QW Laptop', 'category_id': cat['id'], 'unit_of_measure': 'unit', 'classification': 'ppe',
                                             'stock_entries': [{'quantity': 5, 'unit_cost': 65000, 'received_date': iso(-30)}]}, SA), 201)
lot = must(*call('GET', f"/inventory/items/{lap['id']}", tok=SA))['stocks'][0]['id']
reg = must(*call('POST', '/properties', {'item_id': lap['id'], 'stock_id': lot, 'assigned_to': holder, 'units': [{}, {}]}, SA), 201)
PAR = reg['accountability_number']; A1, A2 = [x['id'] for x in reg['properties']]
voidit = lambda n, why='Issued to the wrong person': call('POST', '/properties/void-document', {'document_number': n, 'reason': why}, SA)
s, d = voidit(PAR, 'x'); ok('a reason is required', s == 422, d)
s, d = voidit('PAR-1999-01-0001'); ok('unknown number', s == 422, d)
s, d = voidit(PAR.lower()); ok('PAR voided', s == 200 and d['document_type'] == 'PAR' and d['assets'] == 2, d)
a = must(*call('GET', f'/properties/{A1}', tok=SA))
ok('its assets are back with the property office', a['holder'] is None and a['status'] == 'available' and a['accountability_number'] is None, a)
s, d = voidit(PAR); ok('voiding twice is refused', s == 409, d)
v = must(*call('GET', '/properties/voided-documents?search=' + urllib.parse.quote(PAR), tok=SA))
ok('the voided PAR is listed', len(v) == 1 and v[0]['asset_count'] == 2 and v[0]['total_amount'] == 130000 and v[0]['holder_id'] == holder, v)
h = must(*call('GET', f'/properties/{A1}/transfers', tok=SA))
ok('the asset history shows the void', h[0]['transfer_type'] == 'void' and PAR in h[0]['reason'], h[0])
s, d = call('POST', f'/properties/{A1}/issue', {'to_user': other, 'reason': 'Correct holder'}, SA)
ok('re-issued under a new PAR', s == 200 and d['property']['accountability_number'] not in (None, PAR), d)
NEW = d['property']['accountability_number']
s, d = call('POST', f'/properties/{A1}/transfer', {'to_user': holder, 'reason': 'Reassigned'}, SA); ok('then transferred', s == 200, d)
PTR = d['property']['accountability_number']
s, d = voidit(PTR); ok('a transfer is not voided (transfer back instead)', s == 409 and 'transfer' in json.dumps(d), d)
s, d = voidit(NEW); ok('a PAR whose assets moved on cannot be voided', s == 409, d)
ok('the number series moves on past the voided PAR', sql(f"select count(*) from property_transfers where reference_number = '{PAR}'") == '2')

print('--- job orders (TOR C 23.3)')
m = must(*call('POST', '/maintenance', {'property_id': A2, 'maintenance_type': 'corrective', 'description': 'Replace keyboard', 'scheduled_date': iso(2), 'interval_months': 6}, SA), 201)
ok('a job order number is given', (m['job_order_number'] or '').startswith(f'JO-{TODAY.year}-'), m)
s, b, h = raw('GET', f"/maintenance/{m['id']}/job-order/export", tok=SA); ok('job order exports', s == 200 and b[:2] == b'PK', s)
s, b, h = raw('GET', f"/maintenance/{m['id']}/job-order/export?format=pdf", tok=SA); ok('and as PDF', s == 200 and b[:4] == b'%PDF', s)
d = must(*call('POST', f"/maintenance/{m['id']}/complete", {'completed_date': iso(0), 'performed_by': 'ZZ Repairs', 'cost': 1500}, SA))
ok('the next scheduled job gets its own number', d['next']['job_order_number'] not in (None, m['job_order_number']), d['next'])
s, d = call('GET', '/maintenance?search=' + m['job_order_number'], tok=SA); ok('found by job order number', s == 200 and any(x['id'] == m['id'] for x in d['data']), d)

print('--- added reports')
def csv(path):
    s, b, h = raw('GET', path + ('&' if '?' in path else '?') + 'format=csv', tok=SA)
    return s, b.decode('utf-8', 'replace')
s, t = csv(f'/reports/registers/pr-monitoring/export?from={iso(-1)}&to={iso(0)}'); ok('PR monthly monitoring', s == 200 and 'PR No.' in t and 'Consulting' in t and po['po_number'] in t, t[:400])
s, t = csv(f'/reports/registers/pr-monitoring/export?from={iso(-1)}&to={iso(0)}&department_id=999999'); ok('by office', s == 200 and po['po_number'] not in t, t[:300])
sql(f"update purchase_requests set updated_at = now() - interval '40 day' where id = {DRAFT}")
s, t = csv(f'/reports/registers/disregarded-prs/export?from={iso(-1)}&to={iso(0)}'); ok('disregarded PRs: an untouched draft', s == 200 and 'Draft, never submitted' in t, t[:400])
s, t = csv(f'/reports/registers/disregarded-prs/export?idle_days=60'); ok('not when it is fresher than the days given', s == 200 and 'Draft, never submitted' not in t, t[:300])
s, d = call('GET', '/reports/registers/category-movements/export?format=csv', tok=SA); ok('receipts and issuances need a category', s == 422, d)
s, t = csv(f"/reports/registers/category-movements/export?category_id={cat['id']}&from={iso(-1)}&to={iso(0)}"); ok('receipts and issuances of a category', s == 200 and 'ZZ QW Toner' in t, t[:500])
s, t = csv(f"/reports/registers/category-issuances/export?category_id={cat['id']}&from={iso(-30)}&to={iso(0)}"); ok('monthly issuances of a category', s == 200 and 'RIS No.' in t, t[:300])
s, t = csv(f'/reports/registers/voided-documents/export?from={iso(-1)}&to={iso(0)}'); ok('voided PAR/ICS register', s == 200 and PAR in t, t[:400])
s, t = csv('/reports/master-lists/ngas-items/export'); ok('NGAS items by account', s == 200 and '10404990' in t and 'ZZ QW IT Supplies' in t, t[:500])
s, b, h = raw('GET', '/reports/master-lists/ngas-items/export?format=pdf', tok=SA); ok('NGAS items as PDF', s == 200 and b[:4] == b'%PDF', s)
o = must(*call('GET', '/reports/tor/options', tok=SA)); ok('report pickers list categories and deliveries', any(c['id'] == cat['id'] for c in o['categories']) and any(r['id'] == IR for r in o['inspection_reports']), list(o))

print(f'\n{fails} failed')
raise SystemExit(1 if fails else 0)
