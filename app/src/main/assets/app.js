'use strict';
const $ = id => document.getElementById(id);
let files = [], loading = false, active = false, tasks = [], selected = new Set(), noticeTimer;
const labels = {waiting:'等待',uploading:'上传中',done:'已完成',cancelled:'已取消',failed:'失败'};
function bytes(value) { if (value < 0) return '大小未知'; if (value < 1024) return `${value} B`; const units=['KB','MB','GB','TB']; let n=value/1024,i=0; while(n>=1024&&i<3){n/=1024;i++;} return `${n.toFixed(1)} ${units[i]}`; }
function notify(message, error=false) { const box=$('message'); box.textContent=message; box.classList.toggle('error',error); box.hidden=false; clearTimeout(noticeTimer); noticeTimer=setTimeout(()=>box.hidden=true,error?9000:5000); }
function connection(message,error=false) { $('connection').textContent=message; $('connection').classList.toggle('connection-error',error); }
async function api(path, method='GET', data, timeout=20000) {
  const controller=new AbortController(), timer=setTimeout(()=>controller.abort(),timeout);
  try {
    const response=await fetch(path,{method,headers:method==='POST'?{'Content-Type':'application/json','X-Lan-Request':'1'}:{},body:data===undefined?undefined:JSON.stringify(data),signal:controller.signal,cache:'no-store'});
    let result; try{result=await response.json();}catch{throw new Error('手机返回了无效响应，请刷新后重试');}
    if(!response.ok||!result.success)throw new Error(result.message||`请求失败 HTTP ${response.status}`);
    return result;
  } catch(error) { if(error.name==='AbortError')throw new Error('请求超时，请检查手机服务与WiFi'); if(error instanceof TypeError)throw new Error('无法连接手机：服务可能已停止或网络已断开'); throw error; }
  finally { clearTimeout(timer); }
}
function visibleFiles() {
  const key=$('search').value.toLocaleLowerCase(), sort=$('sort').value;
  return files.filter(f=>f.displayName.toLocaleLowerCase().includes(key)).sort((a,b)=>sort==='name'?a.displayName.localeCompare(b.displayName,'zh-CN'):sort==='size'?b.size-a.size:b.addedTime-a.addedTime);
}
function action(label, handler, danger=false) {const button=document.createElement('button');button.textContent=label;if(danger)button.className='danger';button.addEventListener('click',async()=>{button.disabled=true;try{await handler();}catch(e){notify(e.message,true);}finally{button.disabled=false;}});return button;}
function render() {
  const visible=visibleFiles(), body=$('file-list');body.replaceChildren();
  for(const file of visible) {
    const tr=document.createElement('tr'), name=document.createElement('td'), size=document.createElement('td'), ops=document.createElement('td');
    const line=document.createElement('label');line.className='file-name';const checkbox=document.createElement('input');checkbox.type='checkbox';checkbox.checked=selected.has(file.id);checkbox.disabled=!file.available;checkbox.setAttribute('aria-label',`选择 ${file.displayName}`);checkbox.addEventListener('change',()=>{checkbox.checked?selected.add(file.id):selected.delete(file.id);updateSelected();});
    const title=document.createElement('span');title.textContent=file.displayName;title.title=file.displayName;line.append(checkbox,title);name.append(line);
    const meta=document.createElement('div');meta.className='meta';meta.textContent=file.available?`${new Date(file.addedTime).toLocaleString('zh-CN',{month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit'})} · ${file.sourceType==='SAF'?'手机共享':'接收文件'}`:'文件不可用，请在手机重新导入';if(!file.available)meta.classList.add('unavailable');name.append(meta);size.textContent=bytes(file.size);
    const controls=document.createElement('div');controls.className='row-actions';const download=action('下载',()=>downloadFile(file));download.disabled=!file.available;controls.append(download);
    if(file.canModify) {
      controls.append(action('重命名',async()=>{const value=await ask('重命名接收文件','只修改APP接收目录内的文件，不影响SAF原文件。',file.displayName);if(value===null)return;if(!value.trim())throw new Error('名称不能为空');await api(`/api/files/${file.id}/rename`,'POST',{name:value});notify('重命名成功');await refresh();}));
      controls.append(action('删除',async()=>{if(await ask('永久删除接收文件？',`将删除“${file.displayName}”，此操作无法撤销。`)===null)return;await api(`/api/files/${file.id}/delete`,'POST',{});selected.delete(file.id);notify('接收文件已删除');await refresh();},true));
    }
    controls.append(action('取消共享',async()=>{if(await ask('取消共享？',`只移除“${file.displayName}”的共享记录，不删除手机原文件。`)===null)return;await api(`/api/files/${file.id}/unshare`,'POST',{});selected.delete(file.id);notify('已取消共享，原文件保留');await refresh();}));
    ops.append(controls);tr.append(name,size,ops);body.append(tr);
  }
  $('empty').hidden=visible.length>0;$('empty').textContent=files.length?'没有匹配的共享文件':'手机共享列表为空，点击手机端“＋”导入，或从左侧上传。';$('file-count').textContent=`${files.length} 个共享文件`;updateSelected();
}
function updateSelected(){const available=visibleFiles().filter(f=>f.available);$('selected-count').textContent=selected.size;$('zip').disabled=selected.size===0;$('select-all').checked=available.length>0&&available.every(f=>selected.has(f.id));$('select-all').indeterminate=available.some(f=>selected.has(f.id))&&!$('select-all').checked;}
async function refresh(user=false){
  if(loading)return;loading=true;$('refresh').disabled=true;if(user)connection('正在刷新…');
  try{const response=await api('/api/files');files=response.files;const valid=new Set(files.filter(f=>f.available).map(f=>f.id));selected=new Set([...selected].filter(id=>valid.has(id)));render();connection(response.warning||'● 已连接手机 · 每 3 秒同步');if(response.warning)notify(response.warning,true);}
  catch(error){connection(error.message,true);if(user)notify(error.message,true);}
  finally{loading=false;$('refresh').disabled=false;}
}
function ask(title,body,initial) {
  return new Promise(resolve=>{const dialog=$('dialog');$('dialog-title').textContent=title;$('dialog-body').textContent=body;const input=$('dialog-input');input.hidden=initial===undefined;input.value=initial||'';dialog.returnValue='cancel';dialog.addEventListener('close',()=>resolve(dialog.returnValue==='confirm'?(initial===undefined?true:input.value):null),{once:true});dialog.showModal();if(initial!==undefined){input.focus();input.select();}});
}
function nativeDownload(url){const link=document.createElement('a');link.href=url;link.download='';document.body.append(link);link.click();link.remove();}
async function downloadFile(file){
  const controller=new AbortController(),timer=setTimeout(()=>controller.abort(),15000);
  try{const response=await fetch(`/api/files/${file.id}/download`,{method:'HEAD',signal:controller.signal});if(!response.ok){let text='文件不可用，请刷新后重试';try{text=(await response.json()).message||text;}catch{}throw new Error(text);}nativeDownload(`/api/files/${file.id}/download`);notify('已交给浏览器下载，请在浏览器下载列表查看完成或失败状态');}
  catch(e){throw new Error(e.name==='AbortError'?'下载准备超时，请检查手机连接':e instanceof TypeError?'无法连接手机，服务可能已停止':e.message);}
  finally{clearTimeout(timer);}
}
$('zip').addEventListener('click',async()=>{const button=$('zip');button.disabled=true;try{const response=await api('/api/files/zip','POST',{ids:[...selected],prepare:true});nativeDownload(response.url);notify('ZIP 已交给浏览器流式下载，请查看浏览器下载状态');}catch(e){notify(e.message,true);}finally{updateSelected();}});
$('refresh').addEventListener('click',()=>refresh(true));$('search').addEventListener('input',render);$('sort').addEventListener('change',render);
$('select-all').addEventListener('change',()=>{for(const f of visibleFiles().filter(f=>f.available))$('select-all').checked?selected.add(f.id):selected.delete(f.id);render();});
function taskView(task){
 const li=document.createElement('li');li.className='upload-task';const line=document.createElement('div');line.className='task-title';const name=document.createElement('span');name.className='task-name';name.textContent=task.file.name;name.title=task.file.name;const cancel=action('取消',()=>cancelTask(task),true);line.append(name,cancel);
 const info=document.createElement('div');info.className='task-info';const progress=document.createElement('progress');progress.max=100;progress.value=0;li.append(line,info,progress);$('uploads').append(li);task.elements={cancel,info,progress};updateTask(task);
}
function updateTask(task){const pct=task.file.size?Math.min(100,Math.floor(task.loaded/task.file.size*100)):task.state==='done'?100:0;const {cancel,info,progress}=task.elements;progress.value=task.state==='done'?100:pct;cancel.disabled=!['waiting','uploading'].includes(task.state);info.textContent=`${bytes(task.file.size)} · ${pct}% · ${bytes(task.speed||0)}/s · ${labels[task.state]}${task.error?`：${task.error}`:''}`;updateTotal();}
function updateTotal(){const total=tasks.reduce((n,t)=>n+t.file.size,0),loaded=tasks.reduce((n,t)=>n+t.loaded,0),done=tasks.filter(t=>t.state==='done').length,failed=tasks.filter(t=>t.state==='failed').length,cancelled=tasks.filter(t=>t.state==='cancelled').length;$('total-progress').value=total?loaded/total*100:tasks.length?done/tasks.length*100:0;$('total-label').textContent=`${bytes(loaded)} / ${bytes(total)} · 完成 ${done}/${tasks.length}${failed?` · 失败 ${failed}`:''}${cancelled?` · 取消 ${cancelled}`:''}`;}
function cancelTask(task){if(task.state==='waiting'){task.state='cancelled';updateTask(task);}else if(task.state==='uploading'&&task.xhr){task.state='cancelled';task.xhr.abort();}}
$('cancel-all').addEventListener('click',()=>tasks.forEach(cancelTask));
function upload(task){return new Promise(resolve=>{
 if(task.state==='cancelled'){resolve();return;}const xhr=new XMLHttpRequest();task.xhr=xhr;task.state='uploading';task.started=performance.now();let idle;const watchdog=()=>{clearTimeout(idle);idle=setTimeout(()=>{task.error='30 秒无进展，连接可能已中断';xhr.abort();},30000);};
 const finish=(state,error='')=>{clearTimeout(idle);task.state=state;task.error=error;if(state==='done')task.loaded=task.file.size;task.xhr=null;updateTask(task);resolve();};
 xhr.open('POST',`/api/upload?name=${encodeURIComponent(task.file.name)}`);xhr.setRequestHeader('Content-Type','application/octet-stream');xhr.setRequestHeader('X-Lan-Request','1');xhr.responseType='json';
 xhr.upload.onprogress=event=>{watchdog();task.loaded=event.loaded;task.speed=event.loaded/Math.max(.01,(performance.now()-task.started)/1000);updateTask(task);};
 xhr.onload=()=>{const result=xhr.response;if(xhr.status>=200&&xhr.status<300&&result&&result.success){finish('done');refresh();}else finish('failed',result&&result.message||`HTTP ${xhr.status}：上传未确认成功`);};
 xhr.onerror=()=>finish('failed','网络中断或手机服务已停止');xhr.onabort=()=>finish(task.error?'failed':'cancelled',task.error||'');xhr.ontimeout=()=>finish('failed','上传超时');watchdog();updateTask(task);xhr.send(task.file);
});}
async function enqueue(list){
 const batch=[...list];if(!batch.length)return;if(active){notify('当前队列正在上传，请等待完成后再添加文件',true);return;}
 if(batch.length>500){notify('一次最多选择500个文件，请分批上传',true);return;}
 active=true;$('choose').disabled=true;$('drop').classList.add('busy');$('transfer-panel').hidden=false;$('uploads').replaceChildren();tasks=batch.map(file=>({file,state:'waiting',loaded:0,speed:0,error:''}));tasks.forEach(taskView);$('cancel-all').disabled=false;
 try{for(const task of tasks)await upload(task);const failed=tasks.filter(t=>t.state==='failed').length;notify(`上传队列结束：${tasks.filter(t=>t.state==='done').length} 个成功，${failed} 个失败，${tasks.filter(t=>t.state==='cancelled').length} 个取消`,failed>0);await refresh();}
 finally{active=false;$('choose').disabled=false;$('drop').classList.remove('busy');$('cancel-all').disabled=true;$('file-input').value='';}
}
function choose(){if(!active)$('file-input').click();}
$('choose').addEventListener('click',choose);$('drop').addEventListener('click',choose);$('drop').addEventListener('keydown',e=>{if(e.key==='Enter'||e.key===' '){e.preventDefault();choose();}});$('file-input').addEventListener('change',e=>enqueue(e.target.files));
for(const event of ['dragenter','dragover'])$('drop').addEventListener(event,e=>{e.preventDefault();$('drop').classList.add('drag');});
for(const event of ['dragleave','drop'])$('drop').addEventListener(event,e=>{e.preventDefault();$('drop').classList.remove('drag');});
$('drop').addEventListener('drop',e=>{const entries=[...e.dataTransfer.items].filter(i=>i.kind==='file');if(entries.some(i=>i.webkitGetAsEntry&&i.webkitGetAsEntry()?.isDirectory)){notify('请拖入文件，不支持直接拖入文件夹',true);return;}enqueue(e.dataTransfer.files);});
window.addEventListener('dragover',e=>e.preventDefault());window.addEventListener('drop',e=>e.preventDefault());
window.addEventListener('beforeunload',e=>{if(active){e.preventDefault();e.returnValue='';}});
window.addEventListener('offline',()=>connection('网络已断开，请检查WiFi或热点',true));window.addEventListener('online',()=>refresh(true));
refresh();setInterval(()=>{if(!document.hidden)refresh();},3000);
