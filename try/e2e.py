"""Opens the Inower app on a virtual Android phone, next to pretend batteries, and checks it from start to end."""
import asyncio, functools, hashlib, http.server, json, os, pathlib, re, shutil, subprocess, sys, threading, time, urllib.request
import websockets
from bumble.transport import open_transport
from bms import Bms

OUT = pathlib.Path('try-result'); OUT.mkdir(exist_ok=True)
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
    sh('rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml >/dev/null 2>&1'); return sh('cat /sdcard/u.xml')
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
            m = json.loads(await asyncio.wait_for(self.ws.recv(), 30))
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

async def main():
    say('Android', sh('getprop ro.build.version.release'), '| WebView', re.sub(r'.*?\(([^)]*)\).*', r'\1', sh('dumpsys webviewupdate | grep -m1 "Current WebView"')))
    radios, packs = [], []
    for k, (n, a, s) in enumerate((('DL-4052', 'F0:F1:F2:F3:40:52', True), ('INOWER 48V', 'F0:F1:F2:F3:48:00', True), ('boAt Airdopes', 'F0:F1:F2:F3:00:07', False))):
        r = await open_transport(f'android-netsim:name=pack{k}'); b = Bms(n, a, s); await b.start(r.source, r.sink); radios.append(r); packs.append(b)
    bms = packs[0]; say('pretend batteries are on the air')
    sh('svc bluetooth enable'); adb('install', '-r', sys.argv[1], timeout=180); say('installed', sh(f'dumpsys package {PKG} | grep -m1 versionName'))

    # 1 first start
    t = time.time(); start(); await asyncio.sleep(1.2); shot('01-opening'); p = await Page().open(); say('screens open after', round(time.time() - t, 1), 's |', await p.js('InowerBT.about()'))
    await asyncio.sleep(2.5); shot('02-chooser'); ok('asks which look', await p.js("!$('pick').hidden"))
    await p.js("document.querySelector('#card1').click()"); await asyncio.sleep(1); shot('03-sport')
    ok('fonts and logo are inside the app', await p.js("[...document.fonts].filter(f=>f.status==='loaded').length>=3&&[...document.images].filter(i=>i.naturalWidth).length>=1"))
    # 2 permission
    await p.js("$('conn').click()"); await asyncio.sleep(3); shot('04-permission'); ok('Android asks for permission', f'text="Allow"' in screen(), 'dialog on screen')
    say('tapped', tap_text("Don’t allow", "Don't allow")); await asyncio.sleep(2); shot('05-refused'); ok('refusing is explained', await p.js("!$('listfix').hidden&&$('listfix').textContent==='Allow'"), await p.js("$('listmsg').textContent"))
    await p.js("$('listfix').click()"); await asyncio.sleep(3); say('tapped', tap_text('Allow'))
    # 3 list
    w = await p.until("[...document.querySelectorAll('#listul .dev b')].map(b=>b.textContent).sort().join()==='DL-4052,INOWER 48V'", 20); shot('06-list')
    ok('the app shows its own list: both Daly batteries, not the earphones', w is not None, await p.js("[...document.querySelectorAll('#listul .dev')].map(b=>b.innerText.replace(/\\n/g,' | ')).join('  //  ')"))
    await p.js("$('listall').click()"); w = await p.until("[...document.querySelectorAll('#listul .dev b')].some(b=>b.textContent==='boAt Airdopes')", 10); ok('Show all also lists the others', w is not None)
    # 4 connect
    await p.js("[...document.querySelectorAll('#listul .dev')].find(b=>b.textContent.includes('DL-4052')).click()"); w = await p.until("live&&$('v').textContent==='51.9'&&S.dis!=null"); await asyncio.sleep(2); shot('07-connected')
    ok('connects and reads', w is not None, f"{w} s, " + await p.js("[$('status').textContent,$('v').textContent+' V',$('i').textContent+' A',$('st1').textContent,S.soc+'%',$('t').textContent].join(', ')"))
    ok('messages arrive intact', not [x for x in bms.log if x[0] == 'bad'], len(bms.log))
    # 5 switches
    async def off(): await p.js("$('tdis').click()"); await asyncio.sleep(.3); await p.js("$('tdis').click()")
    await off(); first = await p.js("$('tdis').className"); w = await p.until("$('tdis').className==='sw off'"); ok('discharging off, only after the BMS confirms', first == 'sw wait' and bms.dis == 0 and w is not None, f'{w} s'); await asyncio.sleep(.6); shot('08-off')
    await p.js("$('tdis').click()"); w = await p.until("$('tdis').className==='sw on'"); ok('discharging on again', bms.dis == 1 and w is not None, f'{w} s')
    bms.obey = False; await off(); await asyncio.sleep(1); shot('09-waiting'); w = await p.until("$('swnote').classList.contains('bad')"); ok('a BMS that does not obey gives a warning', w is not None and await p.js("$('tdis').className") == 'sw on', await p.js("$('swnote').textContent")); bms.obey = True
    # 6 steady for a while
    n = len(bms.log); await asyncio.sleep(20); ok('stays connected and keeps reading', await p.js('live') and len(bms.log) - n > 60, f'{len(bms.log) - n} messages in 20 s'); ok('time estimate appears', 'Lasts about' in await p.js("$('tm1').textContent"), await p.js("$('tm1').textContent"))
    # 7 dark mode while connected
    sh('cmd uimode night yes'); await asyncio.sleep(2); shot('10-dark'); ok('dark mode follows at once and stays connected', await p.js("root.dataset.mode==='dark'&&live")); sh('cmd uimode night no'); await asyncio.sleep(1.5); ok('and back to light', await p.js("root.dataset.mode==='light'&&live"))
    # 8 home and back
    sh('input keyevent KEYCODE_HOME'); await asyncio.sleep(6); start(); await asyncio.sleep(1.5); ok('still connected after leaving and returning', await p.js('live'))
    # 9 battery goes away and comes back
    await bms.connection.disconnect(); w = await p.until('!live'); ok('a lost battery is shown, no old numbers', w is not None and await p.js("$('v').textContent") == '--', await p.js("$('status').textContent"))
    await p.js("$('conn').click()"); await p.until("[...document.querySelectorAll('#listul .dev')].some(b=>b.textContent.includes('DL-4052'))", 20); ok('the known battery is on top', 'used before' in await p.js("document.querySelector('#listul .dev').innerText"), await p.js("document.querySelector('#listul .dev').innerText.replace(/\\n/g,' | ')"))
    sh('input keyevent KEYCODE_BACK'); await asyncio.sleep(1.2); ok('Back closes the list, not the app', await p.js("$('list').hidden") and PKG in sh('dumpsys activity activities | grep -m1 topResumedActivity'))
    await p.js("$('conn').click()"); await p.until("[...document.querySelectorAll('#listul .dev')].some(b=>b.textContent.includes('INOWER 48V'))", 20); await p.js("[...document.querySelectorAll('#listul .dev')].find(b=>b.textContent.includes('INOWER 48V')).click()"); w = await p.until("live&&S.v!=null"); ok('connects to the other battery', w is not None, await p.js("$('status').textContent"))
    await p.js("$('conn').click()"); await asyncio.sleep(1.5); ok('Disconnect frees the battery', packs[1].connection is None)
    # 10 wrong device
    await p.js("$('conn').click()"); await p.js("$('listall').click()"); await p.until("[...document.querySelectorAll('#listul .dev b')].some(b=>b.textContent==='boAt Airdopes')", 20)
    packs[2].device.gatt_server.attributes.clear() if False else None
    await p.js("$('listx').click()")
    # 11 second look
    await p.js("document.querySelector('.lookseg [data-pick=\"3\"]').click()"); await p.js("$('conn').click()"); await asyncio.sleep(4); shot('11-list-vintage'); await p.js("[...document.querySelectorAll('#listul .dev')].find(b=>b.textContent.includes('DL-4052')).click()"); await p.until("live&&S.v!=null"); await asyncio.sleep(2.5); shot('12-vintage')
    await p.js("$('conn').click()"); await asyncio.sleep(1)
    # 12 Bluetooth switched off
    sh('svc bluetooth disable'); await asyncio.sleep(3); await p.js("$('conn').click()"); await asyncio.sleep(3); shot('13-bluetooth-off'); x = screen(); ok('offers to turn Bluetooth on', 'Bluetooth' in x and 'text="Allow"' in x); tap_text('Allow'); w = await p.until("[...document.querySelectorAll('#listul .dev')].some(b=>b.textContent.includes('DL-4052'))", 25); ok('after allowing, the list fills', w is not None); await p.js("$('listx').click()")
    # 13 no internet at all, then newer screens from the website
    sh('svc wifi disable; svc data disable'); stop(); t = time.time(); start(); p = await Page().open(); ok('opens without internet', await p.js("!!$('dial3').firstChild&&root.dataset.look==='3'"), f'{round(time.time() - t, 1)} s'); sh('svc wifi enable; svc data enable'); await asyncio.sleep(8)
    W = pathlib.Path('/tmp/website'); shutil.rmtree(W, ignore_errors=True); shutil.copytree('app/src/main/assets/site', W); j = json.loads((W / 'app.json').read_text()); h = (W / 'index.html').read_text().replace('Choose your battery', 'Choose your NEW battery'); (W / 'index.html').write_text(h); j['version'] += 1
    (W / 'app.json').write_text(json.dumps({**j, 'files': {**j['files'], 'index.html': '0' * 64}}))
    handler = functools.partial(http.server.SimpleHTTPRequestHandler, directory=str(W)); srv = http.server.ThreadingHTTPServer(('0.0.0.0', 8900), handler); threading.Thread(target=srv.serve_forever, daemon=True).start()
    stop(); start(); await asyncio.sleep(14); stop(); start(); p = await Page().open(); ok('a damaged update is refused', 'NEW' not in await p.js("$('listh').textContent"))
    (W / 'app.json').write_text(json.dumps({**j, 'files': {**j['files'], 'index.html': hashlib.sha256(h.encode()).hexdigest()}}))
    stop(); start(); await asyncio.sleep(14); p = await Page().open(); now = await p.js("$('listh').textContent"); stop(); start(); p = await Page().open(); ok('newer screens arrive by themselves and are used from the next start', 'NEW' not in now and 'NEW' in await p.js("$('listh').textContent"), await p.js('InowerBT.about()')); ok('settings are kept', await p.js("root.dataset.look") == '3')
    # 14 leaving with Back
    sh('input keyevent KEYCODE_BACK'); await asyncio.sleep(2); ok('Back leaves the app', PKG not in sh('dumpsys activity activities | grep -m1 topResumedActivity'))
    sh('input keyevent KEYCODE_HOME'); await asyncio.sleep(1); W_, H_ = map(int, re.findall(r'(\d+)x(\d+)', sh('wm size'))[-1]); sh(f'input swipe {W_ // 2} {H_ * 85 // 100} {W_ // 2} {H_ * 20 // 100} 300'); await asyncio.sleep(3); shot('14-app-list')
    crash = sh("logcat -d -b crash | tail -25"); ok('no crash', PKG not in crash, crash[-600:] if PKG in crash else '')

try: asyncio.run(asyncio.wait_for(main(), 900))
except BaseException as e:
    import traceback; say('STOPPED', type(e).__name__, e); say(traceback.format_exc()[-1500:]); shot('99-stopped')
finally:
    (OUT / 'logcat.txt').write_text('\n'.join(l for l in sh('logcat -d', 60).splitlines() if re.search('inower|AndroidRuntime|chromium|BtGatt|BluetoothLeScanner', l, re.I))[-60000:])
