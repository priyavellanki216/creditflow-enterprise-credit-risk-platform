"""Run on a disposable, otherwise idle local CreditFlow instance."""
import csv, http.client, json, math, os, platform, secrets, subprocess, threading, time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

out = Path(os.environ.get("BENCH_OUT", Path(__file__).parent / "local"))
local = threading.local()
token = ''
def post(path, data, key=''):
    if not hasattr(local,'conn'):
        local.conn=http.client.HTTPConnection('127.0.0.1',int(os.getenv('PORT','8080')),timeout=30)
    headers={'Content-Type':'application/json'}
    if token: headers.update(Authorization='Bearer '+token)
    if key: headers['Idempotency-Key']=key
    local.conn.request('POST',path,json.dumps(data),headers)
    response=local.conn.getresponse()
    return response.status,response.read()

def sample(i):
    return dict(income=[8000,1800,5000,6400][i%4], liabilities=950, obligations=100,
                amount=24000,months=24,employment='SALARIED')

def submit(i):
    start=time.perf_counter()
    try:
        status,data=post('/api/loans',sample(i),prefix+str(i))
        loan=json.loads(data)['id'] if status==200 else ''
    except Exception:
        local.__dict__.clear()
        status,loan=0,''
    return i,status,loan,round((time.perf_counter()-start)*1000,4)

def sql(query):
    return subprocess.check_output(['psql','-XAt','-v','ON_ERROR_STOP=1','-d',os.getenv('PGDATABASE','credit'),'-c',query],text=True).strip()

def stats():
    s=subprocess.check_output(['redis-cli','info','stats'],text=True)
    return [int(x.split(':')[1]) for x in s.splitlines() if x.startswith(('keyspace_hits:', 'keyspace_misses:'))]

if __name__=='__main__':
    out.mkdir(parents=True,exist_ok=True)
    (out/'samples.json').write_text(json.dumps([sample(i) for i in range(4)],indent=2))
    c=dict(username='bench_'+secrets.token_hex(6),password=secrets.token_hex(18))
    assert post('/auth/register',c)[0]==200
    token=json.loads(post('/auth/login',c)[1])['token']
    for n in (1000,5000):
        prefix=secrets.token_hex(12)
        a,b=stats()
        start=time.perf_counter()
        with ThreadPoolExecutor(12) as pool: rows=list(pool.map(submit,range(n)))
        elapsed=time.perf_counter()-start
        with (out/f'{n}.csv').open('w') as f:
            w=csv.writer(f,lineterminator='\n');w.writerow(['index','http','loan','milliseconds']);w.writerows(rows)
        times=sorted(r[3] for r in rows if r[2])
        if not times: raise RuntimeError(rows[0])
        while time.perf_counter()-start<900:
            states=sql(f"select status,count(*) from loans where request_key like '{prefix}%' group by status")
            if 'QUEUED' not in states: break
            time.sleep(1)
        total=time.perf_counter()-start
        x,y=stats()
        decisions=int(sql(f"select count(*) from decisions d join events e on d.event=e.id join loans l on l.id=e.loan where l.request_key like '{prefix}%' and d.kind='AUTO'"))
        plan=sql(f"explain (analyze,buffers) select * from loans where id='{next(r[2] for r in rows if r[2])}'")
        report=dict(n=n,automatic_decisions=decisions,threads=12,platform=platform.platform(),visible_cpus=os.cpu_count(),
            seconds=elapsed,accepted_per_second=len(times)/elapsed,error_rate=1-len(times)/n,
            drain_inclusive_seconds=total,states=states,cache_hits=x-a,cache_misses=y-b,
            cache_hit_ratio=(x-a)/max(1,x+y-a-b),lookup=plan,
            ms={str(q):times[math.ceil(q*len(times)/100)-1] for q in (50,95,99)})
        (out/f'{n}.json').write_text(json.dumps(report,indent=2))
        print(report,flush=True)
        assert decisions==n and len({r[2] for r in rows})==n and len(times)==n and 'QUEUED' not in states and 'FAILED' not in states
