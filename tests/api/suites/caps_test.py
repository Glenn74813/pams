"""Quantity and amount caps: what a document draws from its source can never exceed what is left of it."""
import json, urllib.request, urllib.error, time, datetime
from pams_db import sql
TODAY = datetime.date.today()
B = __import__('os').environ['PAMS_API']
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
iso = lambda n=0: (TODAY + datetime.timedelta(days=n)).isoformat()
SA = login('superadmin@inventory.com', 'admin123')
ME = call('GET', '/auth/me', tok=SA)[1]
ME = (ME.get('user') or ME)['id']
def approved_pr(lines):
    d = must(*call('POST', '/purchase-requests', {'purpose': 'Caps test', 'priority': 'medium', 'items': lines}, SA), 201); pid = d['id']
    call('POST', f'/purchase-requests/{pid}/submit', tok=SA); call('POST', f'/purchase-requests/{pid}/approve-step', {}, SA)
    call('POST', f'/purchase-requests/{pid}/certify-funds', {}, SA)
    for _ in range(3): s, d = call('POST', f'/purchase-requests/{pid}/approve-step', {}, SA)
    assert d['status'] == 'approved', d; return d
def resolution(pr_id):
    r = must(*call('POST', '/bac/resolutions', {'title': 'Award', 'resolution_type': 'resolution_to_award', 'purchase_request_id': pr_id, 'content': 'Award.'}, SA), 201)
    call('POST', f"/bac/resolutions/{r['id']}/submit", tok=SA); must(*call('POST', f"/bac/resolutions/{r['id']}/approve", tok=SA)); return r['id']

# ── an RFQ award: 10 toner @ 3,500 and 20 ink @ 450 = ₱44,000, with its PO and contract
pr = approved_pr([{'general_description': 'Toner', 'unit': 'pc', 'quantity': 10, 'estimated_unit_cost': 4000, 'procurement_mode': 'Small Value Procurement'},
                  {'general_description': 'Ink', 'unit': 'bottle', 'quantity': 20, 'estimated_unit_cost': 500, 'procurement_mode': 'Small Value Procurement'}])
rfq = must(*call('POST', '/rfq', {'title': 'Toner and ink', 'documents_stage': 'offer', 'procurement_method': 'Small Value Procurement', 'purchase_request_id': pr['id'],
                                  'deadline': iso(10) + 'T10:00:00', 'delivery_lead_days': 7, 'items': [{'purchase_request_item_id': i['id']} for i in pr['items']]}, SA), 201)
must(*call('POST', f"/rfq/{rfq['id']}/issue", tok=SA)); TI, II = [i['id'] for i in rfq['items']]
for n, a, b in [('ZZ Alpha', 3500, 450), ('ZZ Beta', 3800, 480), ('ZZ Gamma', 3900, 490)]:
    must(*call('POST', f"/rfq/{rfq['id']}/quotations", {'supplier_name': n, 'items': [{'rfq_item_id': TI, 'unit_price': a}, {'rfq_item_id': II, 'unit_price': b}]}, SA), 201)
sql(f"update rfqs set deadline = now() - interval '1 hour' where id = {rfq['id']}")
d = must(*call('POST', f"/rfq/{rfq['id']}/close", tok=SA)); win = [q for q in d['quotations'] if q['supplier']['name'] == 'ZZ Alpha'][0]['id']
must(*call('POST', f"/rfq/{rfq['id']}/award", {'quotation_id': win, 'bac_resolution_id': resolution(pr['id'])}, SA))
must(*call('POST', f"/rfq/{rfq['id']}/noa", {}, SA)); must(*call('POST', f"/rfq/{rfq['id']}/ntp", {}, SA))
po = must(*call('POST', '/procurement/purchase-orders', {'source_type': 'rfq', 'source_id': rfq['id'], 'delivery_date': iso(0)}, SA), 201)
must(*call('POST', f"/procurement/purchase-orders/{po['id']}/send", tok=SA)); must(*call('POST', f"/procurement/purchase-orders/{po['id']}/confirm", tok=SA))
PL = {l['description']: l['id'] for l in po['items']}
c = must(*call('POST', '/contracts', {'source_type': 'rfq', 'source_id': rfq['id'], 'contract_type': 'Goods'}, SA), 201); C = c['id']
must(*call('PUT', f'/contracts/{C}', {'start_date': iso(0), 'end_date': iso(20), 'signed_date': iso(0)}, SA))
must(*call('POST', f'/contracts/{C}/securities', {'security_type': 'Performance Security', 'form': 'Bank Draft / Guarantee', 'amount': 2200, 'reference_number': 'BG-1', 'validity_date': iso(20)}, SA), 201)
must(*call('POST', f'/contracts/{C}/activate', tok=SA))

print('--- variation orders (RA 9184 IRR Annex E)')
def amend(change):
    s, d = call('POST', f'/contracts/{C}/amendments', {'title': f'Change {change}', 'amount_change': change}, SA)
    if s != 201: return s, d
    aid = [a for a in d['amendments'] if a['status'] == 'draft'][0]['id']
    return call('POST', f'/contracts/amendments/{aid}/approve', tok=SA)
s, d = amend(4400); ok('+10% approved', s == 200 and float(d['amount']) == 48400, d)
s, d = amend(-4400); ok('-10% approved (net back to the original)', s == 200 and float(d['amount']) == 44000, d)
s, d = amend(1000); ok('a deduction does not make room for more additions', s == 422 and 'Additive' in json.dumps(d), d)

print('--- payments only for accepted deliveries')
s, sc = call('POST', '/payments/tranches', {'type': 'contract', 'id': C, 'description': 'Upon first delivery', 'amount': 26500}, SA); assert s in (200, 201), sc
T1 = sc['tranches'][0]['id']
s, sc = call('POST', '/payments/tranches', {'type': 'contract', 'id': C, 'description': 'Upon completion', 'amount': 17500}, SA); assert s in (200, 201), sc
T2 = sc['tranches'][1]['id']
s, d = call('POST', '/payments/tranches', {'type': 'contract', 'id': C, 'description': 'Extra', 'amount': 1}, SA); ok('schedule capped at the contract price', s == 422, d)
s, d = call('POST', f'/payments/tranches/{T1}/for-payment', {}, SA); ok('no approval before any delivery is accepted', s == 422 and 'accepted' in json.dumps(d), d)
s, d = amend(-1000); ok('a lower price must still cover the payment schedule', s == 422 and 'scheduled' in json.dumps(d), d)
_, cat = call('POST', '/inventory/categories', {'name': 'ZZ Caps'}, SA)
ton = must(*call('POST', '/inventory/items', {'name': 'ZZ Toner', 'category_id': cat['id'], 'unit_of_measure': 'pc', 'classification': 'semi_expendable'}, SA), 201)
ink = must(*call('POST', '/inventory/items', {'name': 'ZZ Ink', 'category_id': cat['id'], 'unit_of_measure': 'bottle', 'classification': 'consumable'}, SA), 201)
ir = must(*call('POST', '/receiving/inspection-reports', {'purchase_order_id': po['id'], 'delivery_date': iso(0), 'inspection_date': iso(0),
     'items': [{'purchase_order_item_id': PL['Toner'], 'quantity_received': 5, 'quantity_accepted': 5}, {'purchase_order_item_id': PL['Ink'], 'quantity_received': 20, 'quantity_accepted': 20}]}, SA), 201)
lines = {l['description']: l['id'] for l in ir['items']}
must(*call('POST', f"/receiving/inspection-reports/{ir['id']}/accept", {'lines': [{'iar_item_id': lines['Toner'], 'item_id': ton['id']}, {'iar_item_id': lines['Ink'], 'item_id': ink['id']}]}, SA))
s, d = call('POST', f'/payments/tranches/{T1}/for-payment', {}, SA); ok('approved up to the ₱26,500 accepted', s == 200, d)
s, d = call('POST', f'/payments/tranches/{T2}/for-payment', {}, SA); ok('the rest waits for the rest of the delivery', s == 422 and '26,500' in json.dumps(d), d)

print('--- received lots are capped by their IAR')
item = must(*call('GET', f"/inventory/items/{ton['id']}", tok=SA))
lot = item['stocks'][0]
ok('lot remembers its IAR', lot['iar_id'] == ir['id'] and lot['quantity'] == 5, lot)
def put_lots(entries):
    return call('PUT', f"/inventory/items/{ton['id']}", {'name': item['name'], 'category_id': item['category_id'], 'unit_of_measure': item['unit_of_measure'],
                'classification': item['classification'], 'min_stock': item['min_stock'], 'stock_entries': entries}, SA)
base = {'id': lot['id'], 'quantity': 5, 'unit_cost': float(lot['unit_cost']), 'original_quantity': 5, 'received_date': lot['received_date']}
s, d = put_lots([{**base, 'quantity': 15}]); ok('received quantity cannot be raised on the item form', s == 422 and 'IAR' in json.dumps(d), d)
s, d = put_lots([{**base, 'unit_cost': 3000}]); ok('received cost cannot be changed on the item form', s == 422 and 'purchase order' in json.dumps(d), d)
s, d = put_lots([]); ok('a received lot with stock cannot be removed on the item form', s == 422, d)
s, d = put_lots([{**base, 'original_quantity': 4}]); ok('a stale form cannot overwrite the lot', s == 409 and 'changed' in json.dumps(d), d)
s, d = put_lots([base]); ok('saving the lot unchanged is fine', s == 200, d)

print('--- assets capped at the lot they come from')
reg = lambda n: call('POST', '/properties', {'item_id': ton['id'], 'stock_id': lot['id'], 'assigned_to': ME, 'assigned_date': iso(0), 'units': [{} for _ in range(n)]}, SA)
s, d = reg(6); ok('cannot register more units than the lot holds', s == 422 and '5 unit' in json.dumps(d), d)
s, d = reg(3); ok('register 3 of 5', s == 201, d)
s, d = reg(3); ok('only 2 left: 3 more refused', s == 422 and '2 unit' in json.dumps(d), d)
s, d = reg(2); ok('the last 2', s == 201, d)
s, d = reg(1); ok('lot used up', s == 422, d)
s, d = put_lots([{**base, 'quantity': 5, 'original_quantity': 5}]); ok('the old form cannot put the units back', s == 409, d)

print('--- stock transfers')
pen = must(*call('POST', '/inventory/items', {'name': 'ZZ Pen', 'category_id': cat['id'], 'unit_of_measure': 'pc', 'classification': 'consumable',
            'stock_entries': [{'quantity': 10, 'unit_cost': 10, 'location': 'Main'}]}, SA), 201)
plot = must(*call('GET', f"/inventory/items/{pen['id']}", tok=SA))['stocks'][0]['id']
s, d = call('POST', '/inventory/transfer-stock', {'stock_id': plot, 'to_location': 'Annex', 'quantity': 11}, SA); ok('transfer capped at the lot', s == 422, d)
s, d = call('POST', '/inventory/transfer-stock', {'stock_id': plot, 'to_location': 'Annex', 'quantity': 4}, SA); ok('transfer 4', s in (200, 201), d)
s, d = call('POST', '/inventory/transfer-stock', {'stock_id': 999999, 'to_location': 'Annex', 'quantity': 1}, SA); ok('unknown lot', s == 422, d)
ok('stock never goes below zero in the database', sql("select count(*) from stocks where quantity < 0") == '0')

print('--- replacing a terminated contract')
must(*call('POST', f'/contracts/{C}/terminate', {'remarks': 'Supplier default'}, SA))
c2 = must(*call('POST', '/contracts', {'source_type': 'rfq', 'source_id': rfq['id'], 'contract_type': 'Goods'}, SA), 201)
s, d = call('POST', '/payments/tranches', {'type': 'contract', 'id': c2['id'], 'description': 'Full', 'amount': 44000}, SA)
ok('what was released on the terminated contract counts against its replacement', s == 422 and 'terminated' in json.dumps(d), d)
s, d = call('POST', '/payments/tranches', {'type': 'contract', 'id': c2['id'], 'description': 'Balance', 'amount': 17500}, SA)
ok('the balance of the award can be scheduled', s in (200, 201) and float(d['unscheduled']) == 0, d)

print('--- bidding PO lines capped at their ABC')
pr2 = approved_pr([{'general_description': 'Laptop', 'unit': 'unit', 'quantity': 3, 'estimated_unit_cost': 60000, 'procurement_mode': 'Competitive Bidding'},
                   {'general_description': 'Monitor', 'unit': 'unit', 'quantity': 3, 'estimated_unit_cost': 10000, 'procurement_mode': 'Competitive Bidding'}])
b = must(*call('POST', '/bidding', {'title': 'Laptops', 'purchase_request_id': pr2['id'], 'items': [{'purchase_request_item_id': i['id']} for i in pr2['items']]}, SA), 201)
must(*call('POST', f"/bidding/{b['id']}/invitation", {'submission_deadline': iso(10) + 'T10:00:00'}, SA))
sql(f"update biddings set submission_deadline = now() - interval '1 hour', bid_opening_date = now() - interval '1 hour' where id = {b['id']}")
must(*call('POST', f"/bidding/{b['id']}/open-bids", tok=SA))
d = must(*call('POST', f"/bidding/{b['id']}/bidders", {'supplier_name': 'ZZ Tech', 'bid_security_form': 'bid_securing_declaration', 'bid_security_posted': True}, SA), 201)
bid = d['bidders'][0]['id']
for st in ['eligibility', 'technical']: must(*call('PUT', f'/bidding/bidders/{bid}', {'stage': st, 'result': 'passed'}, SA))
must(*call('POST', f"/bidding/{b['id']}/open-financial", tok=SA)); must(*call('PUT', f'/bidding/bidders/{bid}', {'bid_amount': 200000}, SA))
for st in ['financial', 'post_qualification']: must(*call('PUT', f'/bidding/bidders/{bid}', {'stage': st, 'result': 'passed'}, SA))
must(*call('POST', f"/bidding/{b['id']}/award", {'bidder_id': bid, 'bac_resolution_id': resolution(pr2['id'])}, SA))
must(*call('POST', f"/bidding/{b['id']}/noa", {}, SA))
src = [x for x in must(*call('GET', '/procurement/award-sources', tok=SA))['data'] if x['type'] == 'bidding'][0]
lap, mon = src['lines'][0]['source_item_id'], src['lines'][-1]['source_item_id']
s, d = call('POST', '/procurement/purchase-orders', {'source_type': 'bidding', 'source_id': b['id'], 'prices': [{'source_item_id': lap, 'unit_cost': 61000}, {'source_item_id': mon, 'unit_cost': 5666.67}]}, SA)
ok('a line cannot be priced above its ABC unit cost', s == 422 and 'ABC' in json.dumps(d), d)
s, d = call('POST', '/procurement/purchase-orders', {'source_type': 'bidding', 'source_id': b['id']}, SA)
ok('the prorated prices stay within the ABC', s == 201 and float(d['total_amount']) == 200000, d)
print('DONE fails=%d' % fails)
