"""Opens the Inower app on a virtual Android phone, next to pretend batteries, and checks it from start to end."""
import asyncio, functools, hashlib, http.server, json, os, pathlib, re, shutil, subprocess, sys, threading, time, urllib.request
import websockets

OUT = pathlib.Path(os.environ.get('OUT', 'try-result')); OUT.mkdir(exist_ok=True)
PKG = 'com.inower.lfp'
lines = []
def say(*a):
    t = ' '.join(str(x) for x in a); print(t, flush=True); lines.append(t); (OUT / 'log.txt').write_text('\n'.join(lines) + '\n')
def ok(name, good, more=''): say(('ok   ' if good else 'FAIL ') + name + (f' -> {more}' if more != '' else ''))
def adb(*a, timeout=60):
    r = subprocess.run(['adb', *a], capture_output=True, text=True, timeout=timeout); return (r.stdout + r.stderr).strip()
def sh(c, timeout=60): return adb('shell', c, timeout=timeout)
def shot(n):
    with open(OUT / f'{n}.png', 'wb') as f: subprocess.run(['adb', 'exec-out', 'screencap', '-p'], stdout=f, timeout=60)
def screen():
    for _ in range(6): # the phone refuses while something on the screen is moving
        sh('rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml >/dev/null 2>&1'); x = sh('cat /sdcard/u.xml 2>/dev/null')
        if '<node' in x and ('WebView' not in x or x.count('<node') > 25): return x
        time.sleep(1)
    return x
def tap_near(text):
    """taps the thing whose text or description contains this (also inside the app's screens)"""
    for _ in range(4):
        for m in re.finditer(r'<node[^>]*>', screen()):
            n = m.group(0); t = ' '.join(re.findall(r'(?:text|content-desc)="([^"]*)"', n)); b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
            if text in t and b and 'clickable="true"' in n:
                q = list(map(int, b.groups())); sh(f'input tap {(q[0] + q[2]) // 2} {(q[1] + q[3]) // 2}'); return t.strip()[:60]
        time.sleep(1)
    return None
def film(name, seconds=12):
    return subprocess.Popen(['adb', 'shell', f'screenrecord --time-limit {seconds} --bit-rate 3000000 --size 540x1200 /sdcard/{name}.mp4'])
def film_end(f, name):
    try: f.wait(40)
    except Exception: f.kill()
    time.sleep(1); adb('pull', f'/sdcard/{name}.mp4', str(OUT / f'{name}.mp4'))
def web_box():
    """where the app's screens are on the glass: left, top, right, bottom"""
    m = re.search(r'class="android.webkit.WebView"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', screen())
    return list(map(int, m.groups())) if m else [0, 0, 0, 0]
def tap_text(*texts):
    x = screen()
    for t in texts:
        m = re.search(r'text="' + re.escape(t) + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
        if m:
            a, b, c, d = map(int, m.groups()); sh(f'input tap {(a + c) // 2} {(b + d) // 2}'); return t
    return None

class Page:
    """talks to the app's screens through the developer connection (test build only)"""
    async def open(self, tries=40):
        for _ in range(tries):
            pid = sh(f'pidof {PKG}').split()
            if pid:
                adb('forward', 'tcp:9333', f'localabstract:webview_devtools_remote_{pid[0]}')
                try:
                    p = [x for x in json.load(urllib.request.urlopen('http://127.0.0.1:9333/json', timeout=3)) if x['type'] == 'page']
                    if p:
                        self.ws = await websockets.connect(p[0]['webSocketDebuggerUrl'], max_size=None); self.n = 0
                        if await self.js('document.readyState') == 'complete': return self
                except Exception: pass
            await asyncio.sleep(1)
        raise RuntimeError('the screens did not open')
    async def js(self, e):
        self.n += 1; await self.ws.send(json.dumps({'id': self.n, 'method': 'Runtime.evaluate', 'params': {'expression': e, 'awaitPromise': True, 'returnByValue': True, 'userGesture': True}}))
        while True:
            m = json.loads(await asyncio.wait_for(self.ws.recv(), 60))
            if m.get('id') == self.n:
                r = m['result']
                if 'exceptionDetails' in r: raise RuntimeError(r['exceptionDetails'].get('exception', {}).get('description', 'error'))
                return r['result'].get('value')
    async def until(self, e, s=15):
        t = time.time()
        while time.time() - t < s:
            try:
                if await self.js(e): return round(time.time() - t, 1)
            except Exception as x: last = x
            await asyncio.sleep(.2)
        return None

def start(): return sh(f'am start -W -n {PKG}/.MainActivity')
def stop(): sh(f'am force-stop {PKG}')

