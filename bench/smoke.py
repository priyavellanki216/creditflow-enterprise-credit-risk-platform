import run, os, json, secrets, time
os.environ.setdefault('PORT','8088')
user=dict(username='demo_'+secrets.token_hex(4),password=secrets.token_hex(18))
assert run.post('/auth/register',user)[0]==200
run.token=json.loads(run.post('/auth/login',user)[1])['token']
key=secrets.token_hex(16)
for _ in range(30):
    status, data=run.post('/api/loans', run.sample(0),key)
    if status==200: break
    time.sleep(2)
assert status==200, status
loan=json.loads(data)['id']
for _ in range(45):
    conn=run.local.conn
    conn.request('GET','/api/loans/'+loan,headers={'Authorization':'Bearer '+run.token})
    record=json.loads(conn.getresponse().read())
    if record['status']!='QUEUED':break
    time.sleep(1)
assert record['status']=='APPROVED' and len(record['decisions'])==1,record['status']
print('Approved with one decision')
