"""Opens the app on an older Android (no Bluetooth there): does it start, and how does the opening look?"""
import asyncio, re, subprocess, sys
import e2e_tools as T
async def main():
    T.say('Android', T.sh('getprop ro.build.version.release'), '| web view', re.sub(r'\s+', ' ', T.sh('dumpsys webviewupdate | grep -m2 -iE "Current WebView|versionName"')))
    T.say(T.adb('install', '-r', sys.argv[1], timeout=180)); T.sh('input keyevent KEYCODE_HOME'); await asyncio.sleep(2)
    f = T.film('opening', 14); await asyncio.sleep(1.5); T.say(re.sub(r'\s+', ' ', T.start())); T.film_end(f, 'opening'); await asyncio.sleep(3); T.shot('01-chooser')
    p = await T.Page().open(); T.say(await p.js('navigator.userAgent')); T.ok('screens work', await p.js("!$('pick').hidden&&!!$('dial3').firstChild"))
    await p.js("document.querySelector('#card1').click()"); await asyncio.sleep(1.5); T.shot('02-sport'); await p.js("$('conn').click()"); await asyncio.sleep(3); T.shot('03-connect'); T.say('message:', await p.js("$('listmsg').textContent"))
    T.sh('input keyevent KEYCODE_BACK'); await asyncio.sleep(1.5); T.ok('Back closes the list', await p.js("$('list').hidden")); await p.js("setLook('3',true)"); await asyncio.sleep(1); T.shot('04-vintage')
    T.sh('cmd uimode night yes'); await asyncio.sleep(2); T.stop(); f = T.film('opening-dark', 12); await asyncio.sleep(1.5); T.start(); T.film_end(f, 'opening-dark'); await asyncio.sleep(2); T.shot('05-dark')
    c = T.sh('logcat -d -b crash | tail -25'); T.ok('no crash', T.PKG not in c, c[-700:] if T.PKG in c else '')
try: asyncio.run(asyncio.wait_for(main(), 400))
except BaseException as e:
    import traceback; T.say('STOPPED', traceback.format_exc()[-1500:]); T.shot('99-stopped')
