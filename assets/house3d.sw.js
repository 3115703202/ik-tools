// 建家模拟器离线缓存：断网也能开，装到桌面像原生一样
var CACHE = 'ik-house3d-1.14.0';
var ASSETS = ['./house3d.html', './house3d.js', './three.min.js', './house3d.webmanifest', './house3d-icon.png'];

self.addEventListener('install', function (e) {
  e.waitUntil(
    caches.open(CACHE).then(function (c) {
      return Promise.all(ASSETS.map(function (u) {
        return c.add(new Request(u, { cache: 'reload' })).catch(function () { });
      }));
    }).then(function () { return self.skipWaiting(); })
  );
});

self.addEventListener('activate', function (e) {
  e.waitUntil(
    caches.keys().then(function (keys) {
      return Promise.all(keys.filter(function (k) { return k !== CACHE; }).map(function (k) { return caches.delete(k); }));
    }).then(function () { return self.clients.claim(); })
  );
});

self.addEventListener('fetch', function (e) {
  var req = e.request;
  if (req.method !== 'GET') return;
  var url = new URL(req.url);
  if (url.origin !== location.origin) return;
  e.respondWith(
    caches.match(req, { ignoreSearch: true }).then(function (hit) {
      if (hit) return hit;
      return fetch(req).then(function (resp) {
        if (resp && resp.ok) {
          var cp = resp.clone();
          caches.open(CACHE).then(function (c) { c.put(req, cp); }).catch(function () { });
        }
        return resp;
      }).catch(function () {
        // 断网且没缓存：至少把首页给出来
        return caches.match('./house3d.html');
      });
    })
  );
});
