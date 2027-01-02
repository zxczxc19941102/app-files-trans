'use strict';
const $ = (id) => document.getElementById(id);
let files = [],
  loading = false,
  active = false,
  tasks = [],
  selected = new Set(),
  noticeTimer;
const labels = {
  waiting: '等待',
  uploading: '上传中',
  verifying: '校验中',
  done: '已完成',
  cancelled: '已取消',
  failed: '失败',
  paused: '已暂停',
  'needs-file': '请选择原文件继续',
  'cancel-pending': '等待取消确认',
};
let authorizationRevision = null,
  authorizationDisconnected = false,
  healthPending = false,
  devicesPending = false;
let revision = null,
  lastFull = 0,
  workers = 0,
  extraLane = false,
  peerName = '手机';
function bytes(value) {
  if (value < 0) return '大小未知';
  if (value < 1024) return `${value} B`;
  const units = ['KB', 'MB', 'GB', 'TB'];
  let n = value / 1024,
    i = 0;
  while (n >= 1024 && i < 3) {
    n /= 1024;
    i++;
  }
  return `${n.toFixed(1)} ${units[i]}`;
}
function notify(message, error = false) {
  const box = $('message');
  box.textContent = message;
  box.classList.toggle('error', error);
  box.hidden = false;
  clearTimeout(noticeTimer);
  noticeTimer = setTimeout(() => (box.hidden = true), error ? 9000 : 5000);
}
function connection(message, error = false) {
  if (authorizationDisconnected)
    (message = '手机访问授权已变更，当前网页会话已断开；请刷新后重新连接'), (error = true);
  $('connection').textContent = message;
  $('connection').classList.toggle('connection-error', error);
}
async function api(path, method = 'GET', data, timeout = 20000) {
  if (authorizationDisconnected && path !== '/api/health') throw new Error('授权已变更，请刷新网页重新连接');
  const controller = new AbortController(),
    timer = setTimeout(() => controller.abort(), timeout);
  try {
    const headers = method === 'POST' ? { 'Content-Type': 'application/json', 'X-Lan-Request': '1' } : {};
    if (authorizationRevision && path !== '/api/health')
      headers['X-Lan-Auth-Revision'] = authorizationRevision;
    const response = await fetch(path, {
      method,
      headers,
      body: data === undefined ? undefined : JSON.stringify(data),
      signal: controller.signal,
      cache: 'no-store',
    });
    let result;
    try {
      result = await response.json();
    } catch {
      throw new Error('手机返回了无效响应，请刷新后重试');
    }
    if (result.code === 'AUTH_CHANGED') {
      disconnectAuthorization();
      throw new Error('授权已变更，请刷新网页重新连接');
    }
    if (authorizationDisconnected && path !== '/api/health')
      throw new Error('授权已变更，请刷新网页重新连接');
    if (!response.ok || !result.success) {
      if (response.status === 401) $('transfer-panel').hidden = true;
      const error = new Error(result.message || `请求失败 HTTP ${response.status}`);
      error.code = result.code;
      error.status = response.status;
      throw error;
    }
    return result;
  } catch (error) {
    if (error.name === 'AbortError') throw new Error('请求超时，请检查手机服务与WiFi');
    if (error instanceof TypeError) throw new Error('无法连接手机：服务可能已停止或网络已断开');
    throw error;
  } finally {
    clearTimeout(timer);
  }
}
const dateFormat = new Intl.DateTimeFormat('zh-CN', {
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
});
const byName = new Intl.Collator('zh-CN');
let visibleAvailable = [];
function visibleFiles() {
  const key = $('search').value.toLocaleLowerCase(),
    sort = $('sort').value;
  return files
    .filter((f) => f.displayName.toLocaleLowerCase().includes(key))
    .sort((a, b) =>
      sort === 'name'
        ? byName.compare(a.displayName, b.displayName)
        : sort === 'size'
          ? b.size - a.size
          : b.addedTime - a.addedTime,
    );
}
function action(label, handler, danger = false) {
  const button = document.createElement('button');
  button.textContent = label;
  if (danger) button.className = 'danger';
  button.addEventListener('click', async () => {
    button.disabled = true;
    try {
      await handler();
    } catch (e) {
      notify(e.message, true);
    } finally {
      button.disabled = false;
    }
  });
  return button;
}
function render() {
  const visible = visibleFiles(),
    body = document.createDocumentFragment();
  visibleAvailable = visible.filter((f) => f.available);
  for (const file of visible) {
    const tr = document.createElement('tr'),
      name = document.createElement('td'),
      size = document.createElement('td'),
      ops = document.createElement('td');
    const line = document.createElement('label');
    line.className = 'file-name';
    const checkbox = document.createElement('input');
    checkbox.type = 'checkbox';
    checkbox.checked = selected.has(file.id);
    checkbox.disabled = !file.available;
    checkbox.setAttribute('aria-label', `选择 ${file.displayName}`);
    checkbox.addEventListener('change', () => {
      checkbox.checked ? selected.add(file.id) : selected.delete(file.id);
      updateSelected();
    });
    const title = document.createElement('span');
    title.textContent = file.displayName;
    title.title = file.displayName;
    line.append(checkbox);
    if (file.pairedTransfer) {
      const badge = document.createElement('span');
      badge.className = 'pair-tag';
      badge.textContent = '\u914d\u5bf9';
      badge.title = '仅限配对授权访问';
      line.append(badge);
    }
    line.append(title);
    name.append(line);
    const meta = document.createElement('div');
    meta.className = 'meta';
    meta.textContent = file.available
      ? `${dateFormat.format(file.addedTime)} · ${file.sourceType === 'SAF' ? '手机共享' : '接收文件'}`
      : '文件不可用，请在手机重新导入';
    if (!file.available) meta.classList.add('unavailable');
    name.append(meta);
    size.textContent = bytes(file.size);
    const controls = document.createElement('div');
    controls.className = 'row-actions';
    const download = action('下载', () => downloadFile(file));
    download.disabled = !file.available;
    controls.append(download);
    if (file.canModify) {
      controls.append(
        action('重命名', async () => {
          const value = await ask(
            '重命名接收文件',
            '只修改APP接收目录内的文件，不影响SAF原文件。',
            file.displayName,
          );
          if (value === null) return;
          if (!value.trim()) throw new Error('名称不能为空');
          await api(`/api/files/${file.id}/rename`, 'POST', { name: value });
          notify('重命名成功');
          await refresh();
        }),
      );
      controls.append(
        action(
          '删除',
          async () => {
            if ((await ask('永久删除接收文件？', `将删除“${file.displayName}”，此操作无法撤销。`)) === null)
              return;
            await api(`/api/files/${file.id}/delete`, 'POST', {});
            selected.delete(file.id);
            notify('接收文件已删除');
            await refresh();
          },
          true,
        ),
      );
    }
    controls.append(
      action('取消共享', async () => {
        if ((await ask('取消共享？', `只移除“${file.displayName}”的共享记录，不删除手机原文件。`)) === null)
          return;
        await api(`/api/files/${file.id}/unshare`, 'POST', {});
        selected.delete(file.id);
        notify('已取消共享，原文件保留');
        await refresh();
      }),
    );
    ops.append(controls);
    tr.append(name, size, ops);
    body.append(tr);
  }
  $('file-list').replaceChildren(body);
  $('empty').hidden = visible.length > 0;
  $('empty').textContent = files.length
    ? '没有匹配的共享文件'
    : '还没有共享文件。轻点手机上的 ＋，或选择本机文件上传。';
  $('file-count').textContent = `${files.length} 个共享文件`;
  updateSelected();
}
let deleting = false;
async function removeSelection(file) {
  const method = file.canModify ? 'delete' : 'unshare';
  for (let attempt = 0; ; attempt++) {
    try {
      return await api(`/api/files/${file.id}/${method}`, 'POST', {});
    } catch (error) {
      if (error.code !== 'FILE_BUSY' || attempt >= 20) throw error;
      await new Promise((resolve) => setTimeout(resolve, 250));
    }
  }
}
$('delete-selected').addEventListener('click', async () => {
  if (deleting || authorizationDisconnected) return;
  const batch = files.filter((file) => selected.has(file.id));
  if (!batch.length) return;
  const count = batch.filter((file) => file.canModify).length;
  const shown = new Set(visibleAvailable.map((f) => f.id));
  const hidden = batch.filter((file) => !shown.has(file.id)).length;
  const summary = [
    hidden ? `包含当前筛选外的 ${hidden} 项。` : '',
    count ? `永久删除 ${count} 个接收原件，无法撤销。已导出到 Download/文件传输助手 的副本保留。` : '',
    batch.length > count ? `${batch.length - count} 个手机共享文件只取消共享，手机原件保留。` : '',
  ].join('');
  if ((await ask(`确认处理所选 ${batch.length} 项？`, summary)) === null) return;
  deleting = true;
  updateSelected();
  let done = 0,
    failure = '';
  try {
    for (const file of batch) {
      try {
        await removeSelection(file);
        selected.delete(file.id);
        done++;
      } catch (e) {
        failure = e.message;
        if (authorizationDisconnected || e.status === 401 || !e.status) break;
      }
    }
  } finally {
    deleting = false;
    await refresh(true);
    updateSelected();
    notify(
      failure ? `已处理 ${done} 项，${batch.length - done} 项未完成：${failure}` : `已处理 ${done} 项`,
      !!failure,
    );
  }
});
function updateSelected() {
  const available = visibleAvailable;
  $('selected-count').textContent = selected.size;
  $('zip').disabled = selected.size === 0;
  $('delete-selected').disabled = deleting || !selected.size || authorizationDisconnected;
  $('select-all').checked = available.length > 0 && available.every((f) => selected.has(f.id));
  $('select-all').indeterminate = available.some((f) => selected.has(f.id)) && !$('select-all').checked;
}
let pendingRefresh = false;
function clearFiles() {
  revision = null;
  lastFull = 0;
  files = [];
  selected.clear();
  render();
}
async function refresh(user = false) {
  if (authorizationDisconnected) return;
  if (loading) {
    pendingRefresh ||= user;
    return;
  }
  loading = true;
  $('refresh').disabled = true;
  if (user) connection('正在刷新…');
  try {
    const full = user || revision === null || Date.now() - lastFull > 30000;
    const response = await api('/api/files' + (full ? '' : '?revision=' + revision));
    if (authorizationDisconnected) return;
    if (taskKey && !historyReady) await restoreTasks();
    if (authorizationDisconnected) return;
    $('transfer-panel').hidden = !tasks.length;
    revision = response.revision;
    if (full) lastFull = Date.now();
    if (!response.unchanged) {
      files = response.files;
      const valid = new Set(files.filter((f) => f.available).map((f) => f.id));
      selected = new Set([...selected].filter((id) => valid.has(id)));
      render();
    }
    connection(response.warning || '● 已连接 ' + peerName + ' · 每 3 秒同步');
    if (response.warning) notify(response.warning, true);
  } catch (error) {
    connection(error.message, true);
    if (user) notify(error.message, true);
    if (error.status === 401) {
      clearFiles();
      $('empty').textContent = '授权已失效，请点配对授权重新配对';
      connection('授权已失效，请点配对授权重新配对', true);
    }
  } finally {
    loading = false;
    $('refresh').disabled = false;
    if (pendingRefresh) {
      pendingRefresh = false;
      refresh(true);
    }
  }
}
function disconnectAuthorization() {
  if (authorizationDisconnected) return;
  authorizationDisconnected = true;
  $('transfer-panel').hidden = true;
  clearFiles();
  renderDevices([], false);
  for (const t of tasks) {
    if (['waiting', 'uploading', 'verifying'].includes(t.state)) {
      t.state = 'paused';
      t.speed = 0;
      t.error = '授权已变更，请刷新网页后再继续';
      abortChunks(t);
      updateTask(t);
    }
  }
  persist();
  $('choose').disabled = true;
  $('pair').disabled = true;
  connection('手机访问授权已变更，当前网页会话已断开；请刷新后重新连接', true);
  notify('手机访问授权已变更，当前网页会话已断开', true);
}
async function watchAuthorization() {
  if (authorizationDisconnected || healthPending) return;
  healthPending = true;
  try {
    const health = await api('/api/health');
    if (authorizationRevision === null) {
      authorizationRevision = health.authRevision;
      taskKey = TASK_KEY + ':' + health.installId;
    } else if (authorizationRevision !== health.authRevision) disconnectAuthorization();
  } catch (error) {
    if (!authorizationDisconnected) connection(error.message, true);
  } finally {
    healthPending = false;
  }
}
let lastDevices;
function renderDevices(devices, enabled = true) {
  const key = JSON.stringify([enabled, ...devices.map((d) => [d.deviceName, d.address])]);
  if (key === lastDevices) return;
  lastDevices = key;
  const list = $('devices-list'),
    empty = $('devices-empty');
  list.replaceChildren();
  $('device-count').textContent = enabled ? String(devices.length) : '0';
  empty.hidden = enabled && devices.length > 0;
  if (!enabled) {
    empty.textContent = '\u5c40\u57df\u7f51\u53d1\u73b0\u6682\u4e0d\u53ef\u7528';
    return;
  }
  empty.textContent = devices.length
    ? ''
    : '\u6682\u672a\u53d1\u73b0\u5176\u4ed6\u5df2\u542f\u7528\u672c\u5e94\u7528\u670d\u52a1\u7684\u8bbe\u5907，请检查 AP 隔离设置';
  for (const device of devices) {
    const item = document.createElement('li'),
      name = document.createElement('strong'),
      address = document.createElement('span');
    name.textContent = device.deviceName || 'Android\u8bbe\u5907';
    address.textContent = device.address || '';
    item.append(name, address);
    list.append(item);
  }
}
async function refreshDevices() {
  if (authorizationDisconnected || devicesPending) return;
  devicesPending = true;
  try {
    const result = await api('/api/devices', 'GET', undefined, 5000);
    if (!authorizationDisconnected) renderDevices(result.devices || [], result.enabled);
  } catch (error) {
    if (error.status === 401) renderDevices([], false);
  } finally {
    devicesPending = false;
  }
}
function ask(title, body, initial, options = {}) {
  return new Promise((resolve) => {
    const dialog = $('dialog');
    $('dialog-title').textContent = title;
    $('dialog-body').textContent = body;
    const input = $('dialog-input');
    input.hidden = initial === undefined;
    input.value = initial || '';
    input.inputMode = options.numeric ? 'numeric' : 'text';
    input.maxLength = options.maxLength ?? 200;
    if (options.numeric) input.pattern = '[0-9]{4}';
    else input.removeAttribute('pattern');
    input.required = Boolean(options.numeric);
    input.autocomplete = options.numeric ? 'one-time-code' : 'off';
    dialog.returnValue = 'cancel';
    dialog.addEventListener(
      'close',
      () => resolve(dialog.returnValue === 'confirm' ? (initial === undefined ? true : input.value) : null),
      { once: true },
    );
    dialog.showModal();
    if (initial !== undefined) {
      input.focus();
      input.select();
    }
  });
}
function nativeDownload(url) {
  const link = document.createElement('a');
  link.href = url;
  link.download = '';
  document.body.append(link);
  link.click();
  link.remove();
}
async function downloadFile(file) {
  const controller = new AbortController(),
    timer = setTimeout(() => controller.abort(), 15000);
  try {
    const response = await fetch(`/api/files/${file.id}/download`, {
      method: 'HEAD',
      signal: controller.signal,
    });
    if (!response.ok) {
      let text = '文件不可用，请刷新后重试';
      try {
        text = (await response.json()).message || text;
      } catch {}
      throw new Error(text);
    }
    if (authorizationDisconnected) throw new Error('授权已变更，请刷新网页重新连接');
    nativeDownload(`/api/files/${file.id}/download`);
    notify('已交给浏览器下载，请在浏览器下载列表查看完成或失败状态');
  } catch (e) {
    throw new Error(
      e.name === 'AbortError'
        ? '下载准备超时，请检查手机连接'
        : e instanceof TypeError
          ? '无法连接手机，服务可能已停止'
          : e.message,
    );
  } finally {
    clearTimeout(timer);
  }
}
$('zip').addEventListener('click', async () => {
  const button = $('zip');
  button.disabled = true;
  try {
    const response = await api('/api/files/zip', 'POST', { ids: [...selected], prepare: true });
    nativeDownload(response.url);
    notify('ZIP 已交给浏览器流式下载，请查看浏览器下载状态');
  } catch (e) {
    notify(e.message, true);
  } finally {
    updateSelected();
  }
});
$('refresh').addEventListener('click', () => refresh(true));
$('search').addEventListener('input', render);
$('sort').addEventListener('change', render);
$('select-all').addEventListener('change', () => {
  for (const f of visibleAvailable) $('select-all').checked ? selected.add(f.id) : selected.delete(f.id);
  render();
});
// Only metadata is persisted: browsers cannot silently reopen a File after refresh on LAN HTTP.
const TASK_KEY = 'lan-transfer-tasks-v2';
let taskKey,
  historyReady = false,
  saveQueued = false;
$('choose').disabled = true;
function persist() {
  if (!historyReady || saveQueued) return;
  saveQueued = true;
  queueMicrotask(saveTasks);
}
function saveTasks() {
  saveQueued = false;
  try {
    localStorage.setItem(
      taskKey,
      JSON.stringify(
        tasks.map(({ id, name, size, lastModified, fingerprint, loaded, state, error }) => ({
          id,
          name,
          size,
          lastModified,
          fingerprint,
          loaded,
          state,
          error,
        })),
      ),
    );
  } catch {
    notify('浏览器无法保存任务记录；刷新后需要重新选择文件', true);
  }
}
function taskView(t) {
  const li = document.createElement('li');
  li.className = 'upload-task';
  const line = document.createElement('div');
  line.className = 'task-title';
  const name = document.createElement('span');
  name.className = 'task-name';
  name.textContent = t.name;
  name.title = t.name;
  const pause = action('暂停', () => pauseTask(t)),
    retry = action('继续 / 重试', () => retryTask(t)),
    cancel = action('取消', () => cancelTask(t), true);
  line.append(name, pause, retry, cancel);
  const info = document.createElement('div');
  info.className = 'task-info';
  const progress = document.createElement('progress');
  progress.max = 100;
  li.append(line, info, progress);
  $('uploads').append(li);
  t.elements = { pause, retry, cancel, info, progress };
  updateTask(t);
}
function updateTask(t) {
  if (['done', 'cancelled'].includes(t.state)) t.file = null;
  if (!t.elements) return;
  const pct = t.size
    ? Math.min(100, Math.floor(((t.loaded || 0) / t.size) * 100))
    : t.state === 'done'
      ? 100
      : 0;
  const { pause, retry, cancel, info, progress } = t.elements;
  progress.value = t.state === 'done' ? 100 : pct;
  pause.disabled = !['waiting', 'uploading'].includes(t.state);
  retry.disabled = !['failed', 'paused', 'needs-file'].includes(t.state);
  cancel.disabled = ['done', 'cancelled'].includes(t.state);
  const eta = t.speed > 0 ? `${Math.ceil(Math.max(0, t.size - t.loaded) / t.speed)} 秒` : '—';
  info.textContent = `${bytes(t.size)} · ${pct}% · ${bytes(t.speed || 0)}/s · 剩余 ${eta} · ${labels[t.state] || t.state}${t.error ? '：' + t.error : ''}`;
  updateTotal();
}
let scheduledTotal = false;
function updateTotal() {
  if (scheduledTotal) return;
  scheduledTotal = true;
  requestAnimationFrame(() => {
    scheduledTotal = false;
    renderTotal();
  });
}
function renderTotal() {
  const total = tasks.reduce((n, t) => n + t.size, 0),
    loaded = tasks.reduce((n, t) => n + (t.loaded || 0), 0),
    done = tasks.filter((t) => t.state === 'done').length,
    speed = tasks.reduce((n, t) => n + (t.speed || 0), 0);
  $('total-progress').value = total ? (loaded / total) * 100 : tasks.length ? (done / tasks.length) * 100 : 0;
  $('total-label').textContent =
    `${bytes(loaded)} / ${bytes(total)} · 完成 ${done}/${tasks.length} · ${bytes(speed)}/s · 并发 ${workers + Number(extraLane)}/2`;
}
function uuid() {
  const b = new Uint8Array(16);
  crypto.getRandomValues(b);
  b[6] = (b[6] & 15) | 64;
  b[8] = (b[8] & 63) | 128;
  const h = [...b].map((n) => n.toString(16).padStart(2, '0')).join('');
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`;
}
// SHA-256 for small identity samples, not a full-file authenticity claim. Works on insecure LAN HTTP.
function sha256(input) {
  const k = [
    0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
    0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
    0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
    0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
    0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
    0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
    0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
    0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
  ];
  const h = [0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19];
  const data = new Uint8Array(Math.ceil((input.length + 9) / 64) * 64);
  data.set(input);
  data[input.length] = 128;
  const view = new DataView(data.buffer);
  view.setUint32(data.length - 4, input.length * 8);
  const w = new Int32Array(64),
    rr = (x, n) => (x >>> n) | (x << (32 - n));
  for (let base = 0; base < data.length; base += 64) {
    for (let i = 0; i < 16; i++) w[i] = view.getInt32(base + i * 4);
    for (let i = 16; i < 64; i++) {
      const a = w[i - 15],
        b = w[i - 2];
      w[i] =
        (w[i - 16] + (rr(a, 7) ^ rr(a, 18) ^ (a >>> 3)) + w[i - 7] + (rr(b, 17) ^ rr(b, 19) ^ (b >>> 10))) |
        0;
    }
    let [a, b, c, d, e, f, g, j] = h;
    for (let i = 0; i < 64; i++) {
      const t = (j + (rr(e, 6) ^ rr(e, 11) ^ rr(e, 25)) + ((e & f) ^ (~e & g)) + k[i] + w[i]) | 0,
        u = ((rr(a, 2) ^ rr(a, 13) ^ rr(a, 22)) + ((a & b) ^ (a & c) ^ (b & c))) | 0;
      j = g;
      g = f;
      f = e;
      e = (d + t) | 0;
      d = c;
      c = b;
      b = a;
      a = (t + u) | 0;
    }
    [a, b, c, d, e, f, g, j].forEach((n, i) => (h[i] = (h[i] + n) | 0));
  }
  return h.map((n) => (n >>> 0).toString(16).padStart(8, '0')).join('');
}
async function fingerprint(file) {
  const first = new Uint8Array(await file.slice(0, 65536).arrayBuffer()),
    last = new Uint8Array(await file.slice(Math.max(0, file.size - 65536)).arrayBuffer()),
    meta = new TextEncoder().encode(`${file.name}\n${file.size}\n${file.lastModified}`),
    sample = new Uint8Array(first.length + last.length + meta.length);
  sample.set(first);
  sample.set(last, first.length);
  sample.set(meta, first.length + last.length);
  return sha256(sample);
}
const BLOCK = 4 * 1024 * 1024;
function abortChunks(t) {
  t.requests?.forEach((xhr) => xhr.abort());
}
function chunk(t, offset, blob, ahead) {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    t.requests.add(xhr);
    let idle;
    const watchdog = () => {
      clearTimeout(idle);
      idle = setTimeout(() => {
        t.error = '30 秒无传输进展';
        xhr.abort();
      }, 30000);
    };
    const finish = (error, value) => {
      clearTimeout(idle);
      t.requests.delete(xhr);
      error ? reject(error) : resolve(value);
    };
    xhr.open('POST', `/api/transfers/${t.id}/chunk?offset=${offset}${ahead ? '&ahead=1' : ''}`);
    xhr.setRequestHeader('X-Lan-Request', '1');
    if (authorizationRevision) xhr.setRequestHeader('X-Lan-Auth-Revision', authorizationRevision);
    xhr.setRequestHeader('Content-Type', 'application/octet-stream');
    xhr.responseType = 'json';
    xhr.upload.onprogress = (e) => {
      t.sent[ahead ? 1 : 0] = e.loaded;
      t.speed = ((t.sent[0] + t.sent[1]) * 1000) / Math.max(50, performance.now() - t.batchStart);
      watchdog();
      updateTask(t);
    };
    xhr.onload = () => {
      const r = xhr.response;
      if (r?.code === 'AUTH_CHANGED') disconnectAuthorization();
      if (xhr.status === 200 && r?.success) finish(null, r.task);
      else {
        const e = new Error(r?.message || `HTTP ${xhr.status}`);
        e.status = xhr.status;
        e.code = r?.code;
        finish(e);
      }
    };
    xhr.onerror = () => finish(new Error('网络中断或手机服务已停止，可重试续传'));
    xhr.onabort = () => finish(new Error(t.error || '当前分块已中止'));
    watchdog();
    xhr.send(blob);
  });
}
async function sendBlocks(t, offset) {
  const split = Math.min(offset + BLOCK, t.size);
  const dual = workers === 1 && split < t.size;
  const end = dual ? Math.min(split + BLOCK, t.size) : split;
  t.batchStart = performance.now();
  t.sent = [0, 0];
  t.requests = new Set();
  if (dual) extraLane = true;
  try {
    const sends = [chunk(t, offset, t.file.slice(offset, split), false)];
    if (dual) sends.push(chunk(t, split, t.file.slice(split, end), true));
    const results = await Promise.all(sends);
    if (results[0].offset !== split || results.at(-1).offset !== end)
      throw new Error('手机确认位置异常，请重试续传');
    t.loaded = end;
    t.speed = ((end - offset) * 1000) / Math.max(1, performance.now() - t.batchStart);
  } catch (e) {
    abortChunks(t);
    throw e;
  } finally {
    if (dual) {
      extraLane = false;
      pump();
    }
  }
}
async function run(t) {
  t.state = 'uploading';
  t.error = '';
  updateTask(t);
  persist();
  try {
    let remote = (
      await api('/api/transfers', 'POST', {
        uploadId: t.id,
        name: t.name,
        size: t.size,
        fingerprint: t.fingerprint,
        deviceName: navigator.userAgentData?.platform || navigator.platform || '浏览器',
      })
    ).task;
    if (remote.state === 'CANCELLED') {
      t.state = 'cancelled';
      return;
    }
    if (remote.state === 'COMPLETED') {
      t.loaded = t.size;
      t.state = 'done';
      return;
    }
    t.loaded = remote.offset;
    while (t.loaded < t.size) {
      if (t.state !== 'uploading') return;
      const offset = t.loaded;
      await sendBlocks(t, offset);
      persist();
      updateTask(t);
    }
    if (t.state !== 'uploading') return;
    t.state = 'verifying';
    t.speed = 0;
    updateTask(t);
    persist();
    await api(`/api/transfers/${t.id}/complete`, 'POST', {}, 600000);
    t.loaded = t.size;
    t.state = 'done';
    t.file = null;
    t.error = '';
    notify(`${t.name} 已完整接收并通过服务端校验`);
    refresh(true);
  } catch (e) {
    if (!['paused', 'cancel-pending', 'cancelled'].includes(t.state)) {
      t.state = 'failed';
      t.error = e.message;
    }
    if (e.status === 401) notify('授权已失效，请重新配对', true);
  } finally {
    t.speed = 0;
    persist();
    updateTask(t);
  }
}
function pump() {
  while (!authorizationDisconnected && workers < 2 && !extraLane) {
    const t = tasks.find((t) => t.state === 'waiting' && t.file && !t.running);
    if (!t) break;
    workers++;
    active = true;
    t.running = true;
    t.localOnly = false;
    t.finished = run(t).finally(() => {
      t.running = false;
      workers--;
      active = workers > 0;
      updateTotal();
      pump();
    });
  }
  $('cancel-all').disabled = !tasks.some((t) => !['done', 'cancelled'].includes(t.state));
}
async function pauseTask(t) {
  if (!['waiting', 'uploading'].includes(t.state)) return;
  t.state = 'paused';
  t.speed = 0;
  abortChunks(t);
  persist();
  updateTask(t);
  try {
    const response = await settleAction(t, 'pause');
    if (response?.task) t.loaded = response.task.offset;
    updateTask(t);
    persist();
  } catch (e) {
    t.error = e.message;
    persist();
    updateTask(t);
  }
}
async function settleAction(t, action) {
  for (let i = 0; i < 8; i++) {
    try {
      return await api(`/api/transfers/${t.id}/${action}`, 'POST', {});
    } catch (e) {
      if (e.code === 'TASK_NOT_FOUND' && action === 'pause') return;
      if (e.code !== 'TASK_BUSY' || i === 7) throw e;
      await new Promise((r) => setTimeout(r, 250));
    }
  }
}
const cancellations = [];
let cancelling = 0;
function cancelTask(t) {
  if (t.cancelling || ['done', 'cancelled'].includes(t.state)) return;
  t.state = t.localOnly ? 'cancelled' : 'cancel-pending';
  abortChunks(t);
  t.speed = 0;
  persist();
  updateTask(t);
  if (t.localOnly) return;
  t.cancelling = true;
  cancellations.push(t);
  drainCancellations();
}
function drainCancellations() {
  while (cancelling < 2 && cancellations.length) {
    cancelling++;
    confirmCancel(cancellations.shift()).finally(() => {
      cancelling--;
      drainCancellations();
    });
  }
}
async function confirmCancel(t) {
  try {
    await t.finished;
    if (t.state !== 'cancel-pending') return;
    const result = await settleAction(t, 'cancel');
    if (!['COMPLETED', 'CANCELLED'].includes(result.task?.state)) throw new Error('等待手机确认');
    t.state = result.task.state === 'COMPLETED' ? 'done' : 'cancelled';
    t.error = '';
  } catch (e) {
    t.error = '取消尚未确认，重连后将继续取消：' + e.message;
  } finally {
    t.cancelling = false;
    persist();
    updateTask(t);
  }
}
function retryTask(t) {
  if (t.running) return;
  if (!t.file) {
    t.state = 'needs-file';
    notify('请重新选择同一个原文件，将核对名称、大小、时间和首尾内容指纹后续传');
    $('file-input').click();
    updateTask(t);
    return;
  }
  t.state = 'waiting';
  t.error = '';
  persist();
  updateTask(t);
  pump();
}
async function enqueue(list) {
  if (authorizationDisconnected || !historyReady) return;
  const batch = [...list];
  if (batch.length > 500 || tasks.length + batch.length > 1000) {
    notify('一次最多500项，任务中心最多1000项；可清除已结束记录后再添加', true);
    return;
  }
  $('choose').disabled = true;
  try {
    for (const file of batch) {
      const fp = await fingerprint(file);
      if (authorizationDisconnected) return;
      let t = tasks.find(
        (t) =>
          t.fingerprint === fp &&
          t.name === file.name &&
          t.size === file.size &&
          !['done', 'cancelled'].includes(t.state),
      );
      if (t) {
        if (t.running || t.state === 'cancel-pending') continue;
        t.file = file;
        t.state = 'waiting';
        t.error = '';
        updateTask(t);
      } else {
        t = {
          localOnly: true,
          id: uuid(),
          name: file.name,
          size: file.size,
          lastModified: file.lastModified,
          fingerprint: fp,
          file,
          state: 'waiting',
          loaded: 0,
          speed: 0,
          error: '',
        };
        tasks.push(t);
        taskView(t);
      }
    }
    $('transfer-panel').hidden = false;
    persist();
    pump();
  } catch (e) {
    notify('无法读取所选文件：' + e.message, true);
  } finally {
    $('choose').disabled = authorizationDisconnected;
    $('file-input').value = '';
  }
}
let reconciling = false;
async function reconcileTasks() {
  if (reconciling || authorizationDisconnected) return;
  reconciling = true;
  try {
    if (peerName === '手机') {
      const status = await api('/api/status');
      peerName = status.deviceName || '手机';
    }
    if (!tasks.some((t) => !t.running && !['done', 'cancelled'].includes(t.state))) return;
    const response = await api('/api/transfers');
    const remote = new Map(response.tasks.map((t) => [t.uploadId, t]));
    for (const t of tasks) {
      if (t.running) continue;
      if (t.state === 'cancel-pending') {
        cancelTask(t);
        continue;
      }
      const r = remote.get(t.id);
      if (r) {
        t.loaded = r.offset;
        if (r.state === 'COMPLETED') t.state = 'done';
        else if (r.state === 'CANCELLED') t.state = 'cancelled';
        else if (!t.file) t.state = 'needs-file';
      }
      updateTask(t);
    }
    persist();
  } catch (e) {
    connection(e.message, true);
  } finally {
    reconciling = false;
  }
}
$('cancel-all').addEventListener('click', () =>
  tasks.forEach((t) => {
    if (!['done', 'cancelled'].includes(t.state)) cancelTask(t);
  }),
);
$('retry-all').addEventListener('click', () =>
  tasks
    .filter((t) => ['failed', 'paused', 'needs-file'].includes(t.state))
    .forEach((t) => {
      if (t.file) retryTask(t);
    }),
);
$('clear-tasks').addEventListener('click', () => {
  tasks = tasks.filter((t) => !['done', 'cancelled'].includes(t.state));
  $('uploads').replaceChildren();
  tasks.forEach(taskView);
  $('transfer-panel').hidden = tasks.length === 0;
  persist();
  updateTotal();
});
$('pair').addEventListener('click', async () => {
  const token = await ask(
    '局域网配对授权',
    '在手机三点菜单 → 局域网访问授权，输入手机显示的4位数字配对码。HTTP未加密，仅在可信局域网使用。',
    '',
    { numeric: true, maxLength: 4 },
  );
  if (token === null) return;
  const code = token.trim();
  if (!/^[0-9]{4}$/.test(code)) {
    notify('请输入完整的4位数字配对码', true);
    return;
  }
  try {
    await api('/api/auth', 'POST', { token: code });
    notify('配对成功');
    await reconcileTasks();
    refresh(true);
  } catch (e) {
    notify(e.message, true);
  }
});
function choose() {
  if (!$('choose').disabled) $('file-input').click();
}
$('choose').addEventListener('click', choose);
$('drop').addEventListener('click', choose);
$('drop').addEventListener('keydown', (e) => {
  if (e.key === 'Enter' || e.key === ' ') {
    e.preventDefault();
    choose();
  }
});
$('file-input').addEventListener('change', (e) => enqueue(e.target.files));
for (const event of ['dragenter', 'dragover'])
  $('drop').addEventListener(event, (e) => {
    e.preventDefault();
    $('drop').classList.add('drag');
  });
for (const event of ['dragleave', 'drop'])
  $('drop').addEventListener(event, (e) => {
    e.preventDefault();
    $('drop').classList.remove('drag');
  });
$('drop').addEventListener('drop', (e) => {
  const entries = [...e.dataTransfer.items].filter((i) => i.kind === 'file');
  if (entries.some((i) => i.webkitGetAsEntry && i.webkitGetAsEntry()?.isDirectory)) {
    notify('请拖入文件，不支持直接拖入文件夹', true);
    return;
  }
  enqueue(e.dataTransfer.files);
});
window.addEventListener('dragover', (e) => e.preventDefault());
window.addEventListener('drop', (e) => e.preventDefault());
window.addEventListener('beforeunload', (e) => {
  persist();
  if (active) {
    e.preventDefault();
    e.returnValue = '';
  }
});
window.addEventListener('offline', () => {
  for (const t of tasks)
    if (t.state === 'uploading') {
      t.state = 'failed';
      t.error = '电脑已断网，可重试续传';
      abortChunks(t);
      updateTask(t);
    }
  persist();
  connection('电脑已离线，请检查网络', true);
});
window.addEventListener('online', () => {
  refresh(true);
  reconcileTasks();
});
async function restoreTasks() {
  try {
    const scoped = localStorage.getItem(taskKey);
    let saved = JSON.parse(scoped ?? localStorage.getItem(TASK_KEY) ?? '[]');
    if (!Array.isArray(saved) || saved.length > 1000) throw new Error('任务格式错误');
    // Legacy records lack an installation ID. Match them against this phone before display.
    if (scoped === null && saved.length) {
      const { tasks: remote } = await api('/api/transfers');
      const known = new Map(remote.map((t) => [t.uploadId, t.fingerprint]));
      saved = saved.filter((t) => known.get(t.id) === t.fingerprint);
    }
    tasks = saved
      .filter(
        (t) =>
          typeof t.name === 'string' &&
          Number.isSafeInteger(t.size) &&
          t.size >= 0 &&
          /^[0-9a-f-]{36}$/.test(t.id) &&
          typeof t.fingerprint === 'string',
      )
      .map((t) => ({
        ...t,
        file: null,
        speed: 0,
        state: ['done', 'cancelled', 'cancel-pending'].includes(t.state) ? t.state : 'needs-file',
      }));
    tasks.forEach(taskView);
    $('transfer-panel').hidden = !tasks.length;
  } catch (error) {
    if (error.status || authorizationDisconnected) throw error;
    notify('无法恢复任务缓存，请重新选择文件', true);
  }
  historyReady = true;
  $('choose').disabled = false;
}
watchAuthorization().then(() => {
  refresh();
  reconcileTasks();
  refreshDevices();
});
setInterval(() => {
  if (!document.hidden) {
    watchAuthorization();
    refreshDevices();
  }
}, 1000);
setInterval(() => {
  if (!document.hidden && !authorizationDisconnected) {
    refresh();
    reconcileTasks();
  }
}, 3000);
