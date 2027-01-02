"""Repeatable emulator and real Java HTTP fixture measurements; no physical devices."""
import hashlib, http.client, json, os, re, statistics, subprocess, sys, tempfile, time, uuid
from pathlib import Path
from playwright.sync_api import sync_playwright

root = Path(__file__).resolve().parents[1]
out = root / 'artifacts/runtime/audit' / sys.argv[1]
out.mkdir(parents=True, exist_ok=True)
host = os.environ['LAN_TEST_HOST']
apk = root / 'app/build/outputs/apk/debug/app-debug.apk'
pkg = 'com.lan.filetransfer'
metrics = {'apk_bytes':apk.stat().st_size}
if 'host' in sys.argv and (out/'metrics.json').exists():
    metrics.update(json.loads((out/'metrics.json').read_text()))
def record(key, data):
    metrics[key]=data
    print(key,statistics.median(data) if isinstance(data,list) else data,flush=True)
    (out/'metrics.json').write_text(json.dumps(metrics,indent=2),encoding='utf8')

def adb(*args):
    return subprocess.check_output(['adb','-s','emulator-5554',*args],timeout=45)
def shell(s):
    return adb('shell',s).decode().strip()
def request(ip, port, path, body=None):
    c=http.client.HTTPConnection(ip,port,timeout=30)
    try:
        c.request('GET' if body is None else 'POST',path,body,{'X-Lan-Request':'1','Host':ip+':12123'})
        r=c.getresponse()
        b=r.read()
        assert r.status in (200,201), (r.status,b[:100])
        return b
    finally:c.close()
def elapsed(fn):
    t=time.perf_counter()
    fn()
    return (time.perf_counter()-t)*1000

def android():
    assert shell('getprop ro.build.version.sdk')=='35'
    assert b'Success' in adb('install','-r','--no-incremental',str(apk))
    times=[]
    for _ in range(5):
        launch=shell('am start -S -W -n '+pkg+'/.MainActivity')
        times.append(int(re.search(r'TotalTime: (\d+)',launch)[1]))
        time.sleep(2)
    record('cold_ms',times)
    time.sleep(6)
    (out/'phone.png').write_bytes(adb('exec-out','screencap','-p'))
    pid=shell('pidof '+pkg)
    def ticks():
        fields=shell('run-as '+pkg+' cat /proc/'+pid+'/stat').split(') ')[1].split()
        return int(fields[11])+int(fields[12])
    hz=int(shell('getconf CLK_TCK'))
    cpu=[]
    for _ in range(3):
        start=ticks()
        t=time.perf_counter()
        time.sleep(5)
        cpu.append(100*(ticks()-start)/hz/(time.perf_counter()-t))
    record('idle_core_pct',cpu)
    pss=[]
    for _ in range(5):
        s=shell('dumpsys meminfo '+pkg)
        pss.append(int(re.search(r'TOTAL PSS:\s*(\d+)',s)[1])/1024)
        time.sleep(.5)
    record('pss_mib',pss)
    port=int(adb('forward','tcp:0','tcp:12123'))
    try:
        for api in ['health','files','status']:
            def query(): request('127.0.0.1',port,'/api/'+api)
            query()
            record(api+'_ms',[elapsed(query) for _ in range(30)])
    finally:adb('forward','--remove','tcp:'+str(port))

def fixture():
    cp=os.pathsep.join(str(root/'core/build/classes/java'/p) for p in ('main','test'))
    with tempfile.TemporaryDirectory() as tmp:
        proc=subprocess.Popen(['java','-Xmx64m','-XX:ActiveProcessorCount=2','-cp',cp,'com.lan.filetransfer.core.BrowserTestHost',tmp,str(root/'app/src/main/assets')],stdout=subprocess.PIPE)
        try:
            assert proc.stdout.readline().strip()==b'READY'
            def api(path,data=None):return request(host,12123,'/api/'+path,data)
            with sync_playwright() as pw:
                browser=pw.chromium.launch(headless=True,args=['--disable-gpu','--renderer-process-limit=2'])
                page=browser.new_page(viewport={'width':1440,'height':900})
                def load():
                    page.goto('http://'+host+':12123/')
                    deadline=time.monotonic()+15
                    while not page.evaluate('revision!==null && !loading'):
                        assert time.monotonic()<deadline
                        page.wait_for_timeout(5)
                    return page.evaluate('performance.now()')
                load()
                page.screenshot(path=str(out/'empty.png'))
                for i in range(120):
                    api('upload?name=Project-%03d.pdf'%i,b'x'*4096)
                record('page120_ms',[load() for _ in range(7)])
                assert page.locator('#file-list tr').count()==120
                record('unchanged_ms',[page.evaluate('async()=>{const t=performance.now();await refresh();document.body.offsetHeight;return performance.now()-t}') for _ in range(15)])
                page.screenshot(path=str(out/'web.png'))
                page.set_viewport_size({'width':390,'height':844})
                page.screenshot(path=str(out/'mobile.png'))
                record('overflow_px',page.evaluate('document.documentElement.scrollWidth-innerWidth'))
                browser.close()
            block=bytes(range(256))*4096
            rate=[]
            for i in range(3):
                uid=str(uuid.uuid4())
                spec=dict(uploadId=uid,name=uid+'.bin',size=len(block)*32,fingerprint=uid)
                digest=hashlib.sha256()
                t=time.perf_counter()
                api('transfers',json.dumps(spec).encode())
                for k in range(32):
                    digest.update(block)
                    response=api('transfers/'+uid+'/chunk?offset='+str(k*len(block)),block)
                    assert json.loads(response)['task']['offset']==(k+1)*len(block)
                r=api('transfers/'+uid+'/complete',json.dumps(dict(sha256=digest.hexdigest())).encode())
                assert json.loads(r)['task']['state']=='COMPLETED'
                rate.append(32/(time.perf_counter()-t))
                assert hashlib.sha256(api('files/'+uid+'/download')).digest()==digest.digest()
            record('upload_mib_s',rate)
        finally:
            Path(tmp,'exit').touch()
            proc.wait(timeout=10)
if __name__=='__main__':
    if 'host' not in sys.argv:android()
    fixture()
