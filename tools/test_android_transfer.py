"""Run against the running APK on a disposable Android emulator (Python 3, adb on PATH).

The app must have pairing disabled. Only test-created shares are modified. On Android
10+ the app's exported copies remain in the emulator's public Downloads directory.
"""
import argparse
import hashlib
import http.client
import io
import json
import re
import shlex
import subprocess
import time
import uuid
import zipfile
from urllib.parse import quote


def run(serial):
    if not __debug__:
        raise RuntimeError('Run without -O so all test assertions are enabled')
    if not re.fullmatch(r'emulator-\d+', serial):
        raise ValueError('Use a disposable emulator, e.g. emulator-5554')

    def adb(*args):
        return subprocess.check_output(['adb', '-s', serial, *args], timeout=30)

    sdk = int(adb('shell', 'getprop', 'ro.build.version.sdk'))
    port = int(adb('forward', 'tcp:0', 'tcp:12123'))

    def request(path, data=None, expected=200, byte_range=None):
        headers = {'Host': '127.0.0.1:12123', 'Connection': 'close'}
        if data is not None:
            headers['X-Lan-Request'] = '1'
            if isinstance(data, dict):
                headers['Content-Type'] = 'application/json'
                data = json.dumps(data, ensure_ascii=False).encode()
        if byte_range:
            headers['Range'] = byte_range
        conn = http.client.HTTPConnection('127.0.0.1', port, timeout=60)
        try:
            conn.request('GET' if data is None else 'POST', path, data, headers)
            response = conn.getresponse()
            body = response.read()
            if response.status == 409 and expected != 409 and json.loads(body)['code'] == 'FILE_BUSY':
                raise BlockingIOError(path)
            assert response.status == expected, (path, response.status, body[:300])
            if response.getheader('Content-Type', '').startswith('application/json'):
                return json.loads(body)
            return body
        finally:
            conn.close()

    def mutate(path, payload):
        # The last download byte can arrive before the server releases its read lease.
        for _ in range(20):
            try:
                return request(path, payload)
            except BlockingIOError:
                time.sleep(0.25)
        raise AssertionError(f'File still busy after 5s: {path}')

    try:
        status = request('/api/status')
        assert status['running'] and status['serviceState'] == 'RUNNING'
        assert '电脑互传'.encode() in request('/')
        assert request('/api/devices')['success']
        task_id = str(uuid.uuid4())
        name = '联调 ' + task_id[:8] + ' 😀.bin'
        empty = 'empty-' + task_id[:8] + '.txt'
        data = bytes(range(256)) * 4096 + b'end of file'
        digest = hashlib.sha256(data).hexdigest()
        path = '/api/transfers/' + task_id
        metadata = dict(uploadId=task_id, name=name, size=len(data), fingerprint=digest)
        assert request('/api/transfers', metadata, 201)['task']['offset'] == 0
        split = 1024 * 1024
        ack = request(path + '/chunk?offset=0', data[:split])['task']
        assert ack['offset'] == split and ack['inFlight'] == 0 and ack['speed'] == 0
        assert request(path + '/pause', {})['task']['state'] == 'PAUSED'
        assert request('/api/transfers', metadata, 201)['task']['offset'] == split
        assert request(path + '/chunk?offset=0', b'x', 409)['code'] == 'OFFSET_MISMATCH'
        assert request(path + f'/chunk?offset={split}', data[split:])['task']['offset'] == len(data)
        result = request(path + '/complete', {'sha256': digest})['task']
        assert result['state'] == 'COMPLETED' and result['sha256'] == digest
        zero = request('/api/upload?name=' + quote(empty), b'', 201)['file']
        assert zero['size'] == 0
        assert {task_id, zero['id']} <= {f['id'] for f in request('/api/files')['files']}
        file = '/api/files/' + task_id
        url = file + '/download'
        assert request(url) == data
        assert request(url, expected=206, byte_range='bytes=10-99') == data[10:100]
        assert request(url, expected=206, byte_range='bytes=-11') == data[-11:]
        request(url, expected=416, byte_range=f'bytes={len(data)}-')
        ticket = request('/api/files/zip', {'ids': [task_id, zero['id']], 'prepare': True})
        with zipfile.ZipFile(io.BytesIO(request(ticket['url']))) as archive:
            assert archive.testzip() is None
            assert archive.read(name) == data and archive.read(empty) == b''

        def exported():
            path = '/sdcard/Download/文件传输助手/' + name
            return adb('exec-out', 'cat ' + shlex.quote(path)) == data

        if sdk >= 29:
            for _ in range(20):
                if exported():
                    break
                time.sleep(0.5)
            else:
                raise AssertionError('Exported copy missing or different')
        renamed = task_id + '.bin'
        assert mutate(file + '/rename', {'name': renamed})['file']['displayName'] == renamed
        assert request(url) == data
        assert mutate(file + '/delete', {})['success']
        assert mutate('/api/files/' + zero['id'] + '/delete', {})['success']
        assert {task_id, zero['id']}.isdisjoint(f['id'] for f in request('/api/files')['files'])
        if sdk >= 29:
            assert exported(), 'Deleting a received file also deleted its exported copy'
        print(json.dumps(dict(serial=serial, api=sdk, status='passed', bytes=len(data),
                              sha256=digest, publicExport='passed' if sdk >= 29 else 'unsupported')))
    finally:
        adb('forward', '--remove', f'tcp:{port}')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('serial')
    run(parser.parse_args().serial)
