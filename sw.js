// Keeps a copy of the app on the phone, so it also opens without internet.
// Online, the newest files always come first. With no network, or a very slow one, the saved copy opens instead.
// When you upload a new version, raise the number below by one.
const CACHE='inower-lfp-v3';
const FILES=['./','./index.html','./manifest.webmanifest','./logo.png','./logo-dark.png',
  './fonts/exo2-500.woff2','./fonts/exo2-600.woff2','./fonts/exo2-700.woff2','./fonts/exo2-800i.woff2',
  './fonts/saira-500.woff2','./fonts/saira-600.woff2','./fonts/saira-700.woff2',
  './icons/icon-192.png','./icons/icon-512.png'];
self.addEventListener('install',e=>{e.waitUntil(caches.open(CACHE).then(c=>c.addAll(FILES.map(f=>new Request(f,{cache:'reload'})))));self.skipWaiting()});
self.addEventListener('activate',e=>{e.waitUntil(caches.keys().then(k=>Promise.all(k.filter(x=>x!==CACHE).map(x=>caches.delete(x)))));self.clients.claim()});
self.addEventListener('fetch',e=>{
  if(e.request.method!=='GET'||new URL(e.request.url).origin!==location.origin)return;
  e.respondWith((async()=>{
    const c=await caches.open(CACHE);
    const net=fetch(e.request,{cache:'no-cache'}).then(r=>{if(r.ok)c.put(e.request,r.clone());return r});
    net.catch(()=>{});
    const first=await Promise.race([net.catch(()=>null),new Promise(r=>setTimeout(()=>r(null),2500))]);
    if(first)return first;
    return (await c.match(e.request,{ignoreSearch:true}))||(e.request.mode==='navigate'&&await c.match('./index.html'))||net;
  })());
});
