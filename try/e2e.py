"""Opens the Inower app on a virtual Android phone, next to pretend batteries, and checks it from start to end."""
import asyncio, functools, hashlib, http.server, json, pathlib, re, shutil, sys, threading, time
from bumble.transport import open_transport
from bms import Bms
from e2e_tools import *

async def main():
    say('Android', sh('getprop ro.build.version.release'), '| WebView', re.sub(r'.*?\(([^)]*)\).*', r'\1', sh('dumpsys webviewupdate | grep -m1 "Current WebView"')))
    radios, packs = [], []
    for k, conf in enumerate((('DL-4052', 'F0:F1:F2:F3:40:52', True, 'FFF0', ('FFF1', 'FFF2')), ('INOWER 48V', 'F0:F1:F2:F3:48:00', True, 'FFF0', ('FFF1', 'FFF2')), ('boAt Airdopes', 'F0:F1:F2:F3:00:07', False, 'FFE5', ('FFE9', 'FFE4')), ('JK-B2A24S', 'F0:F1:F2:F3:24:00', False, 'FFE0', ('FFE1', 'FFE2')))):
        r = await open_transport(f'android-netsim:name=pack{k}'); b = Bms(*conf); await b.start(r.source, r.sink); radios.append(r); packs.append(b)
    bms = packs[0]; say('pretend batteries are on the air')
    sh('svc bluetooth enable'); adb('install', '-r', sys.argv[1], timeout=180); say('installed', sh(f'dumpsys package {PKG} | grep -m1 versionName'))

    # 1 first start
    sh('am start -W -a android.settings.SETTINGS; input keyevent KEYCODE_HOME'); await asyncio.sleep(2); f = film('opening-first', 14); await asyncio.sleep(1.5)
    t = time.time(); say(re.sub(r'\s+', ' ', start())); shot('01-opening'); p = await Page().open(); say('screens open after', round(time.time() - t, 1), 's |', await p.js('InowerBT.about()'))
    await asyncio.sleep(2.5); shot('02-start'); film_end(f, 'opening-first'); ok('opens straight on the dial, with no choice and no theme name', await p.js("!!$('dial').firstChild&&!$('pick')&&!/sport|vintage|look|theme/i.test(document.body.innerText)"))
    one = "[document.documentElement.scrollHeight-innerHeight,Math.round(document.querySelector('.foot').getBoundingClientRect().bottom)-innerHeight].join()"; ok('everything on one page, nothing to scroll', await p.js(one) == '0,0', await p.js(one + "+' of '+innerWidth+'x'+innerHeight+', graph '+$('chart').clientHeight"))
    ok('fonts and logo are inside the app', await p.js("[...document.fonts].filter(f=>f.status==='loaded').length>=3&&[...document.images].filter(i=>i.naturalWidth).length>=1"))
    # 2 permission
    await p.js("$('conn').click()"); await asyncio.sleep(3); shot('04-permission'); ok('Android asks for permission', f'text="Allow"' in screen(), 'dialog on screen')
    say('tapped', tap_text("Don’t allow", "Don't allow")); await asyncio.sleep(2); shot('05-refused'); ok('refusing is explained', await p.js("!$('listfix').hidden&&$('listfix').textContent==='Allow'"), await p.js("$('listmsg').textContent"))
    await p.js("$('listdemo').click()"); w = await p.until("live&&S.v!=null&&S.dis!=null", 10); await asyncio.sleep(3); shot('05b-demo'); ok('demo battery works without any permission', w is not None, f"{w} s, " + await p.js("$('status').textContent+' '+$('v').textContent+' V, '+$('ver').textContent"))
    WATCH = "(async()=>{const L=[],t0=performance.now(),see=()=>{const x=$('tdis').className+(armed.dis?' armed':'')+(pend.dis?' pend':'')+' '+$('tdis').disabled+' '+live+' '+S.dis;if(!L.length||L.at(-1)[1]!==x)L.push([Math.round(performance.now()-t0),x])};const h=setInterval(see,20);see();$('tdis').click();see();await sleep(300);see();$('tdis').click();see();while($('tdis').className!=='sw off'&&performance.now()-t0<9000)await sleep(20);see();await sleep(600);const off=$('tdis').className==='sw off';$('tdis').click();see();while($('tdis').className!=='sw on'&&performance.now()-t0<15000)await sleep(20);see();clearInterval(h);return [off&&$('tdis').className==='sw on',JSON.stringify(L)]})()"
    for k in range(3):
        r = await p.js(WATCH); ok(f'switches work in the demo, round {k + 1}', r[0], r[1]); await asyncio.sleep(1)
    tap_at = lambda q, x, y: sh(f'input tap {round(q[0] + x)} {round(q[1] + y)}')
    where = "(()=>{const r=$('%s').getBoundingClientRect(),d=devicePixelRatio;return [(r.left+r.width/2)*d,(r.top+r.height/2)*d]})()"
    q = web_box(); xy = await p.js(where % 'tdis'); tap_at(q, *xy); await asyncio.sleep(.8); a = await p.js("$('tdis').className"); tap_at(q, *xy); w = await p.until("$('tdis').className==='sw off'", 8); ok('and with two real taps on the glass', a == 'sw arm' and w is not None, f'{a}, then off after {w} s'); ok('no real battery was touched', not any(b.log for b in packs))
    await p.js("$('conn').click()"); await asyncio.sleep(.5); await p.js("$('conn').click()"); await asyncio.sleep(3); say('tapped', tap_text('Allow'))
    # 3 list
    w = await p.until("[...document.querySelectorAll('#listul .dev b')].map(b=>b.textContent).sort().join()==='DL-4052,INOWER 48V,JK-B2A24S'", 20); shot('06-list')
    from PIL import Image
    im = Image.open(OUT / '06-list.png').convert('RGB'); ok('the bar on top is dimmed together with the page', im.getpixel((500, 20)) == im.getpixel((500, 150)), f'{im.getpixel((500, 20))} {im.getpixel((500, 150))}')
    ok('the app shows its own list: both Daly batteries and the JK, not the earphones', w is not None, await p.js("[...document.querySelectorAll('#listul .dev')].map(b=>b.innerText.replace(/\\n/g,' | ')).join('  //  ')"))
    await p.js("$('listall').click()"); w = await p.until("[...document.querySelectorAll('#listul .dev b')].some(b=>b.textContent==='boAt Airdopes')", 10); ok('Show all also lists the others', w is not None)
    # 4 connect
    await p.js("[...document.querySelectorAll('#listul .dev')].find(b=>b.textContent.includes('DL-4052')).click()"); w = await p.until("live&&$('v').textContent==='51.9'&&S.dis!=null"); await asyncio.sleep(2); shot('07-connected')
    ok('connects and reads', w is not None, f"{w} s, " + await p.js("[$('status').textContent,$('v').textContent+' V',$('i').textContent+' A',$('dial').querySelector('.sx').textContent,S.soc+'%',$('t').textContent].join(', ')"))
    ok('messages arrive intact', not [x for x in bms.log if x[0] == 'bad'], len(bms.log))
    # 5 switches
    async def off(): await p.js("$('tdis').click()"); await asyncio.sleep(.3); await p.js("$('tdis').click()")
    await off(); first = await p.js("$('tdis').className"); w = await p.until("$('tdis').className==='sw off'"); ok('discharging off, only after the BMS confirms', first == 'sw wait to0' and bms.dis == 0 and w is not None, f'{w} s'); await asyncio.sleep(.6); shot('08-off')
    await p.js("$('tdis').click()"); w = await p.until("$('tdis').className==='sw on'"); ok('discharging on again', bms.dis == 1 and w is not None, f'{w} s')
    bms.obey = False; await off(); await asyncio.sleep(1); shot('09-waiting'); w = await p.until("$('swnote').classList.contains('bad')"); ok('a BMS that does not obey gives a warning', w is not None and await p.js("$('tdis').className") == 'sw on', await p.js("$('swnote').textContent")); bms.obey = True
    await asyncio.sleep(6); bms.switched.clear()
    T = await p.js("(async n=>{const b=$('tdis'),T=[];for(let k=0;k<n;k++){b.click();await sleep(250);b.click();let t=performance.now();while(b.className!=='sw off'&&performance.now()-t<6000)await sleep(5);const off=Math.round(performance.now()-t);await sleep(700);b.click();t=performance.now();while(b.className!=='sw on'&&performance.now()-t<6000)await sleep(5);T.push([off,Math.round(performance.now()-t)]);await sleep(700)}return T})(8)")
    ok('switching is quick every time (milliseconds off, on)', max(max(x) for x in T) < 1000, f'{T}, commands received {len(bms.switched)} for 16 switchings')
    # 5b pulling the knob with a finger, starting close to the edge of the screen, where Android's back gesture begins too
    sh('cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural'); await asyncio.sleep(3)
    async def pull():
        q = web_box(); m = json.loads(await p.js("(()=>{const r=$('tdis').querySelector('.sv').getBoundingClientRect(),d=devicePixelRatio,on=S.dis;return JSON.stringify({from:(on?r.right-4:r.left+6)*d,to:(on?r.left-12:r.right+2)*d,y:(r.top+r.height/2)*d,edge:innerWidth-r.right+4})})()"))
        sh(f"input swipe {round(q[0] + m['from'])} {round(q[1] + m['y'])} {round(q[0] + m['to'])} {round(q[1] + m['y'])} 260"); return m
    m = await pull(); w = await p.until("$('tdis').className==='sw off'", 6); ok('pulled to off with a finger, without a second tap', bms.dis == 0 and w is not None, f"{w} s, starting {round(m['edge'])} dp from the edge, navigation mode {sh('settings get secure navigation_mode')}"); shot('09b-pulled')
    ok('the app stays open, no back gesture', PKG in sh('dumpsys activity activities | grep -m1 topResumedActivity') and await p.js('live')); await asyncio.sleep(1)
    await pull(); w = await p.until("$('tdis').className==='sw on'", 6); ok('pulled back to on', bms.dis == 1 and w is not None, f'{w} s')
    bms.faults = [0x50, 0x55, 0, 0, 0, 0, 0, 0]; await asyncio.sleep(4); a = await p.js("$('alarm').hidden?'':$('alarm').textContent"); ok('early warnings of the BMS are not shown', a == '', a)
    bms.faults = [0x30, 0, 0, 0, 0, 0, 0, 0]; w = await p.until("$('alarm').textContent==='Pack over voltage'&&!$('alarm').hidden", 8); ok('pack over voltage is shown at the limit', w is not None, f'{w} s'); shot('09c-alarm')
    bms.faults = [0] * 8; w = await p.until("$('alarm').hidden", 8); ok('the alarm goes away', w is not None, f'{w} s')
    # 6 steady for a while
    n = len(bms.log); await asyncio.sleep(20); ok('stays connected and keeps reading', await p.js('live') and len(bms.log) - n > 60, f'{len(bms.log) - n} messages in 20 s'); ok('time estimate appears', 'Lasts about' in await p.js("[...$('dial').querySelectorAll('.tl,.tv')].map(e=>e.textContent).join(' ').trim()"), await p.js("[...$('dial').querySelectorAll('.tl,.tv')].map(e=>e.textContent).join(' ').trim()"))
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
    # 10 devices that are not a Daly
    for n in ('JK-B2A24S', 'boAt Airdopes'):
        await p.js("$('conn').click()"); await p.js("$('listall').click()"); await p.until(f"[...document.querySelectorAll('#listul .dev b')].some(b=>b.textContent==='{n}')", 20)
        await p.js(f"[...document.querySelectorAll('#listul .dev')].find(b=>b.textContent.includes('{n}')).click()"); w = await p.until("!live&&/Daly|JK|read/.test($('status').textContent)&&!/Connecting/.test($('status').textContent)", 45); ok(f'{n}: says why it cannot be read', w is not None, f"{w} s, " + await p.js("$('status').textContent"))
    # 11 connect again
    await p.js("$('conn').click()"); await asyncio.sleep(4); shot('11-list-again'); await p.js("[...document.querySelectorAll('#listul .dev')].find(b=>b.textContent.includes('DL-4052')).click()"); await p.until("live&&S.v!=null"); await asyncio.sleep(2.5); shot('12-again')
    # 11b a name, typed with the keyboard on the screen
    sh('settings put secure show_ime_with_hard_keyboard 1'); q = web_box(); tap_at(q, *await p.js(where % 'brename')); w = await p.until("innerHeight<parseFloat(getComputedStyle(root).getPropertyValue('--h'))-80", 8); shot('12b-name'); x = await p.js("(()=>{const r=$('nameinput').getBoundingClientRect();return [Math.round(r.top),Math.round(r.bottom),innerHeight,getComputedStyle(root).getPropertyValue('--h'),Math.round($('dial').getBoundingClientRect().height)].join()})()")
    ok('the keyboard does not squeeze the dial, the name field stays visible', w is not None and float(x.split(',')[1]) < float(x.split(',')[2]), x)
    sh('input text Scooter'); await asyncio.sleep(.5); sh('input keyevent 66'); w = await p.until("$('nameform').hidden&&$('bnm').textContent==='Scooter'", 6); await asyncio.sleep(2.5); ok('the new name is shown, and again one page', w is not None and await p.js(one) == '0,0', await p.js("$('bnm').textContent") + ' ' + await p.js(one)); shot('12c-named')
    # 12 Bluetooth switched off
    sh('svc bluetooth disable'); w = await p.until('!live', 20); ok('Bluetooth switched off while connected: shown at once', w is not None, f"{w} s, " + await p.js("$('status').textContent")); await asyncio.sleep(3); ok('the app is still open', PKG in sh('dumpsys activity activities | grep -m1 topResumedActivity')); await p.js("$('conn').click()"); await asyncio.sleep(3); shot('13-bluetooth-off'); x = screen(); ok('offers to turn Bluetooth on', 'Bluetooth' in x and 'text="Allow"' in x); tap_text('Allow'); w = await p.until("[...document.querySelectorAll('#listul .dev')].some(b=>b.textContent.includes('DL-4052'))", 25); ok('after allowing, the list fills', w is not None); sh('svc bluetooth disable'); w = await p.until("$('listmsg').textContent==='Bluetooth is off.'", 20); ok('Bluetooth switched off while the list is open: says so', w is not None, await p.js("$('listmsg').textContent")); sh('svc bluetooth enable'); w = await p.until("[...document.querySelectorAll('#listul .dev')].some(b=>b.textContent.includes('DL-4052'))", 30); ok('and goes on searching when it is back on', w is not None, f'{w} s'); await p.js("$('listx').click()")
    # 13 no internet at all, then newer screens from the website
    sh('svc wifi disable; svc data disable'); stop(); t = time.time(); start(); p = await Page().open(); ok('opens without internet', await p.js("!!$('dial').firstChild&&$('dial').querySelector('.bu').textContent==='%'"), f'{round(time.time() - t, 1)} s'); sh('svc wifi enable; svc data enable'); await asyncio.sleep(8)
    W = pathlib.Path('/tmp/website'); shutil.rmtree(W, ignore_errors=True); shutil.copytree('app/src/main/assets/site', W); j = json.loads((W / 'app.json').read_text()); h = (W / 'index.html').read_text().replace('Choose your battery', 'Choose your NEW battery'); (W / 'index.html').write_text(h); j['version'] += 1
    (W / 'app.json').write_text(json.dumps({**j, 'files': {**j['files'], 'index.html': '0' * 64}}))
    handler = functools.partial(http.server.SimpleHTTPRequestHandler, directory=str(W)); srv = http.server.ThreadingHTTPServer(('0.0.0.0', 8900), handler); threading.Thread(target=srv.serve_forever, daemon=True).start()
    stop(); start(); await asyncio.sleep(14); stop(); start(); p = await Page().open(); ok('a damaged update is refused', 'NEW' not in await p.js("$('listh').textContent"))
    (W / 'app.json').write_text(json.dumps({**j, 'files': {**j['files'], 'index.html': hashlib.sha256(h.encode()).hexdigest()}}))
    stop(); start(); await asyncio.sleep(14); p = await Page().open(); now = await p.js("$('listh').textContent"); stop(); start(); p = await Page().open(); ok('newer screens arrive by themselves and are used from the next start', 'NEW' not in now and 'NEW' in await p.js("$('listh').textContent"), await p.js('InowerBT.about()')); ok('settings are kept', await p.js("$('bnm').textContent") == 'Scooter', await p.js("$('bnm').textContent"))
    # 14 leaving with Back
    sh('input keyevent KEYCODE_BACK'); await asyncio.sleep(2); ok('Back leaves the app', PKG not in sh('dumpsys activity activities | grep -m1 topResumedActivity'))
    sh('input keyevent KEYCODE_HOME'); await asyncio.sleep(1); W_, H_ = map(int, re.findall(r'(\d+)x(\d+)', sh('wm size'))[-1]); sh(f'input swipe {W_ // 2} {H_ * 85 // 100} {W_ // 2} {H_ * 20 // 100} 300'); await asyncio.sleep(3); shot('14-app-list')
    # 15 the version for the testers (no developer connection, real website), in dark mode, from a fresh install
    if len(sys.argv) > 2:
        adb('uninstall', PKG); sh('cmd uimode night yes')
        if len(sys.argv) > 3: # a tester who has the version before this one
            say('before:', adb('install', sys.argv[3], timeout=180).split()[-1]); start(); await asyncio.sleep(12); shot('19-before'); stop(); await asyncio.sleep(1); start(); await asyncio.sleep(7); x = screen(); shot('19b-before-new-screens'); say('19b on the glass'); ok('the version the testers have now shows the new screens from the website', 'Charge' in x and 'Range' not in x and 'km' not in re.findall(r'text="([^"]*)"', x), ' | '.join(t for t in re.findall(r'text="([^"]+)"', x))[:260]); stop()
        say('tester version over it:', re.sub(r'\s+', ' ', adb('install', '-r', sys.argv[2], timeout=180))[-60:]); sh('input keyevent KEYCODE_HOME'); await asyncio.sleep(3)
        f = film('opening-tester', 14); await asyncio.sleep(1.5); start(); film_end(f, 'opening-tester'); await asyncio.sleep(4); shot('20-tester-start'); screen(); await asyncio.sleep(2); x = screen(); ok('the update opens on the dial', 'Power' in x and 'Not connected' in x)
        say('tapped', tap_near('Connect')); await asyncio.sleep(3); say('tapped', tap_text('Allow')); await asyncio.sleep(6); shot('21-tester-list')
        say('tapped', tap_near('Demo battery')); await asyncio.sleep(5); x = screen(); shot('21b-tester-demo'); ok('tester version: the demo opens', 'This is a demo' in x); say('tapped', tap_near('Disconnect')); await asyncio.sleep(1); say('tapped', tap_near('Connect')); await asyncio.sleep(6)
        say('tapped', tap_near('DL-4052')); await asyncio.sleep(7); shot('22-tester-connected'); x = screen(); ok('tester version connects and reads', '51.9' in x and bms.connection is not None, ' '.join(re.findall(r'text="([^"]+)"', x))[:300])
        say('tapped', tap_near('Discharging')); time.sleep(.5); say('tapped', tap_near('Turn off')); await asyncio.sleep(3); ok('tester version switches discharging off', bms.dis == 0, bms.switched[-1:]); shot('23-tester-off')
        ok('the tester version is not a developer build', 'DEBUGGABLE' not in sh(f'dumpsys package {PKG} | grep -m1 flags='))
        say(sh(f'dumpsys package {PKG} | grep -E "versionCode|versionName|flags=" | head -4'))
    crash = sh("logcat -d -b crash | tail -25"); ok('no crash', PKG not in crash, crash[-600:] if PKG in crash else '')

try: asyncio.run(asyncio.wait_for(main(), 1100))
except BaseException as e:
    import traceback; say('STOPPED', type(e).__name__, e); say(traceback.format_exc()[-1500:]); shot('99-stopped')
finally:
    (OUT / 'logcat.txt').write_text('\n'.join(l for l in sh('logcat -d', 60).splitlines() if re.search('inower|AndroidRuntime|chromium|BtGatt|BluetoothLeScanner', l, re.I))[-60000:])
