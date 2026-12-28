// 建家模拟器离线缓存（1.34.0）：HTML 走网络优先，资源走缓存优先 —— 避免半新半旧
var VER = '1.34.0';
var C_HTML = 'ik-h3d-html-' + VER;
var C_ASSET = 'ik-h3d-asset-' + VER;
var HTML_FILES = ['./house3d.html', './house3d.sw.js'];
var ASSETS = ['./house3d.js', './three.min.js', './qrcode.js', './jsqr.min.js', './house3d.webmanifest', './house3d-icon.png'];

self.addEventListener('install', function (e) {
  e.waitUntil(Promise.all([
    caches.open(C_HTML).then(function (c) {
      return Promise.all(HTML_FILES.map(function (u) {
        return c.add(new Request(u, { cache: 'reload' })).catch(function () { });
      }));
    }),
    caches.open(C_ASSET).then(function (c) {
      return Promise.all(ASSETS.map(function (u) {
        return c.add(new Request(u, { cache: 'reload' })).catch(function () { });
      }));
    })
  ]).then(function () { return self.skipWaiting(); }));
});

self.addEventListener('activate', function (e) {
  e.waitUntil(
    caches.keys().then(function (keys) {
      return Promise.all(keys.filter(function (k) { return k !== C_HTML && k !== C_ASSET; })
        .map(function (k) { return caches.delete(k); }));
    }).then(function () { return self.clients.claim(); })
  );
});

function isHtml(url) {
  var p = url.pathname;
  return /\.html?$/.test(p) || /\/$/.test(p) || /house3d\.sw\.js$/.test(p);
}

self.addEventListener('fetch', function (e) {
  var req = e.request;
  if (req.method !== 'GET') return;
  var url = new URL(req.url);
  if (url.origin !== location.origin) return;
  if (isHtml(url)) {
    // 页面与 SW：先要网络上的新版，断网再退缓存
    e.respondWith(
      fetch(req).then(function (resp) {
        if (resp && resp.ok) {
          var cp = resp.clone();
          caches.open(C_HTML).then(function (c) { c.put(req, cp); }).catch(function () { });
        }
        return resp;
      }).catch(function () {
        return caches.match(req, { ignoreSearch: true }).then(function (hit) {
          return hit || caches.match('./house3d.html');
        });
      })
    );
    return;
  }
  // 其余静态资源：缓存优先，后台顺手更新
  e.respondWith(
    caches.match(req, { ignoreSearch: true }).then(function (hit) {
      var net = fetch(req).then(function (resp) {
        if (resp && resp.ok) {
          var cp = resp.clone();
          caches.open(C_ASSET).then(function (c) { c.put(req, cp); }).catch(function () { });
        }
        return resp;
      }).catch(function () { return hit; });
      return hit || net;
    })
  );
});
