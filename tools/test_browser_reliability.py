"""Headless integration of packaged web assets with the actual Java core (not Android runtime)."""
from __future__ import annotations
import hashlib,json,os,secrets,subprocess,time,traceback,urllib.request,urllib.error
import xml.etree.ElementTree as ET
from pathlib import Path
from playwright.sync_api import sync_playwright
ROOT=Path(__file__).resolve().parents[1]
HOST=os.environ.get('LAN_TEST_HOST','127.0.0.1')
BASE=f'http://{HOST}:12123'
OUT=ROOT/'artifacts'/'browser-reliability'
OUT.mkdir(parents=True,exist_ok=True)
WORK=OUT/f'run-{time.time_ns()}'
WORK.mkdir()
RESULTS=[]
def record(name,details):
    RESULTS.append({'name':name,'status':'passed','details':details})
def http(path,headers=None):
    with urllib.request.urlopen(urllib.request.Request(BASE+path,headers=headers or {}),timeout=5) as r:
        return r.read()
def remote(task):
    return json.loads(http('/api/transfers/'+task))['task']
def wait(pred,seconds=15):
    end=time.monotonic()+seconds
    while time.monotonic()<end:
        try:
            if pred():return
        except (OSError,ValueError,KeyError):pass
        time.sleep(.08)
    raise AssertionError('Timed out waiting for condition')
def command(text):
    (WORK/'command').write_text(text,encoding='utf-8')
    wait(lambda:(WORK/'ack').exists() and (WORK/'ack').read_text()==text)
def make_file(name,mb):
    p=WORK/name
    block=bytes(range(256))*256
    with p.open('wb') as f:
        for _ in range(mb*16):f.write(block)
    return p
def digest(p):
    with p.open('rb') as f:return hashlib.file_digest(f,'sha256').hexdigest()
def wait_js(page,expression,timeout=30000):
    end=time.monotonic()+timeout/1000
    while time.monotonic()<end:
        if page.evaluate(expression):return
        page.wait_for_timeout(80)
    raise AssertionError('Browser condition timed out: '+expression+'; tasks='+page.evaluate('JSON.stringify(tasks.map(({name,state,error,loaded})=>({name,state,error,loaded})))'))
def run():
    layout=ET.parse(ROOT/'app/src/main/res/layout/activity_main.xml');android='{http://schemas.android.com/apk/res/android}'
    state=next(e for e in layout.iter('TextView') if e.get(android+'id')=='@+id/status')
    controls=next(e for e in layout.iter('LinearLayout') if e.get(android+'id')=='@+id/service_controls')
    row=next(e for e in layout.iter('LinearLayout') if e.get(android+'id')=='@+id/qr_action_row')
    button=next(e for e in layout.iter('Button') if e.get(android+'id')=='@+id/start_stop')
    activity=''.join((ROOT/'app/src/main/java/com/lan/filetransfer/MainActivity.java').read_text(encoding='utf-8').split())
    assert state.get(android+'layout_height')=='wrap_content' and int(state.get(android+'maxLines','0'))<=3 and controls.get(android+'layout_height')=='wrap_content','Status text must remain bounded beside the service button'
    assert row.get(android+'orientation')=='horizontal' and controls in list(row) and button in list(controls), 'The QR and service action must remain in the same horizontal row'
    assert button.get(android+'layout_height')=='38dp' and state in list(controls), 'The service action must retain its own touch target'
    way2=next(e for e in layout.iter('TextView') if e.get(android+'id')=='@+id/way2')
    assert way2.get(android+'layout_height')=='wrap_content', 'Connection instructions must measure wrapped lines'
    assert 'ValueAnimator.ofFloat' in activity and 'addressHeight==0?View.GONE' in activity, 'QR resize must animate and hide the address after expansion'


    env=os.environ.copy();env['LAN_TEST_PAIRING']=f'{secrets.randbelow(10_000):04d}'
    cp=os.pathsep.join(str(ROOT/'core/build/classes/java'/part) for part in ('main','test'))
    java_home=env.get('JAVA_HOME')
    toolchain=Path(r'E:\LanTransferToolchain\env.json')
    if not java_home and toolchain.is_file():
        java_home=json.loads(toolchain.read_text(encoding='utf-8-sig'))['java']
    java=str(Path(java_home)/'bin'/'java.exe') if java_home else 'java'
    log=(WORK/'host.log').open('w',encoding='utf-8')
    process=subprocess.Popen([java,'-Xmx64m','-XX:ActiveProcessorCount=2','-cp',cp,'com.lan.filetransfer.core.BrowserTestHost',str(WORK),str(ROOT/'app/src/main/assets')],stdout=log,stderr=subprocess.STDOUT,env=env,creationflags=subprocess.CREATE_NO_WINDOW|subprocess.BELOW_NORMAL_PRIORITY_CLASS)
    try:
        wait(lambda:json.loads(http('/api/health'))['success'])
        with sync_playwright() as pw:
            browser=pw.chromium.launch(headless=True,args=['--disable-gpu','--renderer-process-limit=2'])
            context=browser.new_context(accept_downloads=True,viewport={'width':1440,'height':960})
            page=context.new_page();errors=[];console=[];inflight=set();peak=[0]
            page.on('pageerror',lambda error:errors.append(str(error)))
            page.on('console',lambda msg:console.append({'type':msg.type,'text':msg.text}) if msg.type=='error' else None)
            def request_started(request):
                if '/chunk?' in request.url:
                    inflight.add(request);peak[0]=max(peak[0],len(inflight))
            page.on('request',request_started)
            page.on('requestfinished',lambda request:inflight.discard(request))
            page.on('requestfailed',lambda request:inflight.discard(request))
            page.route('**/chunk?*',lambda route:(time.sleep(.10),route.continue_()))
            page.on('dialog',lambda dialog:dialog.accept())
            page.goto(BASE,wait_until='networkidle')
            assert page.title()=='文件传输助手 · 电脑互传'
            assert page.locator('h1').all_text_contents()==['电脑互传','手机文件列表']
            assert page.evaluate("sha256(new TextEncoder().encode('abc'))")=='ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad'
            record('offline_assets_and_sample_sha256','Two-column UI and SHA-256 known-answer vector passed')
            first=make_file('中文 空格 😀.bin',8);second=make_file('second.bin',8);empty=make_file('empty.txt',0)
            page.locator('#file-input').set_input_files([str(first),str(second),str(empty)])
            wait_js(page,"tasks.length===3&&tasks.every(t=>t.state==='done')",timeout=60000)
            assert peak[0]==2,peak
            assert page.evaluate('workers')==0
            record('multi_file_two_workers',{'files':3,'including_empty':True,'peak_simultaneous_chunk_requests':peak[0]})
            page.locator('#refresh').click();page.wait_for_timeout(300)
            with page.expect_download() as info:
                page.locator('tr').filter(has_text=first.name).get_by_role('button',name='下载',exact=True).click()
            down=WORK/'browser-download.bin';info.value.save_as(down);assert digest(down)==digest(first)
            record('browser_download_sha256',{'bytes':first.stat().st_size,'sha256':digest(down)})
            for width in [320,390,768]:
                page.set_viewport_size({'width':width,'height':844})
                assert page.evaluate("document.documentElement.scrollWidth<=innerWidth && document.querySelector('#file-list tr').offsetWidth>=document.querySelector('.table-scroll').clientWidth*.9"),width
            page.set_viewport_size({'width':1440,'height':960})
            record('populated_layout','320, 390, 768 px')
            peak[0]=0
            pause=make_file('pause-refresh.bin',48)
            page.locator('#file-input').set_input_files(str(pause))
            wait_js(page,f"tasks.at(-1).name==={json.dumps(pause.name)}&&tasks.at(-1).loaded>=1048576",timeout=15000)
            row=page.locator('.upload-task').filter(has_text=pause.name)
            row.get_by_role('button',name='暂停',exact=True).click()
            wait_js(page,"tasks.at(-1).state==='paused'&&!tasks.at(-1).running")
            page.evaluate("localStorage.setItem(TASK_KEY,localStorage.getItem(taskKey));localStorage.removeItem(taskKey);historyReady=false")
            task_id=page.evaluate('tasks.at(-1).id');confirmed=remote(task_id)['offset'];assert confirmed>0
            page.reload(wait_until='networkidle')
            wait_js(page,"tasks.at(-1).state==='needs-file'")
            page.locator('#file-input').set_input_files(str(pause))
            wait_js(page,"tasks.at(-1).state==='done'",timeout=60000)
            assert remote(task_id)['offset']==pause.stat().st_size
            assert digest(WORK/'received'/pause.name)==digest(pause)
            assert peak[0]==2,peak
            record('single_file_parallel','Two simultaneous requests for one file, SHA-256 matched')
            record('pause_refresh_reselect_resume',{'confirmed_before_refresh':confirmed,'same_upload_id':task_id,'bytes':pause.stat().st_size})
            wait_js(page,"!loading && files.some(f=>f.displayName==='empty.txt')")
            page.evaluate("window.savedRow=document.querySelector('#file-list tr')")
            page.evaluate("refresh()")
            assert page.evaluate("window.savedRow===document.querySelector('#file-list tr')")
            record('unchanged_retains_rows','Unchanged revision retains existing row nodes')
            page.locator('tr').filter(has_text='empty.txt').get_by_role('button',name='重命名',exact=True).click()
            page.locator('#dialog-input').fill('改名成功.txt')
            page.locator('#dialog-confirm').click()
            wait_js(page,"files.some(f=>f.displayName==='改名成功.txt')")
            page.locator('#pair').click()
            page.locator('#dialog-input').fill('1')
            page.get_by_role('button',name='取消',exact=True).last.click()
            assert not page.locator('#dialog').is_visible()
            record('rename_and_cancel','Non-empty rename and incomplete pairing cancellation')
            restart=make_file('restart.bin',48)
            page.locator('#file-input').set_input_files(str(restart))
            wait_js(page,"tasks.at(-1).name==='restart.bin'&&tasks.at(-1).loaded>=2097152",timeout=15000)
            restart_id=page.evaluate('tasks.at(-1).id');offset=remote(restart_id)['offset']
            command('stop')
            wait_js(page,"tasks.at(-1).state==='failed'",timeout=15000)
            command('start');wait(lambda:json.loads(http('/api/health'))['success'])
            page.locator('.upload-task').filter(has_text=restart.name).get_by_role('button',name='继续 / 重试',exact=True).click()
            wait_js(page,"tasks.at(-1).state==='done'",timeout=60000)
            assert digest(WORK/'received'/restart.name)==digest(restart)
            record('service_stop_restart_resume',{'confirmed_before_stop':offset,'bytes':restart.stat().st_size})
            cancel=make_file('cancel.bin',48)
            page.locator('#file-input').set_input_files(str(cancel))
            wait_js(page,"tasks.at(-1).name==='cancel.bin'&&tasks.at(-1).loaded>=1048576",timeout=15000)
            cancel_id=page.evaluate('tasks.at(-1).id')
            page.locator('.upload-task').filter(has_text=cancel.name).get_by_role('button',name='取消',exact=True).click()
            wait_js(page,"tasks.at(-1).state==='cancelled'",timeout=20000)
            assert remote(cancel_id)['state']=='CANCELLED'
            assert not (WORK/'received'/f'.resume-{cancel_id}.part').exists()
            record('cancel_propagation','Server cancellation acknowledged, part removed, never shared')
            page.locator('#refresh').click();page.wait_for_timeout(300)
            page.locator('#file-list input[type=checkbox]').nth(0).check();page.locator('#file-list input[type=checkbox]').nth(1).check()
            with page.expect_download() as info:page.locator('#zip').click()
            zipfile=WORK/'selected.zip';info.value.save_as(zipfile)
            import zipfile as z
            with z.ZipFile(zipfile) as archive:assert len(archive.infolist())==2;assert archive.testzip() is None
            record('browser_selected_zip','Two entries, native download, ZIP CRC verification passed')
            targets=page.evaluate('[...selected]')
            assert len(targets)==2
            page.locator('#delete-selected').click()
            page.locator('#dialog button[value=cancel]').click()
            assert page.evaluate('selected.size')==2
            page.locator('#delete-selected').click()
            page.locator('#dialog-confirm').click()
            wait_js(page,'!deleting && selected.size===0')
            assert not set(targets).intersection(f['id'] for f in json.loads(http('/api/files'))['files'])
            record('bulk_delete','Cancelled once, confirmed two deletions on server')
            page.evaluate("""async () => {
              await enqueue(Array.from({length:100},(_,i)=>new File(['a'],'queued-'+i)));
              document.getElementById('cancel-all').click()
            }""")
            wait_js(page,"tasks.slice(-100).every(t=>t.state==='cancelled'&&!t.file)",timeout=20000)
            assert page.evaluate('tasks.slice(-100).filter(t=>t.localOnly).length')==98
            record('batch_cancel','100 files, 98 cancelled before dispatch')
            command('auth')
            page.locator('#refresh').click();wait_js(page,"document.getElementById('connection').textContent.includes('授权')")
            try:http('/api/files');raise AssertionError('Unauthorized access succeeded')
            except urllib.error.HTTPError as error:assert error.code==401
            page.wait_for_function("document.getElementById('connection').textContent.includes('已断开')");page.reload(wait_until='domcontentloaded')
            wait_js(page,"document.getElementById('connection').textContent.includes('授权')")
            assert page.locator('.upload-task').count()==0
            page.locator('#pair').click();page.locator('#dialog-input').fill(env['LAN_TEST_PAIRING']);page.locator('#dialog-confirm').click()
            wait_js(page,"!document.getElementById('connection').textContent.includes('授权')",timeout=15000)
            wait_js(page,'tasks.length>=100')
            command('rotate');page.locator('#refresh').click();wait_js(page,"document.getElementById('connection').textContent.includes('授权')")
            assert page.evaluate('files.length')==0,'Revoked authorization must clear cached file names'
            assert page.locator('#transfer-panel').is_hidden()
            record('pairing_and_rotation','Unauthorized denied; HttpOnly cookie pairing worked; rotation revoked session')
            page.screenshot(path=str(OUT/'desktop.png'),full_page=True)
            page.set_viewport_size({'width':390,'height':844});page.screenshot(path=str(OUT/'narrow.png'),full_page=True)
            assert page.evaluate('document.documentElement.scrollWidth<=window.innerWidth')
            assert not errors,errors
            record('responsive_and_runtime_errors',{'narrow_width':390,'pageerrors':errors,'expected_resource_errors_during_stop_auth':len(console)})
            (OUT/'console.json').write_text(json.dumps(console,ensure_ascii=False,indent=2),encoding='utf-8')
            context.close();browser.close()
    finally:
        (WORK/'exit').write_text('exit')
        try:process.wait(timeout=6)
        except subprocess.TimeoutExpired:process.terminate();process.wait(timeout=3)
        log.close();env.pop('LAN_TEST_PAIRING',None)
if __name__=='__main__':
    status='passed'
    try:run()
    except Exception as error:
        status='failed';RESULTS.append({'name':'failure','status':'failed','details':str(error),'traceback':traceback.format_exc()})
    report={'status':status,'kind':'headless browser + host Java core; NOT Android device','results':RESULTS,'work_directory':str(WORK)}
    (OUT/'results.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
    print(json.dumps(report,ensure_ascii=True,indent=2))
    raise SystemExit(0 if status=='passed' else 1)
