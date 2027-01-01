"""Takes plain screenshots of the real app on a virtual phone, next to a pretend battery. Nothing is drawn or changed afterwards."""
import asyncio, math, os, sys, time
os.environ.setdefault('OUT', 'pictures-result')
from bumble.transport import open_transport
from bms import Bms
from e2e_tools import *

async def main():
    packs, radios = [], []
    for k, conf in enumerate((('DL-4052', 'F0:F1:F2:F3:40:52'), ('INOWER 48V', 'F0:F1:F2:F3:48:00'))):
        r = await open_transport(f'android-netsim:name=pack{k}'); b = Bms(*conf); await b.start(r.source, r.sink); radios.append(r); packs.append(b)
    b = packs[0]; b.soc = 76.4; mode = {'m': 'ride'}; t0 = time.time()
    async def battery():  # riding with stops, or charging
        while True:
            t = time.time() - t0
            b.i = {'ride': 0.0 if t % 62 > 52 else -27 * (1 + .42 * math.sin(t / 7) + .2 * math.sin(t / 2.3)), 'charge': 15.2 + .3 * math.sin(t / 9), 'stop': -24.0}[mode['m']]
            b.v = 52.3 + b.i * .014 + (.9 if mode['m'] == 'charge' else 0); b.soc += b.i * .4 / 3600; await asyncio.sleep(.4)
    asyncio.create_task(battery())
    say('Android', sh('getprop ro.build.version.release'), sh('wm size'), sh('wm density')); sh('svc bluetooth enable'); adb('install', '-r', '-g', sys.argv[1], timeout=180)
    # a tidy status bar, as in every shop picture: 10:00, full battery, no messages
    sh('settings put global sysui_demo_allowed 1'); demo = lambda c: sh('am broadcast -a com.android.systemui.demo -e command ' + c)
    def tidy():
        demo('enter'); demo('clock -e hhmm 1000'); demo('battery -e level 100 -e plugged false'); demo('network -e wifi show -e level 4 -e fully true'); demo('network -e mobile show -e datatype lte -e level 4 -e fully true'); demo('notifications -e visible false')
    sh('cmd uimode night no; input keyevent KEYCODE_HOME'); await asyncio.sleep(2); start(); p = await Page().open(); await asyncio.sleep(3); tidy()
    say(await p.js("[innerWidth,innerHeight,document.documentElement.scrollHeight,InowerBT.about()].join(' | ')"))
    await p.js("$('conn').click()"); await p.until("[...document.querySelectorAll('#listul .dev')].length>=2", 25); await p.js("[...document.querySelectorAll('#listul .dev')].find(b=>b.textContent.includes('DL-4052')).click()"); say('connected after', await p.until("live&&S.v!=null&&S.dis!=null", 20), 's')
    await p.js("$('brename').click();$('nameinput').value='My scooter';$('nameform').requestSubmit();document.activeElement.blur()")
    await asyncio.sleep(150)
    while not -33 < b.i < -24: await asyncio.sleep(.3)
    await asyncio.sleep(1.2); shot('1-using')
    await p.js("$('tdis').click()"); await asyncio.sleep(.4); await p.js("$('tdis').click()"); say('off after', await p.until("$('tdis').className==='sw off'"), 's'); await asyncio.sleep(10); tidy(); await asyncio.sleep(1); shot('4-off')
    await p.js("$('tdis').click()"); await p.until("$('tdis').className==='sw on'"); await asyncio.sleep(25)
    mode['m'] = 'charge'; await asyncio.sleep(60); sh('cmd uimode night yes'); await asyncio.sleep(3); tidy(); await asyncio.sleep(1); shot('2-charging')
    await p.js("document.querySelector('[data-m=i]').click()"); await asyncio.sleep(1.5); shot('5-current'); await p.js("document.querySelector('[data-m=p]').click()")
    sh('cmd uimode night no'); await asyncio.sleep(2); await p.js("$('conn').click()"); await asyncio.sleep(1.5); await p.js("$('conn').click()"); await p.until("[...document.querySelectorAll('#listul .dev')].length>=2", 25); tidy(); await asyncio.sleep(1); shot('3-list')
    say(await p.js("[...document.querySelectorAll('#listul .dev')].map(b=>b.innerText.replace(/\\n/g,' | ')).join('  //  ')"))

try: asyncio.run(asyncio.wait_for(main(), 600))
except BaseException as e:
    import traceback; say('STOPPED', traceback.format_exc()[-1500:]); shot('99-stopped')
