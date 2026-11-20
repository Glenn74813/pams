from pams_db import sql
import json, re, subprocess, tempfile, urllib.request, urllib.error, time, datetime
# COA Circular 2022-004 on semi-expendable property: low/high value, SPLV/SPHV ICS series, useful life and lapse,
# three-year renewal, a second issue only with a reason, the RRSP for every return, and the RLSDDSP and IIRUSP.
B=__import__('os').environ['PAMS_API']
def call(m, p, body=None, tok=None):
    h={'Content-Type':'application/json','Accept':'application/json'}
    if tok: h['Authorization']='Bearer '+tok
    r=urllib.request.Request(B+p, data=json.dumps(body).encode() if body is not None else None, headers=h, method=m)
    try:
        with urllib.request.urlopen(r) as x: return x.status, json.loads(x.read() or b'{}')
    except urllib.error.HTTPError as e: return e.code, json.loads(e.read() or b'{}')
def login(e,pw):
    for _ in range(3):
        s,d=call('POST','/auth/login',{'email':e,'password':pw})
        if s==200: return d['access_token']
        time.sleep(13)
    raise SystemExit((e,s,d))
fails=0
def ok(label, cond, extra=''):
    global fails
    if not cond: fails+=1
    print(('PASS ' if cond else 'FAIL ')+label, '' if cond else extra)
def fetch(path, tok):
    rq=urllib.request.Request(B+path, headers={'Authorization':'Bearer '+tok})
    try:
        with urllib.request.urlopen(rq) as x: return x.status, x.read()
    except urllib.error.HTTPError as e: return e.code, e.read()
def pdf_text(path, tok):
    s,b=fetch(path+('&' if '?' in path else '?')+'format=pdf', tok)
    if s!=200: return ''
    with tempfile.NamedTemporaryFile(suffix='.pdf') as f:
        f.write(b); f.flush()
        return ' '.join(subprocess.run(['pdftotext','-layout',f.name,'-'],capture_output=True,text=True).stdout.split())
SA=login('superadmin@inventory.com','admin123')
today=datetime.datetime.now(datetime.timezone(datetime.timedelta(hours=8))).date()
YM=today.strftime('%Y-%m')
_,cat=call('POST','/inventory/categories',{'name':'ZZ Semi-expendable'},SA); C=cat['id']
s,lo=call('POST','/inventory/items',{'name':'ZZ Desk fan','category_id':C,'unit_of_measure':'unit','classification':'semi_expendable','useful_life_years':2,
    'stock_entries':[{'quantity':6,'unit_cost':3000}]},SA)
ok('semi-expendable item keeps its useful life', s in (200,201) and (lo.get('item') or lo)['useful_life_years']==2, lo)
LO=(lo.get('item') or lo)['id']
s,hi=call('POST','/inventory/items',{'name':'ZZ Filing cabinet','category_id':C,'unit_of_measure':'unit','classification':'semi_expendable','useful_life_years':5,
    'stock_entries':[{'quantity':6,'unit_cost':12000}]},SA); HI=(hi.get('item') or hi)['id']
s,d=call('POST','/inventory/items',{'name':'ZZ Bad life','category_id':C,'unit_of_measure':'unit','classification':'semi_expendable','useful_life_years':80},SA)
ok('useful life over 50 years refused', s==422, d)
for email,rid in [('zz.req@test.local',4),('zz.appr@test.local',2)]:
    s,d=call('POST','/users',{'name':email.split('@')[0],'email':email,'password':'Zz#Test2026','password_confirmation':'Zz#Test2026','role_id':rid,'department_id':1},SA); assert s==201,d
REQ,APPR=[login(e,'Zz#Test2026') for e in ['zz.req@test.local','zz.appr@test.local']]

# ── issue: two ICS series, value class, lapse and renewal dates
s,r=call('POST','/requests',{'purpose':'Office equipment','items':[{'item_id':LO,'quantity':2},{'item_id':HI,'quantity':1}]},REQ); R1=r['id']
s,d=call('PUT',f'/requests/{R1}/approve',None,APPR); rv=d.get('data',{})
ok('low-valued items get an SPLV ICS', re.fullmatch(rf'SPLV-{YM}-\d{{4}}', rv.get('ics_low_number') or ''), rv)
ok('high-valued items get an SPHV ICS', re.fullmatch(rf'SPHV-{YM}-\d{{4}}', rv.get('ics_number') or ''), rv)
s,lines=call('GET','/semi-expendable?page=1',tok=SA)
L={l['item']['id']:l for l in lines['data']}
low,high=L.get(LO,{}),L.get(HI,{})
ok('low line: class, its own ICS and lapse at the end of the useful life', low.get('value_class')=='low' and low.get('ics_number')==rv.get('ics_low_number')
   and low.get('expires_on')==str(today.replace(year=today.year+2)), low)
ok('high line: no lapse, renewal due in three years', high.get('value_class')=='high' and high.get('expires_on') is None
   and high.get('renew_by')==str(today.replace(year=today.year+3)) and high.get('ics_number')==rv.get('ics_number'), high)
txt=pdf_text(f'/requests/{R1}/export-ics?series=low', SA)
ok('low-valued ICS lists only the fan, with its useful life', rv.get('ics_low_number','?') in txt and 'ZZ Desk fan' in txt and 'ZZ Filing cabinet' not in txt and '2 year' in txt, txt[:400])
txt=pdf_text(f'/requests/{R1}/export-ics?series=high', SA)
ok('high-valued ICS lists only the cabinet', rv.get('ics_number','?') in txt and 'ZZ Filing cabinet' in txt and 'ZZ Desk fan' not in txt, txt[:400])

# ── a second issue of the same item to the same holder needs a reason (§4.10)
s,r2=call('POST','/requests',{'purpose':'One more fan','items':[{'item_id':LO,'quantity':1}]},REQ); R2=r2['id']; line2=r2['items'][0]['id']
s,d=call('PUT',f'/requests/{R2}/approve',None,APPR); ok('second issue of a held item refused without a reason', s==422 and 'still holds' in json.dumps(d), d)
s,d=call('PUT',f'/requests/{R2}/approve-items',{'items':[{'id':line2,'status':'approved','justification':'Second fan for the records room'}]},APPR)
ok('second issue allowed with a justification', s==200, d)
n1=int(rv['ics_low_number'][-4:]); n2=int((d.get('data',{}).get('ics_low_number') or '0')[-4:])
ok('SPLV serial continues through the year', n2==n1+1, (rv.get('ics_low_number'), d.get('data',{}).get('ics_low_number')))
s,lines=call('GET','/semi-expendable?page=1',tok=SA)
second=[l for l in lines['data'] if l['request_id']==R2]
ok('justification kept on the ICS line', second and second[0]['justification']=='Second fan for the records room', second)

# ── return: an RRSP for every return; unserviceable goes on the IIRUSP
s,d=call('POST',f"/semi-expendable/{high['id']}/return",{'quantity':1,'restock':False,'remarks':'Broken drawer rails'},SA)
ret=(d.get('returns') or [{}])[0]
ok('return gets an RRSP numbered YYYY-MM-NNN', s==200 and re.fullmatch(rf'{YM}-\d{{3}}', ret.get('rrsp_number') or '') and ret.get('serviceable') is False
   and d['status']=='returned' and d['renew_by'] is None, d)
s,rl=call('GET','/semi-expendable/returns',tok=SA)
ok('return listed with its ICS and end-user', rl and rl[0]['ics_number']==high['ics_number'] and rl[0]['end_user'], rl[:1])
RET=ret.get('id')
s,b=fetch(f'/semi-expendable/returns/{RET}/export', SA); ok('RRSP Excel', s==200 and b[:2]==b'PK', s)
txt=pdf_text(f'/semi-expendable/returns/{RET}/export', SA)
ok('RRSP PDF follows Annex A.6', 'RECEIPT OF RETURNED SEMI-EXPENDABLE PROPERTY' in txt and ret.get('rrsp_number','?') in txt and high['ics_number'] in txt
   and 'Unserviceable' in txt, txt[:500])
txt=pdf_text(f'/reports/iirusp/export?date_from={today}&date_to={today}', SA)
ok('IIRUSP lists the unserviceable return', 'INVENTORY AND INSPECTION REPORT OF UNSERVICEABLE SEMI-EXPENDABLE PROPERTY' in txt and 'Filing' in txt
   and ret.get('rrsp_number','?') in txt and 'Impairment' in txt and 'Carrying' in txt, txt[600:1800])
s,d=call('GET',f'/reports/iirusp/export?date_from={today}&date_to={today - datetime.timedelta(days=1)}',tok=SA); ok('IIRUSP dates checked', s==422, d)

# ── renewal (§4.1)
s,d=call('POST',f"/semi-expendable/{low['id']}/renew",{},SA)
ok('renewal issues a new SPLV ICS and keeps the old number', s==200 and d['ics_number'].startswith('SPLV-') and d['ics_number']!=low['ics_number']
   and d['previous_ics_number']==low['ics_number'] and d['renew_by']==str(today.replace(year=today.year+3)), d)
s,d=call('POST',f"/semi-expendable/{high['id']}/renew",{},SA); ok('nothing to renew once returned', s==409, d)

# ── RLSDDSP (Annex A.9)
txt=pdf_text(f"/reports/rlsddsp/export?issue_id={low['id']}&status=lost&circumstances=Lost%20during%20the%20office%20transfer", SA)
ok('RLSDDSP for an ICS line, with ID and jurat', 'REPORT OF LOST, STOLEN, DAMAGED OR DESTROYED SEMI-EXPENDABLE PROPERTY' in txt and 'Government Issued ID' in txt
   and 'SUBSCRIBED AND SWORN' in txt and 'ICS No.' in txt and 'Lost during the office transfer' in txt, txt[:600])
s,d=call('GET','/reports/rlsddsp/export?status=lost&circumstances=x',tok=SA); ok('RLSDDSP needs an ICS line or asset', s==422, d)

# ── low-valued ICS lapses at the end of its useful life (§4.10)
sql(f"update semi_expendable_issues set expires_on = '{today - datetime.timedelta(days=1)}' where id = {low['id']}")
s,d=call('POST','/monitoring/alerts/run',{'job':'semi_expendable'},SA); ok('lapse job runs', s==200 and 'lapsed' in json.dumps(d), d)
s,lines=call('GET','/semi-expendable?page=1',tok=SA)
lapsed=[l for l in lines['data'] if l['id']==low['id']]
ok('lapsed line is expired with nothing outstanding', lapsed and lapsed[0]['status']=='expired' and lapsed[0]['outstanding']==0, lapsed)
s,d=call('POST',f"/semi-expendable/{low['id']}/return",{'quantity':1,'restock':True},SA); ok('nothing to return once lapsed', s==422, d)
s,r3=call('POST','/requests',{'purpose':'Fan again','items':[{'item_id':LO,'quantity':1}]},REQ)
held=[l for l in lines['data'] if l['item']['id']==LO and l['status'] in ('issued','partially_returned')]
s,d=call('PUT',f"/requests/{r3['id']}/approve",None,APPR)
ok('after the first ICS lapses, only the justified second fan still counts as held', (s==422) == bool(held), (s, held, d))
print('fails', fails)
