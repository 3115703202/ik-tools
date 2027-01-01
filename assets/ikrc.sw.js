// 手机控手机 · IK 快传离线缓存（1.0.0）：HTML 走网络优先，资源走缓存优先 —— 避免半新半旧
var VER = '2.2.0';
var CACHE = 'ikrc-' + VER;
var ASSETS = ['ikrc.html', 'qrcode.js', 'jsqr.min.js', 'ikrc-icon.png', 'ikrc.webmanifest'];
self.addEventListener('install', function (e) {
  e.waitUntil(caches.open(CACHE).then(function (c) { return c.addAll(ASSETS); }).then(function () { return self.skipWaiting(); }));
});
self.addEventListener('activate', function (e) {
  e.waitUntil(caches.keys().then(function (ks) {
    return Promise.all(ks.map(function (k) { return k === CACHE ? null : caches.delete(k); }));
  }).then(function () { return self.clients.claim(); }));
});
self.addEventListener('fetch', function (e) {
  var url = new URL(e.request.url);
  var isHtml = /\.html$/.test(url.pathname) || url.pathname.endsWith('/');
  if (isHtml) {
    e.respondWith(fetch(e.request).then(function (r) {
      var cp = r.clone(); caches.open(CACHE).then(function (c) { c.put(e.request, cp); });
      return r;
    }).catch(function () { return caches.match(e.request).then(function (m) { return m || caches.match('ikrc.html'); }); }));
  } else {
    e.respondWith(caches.match(e.request).then(function (m) {
      return m || fetch(e.request).then(function (r) {
        var cp = r.clone(); caches.open(CACHE).then(function (c) { c.put(e.request, cp); });
        return r;
      });
    }));
  }
});
