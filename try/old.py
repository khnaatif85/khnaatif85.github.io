"""Opens the app on an older Android (no Bluetooth there): does it start, and how does the opening look?"""
import asyncio, re, subprocess, sys
import e2e_tools as T
async def battery():
    try:
        from bumble.transport import open_transport; from bms import Bms
        r = await open_transport('android-netsim:name=pack0'); b = Bms(); await b.start(r.source, r.sink); T.say('pretend battery is on the air'); return r, b
    except BaseException as e: T.say('no pretend radio for this Android:', type(e).__name__)
async def main():
    keep = await asyncio.wait_for(battery(), 20)
    T.say('Android', T.sh('getprop ro.build.version.release'), '| web view', re.sub(r'\s+', ' ', T.sh('dumpsys webviewupdate | grep -m2 -iE "Current WebView|versionName"')))
    T.say(T.adb('install', '-r', sys.argv[1], timeout=180)); T.sh('input keyevent KEYCODE_HOME'); await asyncio.sleep(2)
    f = T.film('opening', 14); await asyncio.sleep(1.5); T.say(re.sub(r'\s+', ' ', T.start())); T.film_end(f, 'opening'); await asyncio.sleep(3); T.shot('01-chooser')
    p = await T.Page().open(); T.say(await p.js('navigator.userAgent')); T.ok('screens work', await p.js("!$('pick').hidden&&!!$('dial3').firstChild"))
    await p.js("document.querySelector('#card1').click()"); await asyncio.sleep(1.5); T.shot('02-sport'); await p.js("$('conn').click()"); await asyncio.sleep(3); T.shot('03-permission')
    T.sh('input keyevent KEYCODE_BACK'); await asyncio.sleep(2); T.shot('04-question-closed'); T.ok('closing the question offers Allow again', await p.js("$('listfix').textContent==='Allow'"), await p.js("$('listmsg').textContent"))
    T.sh('settings put secure location_mode 0'); await p.js("$('listfix').click()"); await asyncio.sleep(3); T.say('tapped', T.tap_text('While using the app')); await asyncio.sleep(3); T.shot('05-after-allow'); T.say('message with Location off:', await p.js("$('listmsg').textContent"))
    T.sh('settings put secure location_mode 3; svc bluetooth enable'); await asyncio.sleep(4); p = await T.Page().open()
    await p.js("$('list').hidden||$('listx').click()"); await p.js("$('conn').click()"); await asyncio.sleep(3); T.say('tapped', T.tap_text('Allow', 'ALLOW')); await asyncio.sleep(5); p = await T.Page().open(); T.shot('06-search'); T.say('message with Location on:', await p.js("$('listmsg').textContent"), '| list:', await p.js("[...document.querySelectorAll('#listul .dev b')].map(b=>b.textContent).join(', ')"))
    if await p.js("!!document.querySelector('#listul .dev')"):
        b = keep[1]; await p.js("document.querySelector('#listul .dev').click()"); w = await p.until("live&&$('v').textContent==='51.9'&&S.dis!=null", 40); await asyncio.sleep(2); T.shot('06b-connected'); T.ok('Android 11 connects and reads', w is not None, f"{w} s, " + await p.js("[$('status').textContent,$('v').textContent+' V',$('i').textContent+' A'].join(', ')"))
        await p.js("$('tdis').click()"); await asyncio.sleep(.3); await p.js("$('tdis').click()"); w = await p.until("$('tdis').className==='sw off'"); T.ok('Android 11 switches discharging off', b.dis == 0 and w is not None, f'{w} s'); T.ok('messages arrive intact', not [x for x in b.log if x[0] == 'bad'], len(b.log)); await p.js("$('conn').click()"); await asyncio.sleep(1); await p.js("$('conn').click()"); await asyncio.sleep(2)
    if await p.js("!$('list').hidden"): T.sh('input keyevent KEYCODE_BACK'); await asyncio.sleep(1.5); T.ok('Back closes the list', await p.js("$('list').hidden"))
    await p.js("setLook('3',true)"); await asyncio.sleep(1); T.shot('07-vintage')
    T.sh('cmd uimode night yes'); await asyncio.sleep(2); T.stop(); f = T.film('opening-dark', 12); await asyncio.sleep(1.5); T.start(); T.film_end(f, 'opening-dark'); await asyncio.sleep(2); T.shot('08-dark')
    c = T.sh('logcat -d -b crash | tail -25'); T.ok('no crash', T.PKG not in c, c[-700:] if T.PKG in c else '')
try: asyncio.run(asyncio.wait_for(main(), 400))
except BaseException as e:
    import traceback; T.say('STOPPED', traceback.format_exc()[-1500:]); T.shot('99-stopped')
finally:
    log = T.sh('logcat -d', 60).splitlines()
    (T.OUT / 'logcat.txt').write_text('\n'.join(l for l in log if re.search('inower|AndroidRuntime|DEBUG|libc |BtGatt|BluetoothLeScanner|BluetoothAdapter|ActivityManager: (Process|Killing)|cr_|chromium', l, re.I))[-90000:])
    (T.OUT / 'crash.txt').write_text(T.sh('logcat -d -b crash', 60)[-20000:])
