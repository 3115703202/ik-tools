/* 建家模拟器 · 3D  ——  three.js 单页引擎
 * 数值口径：Rust 现行建筑 HP 与爆炸伤害（见 GRADES / EXPL）
 * 1.1.0：部署物 / 最省路线 / 爆炸回放 / 第一人称漫游 / 朝向按钮 / 按住连铺
 */
(function () {
  'use strict';

  var CELL = 3, H = 3;                 // 一格 3 米，一层 3 米
  var GRADES = [
    { id: 'twig',  name: '树枝', hp: 10,   tex: 'twig',  rough: .92, metal: 0,
      sw: 'repeating-linear-gradient(135deg,#b98a55 0 3px,#8b6434 3px 6px)' },
    { id: 'wood',  name: '木',   hp: 250,  tex: 'wood',  rough: .86, metal: 0,
      sw: 'repeating-linear-gradient(180deg,#9a6634 0 4px,#7a4d24 4px 6px)' },
    { id: 'stone', name: '石',   hp: 500,  tex: 'stone', rough: .95, metal: 0,
      sw: 'repeating-linear-gradient(0deg,#8f8d85 0 6px,#6c6a63 6px 7px),repeating-linear-gradient(90deg,#8f8d85 0 7px,#76746d 7px 8px)' },
    { id: 'sheet', name: '金属', hp: 1000, tex: 'metal', rough: .52, metal: .55,
      sw: 'repeating-linear-gradient(90deg,#9cabb8 0 2px,#6f7f8d 2px 4px)' },
    { id: 'armor', name: '装甲', hp: 2000, tex: 'armor', rough: .42, metal: .68,
      sw: 'linear-gradient(150deg,#6c727b,#3f454d 60%,#2d323a)' }
  ];
  // 爆炸伤害（对建筑块），硫磺为等效成本
  var EXPL = {
    c4:      { name: 'C4',     short: 'C4',   sulfur: 2200, sec: 8.0, dmg: [550, 550, 250, 250, 250] },
    rocket:  { name: '火箭',   short: '火箭', sulfur: 1400, sec: 2.6, dmg: [275, 275, 125, 125, 125] },
    satchel: { name: '布袋炸药', short: '布袋', sulfur: 480,  sec: 4.2, dmg: [83, 83, 50, 43, 43] },
    ammo:    { name: '爆炸 5.56', short: '爆弹', sulfur: 25,   sec: 0.4, dmg: [9.5, 5.2, 2.7, 2.5, 2.5] },
    incen:   { name: '燃烧火箭', short: '燃烧', sulfur: 1050, sec: 3.4, dmg: [120, 120, 60, 30, 30] },
    he:      { name: '40mm 高爆', short: 'HE', sulfur: 60,   sec: 1.6, dmg: [60, 60, 30, 20, 20] },
    pick:    { name: '镐',     short: '镐',   sulfur: 0,    sec: 12,  dmg: [10, 6, 3, 1.5, 0.8] }
  };
  // 数值自检：C4 破 木1 / 石2 / 金属4 / 装甲8
  (function selfCheck() {
    var gi = {};
    for (var i = 0; i < GRADES.length; i++) gi[GRADES[i].id] = i;
    var need = { wood: 1, stone: 2, sheet: 4, armor: 8 };
    for (var k in need) {
      var idx = gi[k];
      if (idx === undefined) continue;
      var shots = Math.ceil(GRADES[idx].hp / EXPL.c4.dmg[idx]);
      if (shots !== need[k] && typeof console !== 'undefined') {
        console.warn('[house3d] C4 破墙数异常：' + GRADES[idx].name + ' 需 ' + shots + ' 发，应为 ' + need[k] + ' 发');
      }
    }
  })();
  var BLAST = ['c4', 'rocket', 'satchel', 'incen', 'ammo'];   // 路线计算用这几种，逐块取最省
  // 建造配方（twig 起步，逐级累加）
  var RECIPE = {
    foundation: { wood: 50, stone: 200, metal: 150, hqm: 25 },
    tri:        { wood: 35, stone: 150, metal: 110, hqm: 20 },
    pillar:     { wood: 20, stone: 100, metal: 80,  hqm: 15 },
    wall:       { wood: 25, stone: 150, metal: 100, hqm: 20 },
    doorway:    { wood: 25, stone: 150, metal: 100, hqm: 20 },
    window:     { wood: 25, stone: 150, metal: 100, hqm: 20 },
    floor:      { wood: 25, stone: 150, metal: 100, hqm: 20 },
    stairs:     { wood: 25, stone: 150, metal: 100, hqm: 20 },
    roof:       { wood: 25, stone: 150, metal: 100, hqm: 20 },
    door:       { wood: 20, stone: 0,   metal: 0,   hqm: 0  },
    ladder:     { wood: 25, stone: 0,   metal: 0,   hqm: 0  },
    ramp:       { wood: 40, stone: 200, metal: 150, hqm: 25 },
    platform:   { wood: 25, stone: 150, metal: 120, hqm: 20 }
  };
  var PARTS = [
    { k: 'foundation', n: '地基',   i: '▢' },
    { k: 'pillar',   n: '支柱',   i: '❙' },
    { k: 'tri',      n: '三角',   i: '◺' },
    { k: 'wall',       n: '墙',     i: '▮' },
    { k: 'doorway',    n: '门框',   i: '⌷' },
    { k: 'door',       n: '门',     i: '▯' },
    { k: 'window',     n: '窗',     i: '⊞' },
    { k: 'floor',      n: '楼板',   i: '▤' },
    { k: 'stairs',     n: '楼梯',   i: '◣' },
    { k: 'roof',       n: '屋顶',   i: '△' },
    { k: 'ladder',     n: '梯子',   i: '⫴' },
    { k: 'ramp',       n: '斜坡',   i: '◺' },
    { k: 'platform',   n: '跳台',   i: '▬' }
  ];
  // 部署物：不参与材质与支撑传播，HP 固定
  var DEPLOY = [
    { k: 'tc',     n: '领地柜', i: '▣', hp: 250,  color: 0x8a6a3a, note: '炸家目标' },
    { k: 'box',    n: '箱子',   i: '▤', hp: 250,  color: 0xa0723c, note: '战利品' },
    { k: 'turret', n: '炮塔',   i: '◉', hp: 1000, color: 0x6f7a88, note: '30m 射程', range: 30 },
    { k: 'trap',   n: '地雷',   i: '◈', hp: 100,  color: 0x5a6270, note: '地面' }
  ];
  var DEPLOY_MAP = {};
  DEPLOY.forEach(function (d) { DEPLOY_MAP[d.k] = d; });
  // 1.19.0（清单 #2834）：放置失败要说清「这一格已经有什么」，不再只报一句「放过了」
  var KIND_NAME = {};
  PARTS.forEach(function (q) { KIND_NAME[q.k] = q.n; });
  DEPLOY.forEach(function (d) { KIND_NAME[d.k] = d.n; });
  function nameOf(kind) { return KIND_NAME[kind] || kind; }
  var DIRN = ['N', 'E', 'S', 'W'];

  // ---------------- 程序贴图 ----------------
  var TEX = {};
  // 由贴图高度（亮度）现算法线图，墙面/木板才有真实的凹凸受光
  function bumpOf(img, strength) {
    if (!img || !img.width) return null;
    var W0 = img.width, H0 = img.height;
    var scale = Math.min(1, 256 / Math.max(W0, H0));
    var w = Math.max(16, Math.round(W0 * scale)), h = Math.max(16, Math.round(H0 * scale));
    var sc = cv(w, h), sx = sc.getContext('2d');
    sx.drawImage(img, 0, 0, w, h);
    var src = sx.getImageData(0, 0, w, h).data;
    var out = cv(w, h), ox = out.getContext('2d');
    var dst = ox.createImageData(w, h), d = dst.data;
    function H(px, py) {
      px = (px + w) % w; py = (py + h) % h;
      var i = (py * w + px) * 4;
      return (src[i] * .299 + src[i + 1] * .587 + src[i + 2] * .114) / 255;
    }
    for (var y = 0; y < h; y++) {
      for (var x = 0; x < w; x++) {
        var dx = (H(x + 1, y) - H(x - 1, y)) * strength;
        var dy = (H(x, y + 1) - H(x, y - 1)) * strength;
        var nx = -dx, ny = -dy, nz = 1;
        var len = Math.sqrt(nx * nx + ny * ny + nz * nz);
        var i2 = (y * w + x) * 4;
        d[i2] = (nx / len * .5 + .5) * 255;
        d[i2 + 1] = (ny / len * .5 + .5) * 255;
        d[i2 + 2] = (nz / len * .5 + .5) * 255;
        d[i2 + 3] = 255;
      }
    }
    ox.putImageData(dst, 0, 0);
    var t = new THREE.CanvasTexture(out);
    t.wrapS = t.wrapT = THREE.RepeatWrapping;
    return t;
  }
  function cv(w, h) { var c = document.createElement('canvas'); c.width = w; c.height = h || w; return c; }
  function tex(c) {
    var t = new THREE.CanvasTexture(c);
    t.wrapS = t.wrapT = THREE.RepeatWrapping;
    t.anisotropy = 4;
    if (THREE.SRGBColorSpace && 'colorSpace' in t) t.colorSpace = THREE.SRGBColorSpace;
    else if (THREE.sRGBEncoding) t.encoding = THREE.sRGBEncoding;
    return t;
  }
  function speckle(x, w, h, n, a) {
    for (var i = 0; i < n; i++) {
      var v = Math.random();
      x.fillStyle = 'rgba(' + (v > .5 ? '255,255,255' : '0,0,0') + ',' + (a * Math.random()).toFixed(3) + ')';
      var s = 0.5 + Math.random() * 1.7;
      x.fillRect(Math.random() * w, Math.random() * h, s, s);
    }
  }
  function rrect(x, px, py, w, h, r) {
    x.beginPath();
    x.moveTo(px + r, py); x.lineTo(px + w - r, py); x.quadraticCurveTo(px + w, py, px + w, py + r);
    x.lineTo(px + w, py + h - r); x.quadraticCurveTo(px + w, py + h, px + w - r, py + h);
    x.lineTo(px + r, py + h); x.quadraticCurveTo(px, py + h, px, py + h - r);
    x.lineTo(px, py + r); x.quadraticCurveTo(px, py, px + r, py);
    x.closePath();
  }
  function texWood() {
    var S = 512, c = cv(S), x = c.getContext('2d');
    x.fillStyle = '#4a2e15'; x.fillRect(0, 0, S, S);
    var cols = 6, pw = S / cols;
    for (var p = 0; p < cols; p++) {
      var base = .82 + Math.random() * .3;
      var x0 = p * pw;
      var grd = x.createLinearGradient(x0, 0, x0 + pw, 0);
      grd.addColorStop(0, 'rgb(' + Math.round(104 * base) + ',' + Math.round(66 * base) + ',' + Math.round(32 * base) + ')');
      grd.addColorStop(.5, 'rgb(' + Math.round(130 * base) + ',' + Math.round(84 * base) + ',' + Math.round(42 * base) + ')');
      grd.addColorStop(1, 'rgb(' + Math.round(96 * base) + ',' + Math.round(60 * base) + ',' + Math.round(29 * base) + ')');
      x.fillStyle = grd; x.fillRect(x0 + 1, 0, pw - 2, S);
      // 顺纹木丝
      for (var g = 0; g < 20; g++) {
        var gx = x0 + 3 + Math.random() * (pw - 6);
        var dark = Math.random() > .55;
        x.strokeStyle = 'rgba(' + (dark ? '38,21,7' : '206,158,104') + ',' + (.05 + Math.random() * .13).toFixed(2) + ')';
        x.lineWidth = .6 + Math.random();
        x.beginPath(); x.moveTo(gx, 0);
        for (var yy = 0; yy <= S; yy += 18) x.lineTo(gx + Math.sin(yy * .035 + g) * 1.6 + (Math.random() - .5) * .8, yy);
        x.stroke();
      }
      // 木节
      if (Math.random() < .55) {
        var kx = x0 + 8 + Math.random() * (pw - 16), ky = Math.random() * S, kr = 3 + Math.random() * 4;
        var rg = x.createRadialGradient(kx, ky, 0, kx, ky, kr * 2.4);
        rg.addColorStop(0, 'rgba(30,15,4,.9)'); rg.addColorStop(.45, 'rgba(58,33,12,.6)'); rg.addColorStop(1, 'rgba(58,33,12,0)');
        x.fillStyle = rg; x.beginPath(); x.arc(kx, ky, kr * 2.4, 0, 6.3); x.fill();
      }
      // 板缝
      x.fillStyle = 'rgba(16,8,2,.85)'; x.fillRect(x0, 0, 2, S);
      x.fillStyle = 'rgba(255,226,184,.10)'; x.fillRect(x0 + 2, 0, 1.2, S);
      // 上下钉子
      x.fillStyle = 'rgba(196,196,190,.55)';
      for (var n = 0; n < 2; n++) {
        var ny = 10 + Math.random() * 16 + (n ? S - 40 : 0);
        x.beginPath(); x.arc(x0 + pw * .5, ny, 1.7, 0, 6.3); x.fill();
        x.fillStyle = 'rgba(0,0,0,.35)';
        x.beginPath(); x.arc(x0 + pw * .5 + .8, ny + .8, 1, 0, 6.3); x.fill();
        x.fillStyle = 'rgba(196,196,190,.55)';
      }
    }
    speckle(x, S, S, 1600, .06);
    return tex(c);
  }
  function texStone() {
    var S = 512, c = cv(S), x = c.getContext('2d');
    x.fillStyle = '#3c3b36'; x.fillRect(0, 0, S, S);
    // 不规则石砌：行高与块宽都随机，深缝 + 凿面 + 少量青苔
    var y = 0, rowI = 0;
    while (y < S) {
      var rh = 62 + Math.random() * 46;
      var bx = (rowI % 2) ? -46 - Math.random() * 34 : 0;
      while (bx < S) {
        var bw = 104 + Math.random() * 76;
        var v = .82 + Math.random() * .26;
        var r0 = Math.round(100 * v), g0 = Math.round(99 * v), b0 = Math.round(94 * v);
        var px = bx + 3, py = y + 3, pw = bw - 6, ph = rh - 6;
        x.save();
        rrect(x, px, py, pw, ph, 5); x.clip();
        var grd = x.createLinearGradient(px, py, px, py + ph);
        grd.addColorStop(0, 'rgb(' + Math.min(255, r0 + 16) + ',' + Math.min(255, g0 + 16) + ',' + Math.min(255, b0 + 15) + ')');
        grd.addColorStop(.55, 'rgb(' + r0 + ',' + g0 + ',' + b0 + ')');
        grd.addColorStop(1, 'rgb(' + Math.round(r0 * .7) + ',' + Math.round(g0 * .7) + ',' + Math.round(b0 * .7) + ')');
        x.fillStyle = grd; x.fillRect(px, py, pw, ph);
        for (var q = 0; q < 80; q++) {
          x.fillStyle = Math.random() > .5 ? 'rgba(255,255,255,.055)' : 'rgba(0,0,0,.075)';
          x.fillRect(px + Math.random() * pw, py + Math.random() * ph, 1 + Math.random() * 3, 1 + Math.random() * 3);
        }
        x.strokeStyle = 'rgba(255,255,255,.10)'; x.lineWidth = 2;
        x.beginPath(); x.moveTo(px + 4, py + 3); x.lineTo(px + pw - 6, py + 3); x.stroke();
        x.strokeStyle = 'rgba(0,0,0,.22)'; x.lineWidth = 3;
        x.beginPath(); x.moveTo(px + 3, py + ph - 2); x.lineTo(px + pw - 3, py + ph - 2); x.stroke();
        if (Math.random() < .22) {
          var mx0 = px + Math.random() * pw;
          var mg = x.createRadialGradient(mx0, py + ph, 0, mx0, py + ph, 30);
          mg.addColorStop(0, 'rgba(74,92,52,.34)'); mg.addColorStop(1, 'rgba(74,92,52,0)');
          x.fillStyle = mg; x.fillRect(px, py + ph - 32, pw, 32);
        }
        x.restore();
        bx += bw;
      }
      y += rh; rowI++;
    }
    speckle(x, S, S, 5200, .08);
    return tex(c);
  }
  function texMetal() {
    var S = 512, c = cv(S), x = c.getContext('2d');
    x.fillStyle = '#5d6b78'; x.fillRect(0, 0, S, S);
    var cols = 4, pw = S / cols;
    for (var p = 0; p < cols; p++) {
      var x0 = p * pw;
      var v = .86 + Math.random() * .24;
      var g = x.createLinearGradient(x0, 0, x0 + pw, 0);
      g.addColorStop(0, 'rgb(' + Math.round(78 * v) + ',' + Math.round(92 * v) + ',' + Math.round(104 * v) + ')');
      g.addColorStop(.45, 'rgb(' + Math.round(126 * v) + ',' + Math.round(142 * v) + ',' + Math.round(156 * v) + ')');
      g.addColorStop(1, 'rgb(' + Math.round(84 * v) + ',' + Math.round(98 * v) + ',' + Math.round(111 * v) + ')');
      x.fillStyle = g; x.fillRect(x0 + 1, 0, pw - 2, S);
      // 板缝
      x.fillStyle = 'rgba(10,16,22,.72)'; x.fillRect(x0, 0, 2, S);
      x.fillStyle = 'rgba(226,242,252,.16)'; x.fillRect(x0 + 2, 0, 1, S);
      // 铆钉与锈迹
      for (var ry = 16; ry < S; ry += 34) {
        var rust = Math.random() < .45;
        if (rust) {
          var rg = x.createLinearGradient(x0 + 6, ry, x0 + 6, ry + 60);
          rg.addColorStop(0, 'rgba(122,66,30,.30)'); rg.addColorStop(1, 'rgba(122,66,30,0)');
          x.fillStyle = rg; x.fillRect(x0 + 5, ry, 3, 64);
        }
        x.fillStyle = 'rgba(206,220,232,.65)';
        x.beginPath(); x.arc(x0 + 7, ry, 2, 0, 6.3); x.fill();
        x.fillStyle = 'rgba(0,0,0,.45)';
        x.beginPath(); x.arc(x0 + 7.7, ry + .8, 1.1, 0, 6.3); x.fill();
      }
      // 划痕
      for (var sc = 0; sc < 5; sc++) {
        x.strokeStyle = 'rgba(226,240,250,' + (.05 + Math.random() * .1).toFixed(2) + ')';
        x.lineWidth = .7;
        x.beginPath();
        var sx = x0 + 8 + Math.random() * (pw - 16), sy = Math.random() * S;
        x.moveTo(sx, sy); x.lineTo(sx + (Math.random() - .5) * 26, sy + 25 + Math.random() * 60); x.stroke();
      }
    }
    speckle(x, S, S, 1400, .05);
    return tex(c);
  }
  function texArmor() {
    var S = 512, c = cv(S), x = c.getContext('2d');
    x.fillStyle = '#23272d'; x.fillRect(0, 0, S, S);
    var n = 2, cell = S / n;
    for (var i = 0; i < n; i++) for (var j = 0; j < n; j++) {
      var v = .88 + Math.random() * .24;
      var px = i * cell + 2, py = j * cell + 2, pw = cell - 4, ph = cell - 4;
      var grd = x.createLinearGradient(px, py, px + pw, py + ph);
      grd.addColorStop(0, 'rgb(' + Math.round(78 * v) + ',' + Math.round(85 * v) + ',' + Math.round(94 * v) + ')');
      grd.addColorStop(.5, 'rgb(' + Math.round(54 * v) + ',' + Math.round(60 * v) + ',' + Math.round(68 * v) + ')');
      grd.addColorStop(1, 'rgb(' + Math.round(40 * v) + ',' + Math.round(45 * v) + ',' + Math.round(52 * v) + ')');
      x.fillStyle = grd; x.fillRect(px, py, pw, ph);
      // 焊道
      x.strokeStyle = 'rgba(150,162,176,.35)'; x.lineWidth = 3;
      x.beginPath(); x.moveTo(px + 4, py + 4); x.lineTo(px + pw - 4, py + 4); x.stroke();
      x.strokeStyle = 'rgba(0,0,0,.5)'; x.lineWidth = 4;
      x.beginPath(); x.moveTo(px + 2, py + ph - 2); x.lineTo(px + pw - 2, py + ph - 2); x.stroke();
      // 角螺栓
      var bolts = [[10, 10], [pw - 10, 10], [10, ph - 10], [pw - 10, ph - 10]];
      for (var bi = 0; bi < 4; bi++) {
        var bx = px + bolts[bi][0], by = py + bolts[bi][1];
        x.fillStyle = 'rgba(188,200,214,.55)'; x.beginPath(); x.arc(bx, by, 4, 0, 6.3); x.fill();
        x.fillStyle = 'rgba(0,0,0,.5)'; x.beginPath(); x.arc(bx + 1, by + 1, 2.2, 0, 6.3); x.fill();
        x.fillStyle = 'rgba(12,16,20,.8)'; x.fillRect(bx - 4, by - .7, 8, 1.4);
      }
      // 划痕与掉漆
      for (var s = 0; s < 8; s++) {
        x.strokeStyle = 'rgba(210,222,236,' + (.04 + Math.random() * .09).toFixed(2) + ')';
        x.lineWidth = .8;
        x.beginPath();
        var sx = px + Math.random() * pw, sy = py + Math.random() * ph;
        x.moveTo(sx, sy); x.lineTo(sx + (Math.random() - .5) * 50, sy + (Math.random() - .5) * 50); x.stroke();
      }
      speckle(x, S, S, 260, .05);
    }
    speckle(x, S, S, 1800, .05);
    return tex(c);
  }
  function texTwig() {
    var S = 256, c = cv(S), x = c.getContext('2d');
    x.fillStyle = '#7d5a2f'; x.fillRect(0, 0, S, S);
    for (var i = 0; i < 64; i++) {
      var a = (Math.random() * 90 - 45) * Math.PI / 180 + (i % 2 ? Math.PI / 2 : 0);
      var len = S * (0.55 + Math.random() * .6), cx0 = Math.random() * S, cy0 = Math.random() * S, th = 2 + Math.random() * 3;
      var v = .8 + Math.random() * .5;
      x.save(); x.translate(cx0, cy0); x.rotate(a);
      x.fillStyle = 'rgb(' + Math.round(158 * v) + ',' + Math.round(114 * v) + ',' + Math.round(62 * v) + ')';
      x.fillRect(-len / 2, -th / 2, len, th);
      x.fillStyle = 'rgba(255,236,200,.18)'; x.fillRect(-len / 2, -th / 2, len, 1);
      x.restore();
    }
    speckle(x, S, S, 700, .08);
    return tex(c);
  }
  function texGround() {
    var S = 512, c = cv(S), x = c.getContext('2d');
    x.fillStyle = '#55613f'; x.fillRect(0, 0, S, S);
    // 泥土斑块
    for (var i = 0; i < 26; i++) {
      var r = 12 + Math.random() * 26, cx0 = Math.random() * S, cy0 = Math.random() * S;
      var dirt = Math.random() > .5;
      // 九宫格平铺绘制，保证贴图四边无缝，消除地面方格感
      for (var oy = -1; oy <= 1; oy++) for (var ox = -1; ox <= 1; ox++) {
        var px0 = cx0 + ox * S, py0 = cy0 + oy * S;
        var rg = x.createRadialGradient(px0, py0, 0, px0, py0, r);
        rg.addColorStop(0, dirt ? 'rgba(96,78,52,.07)' : 'rgba(84,104,64,.06)');
        rg.addColorStop(1, 'rgba(0,0,0,0)');
        x.fillStyle = rg; x.fillRect(px0 - r, py0 - r, r * 2, r * 2);
      }
    }
    // 草叶
    for (var b = 0; b < 3400; b++) {
      var bx = Math.random() * S, by = Math.random() * S;
      var len = 3 + Math.random() * 8, lean = (Math.random() - .5) * 5;
      var g = 92 + Math.random() * 72;
      x.strokeStyle = 'rgba(' + Math.round(g * .62) + ',' + Math.round(g) + ',' + Math.round(g * .5) + ',' + (.10 + Math.random() * .18).toFixed(2) + ')';
      x.lineWidth = .8 + Math.random() * .8;
      x.beginPath(); x.moveTo(bx, by); x.quadraticCurveTo(bx + lean * .5, by - len * .6, bx + lean, by - len); x.stroke();
    }
    // 碎石
    for (var s = 0; s < 180; s++) {
      var sx = Math.random() * S, sy = Math.random() * S, sr = .8 + Math.random() * 2.2;
      x.fillStyle = 'rgba(' + Math.round(96 + Math.random() * 50) + ',' + Math.round(94 + Math.random() * 46) + ',' + Math.round(86 + Math.random() * 40) + ',.34)';
      x.beginPath(); x.ellipse(sx, sy, sr, sr * .7, Math.random() * 3, 0, 6.3); x.fill();
    }
    speckle(x, S, S, 2600, .04);
    return tex(c);
  }
  TEX.twig = texTwig(); TEX.wood = texWood(); TEX.stone = texStone();
  TEX.metal = texMetal(); TEX.armor = texArmor();
  // 第二套纹理：同一面墙也不会撞花纹
  TEX.twig2 = texTwig(); TEX.wood2 = texWood(); TEX.stone2 = texStone();
  TEX.metal2 = texMetal(); TEX.armor2 = texArmor();
  var NRM = {};
  ['wood', 'stone', 'metal', 'armor', 'wood2', 'stone2', 'metal2', 'armor2'].forEach(function (k) {
    NRM[k] = bumpOf(TEX[k].image, 2.6);
  });

  // ---------------- 场景 ----------------
  var canvas = document.getElementById('gl');
  var renderer = new THREE.WebGLRenderer({ canvas: canvas, antialias: true, powerPreference: 'high-performance' });
  renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
  // 上下文丢失（切后台/系统回收显存）：阻止默认行为并提示，恢复后重建绘制状态
  (function guardContext() {
    var lost = false;
    canvas.addEventListener('webglcontextlost', function (e) {
      e.preventDefault(); lost = true;
      try { toast('显卡上下文被回收，正在恢复…'); } catch (err) {}
    }, false);
    canvas.addEventListener('webglcontextrestored', function () {
      lost = false;
      try {
        renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
        if (typeof markDirty === 'function') markDirty();
        if (typeof updateCamera === 'function') updateCamera();
        toast('画面已恢复');
      } catch (err) { location.reload(); }
    }, false);
    document.addEventListener('visibilitychange', function () {
      // 回前台时上下文已丢但没收到 restored：直接重载，避免白屏
      if (!document.hidden && lost) { setTimeout(function () { if (lost) location.reload(); }, 1500); }
    }, false);
  })();
  renderer.shadowMap.enabled = true;
  renderer.shadowMap.type = THREE.PCFSoftShadowMap;
  if ('outputColorSpace' in renderer && THREE.SRGBColorSpace) renderer.outputColorSpace = THREE.SRGBColorSpace;
  else if (THREE.sRGBEncoding) renderer.outputEncoding = THREE.sRGBEncoding;
  if (THREE.ACESFilmicToneMapping) { renderer.toneMapping = THREE.ACESFilmicToneMapping; renderer.toneMappingExposure = 1.06; }

  // ---------------- 1.42.0（#3773–#3780）：中英双语 ----------------
  // 词典以「中文原文」为键，英文为值；DOM 文本节点与 title/placeholder 都按它替换。
  var LANG = 'zh', LANG_KEY = 'ik_h3d_lang';
  var EN = {
    "建家模拟器": "Base Simulator",
    "照图": "Trace",
    "建造": "Build",
    "抄家": "Raid",
    "造价": "Cost",
    "木": "Wood",
    "石": "Stone",
    "金属": "Metal",
    "高金": "HQM",
    "树枝": "Twig",
    "装甲": "Armored",
    "稳": "Stable",
    "升级": "Upgrade",
    "拆除": "Demolish",
    "拖动": "Drag",
    "撤销": "Undo",
    "进屋": "Enter",
    "火力": "Turrets",
    "路线": "Route",
    "回放": "Replay",
    "层": "Layers",
    "存档": "Saves",
    "建筑": "Build",
    "部署": "Deploy",
    "模板": "Templates",
    "地基": "Foundation",
    "三角": "Triangle",
    "墙": "Wall",
    "门框": "Doorway",
    "门": "Door",
    "窗": "Window",
    "楼板": "Floor",
    "楼梯": "Stairs",
    "屋顶": "Roof",
    "梯子": "Ladder",
    "斜坡": "Ramp",
    "跳台": "Deck",
    "领地柜": "TC",
    "箱子": "Boxes",
    "炮塔": "Turret",
    "地雷": "Mine",
    "全部": "All",
    "本周热门": "Hot",
    "木屋": "Wood",
    "石屋": "Stone",
    "金属屋": "Metal",
    "带陷阱": "Traps",
    "双层": "2-Story",
    "车库": "Garage",
    "1-2 人": "1-2P",
    "3-4 人": "3-4P",
    "≤1 万硫": "≤10k S",
    "≥2.5 万硫": "≥25k S",
    "简单": "Easy",
    "中等": "Medium",
    "硬核": "Hard",
    "搜索模板": "Search templates",
    "搜索": "Search",
    "原地套": "Apply here",
    "点场地放": "Place",
    "存为我的模板": "Save as mine",
    "存平面图": "Save image",
    "我的模板": "My templates",
    "模板库": "Template library",
    "一层": "Floor 1",
    "全部层": "All floors",
    "整栋": "Whole",
    "只一层": "Only 1F",
    "不带部署": "Skip deploy",
    "套用范围": "Scope",
    "一键改造建议": "Quick fixes",
    "套用": "Apply",
    "已加": "Added",
    "难度": "Difficulty",
    "优点": "Pros",
    "缺点": "Cons",
    "人": "ppl",
    "进柜": "to TC",
    "回本": "payback",
    "关闭": "Close",
    "取消": "Cancel",
    "确定": "OK",
    "保存": "Save",
    "删除": "Delete",
    "重命名": "Rename",
    "分享": "Share",
    "导出": "Export",
    "导入": "Import",
    "复制": "Copy",
    "清空": "Clear",
    "更多": "More",
    "设置": "Settings",
    "语言": "Language",
    "中文": "Chinese",
    "英文": "English",
    "说明": "Notes",
    "注意": "Note",
    "提示": "Tip",
    "存档与编辑": "Saves & tools",
    "管理存档（3 槽）": "Save slots (3)",
    "分享码": "Share code",
    "导入码": "Import code",
    "镜像左右": "Mirror X",
    "复制一份": "Duplicate",
    "施工清单": "Build list",
    "房屋体检": "House check",
    "材料换算": "Materials",
    "存档槽": "Slots",
    "方案对图": "Plan diff",
    "补差执行": "Fix gaps",
    "部署物一览": "Deploy list",
    "楼层与批量": "Layers & batch",
    "地形": "Terrain",
    "拆家对照表": "Raid table",
    "生成海报": "Poster",
    "音效开 / 关": "Sound on/off",
    "极速模式": "Turbo",
    "退出极速": "Exit turbo",
    "设备适配": "Devices",
    "场上还没有房子": "Nothing on the lot yet",
    "已取消放置": "Placement cancelled",
    "点在地面上": "Tap the ground",
    "这套几乎不费硫": "This one barely costs sulfur",
    "场上没房子，没法比": "No house on the lot to compare",
    "比现在多": "more than now",
    "比现在省": "less than now",
    "硫和现在一样": "same sulfur as now",
    "离线模式 · 断网也能玩": "Offline ready",
    "有新版本，点此刷新": "New version — tap to refresh",
    "还没算出抄家路线": "No raid route yet",
    "搜房型：石屋 / 陷阱 / 车库…": "Search: stone / traps / garage…",
    "拖动建造：单指滑动直接铺，关掉则单指转视角": "Drag to build: one finger paints; off = orbit",
    "楼层与批量：锁层 / 复制层 / 清空层 / 整栋升降 / 连放": "Layers: lock / copy / clear / raise / chain",
    "升级材质": "Upgrade material",
    "第一人称进屋": "First-person walk-in",
    "炮塔射界": "Turret coverage",
    "最省炸家路线": "Cheapest raid route",
    "爆炸回放": "Blast replay",
    "存档与编辑": "Saves & tools",
    "离线模式 · 断网也能玩": "Offline — still playable",
    "单人": "solo",
    "造价 0": "Cost 0",
  };
  // 1.42.0（#3775）：带数字/变量的句式用正则翻，避免「只翻一半」
  var EN_RE = [
    [/^朝向 (\d+)$/, 'Face $1'],
    [/^(\d+) 层$/, 'Floor $1'],
    [/^(\d+) 人$/, '$1P'],
    [/^(\d+) 块$/, '$1 blocks'],
    [/^≈?([\d.]+k?) 硫$/, '≈$1 sulfur'],
    [/^已放下 (\d+)\/(\d+) 块.*$/, 'Placed $1/$2 blocks'],
    [/^按这个范围套 (\d+) 段构件 · 整栋 (\d+) 段$/, 'Scope $1 parts · whole $2 parts'],
    [/^(\d+) 段构件$/, '$1 parts'],
    [/^这个范围会套 (\d+) 块$/, 'this scope: $1 parts'],
    [/^我的基地 (\d+)$/, 'My base $1']
  ];
  // 句子里的中文单位/词，按整词替换（只动带边界的，别把「人」错切）
  var EN_FRAG = [
    [' 块', ' blocks'], [' 硫', ' sulfur'], [' 段构件', ' parts'],
    [' 人', ' ppl'], [' 格', ' cells'], [' 米', ' m'],
    ['单人', 'solo'], [' 秒', 's'], ['单层', 'single floor'], ['双层', 'two floor'], ['难度', 'Difficulty'],
    ['优点', 'Pros'], ['缺点', 'Cons'], ['进柜', 'to TC'], ['回本', 'payback']
  ];
  function trRe(k) {
    for (var i = 0; i < EN_RE.length; i++) {
      var m = EN_RE[i][0].exec(k);
      if (m) return EN_RE[i][1].replace(/\$(\d)/g, function (_, d) { return m[+d] || ''; });
    }
    return null;
  }
  function trFrag(k) {
    var out = k;
    for (var i = 0; i < EN_FRAG.length; i++) out = out.split(EN_FRAG[i][0]).join(EN_FRAG[i][1]);
    return out === k ? null : out;
  }
  // 1.43.0（#3781）：错误码统一带中英说明，不再只有一句中文
  var ERR = {
    'E-RANGE':   ['超出平地施工范围（半径 31m），往中间挪一点', 'Out of the 31m flat area — move toward the middle'],
    'E-SCOPE':   ['按当前范围一块都没选上，换个范围', 'Nothing in this scope — pick another'],
    'E-TPLMAX':  ['模板库满了（' + TPL_MY_MAX + ' 套），先在「我的模板」里删一套', 'Template slots full (' + TPL_MY_MAX + ') — delete one first'],
    'E-EMPTY':   ['场上还没有房子', 'Nothing built on the lot yet'],
    'E-GROUND':  ['点在地面上', 'Tap on the ground'],
    'E-EXIST':   ['这套和「%s」一模一样，不用重复存', 'Identical to "%s" — no need to save again'],
    'E-CELL':    ['这一格已经放了东西', 'This cell is already taken'],
    'E-COPY':    ['场上没房子，先从模板或存档来一套', 'No house yet — load a template or save first']
  };
  function err(code, a) {
    var e = ERR[code] || [String(code), String(code)];
    var txt = (LANG === 'en' ? e[1] : e[0]).replace('%s', a == null ? '' : a);
    toast(code + ' · ' + txt);
  }
  // 1.43.0（#3782）：单位做成可替换字典，换单位只改这一张表
  var UNIT = {
    sul:   ['硫', 'sulfur'],
    block: ['块', 'blocks'],
    cell:  ['格', 'cells'],
    ppl:   ['人', 'ppl'],
    sec:   ['秒', 's'],
    m:     ['米', 'm']
  };
  function U(k) {
    var u = UNIT[k] || [k, k];
    return LANG === 'en' ? u[1] : u[0];
  }
  function tr(s) {
    if (LANG !== 'en' || s == null) return s;
    var t = EN[s];
    if (t) return t;
    var r = trRe(String(s));
    if (r) return r;
    var k = String(s), n = k.length;
    if (n > 24) return s;
    var hit = null;
    for (var key in EN) {
      if (key.length >= 2 && k.indexOf(key) >= 0 && (!hit || key.length > hit.length)) hit = key;
    }
    return hit ? k.split(hit).join(EN[hit]) : s;
  }
  function loadLang() {
    var v = '';
    try { v = localStorage.getItem(LANG_KEY) || ''; } catch (e) {}
    if (!v) {
      var nl = (navigator.languages && navigator.languages[0]) || navigator.language || 'zh';
      v = /^zh/i.test(nl) ? 'zh' : 'en';
    }
    LANG = (v === 'en') ? 'en' : 'zh';
    return LANG;
  }
  function walkI18n(root) {
    if (!root || LANG !== 'en') return;
    var tw = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, null);
    var n, list = [];
    while ((n = tw.nextNode())) {
      var pn = n.parentNode && n.parentNode.nodeName;
      if (pn === 'SCRIPT' || pn === 'STYLE' || pn === 'TEXTAREA') continue;
      if (!n.nodeValue || !n.nodeValue.trim()) continue;
      list.push(n);
    }
    for (var i = 0; i < list.length; i++) {
      var t = list[i], raw = t.nodeValue, k = raw.trim();
      var en = EN[k];
      if (!en) en = trRe(k);
      if (!en) en = trFrag(k);
      if (!en) continue;
      if (t.__zh == null) t.__zh = raw;
      t.nodeValue = raw.replace(k, en);
    }
    var els = root.querySelectorAll ? root.querySelectorAll('[title],[placeholder],[aria-label]') : [];
    for (var j = 0; j < els.length; j++) {
      var attrs = ['title', 'placeholder', 'aria-label'];
      for (var m = 0; m < attrs.length; m++) {
        var v = els[j].getAttribute(attrs[m]);
        if (!v) continue;
        var e2 = EN[v.trim()];
        if (e2) els[j].setAttribute(attrs[m], e2);
      }
    }
  }
  function restoreZh() {
    if (!document.body) return;
    var tw = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null);
    var n, list = [];
    while ((n = tw.nextNode())) if (n.__zh != null) list.push(n);
    for (var i = 0; i < list.length; i++) { list[i].nodeValue = list[i].__zh; list[i].__zh = null; }
  }
  var _i18nT = 0;
  function applyLang() {
    if (!document.body) return;
    var isEN = LANG === 'en';
    document.documentElement.lang = isEN ? 'en' : 'zh-CN';
    document.body.classList.toggle('en', isEN);
    if (isEN) walkI18n(document.body); else restoreZh();
  }
  function setLang(v) {
    LANG = (v === 'en') ? 'en' : 'zh';
    try { localStorage.setItem(LANG_KEY, LANG); } catch (e) {}
    applyLang();
    try { if (document.getElementById('tplPanel')) buildTpl(); } catch (e) {}
    try { refreshHud(); refreshCost(); } catch (e) {}
  }
  function langSheet() {
    var h = '<h3>' + (LANG === 'en' ? 'Language' : '语言') + '</h3>' +
      '<p style="font-size:12px;opacity:.85;margin:0 0 8px">' +
      (LANG === 'en' ? 'Interface language. Chinese keeps all original wording.' : '界面语言。选英文后按钮、提示、海报都换英文；选中文恢复原文。') + '</p>' +
      '<div class="row"><button class="' + (LANG === 'zh' ? 'pri' : '') + '" onclick="window.__h3d.setLang(\'zh\')">中文</button>' +
      '<button class="' + (LANG === 'en' ? 'pri' : '') + '" onclick="window.__h3d.setLang(\'en\')">English</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">' + (LANG === 'en' ? 'Close' : '关闭') + '</button></div>';
    openSheet(h);
  }
  function startI18nObserver() {
    if (typeof MutationObserver === 'undefined') return;
    var mo = new MutationObserver(function () {
      if (LANG !== 'en' || _i18nT) return;
      _i18nT = setTimeout(function () { _i18nT = 0; walkI18n(document.body); }, 90);
    });
    mo.observe(document.body, { childList: true, subtree: true, characterData: true });
  }
  // 1.42.0（#3780）：日期统一格式，中文「12月29日 03:23」、英文「Dec 29, 03:23」
  var EN_MON = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
  function fmtDate(ts) {
    var d = ts ? new Date(ts) : new Date();
    if (isNaN(d.getTime())) return '';
    var hh = ('0' + d.getHours()).slice(-2), mm = ('0' + d.getMinutes()).slice(-2);
    if (LANG === 'en') return EN_MON[d.getMonth()] + ' ' + d.getDate() + ', ' + hh + ':' + mm;
    return (d.getMonth() + 1) + '月' + d.getDate() + '日 ' + hh + ':' + mm;
  }
  try {
    loadLang();
    applyLang();
    startI18nObserver();
  } catch (e) {}

  var scene = new THREE.Scene();
  var skyDome = null;
  (function sky() {
    // 真穹顶：抬头看到天顶深蓝，平视看到地平线的暖雾，跟相机俯仰联动
    var uni = {
      top: { value: new THREE.Color(0x1d4a7c) },
      mid: { value: new THREE.Color(0x3d76a6) },
      low: { value: new THREE.Color(0x9dbdd2) },
      hor: { value: new THREE.Color(0xcbd9dd) }
    };
    var mat = new THREE.ShaderMaterial({
      uniforms: uni, side: THREE.BackSide, depthWrite: false, fog: false,
      vertexShader: 'varying vec3 vP; void main(){ vP = position; gl_Position = projectionMatrix * modelViewMatrix * vec4(position,1.0); }',
      fragmentShader: [
        'uniform vec3 top; uniform vec3 mid; uniform vec3 low; uniform vec3 hor;',
        'varying vec3 vP;',
        'void main(){',
        '  float h = clamp(normalize(vP).y, -1.0, 1.0);',
        '  vec3 c;',
        '  if (h > 0.55) c = mix(mid, top, smoothstep(0.55, 1.0, h));',
        '  else if (h > 0.12) c = mix(low, mid, smoothstep(0.12, 0.55, h));',
        '  else c = mix(hor, low, smoothstep(-0.02, 0.12, h));',
        '  gl_FragColor = vec4(c, 1.0);',
        '}'
      ].join('\n')
    });
    skyDome = new THREE.Mesh(new THREE.SphereGeometry(600, 24, 16), mat);
    skyDome.frustumCulled = false;
    scene.add(skyDome);
    scene.background = new THREE.Color(0x9dbdd2);
  })();
  scene.fog = new THREE.Fog(0xc9d6d9, 130, 380);

  var camera = new THREE.PerspectiveCamera(42, 1, 0.1, 720);
  var cam = { yaw: 0.66, pitch: 0.40, dist: 24, tx: 0, ty: 1.4, tz: 0, ox: null, oy: null };

  scene.add(new THREE.HemisphereLight(0xd8ecff, 0x7c6c50, 0.40));
  scene.add(new THREE.AmbientLight(0x33445a, 0.10));
  var sun = new THREE.DirectionalLight(0xfff2d8, 5.1);
  sun.position.set(-20, 28, 26);
  var fill = new THREE.DirectionalLight(0x9ec8ff, 0.16);
  fill.position.set(-26, 14, -20);
  var rim = new THREE.DirectionalLight(0xffd6a0, 0.3);
  rim.position.set(-4, 9, -30);
  var frontFill = new THREE.DirectionalLight(0xfff4e2, 0.26);
  frontFill.position.set(6, 9, 30);
  var sideFill = new THREE.DirectionalLight(0xbcd4ea, 0.30);
  sideFill.position.set(34, 13, 6);
  scene.add(fill); scene.add(rim); scene.add(frontFill); scene.add(sideFill);
  sun.castShadow = true;
  sun.shadow.mapSize.set(2048, 2048);
  sun.shadow.camera.left = -17; sun.shadow.camera.right = 17;
  sun.shadow.camera.top = 17; sun.shadow.camera.bottom = -17;
  sun.shadow.camera.near = 1; sun.shadow.camera.far = 120;
  sun.shadow.bias = -0.00055; sun.shadow.normalBias = 0.022;
  sun.shadow.radius = 2.4;
  // 阴影范围跟着基地大小走：小基地 2048 贴图铺 34m，影子边缘干净不糊
  function fitShadow(r) {
    var half = Math.max(13, Math.min(52, r + 5));
    if (Math.abs(sun.shadow.camera.right - half) < 0.6) return;
    sun.shadow.camera.left = -half; sun.shadow.camera.right = half;
    sun.shadow.camera.top = half; sun.shadow.camera.bottom = -half;
    sun.shadow.camera.updateProjectionMatrix();
  }
  scene.add(sun);
  scene.add(sun.target);

  // 太阳光晕（纯程序贴图，无外部资源）
  (function sunGlow() {
    var S = 256, c = cv(S), x = c.getContext('2d');
    var g = x.createRadialGradient(S / 2, S / 2, 0, S / 2, S / 2, S / 2);
    g.addColorStop(0, 'rgba(255,246,224,.95)');
    g.addColorStop(.12, 'rgba(255,226,178,.62)');
    g.addColorStop(.36, 'rgba(255,190,120,.18)');
    g.addColorStop(1, 'rgba(255,170,90,0)');
    x.fillStyle = g; x.fillRect(0, 0, S, S);
    var t = new THREE.CanvasTexture(c);
    if (THREE.SRGBColorSpace) t.colorSpace = THREE.SRGBColorSpace;
    var sp = new THREE.Sprite(new THREE.SpriteMaterial({ map: t, transparent: true, depthWrite: false, blending: THREE.AdditiveBlending, fog: false }));
    sp.scale.set(70, 70, 1);
    sp.position.set(150, 190, 112);
    scene.add(sp);
  })();

  // 环境反射：用渐变天空生成 PMREM，金属/装甲不再像塑料
  try {
    var envScene = new THREE.Scene();
    var ec = cv(16, 256), ex = ec.getContext('2d');
    var eg = ex.createLinearGradient(0, 0, 0, 256);
    eg.addColorStop(0, '#a9c8e6'); eg.addColorStop(.55, '#cfdbe0');
    eg.addColorStop(.78, '#a8a892'); eg.addColorStop(1, '#6f7460');
    ex.fillStyle = eg; ex.fillRect(0, 0, 16, 256);
    var et = tex(ec); et.wrapS = et.wrapT = THREE.ClampToEdgeWrapping;
    envScene.add(new THREE.Mesh(new THREE.SphereGeometry(60, 20, 14),
      new THREE.MeshBasicMaterial({ map: et, side: THREE.BackSide })));
    var ball = new THREE.Mesh(new THREE.SphereGeometry(5, 12, 10),
      new THREE.MeshBasicMaterial({ color: 0xfff0d2 }));
    ball.position.set(22, 28, 16); envScene.add(ball);
    var pmrem = new THREE.PMREMGenerator(renderer);
    var envRT = pmrem.fromScene(envScene, 0.05);
    scene.environment = envRT.texture;
    pmrem.dispose();
  } catch (e) { /* 老设备没有 PMREM 就退回纯灯光 */ }

  var walkLight = new THREE.PointLight(0xffe7bd, 6, 20, 2);
  walkLight.position.set(0, 2, 0);
  scene.add(walkLight);

  // 地面
  var gtex = texGround(); gtex.repeat.set(110, 110); gtex.anisotropy = 8;
  var groundMat = new THREE.MeshStandardMaterial({ map: gtex, roughness: 1, metalness: 0, color: 0xffffff });
  // 缓坡地形：基地 34m 内压平（够放 10×10），外圈渐起伏，远处像丘陵
  function terrainY(x, z) {
    var r = Math.sqrt(x * x + z * z);
    var k = Math.max(0, Math.min(1, (r - 34) / 26));
    k = k * k * (3 - 2 * k);
    if (k <= 0) return 0;
    var h = Math.sin(x * 0.052) * Math.cos(z * 0.047) * 0.9 +
            Math.sin((x + z) * 0.081) * 0.45 +
            Math.cos((x - z) * 0.13) * 0.2;
    return h * k * 1.15;
  }
  var gGeo = new THREE.PlaneGeometry(400, 400, 96, 96);
  (function () {
    var pos = gGeo.attributes.position;
    for (var i = 0; i < pos.count; i++) {
      var gx = pos.getX(i), gy = pos.getY(i);
      // 平面未旋转：局部 y 就是世界 -z
      pos.setZ(i, terrainY(gx, -gy));
    }
    pos.needsUpdate = true;
    gGeo.computeVertexNormals();
  })();
  var ground = new THREE.Mesh(gGeo, groundMat);
  ground.rotation.x = -Math.PI / 2;
  ground.position.y = -0.012;
  ground.receiveShadow = true;
  scene.add(ground);

  // 基地施工地皮：把房子从“悬空网格”里拉回地面
  var dirtDecal = null, dirtMat = null;
  (function clearing() {
    var S = 512, c = cv(S), x = c.getContext('2d');
    // 不规则踩踏泥地：先铺一堆土斑，再用径向渐变当遮罩抠边
    x.clearRect(0, 0, S, S);
    var cx = S / 2, cy = S / 2;
    for (var b = 0; b < 42; b++) {
      var a = Math.random() * Math.PI * 2, d = Math.pow(Math.random(), .7) * S * 0.33;
      var rx = S * (0.07 + Math.random() * 0.1), ry = rx * (0.6 + Math.random() * 0.7);
      var px = cx + Math.cos(a) * d, py = cy + Math.sin(a) * d;
      var gg = x.createRadialGradient(px, py, 0, px, py, rx);
      var tint = 0.72 + Math.random() * 0.12;
      gg.addColorStop(0, 'rgba(' + Math.round(86 * tint) + ',' + Math.round(72 * tint) + ',' + Math.round(52 * tint) + ',.9)');
      gg.addColorStop(.7, 'rgba(70,60,44,.55)');
      gg.addColorStop(1, 'rgba(64,56,42,0)');
      x.save(); x.translate(px, py); x.rotate(Math.random() * 3); x.scale(1, ry / rx);
      x.fillStyle = gg; x.beginPath(); x.arc(0, 0, rx, 0, 6.3); x.fill(); x.restore();
    }
    // 碎石与土粒
    for (var i = 0; i < 5200; i++) {
      var ang = Math.random() * 6.283, rr = Math.pow(Math.random(), .55) * S * 0.42;
      var sx = cx + Math.cos(ang) * rr, sy = cy + Math.sin(ang) * rr;
      var r0 = Math.random();
      if (r0 > .72) x.fillStyle = 'rgba(180,172,152,' + (.18 + Math.random() * .2).toFixed(2) + ')';
      else if (r0 > .3) x.fillStyle = 'rgba(34,28,20,' + (.12 + Math.random() * .18).toFixed(2) + ')';
      else x.fillStyle = 'rgba(120,110,86,' + (.1 + Math.random() * .15).toFixed(2) + ')';
      x.fillRect(sx, sy, 1 + Math.random() * 2.6, 1 + Math.random() * 2.6);
    }
    // 遮罩：椭圆渐隐边
    x.globalCompositeOperation = 'destination-in';
    x.save(); x.translate(cx, cy); x.scale(1, 0.82);
    var m = x.createRadialGradient(0, 0, S * 0.16, 0, 0, S * 0.44);
    m.addColorStop(0, 'rgba(0,0,0,.96)');
    m.addColorStop(.66, 'rgba(0,0,0,.72)');
    m.addColorStop(.88, 'rgba(0,0,0,.24)');
    m.addColorStop(1, 'rgba(0,0,0,0)');
    x.fillStyle = m; x.beginPath(); x.arc(0, 0, S * 0.44, 0, 6.3); x.fill(); x.restore();
    x.globalCompositeOperation = 'source-over';
    var t = new THREE.CanvasTexture(c);
    if (THREE.SRGBColorSpace) t.colorSpace = THREE.SRGBColorSpace;
    t.anisotropy = 4;
    dirtMat = new THREE.MeshStandardMaterial({ map: t, transparent: true, roughness: 1, metalness: 0, depthWrite: false });
    dirtDecal = new THREE.Mesh(new THREE.CircleGeometry(13.5, 64), dirtMat);
    dirtDecal.rotation.x = -Math.PI / 2;
    dirtDecal.position.y = 0.008;
    dirtDecal.renderOrder = 1;
    dirtDecal.receiveShadow = true;
    scene.add(dirtDecal);
  })();

  var grid = new THREE.GridHelper(96, 32, 0x47708f, 0x24374a);
  grid.position.y = 0.004;
  grid.material.transparent = true; grid.material.opacity = 0.08;
  grid.position.y = -9; scene.add(grid);

  // 远景不再放锥体山脊：雾把地平线糊匀，比一排假山干净
  // ---------------- 外景植被 / 岩石（实例化，不拖帧） ----------------
  var propGroup = null;
  // 草簇贴图/几何（外景与院子共用）
  var _tuftTex = null, _tuftGeo = null;
  function tuftTexture() {
    if (_tuftTex) return _tuftTex;
    var snowy = terrain === 'snow', beach = terrain === 'beach';
    var gc = cv(64), gx = gc.getContext('2d');
    for (var gi = 0; gi < 22; gi++) {
      var bx0 = 8 + Math.random() * 48, len0 = 22 + Math.random() * 34, lean0 = (Math.random() - .5) * 22;
      var gcol = snowy ? '210,224,238' : (beach ? '150,138,92' : '96,132,74');
      gx.strokeStyle = 'rgba(' + gcol + ',' + (.55 + Math.random() * .4).toFixed(2) + ')';
      gx.lineWidth = 1.2 + Math.random() * 1.6;
      gx.beginPath(); gx.moveTo(bx0, 64);
      gx.quadraticCurveTo(bx0 + lean0 * .5, 64 - len0 * .6, bx0 + lean0, 64 - len0); gx.stroke();
    }
    var t = new THREE.CanvasTexture(gc);
    if (THREE.SRGBColorSpace) t.colorSpace = THREE.SRGBColorSpace;
    _tuftTex = t;
    return t;
  }
  function tuftGeoPieces() {
    if (_tuftGeo) return _tuftGeo;
    var b1 = new THREE.PlaneGeometry(1.2, 1.0); b1.translate(0, .5, 0);
    var b2 = b1.clone(); b2.rotateY(Math.PI / 2);
    _tuftGeo = mergeGeos([b1, b2]);
    return _tuftGeo;
  }

  function buildScatter() {
    if (propGroup) {
      scene.remove(propGroup);
      propGroup.traverse(function (o) { if (o.geometry) o.geometry.dispose(); });
      propGroup = null;
    }
    propGroup = new THREE.Group();
    scene.add(propGroup);
    var seed = 9173;
    function rnd() { seed = (seed * 16807) % 2147483647; return seed / 2147483647; }
    function ring(rmin, rmax) {
      var a = rnd() * Math.PI * 2, d = rmin + rnd() * (rmax - rmin);
      return [Math.cos(a) * d, Math.sin(a) * d];
    }
    // 机位正面留空，景别堆在两侧和房子背后，避免树挡镜头
    var ca = cam.yaw;
    function angDiff(x, z) {
      var a = Math.atan2(x, z);
      return Math.abs(((a - ca + Math.PI * 3) % (Math.PI * 2)) - Math.PI);
    }
    function pick(rmin, rmax) {
      for (var k = 0; k < 10; k++) {
        var p = ring(rmin, rmax);
        if (angDiff(p[0], p[1]) > 1.15) return p;
      }
      return ring(rmin, rmax);
    }
    var snowy = terrain === 'snow', beach = terrain === 'beach';
    // 岩石
    var rockGeo = new THREE.DodecahedronGeometry(1, 0);
    var rockMat = new THREE.MeshStandardMaterial({ color: 0xffffff, roughness: .96, metalness: .02, flatShading: true, envMapIntensity: .25 });
    var rocks = new THREE.InstancedMesh(rockGeo, rockMat, 26);
    var m4 = new THREE.Matrix4(), q = new THREE.Quaternion(), v3 = new THREE.Vector3(), sc = new THREE.Vector3();
    var col = new THREE.Color();
    for (var i = 0; i < 26; i++) {
      var p = pick(30, beach ? 33 : 60), s = .3 + rnd() * 1.0;
      v3.set(p[0], terrainY(p[0], p[1]) + s * .3 - .08, p[1]); q.setFromEuler(new THREE.Euler(rnd() * 3, rnd() * 6, rnd() * 3));
      sc.set(s * (0.8 + rnd() * .5), s * (0.55 + rnd() * .5), s * (0.8 + rnd() * .5));
      m4.compose(v3, q, sc); rocks.setMatrixAt(i, m4);
      var t0 = .7 + rnd() * .5;
      col.setRGB((snowy ? .82 : .56) * t0, (snowy ? .86 : .55) * t0, (snowy ? .92 : .51) * t0);
      rocks.setColorAt(i, col);
    }
    rocks.castShadow = rocks.receiveShadow = true;
    propGroup.add(rocks);
    // 树（雪原也留松树，只是积雪）
    if (!beach) {
      var trunkGeo = new THREE.CylinderGeometry(.16, .24, 2.0, 6);
      trunkGeo.translate(0, 1.0, 0);
      var leafGeo = mergeGeos([
        (function () { var g = new THREE.ConeGeometry(1.5, 2.4, 7); g.translate(0, 2.4, 0); return g; })(),
        (function () { var g = new THREE.ConeGeometry(1.15, 2.0, 7); g.translate(0, 3.6, 0); return g; })(),
        (function () { var g = new THREE.ConeGeometry(.72, 1.7, 7); g.translate(0, 4.7, 0); return g; })()
      ]);
      var trunkMat = new THREE.MeshStandardMaterial({ color: 0x4a3421, roughness: .95, envMapIntensity: .2 });
      var leafMat = new THREE.MeshStandardMaterial({ color: snowy ? 0xe6eef7 : 0x3d5f3c, roughness: .9, metalness: 0, flatShading: true, envMapIntensity: .25 });
      var nTree = 26;
      var trunks = new THREE.InstancedMesh(trunkGeo, trunkMat, nTree);
      var leaves = new THREE.InstancedMesh(leafGeo, leafMat, nTree);
      for (var t = 0; t < nTree; t++) {
        var pp = pick(34, 66), s2 = .8 + rnd() * .6;
        v3.set(pp[0], terrainY(pp[0], pp[1]) - 0.05, pp[1]); q.setFromEuler(new THREE.Euler(0, rnd() * 6.3, 0)); sc.set(s2, s2 * (0.9 + rnd() * .25), s2);
        m4.compose(v3, q, sc);
        trunks.setMatrixAt(t, m4); leaves.setMatrixAt(t, m4);
      }
      trunks.castShadow = leaves.castShadow = true; leaves.receiveShadow = true;
      propGroup.add(trunks); propGroup.add(leaves);
    }
    // 灌木
    var bushGeo = new THREE.IcosahedronGeometry(1, 1);
    var bushMat = new THREE.MeshStandardMaterial({ color: snowy ? 0xcfdce8 : (beach ? 0x5d6040 : 0x33573a), roughness: .95, flatShading: true, envMapIntensity: .2 });
    var bushes = new THREE.InstancedMesh(bushGeo, bushMat, 24);
    for (var b = 0; b < 24; b++) {
      var pb = pick(19, beach ? 33 : 50), sb = .45 + rnd() * .8;
      v3.set(pb[0], terrainY(pb[0], pb[1]) + sb * .38, pb[1]); q.setFromEuler(new THREE.Euler(0, rnd() * 6.3, 0)); sc.set(sb, sb * .72, sb);
      m4.compose(v3, q, sc); bushes.setMatrixAt(b, m4);
    }
    bushes.castShadow = bushes.receiveShadow = true;
    propGroup.add(bushes);
    // 草丛：两片交叉面 + alpha 贴图，比锥体自然
    var gc = cv(64), gx = gc.getContext('2d');
    for (var gi = 0; gi < 22; gi++) {
      var bx0 = 8 + Math.random() * 48, len0 = 22 + Math.random() * 34, lean0 = (Math.random() - .5) * 22;
      var gcol = snowy ? '210,224,238' : (beach ? '150,138,92' : '96,132,74');
      gx.strokeStyle = 'rgba(' + gcol + ',' + (.55 + Math.random() * .4).toFixed(2) + ')';
      gx.lineWidth = 1.2 + Math.random() * 1.6;
      gx.beginPath(); gx.moveTo(bx0, 64);
      gx.quadraticCurveTo(bx0 + lean0 * .5, 64 - len0 * .6, bx0 + lean0, 64 - len0); gx.stroke();
    }
    var bladeTex = new THREE.CanvasTexture(gc);
    if (THREE.SRGBColorSpace) bladeTex.colorSpace = THREE.SRGBColorSpace;
    var b1 = new THREE.PlaneGeometry(1.2, 1.0); b1.translate(0, .5, 0);
    var b2 = b1.clone(); b2.rotateY(Math.PI / 2);
    var tuftGeo = mergeGeos([b1, b2]);
    var tuftMat = new THREE.MeshStandardMaterial({
      map: bladeTex, transparent: true, alphaTest: .42, side: THREE.DoubleSide,
      roughness: 1, metalness: 0, envMapIntensity: .15
    });
    var tufts = new THREE.InstancedMesh(tuftGeo, tuftMat, 120);
    for (var g2 = 0; g2 < 120; g2++) {
      var pg = ring(13, beach ? 32 : 40), sg = .8 + rnd() * .9;
      v3.set(pg[0], terrainY(pg[0], pg[1]) + 0.01, pg[1]); q.setFromEuler(new THREE.Euler(0, rnd() * 6.3, 0)); sc.set(sg, sg, sg);
      m4.compose(v3, q, sc); tufts.setMatrixAt(g2, m4);
    }
    tufts.receiveShadow = true;
    propGroup.add(tufts);
  }

  // 建筑接地阴影：让房子压在泥地上，而不是飘着
  var groundShadow = null, groundShadowTex = null;
  function shadowTex() {
    var S = 256, c = cv(S), x = c.getContext('2d');
    var g = x.createRadialGradient(S / 2, S / 2, S * 0.08, S / 2, S / 2, S * 0.5);
    g.addColorStop(0, 'rgba(0,0,0,.62)');
    g.addColorStop(.55, 'rgba(0,0,0,.34)');
    g.addColorStop(1, 'rgba(0,0,0,0)');
    x.fillStyle = g; x.fillRect(0, 0, S, S);
    var t = new THREE.CanvasTexture(c);
    if (THREE.SRGBColorSpace) t.colorSpace = THREE.SRGBColorSpace;
    return t;
  }
  function updateGroundShadow() {
    var minX = 1e9, maxX = -1e9, minZ = 1e9, maxZ = -1e9, n = 0;
    state.pieces.forEach(function (p) {
      if (!p.mesh) return;
      n++;
      minX = Math.min(minX, p.x); maxX = Math.max(maxX, p.x + 1);
      minZ = Math.min(minZ, p.z); maxZ = Math.max(maxZ, p.z + 1);
    });
    if (!groundShadow) {
      groundShadowTex = shadowTex();
      groundShadow = new THREE.Mesh(new THREE.PlaneGeometry(1, 1),
        new THREE.MeshBasicMaterial({ map: groundShadowTex, transparent: true, opacity: 0.4, depthWrite: false }));
      groundShadow.rotation.x = -Math.PI / 2;
      groundShadow.renderOrder = 1;
      scene.add(groundShadow);
    }
    groundShadow.visible = n > 0;
    if (!n) return;
    var w = (maxX - minX) * CELL + 4, d = (maxZ - minZ) * CELL + 4;
    groundShadow.scale.set(w, d, 1);
    groundShadow.position.set((minX + maxX) / 2 * CELL, 0.02, (minZ + maxZ) / 2 * CELL);
  }

  // ---------------- 几何 ----------------
  // 1.21.0（清单 #2850）：箱子名字标签——宽条文字精灵，浮在箱子上面
  function nameSprite(text) {
    var fs = 26, pad = 12;
    var c = document.createElement('canvas'), g = c.getContext('2d');
    g.font = '600 ' + fs + 'px -apple-system,"PingFang SC",sans-serif';
    var w = Math.max(64, Math.ceil(g.measureText(text).width) + pad * 2), h = fs + pad * 2;
    c.width = w; c.height = h; g = c.getContext('2d');
    g.font = '600 ' + fs + 'px -apple-system,"PingFang SC",sans-serif';
    var r = h / 2;
    g.beginPath();
    g.moveTo(r, 1); g.lineTo(w - r, 1); g.arc(w - r, r, r - 1, -Math.PI / 2, Math.PI / 2);
    g.lineTo(r, h - 1); g.arc(r, r, r - 1, Math.PI / 2, -Math.PI / 2);
    g.closePath();
    g.fillStyle = 'rgba(7,12,20,.86)'; g.fill();
    g.lineWidth = 2; g.strokeStyle = 'rgba(127,214,255,.55)'; g.stroke();
    g.fillStyle = '#dff1ff'; g.textAlign = 'center'; g.textBaseline = 'middle';
    g.fillText(text, w / 2, h / 2 + 1);
    var t = new THREE.CanvasTexture(c);
    if (THREE.SRGBColorSpace) t.colorSpace = THREE.SRGBColorSpace;
    var sp = new THREE.Sprite(new THREE.SpriteMaterial({ map: t, transparent: true, depthTest: false, depthWrite: false }));
    var k = 0.62 / h;                       // 约 0.6m 高的标签，别再糊住半个屏
    sp.scale.set(w * k, h * k, 1);
    sp.renderOrder = 9;
    return sp;
  }
  function refreshBoxLabel(p) {
    if (!p || !p.mesh) return;
    if (p._lbl) { p.mesh.remove(p._lbl); if (p._lbl.material.map) p._lbl.material.map.dispose(); p._lbl.material.dispose(); p._lbl = null; }
    if (!p.name) return;
    var sp = nameSprite(p.name);
    sp.position.set(0, 0.7, 0);
    p.mesh.add(sp);
    p._lbl = sp;
  }

  // 1.21.0（清单 #2847 / #2848）：部署物有效半径圈 + 炮塔扇形射界预览
  var dvRing = null, dvFanG = null;
  function ensureDeployPreview() {
    if (dvRing) return;
    dvRing = new THREE.Mesh(new THREE.RingGeometry(0.985, 1, 96),
      new THREE.MeshBasicMaterial({ color: 0x7fd6ff, transparent: true, opacity: .55, side: THREE.DoubleSide, depthWrite: false }));
    dvRing.rotation.x = -Math.PI / 2; dvRing.visible = false;
    scene.add(dvRing);
    var fan = new THREE.Mesh(new THREE.CircleGeometry(1, 56, -Math.PI / 3, Math.PI * 2 / 3),
      new THREE.MeshBasicMaterial({ color: 0xffb64d, transparent: true, opacity: .3, side: THREE.DoubleSide, depthWrite: false }));
    fan.rotation.x = -Math.PI / 2;
    dvFanG = new THREE.Group(); dvFanG.add(fan); dvFanG.visible = false;
    scene.add(dvFanG);
  }
  function deployPreview(p, on) {
    ensureDeployPreview();
    if (!on || !p || !isDeploy(p.kind)) { dvRing.visible = false; dvFanG.visible = false; return; }
    var pos = posOf(p);
    var r = p.kind === 'tc' ? TC_R : (p.kind === 'turret' ? DEPLOY_MAP.turret.range : 0);
    if (!r) { dvRing.visible = false; dvFanG.visible = false; return; }
    // 地基顶面在 0.3，圈和扇区要画在上面，否则被楼板整个盖住看不见
    var yy = (p.l || 0) * H + 0.34;
    dvRing.visible = true;
    dvRing.position.set(pos.x, yy, pos.z);
    dvRing.scale.set(r, r, 1);
    if (p.kind === 'turret') {
      dvFanG.visible = true;
      dvFanG.position.set(pos.x, yy + 0.02, pos.z);
      dvFanG.scale.set(r, 1, r);
      dvFanG.rotation.y = (1 - (p.d || 0)) * (Math.PI / 2);
    } else dvFanG.visible = false;
  }

  function box(w, h, d, x, y, z) {
    var g = new THREE.BoxGeometry(w, h, d);
    g.translate(x || 0, y || 0, z || 0);
    return g;
  }
  function cyl(r1, r2, h, y) {
    var g = new THREE.CylinderGeometry(r1, r2, h, 14);
    g.translate(0, y || 0, 0);
    return g;
  }
  function mergeGeos(list) {
    var vc = 0, ic = 0, i;
    for (i = 0; i < list.length; i++) { vc += list[i].attributes.position.count; ic += list[i].index.count; }
    var pos = new Float32Array(vc * 3), nor = new Float32Array(vc * 3);
    var idx = vc > 65535 ? new Uint32Array(ic) : new Uint16Array(ic);
    var vo = 0, io = 0;
    for (i = 0; i < list.length; i++) {
      var g = list[i];
      pos.set(g.attributes.position.array, vo * 3);
      nor.set(g.attributes.normal.array, vo * 3);
      var ix = g.index.array;
      for (var j = 0; j < ix.length; j++) idx[io + j] = ix[j] + vo;
      vo += g.attributes.position.count; io += ix.length;
      g.dispose();
    }
    var out = new THREE.BufferGeometry();
    out.setAttribute('position', new THREE.BufferAttribute(pos, 3));
    out.setAttribute('normal', new THREE.BufferAttribute(nor, 3));
    out.setIndex(new THREE.BufferAttribute(idx, 1));
    return out;
  }
  function triGeo(corner) {
    var pts = [
      [[0, 0], [CELL, 0], [0, CELL]],
      [[CELL, 0], [CELL, CELL], [0, 0]],
      [[CELL, CELL], [0, CELL], [CELL, 0]],
      [[0, CELL], [0, 0], [CELL, CELL]]
    ][corner] || [[0, 0], [CELL, 0], [0, CELL]];
    var s = new THREE.Shape();
    s.moveTo(pts[0][0], -pts[0][1]);
    s.lineTo(pts[1][0], -pts[1][1]);
    s.lineTo(pts[2][0], -pts[2][1]);
    var g = new THREE.ExtrudeGeometry(s, { depth: 0.3, bevelEnabled: false });
    g.rotateX(-Math.PI / 2);
    g.translate(-CELL / 2, 0.3, CELL / 2);
    return g;
  }
  function deployGeo(kind) {
    if (kind === 'tc') return mergeGeos([
      box(0.9, 0.76, 0.66, 0, 0.5, 0),        // 柜体
      box(0.96, 0.08, 0.72, 0, 0.92, 0),      // 顶盖
      box(0.14, 0.14, 0.03, 0, 0.58, 0.34),   // 柜门板
      box(0.09, 0.34, 0.09, -0.34, 0.17, -0.24),
      box(0.09, 0.34, 0.09, 0.34, 0.17, -0.24),
      box(0.09, 0.34, 0.09, -0.34, 0.17, 0.24),
      box(0.09, 0.34, 0.09, 0.34, 0.17, 0.24)
    ]);
    if (kind === 'box') return mergeGeos([
      box(0.92, 0.62, 0.66, 0, 0.33, 0),
      box(0.96, 0.07, 0.7, 0, 0.67, 0),
      box(0.94, 0.05, 0.68, 0, 0.2, 0),
      box(0.3, 0.1, 0.04, 0, 0.74, 0)
    ]);
    if (kind === 'turret') return mergeGeos([
      cyl(0.42, 0.50, 0.18, 0.09),            // 三脚底盘
      cyl(0.12, 0.16, 0.50, 0.40),            // 立柱
      box(0.46, 0.30, 0.50, 0, 0.80, 0),      // 机头
      box(0.12, 0.12, 0.66, 0, 0.84, 0.42),   // 炮管
      box(0.14, 0.06, 0.12, 0, 0.98, 0.14),   // 顶部瞄准镜
      box(0.20, 0.18, 0.22, -0.30, 0.74, -0.08), // 侧挂弹箱
      cyl(0.015, 0.015, 0.42, 1.10)           // 天线
    ]);
    if (kind === 'trap') return mergeGeos([
      cyl(0.44, 0.44, 0.06, 0.03),
      cyl(0.1, 0.1, 0.1, 0.09)
    ]);
    return box(0.6, 0.6, 0.6, 0, 0.3, 0);
  }
  function partGeo(kind, sub) {
    if (DEPLOY_MAP[kind]) return deployGeo(kind);
    if (kind === 'foundation') return box(CELL, 0.3, CELL, 0, 0.15, 0);
    // 1.55.0（#3883）：支柱——0.46 见方的柱身 + 上下托盘，撑上层楼板用
    if (kind === 'pillar') return mergeGeos([
      box(0.46, H, 0.46, 0, 0, 0),
      box(0.78, 0.16, 0.78, 0, -H / 2 + 0.08, 0),
      box(0.62, 0.14, 0.62, 0, H / 2 - 0.07, 0)
    ]);
    if (kind === 'tri') return triGeo(sub | 0);
    if (kind === 'floor') return box(CELL, 0.15, CELL, 0, 0, 0);
    if (kind === 'wall') return mergeGeos([
      box(CELL, H, 0.16, 0, 0, 0),
      box(CELL, 0.11, 0.27, 0, H / 2 - 0.055, 0),
      box(CELL, 0.09, 0.23, 0, -H / 2 + 0.045, 0),
      box(0.15, H, 0.25, -CELL / 2 + 0.075, 0, 0),
      box(0.15, H, 0.25, CELL / 2 - 0.075, 0, 0)
    ]);
    if (kind === 'floor') return mergeGeos([
      box(CELL, 0.15, CELL, 0, 0, 0),
      box(CELL, 0.1, 0.14, 0, -0.115, -CELL / 2 + 0.07),
      box(CELL, 0.1, 0.14, 0, -0.115, CELL / 2 - 0.07)
    ]);
    if (kind === 'doorway') return mergeGeos([
      box(0.28, H, 0.2, -CELL / 2 + 0.14, 0, 0),
      box(0.28, H, 0.2, CELL / 2 - 0.14, 0, 0),
      box(CELL, 0.55, 0.2, 0, H / 2 - 0.275, 0)
    ]);
    if (kind === 'window') return mergeGeos([
      box(CELL, 1.0, 0.18, 0, -H / 2 + 0.5, 0),
      box(CELL, 0.85, 0.18, 0, H / 2 - 0.425, 0),
      box(0.42, 1.15, 0.18, -CELL / 2 + 0.21, 0.08, 0),
      box(0.42, 1.15, 0.18, CELL / 2 - 0.21, 0.08, 0)
    ]);
    if (kind === 'door') {
      // 木板门：五块竖板 + 两道横撑 + 门把手，避免一整块"木板贴片"的廉价感
      var parts = [], pi;
      for (pi = 0; pi < 5; pi++) {
        parts.push(box(0.205, 2.26, 0.085, -0.62 - 0.92 + 0.215 + pi * 0.222, -0.32, (pi % 2) ? 0.006 : -0.006));
      }
      parts.push(box(1.10, 0.13, 0.13, -0.62, 0.52, 0));
      parts.push(box(1.10, 0.13, 0.13, -0.62, -1.12, 0));
      parts.push(box(0.07, 0.07, 0.15, -0.22, -0.36, 0.11));
      parts.push(box(0.10, 0.26, 0.03, -0.24, -0.36, 0.04));
      return mergeGeos(parts);
    }
    if (kind === 'stairs') {
      var list = [];
      for (var i = 0; i < 8; i++) {
        var hgt = (i + 1) * (H / 8);
        list.push(box(CELL, hgt, CELL / 8, 0, -H / 2 + hgt / 2, -CELL / 2 + (i + 0.5) * (CELL / 8)));
      }
      return mergeGeos(list);
    }
    if (kind === 'ladder') {
      var lg = [];
      lg.push(box(0.1, H, 0.1, -0.42, 0, 0), box(0.1, H, 0.1, 0.42, 0, 0));
      for (var ri = 0; ri < 9; ri++) lg.push(box(0.94, 0.07, 0.07, 0, -H / 2 + 0.18 + ri * (H - 0.36) / 8, 0));
      return mergeGeos(lg);
    }
    if (kind === 'ramp') {
      var rg = box(CELL, 0.16, CELL * 1.5, 0, 0, 0);
      rg.rotateX(-0.54); rg.translate(0, H / 2 - 0.5, 0);
      return rg;
    }
    if (kind === 'platform') return box(CELL, 0.18, CELL, 0, 0, 0);
    if (kind === 'roof') return box(CELL, 0.2, CELL, 0, 0, 0);
    return box(1, 1, 1);
  }

  var geoCache = {}, matCache = {};
  function boxUV(g, s) {
    s = s || 1.55;
    var pos = g.attributes.position, nor = g.attributes.normal;
    if (!pos || !nor) return g;
    var uv = new Float32Array(pos.count * 2);
    for (var i = 0; i < pos.count; i++) {
      var ax = Math.abs(nor.getX(i)), ay = Math.abs(nor.getY(i)), az = Math.abs(nor.getZ(i));
      var u, v;
      if (ay >= ax && ay >= az) { u = pos.getX(i); v = pos.getZ(i); }
      else if (ax >= az) { u = pos.getZ(i); v = pos.getY(i); }
      else { u = pos.getX(i); v = pos.getY(i); }
      uv[i * 2] = u / s; uv[i * 2 + 1] = v / s;
    }
    g.setAttribute('uv', new THREE.BufferAttribute(uv, 2));
    return g;
  }
  function geoOf(kind, sub) {
    var key = kind + ':' + (sub || 0);
    if (!geoCache[key]) geoCache[key] = boxUV(partGeo(kind, sub), kind === 'wall' || kind === 'foundation' ? 2.2 : 1.6);
    return geoCache[key];
  }
  function matOf(grade, unstable, variant) {
    var k = grade + (unstable ? ':u' : '') + ':' + (variant || 0);
    if (!matCache[k]) {
      var g = GRADES[grade];
      // 1.54.0 修：tint 表的键是材质 id，以前直接拿数字索引去查，永远落到白色
      var tint = { twig: 0xffe6c8, wood: 0xffd9ae, stone: 0xe6e3dc, sheet: 0xdfe9f2, armor: 0xcfd6de }[GRADES[grade] ? GRADES[grade].id : 'wood'] || 0xffffff;
      matCache[k] = new THREE.MeshStandardMaterial({
        map: TEX[g.tex + (variant ? '2' : '')], color: unstable ? 0xe0655c : tint,
        roughness: g.rough, metalness: g.metal,
        normalMap: NRM[g.tex + (variant ? '2' : '')] || null,
        normalScale: new THREE.Vector2(g.tex === 'stone' ? 1.1 : .8, g.tex === 'stone' ? 1.1 : .8),
        envMapIntensity: g.metal > .4 ? .75 : .5
      });
    }
    return matCache[k];
  }
  function matDeploy(kind) {
    var k = 'd:' + kind;
    if (!matCache[k]) {
      var woodish = (kind === 'tc' || kind === 'box');
      matCache[k] = new THREE.MeshStandardMaterial({
        map: woodish ? TEX.wood : TEX.metal,
        color: woodish ? 0xffe0b8 : 0x6f757c,
        roughness: woodish ? .85 : .58, metalness: woodish ? 0 : .18,
        envMapIntensity: woodish ? .3 : .3
      });
    }
    return matCache[k];
  }
  // #3882 孤悬块：洋红 + 自发光，和「支撑偏弱」的暗红区分开
  var dangCache = {};
  function dangMatOf(grade) {
    var k = 'd' + grade;
    if (!dangCache[k]) {
      var m = matOf(grade, true).clone();
      m.color = new THREE.Color(0xff2f6b);
      m.emissive = new THREE.Color(0x6b0024);
      m.emissiveIntensity = 0.75;
      m.roughness = 0.95; m.metalness = 0.02;
      dangCache[k] = m;
    }
    return dangCache[k];
  }
  var edgeCache = {}, edgeMat = new THREE.LineBasicMaterial({ color: 0x0a1018, transparent: true, opacity: 0.18 });
  function edgeOf(kind, sub) {
    var key = kind + ':' + (sub || 0);
    if (!edgeCache[key]) edgeCache[key] = new THREE.EdgesGeometry(geoOf(kind, sub), 25);
    return edgeCache[key];
  }
  var ghostMat = new THREE.MeshBasicMaterial({ color: 0x4fc08d, transparent: true, opacity: 0.42, depthWrite: false });

  // ---------------- 数据 ----------------
  var state = { pieces: [], index: {}, name: '我的基地', seq: 1 };
  var history = [], future = [];

  function isDeploy(kind) { return !!DEPLOY_MAP[kind]; }
  function keyOf(p) {
    if (isDeploy(p.kind)) return 'd:' + p.x + ',' + p.z + ',' + p.l + ':' + p.kind;
    if (p.kind === 'door') return 'dr:' + p.x + ',' + p.z + ',' + p.l + ',' + p.d;
    if (p.kind === 'wall' || p.kind === 'doorway' || p.kind === 'window')
      return 'w:' + p.x + ',' + p.z + ',' + p.l + ',' + p.d;
    if (p.kind === 'ladder') return 'ld:' + p.x + ',' + p.z + ',' + p.l + ',' + p.d;
    if (p.kind === 'tri') return 'c:' + p.x + ',' + p.z + ',' + p.l + ':tri' + (p.t | 0);
    return 'c:' + p.x + ',' + p.z + ',' + p.l + ':' + p.kind;
  }
  function cellKey(x, z, l, kind) { return 'c:' + x + ',' + z + ',' + l + ':' + kind; }
  function wallKey(x, z, l, d) { return 'w:' + x + ',' + z + ',' + l + ',' + d; }
  function doorKey(x, z, l, d) { return 'dr:' + x + ',' + z + ',' + l + ',' + d; }
  function at(key) { return state.index[key]; }
  function floorAt(x, z, l) {
    return at(cellKey(x, z, l, 'foundation')) || at(cellKey(x, z, l, 'platform')) ||
      at(cellKey(x, z, l, 'ramp')) || at(cellKey(x, z, l, 'floor')) || at(cellKey(x, z, l, 'stairs'));
  }

  function posOf(p) {
    var cx = p.x * CELL + CELL / 2, cz = p.z * CELL + CELL / 2, y = p.l * H;
    if (isDeploy(p.kind)) return { x: cx, y: y + 0.3, z: cz, rot: p.d ? p.d * (Math.PI / 2) : 0 };
    if (p.kind === 'wall' || p.kind === 'doorway' || p.kind === 'window' || p.kind === 'door' || p.kind === 'ladder') {
      var rot = p.kind === 'door' ? [0, Math.PI / 2, Math.PI, -Math.PI / 2][p.d] : [0, Math.PI / 2, Math.PI, -Math.PI / 2][p.d];
      var px = [cx, p.x * CELL + CELL, cx, p.x * CELL][p.d];
      var pz = [p.z * CELL, cz, p.z * CELL + CELL, cz][p.d];
      return { x: px, y: y + (p.kind === 'ladder' ? H / 2 + 0.02 : H / 2), z: pz, rot: rot };
    }
    if (p.kind === 'foundation') return { x: cx, y: y, z: cz, rot: 0 };
    if (p.kind === 'pillar') return { x: cx, y: y + H / 2 + 0.15, z: cz, rot: 0 };
    if (p.kind === 'floor') return { x: cx, y: y, z: cz, rot: 0 };
    if (p.kind === 'platform') return { x: cx, y: y + 0.09, z: cz, rot: 0 };
    if (p.kind === 'ramp') return { x: cx, y: y + H / 2 - 0.05, z: cz, rot: (p.d || 0) * (Math.PI / 2) };
    if (p.kind === 'stairs') return { x: cx, y: y + H / 2, z: cz, rot: (p.d || 0) * (Math.PI / 2) };
    if (p.kind === 'roof') return { x: cx, y: y + 0.1, z: cz, rot: 0 };
    if (p.kind === 'tri') return { x: cx, y: y, z: cz, rot: 0 };
    return { x: cx, y: y, z: cz, rot: 0 };
  }

  // ---------------- 1.45.0（#3802）：落块升起动画 ----------------
  var RISE = { on: true, list: [] };
  function risePush(mesh, y) {
    if (!RISE.on || !mesh) return;
    if (RISE.list.length > 220) return;            // 一次上千块的模板套用不排队，免得卡顿
    mesh.position.y = y - H * 0.96;
    RISE.list.push({ m: mesh, y: y, t: 0, d: 0.24 });
  }
  function stepRise(dt) {
    if (!RISE.list.length) return;
    for (var i = RISE.list.length - 1; i >= 0; i--) {
      var r = RISE.list[i];
      r.t += dt;
      var k = r.t / r.d;
      if (k >= 1) { r.m.position.y = r.y; RISE.list.splice(i, 1); continue; }
      var e = 1 - Math.pow(1 - k, 3);              // easeOutCubic：先快后缓，落地更有分量
      r.m.position.y = r.y - H * 0.96 * (1 - e);
    }
    markDirty();
  }

  function addPiece(p, silent) {
    // 平地施工范围：超过 31m 地面开始起伏，落上去会陷进土里
    var ccx = (p.x + 0.5) * CELL, ccz = (p.z + 0.5) * CELL;
    if (Math.hypot(ccx, ccz) > 31.5) {
      if (!silent) err('E-RANGE');
      return null;
    }
    p.id = state.seq++;
    p.key = keyOf(p);
    if (state.index[p.key]) return null;
    var dep = DEPLOY_MAP[p.kind];
    p.hp = p.hpMax = dep ? dep.hp : hpOf(p.kind, p.g);
    if (p.kind === 'turret') { p.power = p.power == null ? 100 : p.power; p.shots = p.shots == null ? 30 : p.shots; }
    var pos = posOf(p);
    var dg = p.kind === 'door' ? 1 : p.g;
    var hv = 0; for (var ci = 0; ci < p.key.length; ci++) hv = (hv * 31 + p.key.charCodeAt(ci)) | 0;
    var variant = Math.abs(hv) % 2; p._dv = variant;
    var mesh = new THREE.Mesh(geoOf(p.kind, p.t), dep ? matDeploy(p.kind) : matOf(dg, p.unstable, variant));
    mesh.position.set(pos.x, pos.y, pos.z);
    mesh.rotation.y = pos.rot;
    mesh.userData.piece = p;
    mesh.castShadow = true; mesh.receiveShadow = true;
    var eg = edgeOf(p.kind, p.t);
    if (eg) { var line = new THREE.LineSegments(eg, edgeMat); mesh.add(line); }
    scene.add(mesh);
    risePush(mesh, pos.y);
    p.mesh = mesh;
    randTint(p);                                   // #3848：调试时按格上色
    if (!silent) bldNote('add', p);                 // #3847：搭一块记一步
    state.pieces.push(p);
    state.index[p.key] = p;
    if (!silent && state.pieces.length > 800 && state.pieces.length > capWarned) {
      capWarned = state.pieces.length;         // #3837：每过 100 块提醒一次
      if (state.pieces.length % 100 < 2) toast(LANG === 'en' ? state.pieces.length + ' pieces · over 800 may lag' : '已经 ' + state.pieces.length + ' 块了，超过 800 块手机可能开始卡');
    }
    markStabAdd(p);
    if (!silent) recomputeSupport();
    // 1.52.0：开关开着时，新块（含读档重建的）马上补上 C4 发数与耐久条
    if (C4TAG.on) c4TagOf(p);
    if (HPBAR.on) hpBarOf(p);
    if (p.kind === 'foundation' || p.kind === 'floor') scheduleAO();
    return p;
  }
  function removePiece(p, silent) {
    if (!silent) bldNote('del', p);                 // #3847：拆一块也记一步
    var i = state.pieces.indexOf(p);
    if (i >= 0) state.pieces.splice(i, 1);
    delete state.index[p.key];
    if (p.mesh) { scene.remove(p.mesh); p.mesh = null; }
    markStabDel();
    if (!silent) recomputeSupport();
    if (p.kind === 'foundation' || p.kind === 'floor') scheduleAO();
  }
  function clearAll() {
    state.pieces.slice().forEach(function (p) { removePiece(p, true); });
    state.pieces = []; state.index = {}; state.seq = 1;
    raidLog.length = 0; raidBase = null;
    recomputeSupport(); refreshHud();
    _lastCostSul = null;
  }

  // ---------------- 领地柜保护圈 ----------------
  var TC_R = 10.5, tcRing = null;
  function tcPiece() { return state.pieces.filter(function (p) { return p.kind === 'tc'; })[0]; }
  function updateTcRing() {
    var tc = tcPiece();
    var out = 0;
    if (tc) {
      var cx = tc.x * CELL + CELL / 2, cz = tc.z * CELL + CELL / 2;
      state.pieces.forEach(function (p) {
        var px = p.x * CELL + CELL / 2, pz = p.z * CELL + CELL / 2;
        p.out = Math.hypot(px - cx, pz - cz) > TC_R + 0.01;
        if (p.out) out++;
      });
      if (!tcRing) {
        tcRing = new THREE.Group();
        var disc = new THREE.Mesh(new THREE.CircleGeometry(TC_R, 72),
          new THREE.MeshBasicMaterial({ color: 0x8fb8e0, transparent: true, opacity: 0.012, side: THREE.DoubleSide, depthWrite: false }));
        disc.rotation.x = -Math.PI / 2; disc.position.y = 0.03; tcRing.add(disc);
        var edge = new THREE.Mesh(new THREE.RingGeometry(TC_R - 0.16, TC_R, 96),
          new THREE.MeshBasicMaterial({ color: 0xa8c8e8, transparent: true, opacity: 0.11, side: THREE.DoubleSide, depthWrite: false }));
        edge.rotation.x = -Math.PI / 2; edge.position.y = 0.04; tcRing.add(edge);
        tcRing.renderOrder = 2;
        scene.add(tcRing);
      }
      tcRing.visible = true;
      tcRing.position.set(cx, 0, cz);
    } else if (tcRing) { tcRing.visible = false; out = 0; }
    return out;
  }

  // ---------------- 战利品 / 回本 ----------------
  var LOOT = { poor: 320, mid: 1250, rich: 3200 };
  function lootOf(p) {
    if (p.kind !== 'box') return 0;
    if (p.loot == null) {
      var h = Math.abs((p.x * 73856093) ^ (p.z * 19349663) ^ (p.l * 83492791)) % 100;
      p.loot = h < 40 ? 'poor' : (h < 80 ? 'mid' : 'rich');
    }
    return LOOT[p.loot];
  }
  function totalLoot() {
    var v = 0;
    state.pieces.forEach(function (p) { v += lootOf(p); });
    return v;
  }

  // ---------------- 支撑 ----------------
  // ============ 1.56.0（#3885 #3888 #3892）：支撑算法收成一份纯函数 ============
  // 主线程与后台线程跑同一份代码（supportPure.toString() 注入 Worker），不会算出两个结果
  var STAB_STAT = { cache: 0, full: 0, local: 0 };
  var STAB = { decay: 1, span: 4, heat: false, solo: -1, ms: 0, wMs: 0, wLoad: 0, autoW: true, warn: true, skipWarn: false, free: false, fast: true, mode: 'full' };
  function nowMs() { return (typeof performance !== 'undefined' && performance.now) ? performance.now() : Date.now(); }
  function loadStabCfg() {
    try {
      var raw = localStorage.getItem('ik_h3d_stab');
      if (!raw) return;
      var o = JSON.parse(raw);
      if (o && o.decay >= 1 && o.decay <= 3) STAB.decay = o.decay | 0;
      if (o && o.span >= 1 && o.span <= 8) STAB.span = o.span | 0;
      if (o && typeof o.warn === 'boolean') STAB.warn = o.warn;
      if (o && typeof o.free === 'boolean') STAB.free = o.free;
      if (o && typeof o.fast === 'boolean') STAB.fast = o.fast;
    } catch (e) {}
  }
  function saveStabCfg() {
    try { localStorage.setItem('ik_h3d_stab', JSON.stringify({ decay: STAB.decay, span: STAB.span, warn: STAB.warn, free: STAB.free, fast: STAB.fast })); } catch (e) {}
  }
  /**
   * 纯函数：给一批块算支撑值（不碰 mesh、不碰全局 state）
   * P = [{ key, kind, x, z, l, sup }]，返回 { key: support }
   */
  function supportPure(P, decay) {
    var idx = {}, i, p, k;
    for (i = 0; i < P.length; i++) idx[P[i].key] = P[i];
    function ck(x, z, l, kind) { return 'c:' + x + ',' + z + ',' + l + ':' + kind; }
    function flr(x, z, l) {
      return idx[ck(x, z, l, 'foundation')] || idx[ck(x, z, l, 'platform')] ||
        idx[ck(x, z, l, 'ramp')] || idx[ck(x, z, l, 'floor')] || idx[ck(x, z, l, 'stairs')] || null;
    }
    var DEP = { tc: 1, box: 1, turret: 1, trap: 1 };
    for (i = 0; i < P.length; i++) {
      p = P[i];
      p.sup = p.fz ? (typeof p.sup === 'number' ? p.sup : -99)
        : (DEP[p.kind] ? 6 : ((p.kind === 'foundation' || p.kind === 'tri') ? 6 : -99));
    }
    var NB = [[1, 0], [-1, 0], [0, 1], [0, -1]];
    for (var it = 0; it < 60; it++) {
      var changed = false;
      for (i = 0; i < P.length; i++) {
        p = P[i];
        if (p.fz) continue;
        if (DEP[p.kind] || p.kind === 'foundation' || p.kind === 'tri') continue;
        var best = -99, q, nx, nz, dd;
        // #3901：木头传力差每层多掉一档，钢架传力好少掉一档，石/装甲照常
        var dEff = Math.max(1, decay + ((p.g | 0) === 1 ? 1 : 0) - ((p.g | 0) === 3 ? 1 : 0));
        var cg = flr(p.x, p.z, p.l);
        if (cg && cg !== p) best = Math.max(best, cg.sup - dEff);
        if (p.kind === 'pillar') {
          var pb = idx[ck(p.x, p.z, p.l - 1, 'pillar')];
          if (pb && pb !== p) best = Math.max(best, pb.sup - dEff);
        }
        var isFloor = (p.kind === 'floor' || p.kind === 'stairs' || p.kind === 'roof' || p.kind === 'platform' || p.kind === 'ramp');
        if (isFloor) {
          var below = flr(p.x, p.z, p.l - 1) || idx[ck(p.x, p.z, p.l - 1, 'pillar')];
          if (below) best = Math.max(best, below.sup - dEff);
          for (k = 0; k < 4; k++) {
            var pl = idx[ck(p.x + NB[k][0], p.z + NB[k][1], p.l - 1, 'pillar')];
            if (pl) best = Math.max(best, pl.sup - dEff);
          }
          for (k = 0; k < 4; k++) {
            nx = p.x + NB[k][0]; nz = p.z + NB[k][1];
            q = idx[ck(nx, nz, p.l, 'floor')] || idx[ck(nx, nz, p.l, 'stairs')] ||
              idx[ck(nx, nz, p.l, 'platform')] || idx[ck(nx, nz, p.l, 'ramp')];
            if (q) best = Math.max(best, q.sup - dEff);
          }
        }
        // #3892：#3893：连成一片的墙（含门框/窗/门）算同一结构，互相往上传导支撑
        if (p.kind === 'wall' || p.kind === 'doorway' || p.kind === 'window' || p.kind === 'door') {
          for (k = 0; k < 4; k++) {
            nx = p.x + NB[k][0]; nz = p.z + NB[k][1];
            for (dd = 0; dd < 4; dd++) {
              var wq = idx['w:' + nx + ',' + nz + ',' + p.l + ',' + dd] || idx['dr:' + nx + ',' + nz + ',' + p.l + ',' + dd];
              if (wq && wq !== p) best = Math.max(best, wq.sup - dEff);
            }
          }
        }
        if (best > p.sup) { p.sup = best; changed = true; }
      }
      if (!changed) break;
    }
    var out = {};
    for (i = 0; i < P.length; i++) out[P[i].key] = P[i].sup;
    return out;
  }
  function supList() {
    var out = [], i, p;
    for (i = 0; i < state.pieces.length; i++) {
      p = state.pieces[i];
      out.push({ key: p.key, kind: p.kind, x: p.x, z: p.z, l: p.l, g: (p.g | 0), sup: 0 });
    }
    return out;
  }
  function applySup(sup) {
    var i, p;
    for (i = 0; i < state.pieces.length; i++) {
      p = state.pieces[i];
      var v = sup[p.key];
      p.support = (v == null) ? -99 : v;
      if (isDeploy(p.kind)) { p.support = 6; continue; }
      p.stab = Math.max(0, Math.min(100, 100 + (p.support - 6) * 18));
      // 1.55.0（#3882）：孤悬——整块跟地基彻底断链（不是「支撑偏弱」，是根本没接上）
      p.dang = (!STAB.free && p.kind !== 'foundation' && p.kind !== 'tri' && p.support <= -50);
      if (!p.mesh || p._fade) continue;
      var want = p.dang ? dangMatOf(p.kind === 'door' ? 1 : p.g)
        : matOf(p.kind === 'door' ? 1 : p.g, p.support <= 0);
      if (p.mesh.material !== want) p.mesh.material = want;
      if (HEAT.on || FILT.g >= 0) { p._look = null; applyLook(p); }
    }
  }
  var SUPC = { sig: '', map: null };
  // #3903：只重算受影响区域（连续放块时，删除走全量）
  var SUPL = { add: [], del: false };
  function markStabAdd(p) {
    if (!p) return;
    SUPL.add.push({ x: p.x, z: p.z, l: p.l });
    if (SUPL.add.length > 8) SUPL.add = SUPL.add.slice(-8);
  }
  function markStabDel() { SUPL.del = true; }
  function supLocal(addCells) {
    var win = {}, i, p, k, q, dx, dz, dl;
    for (i = 0; i < addCells.length; i++) {
      for (dx = -3; dx <= 3; dx++) for (dz = -3; dz <= 3; dz++) for (dl = -4; dl <= 4; dl++) {
        win[(addCells[i].x + dx) + ',' + (addCells[i].z + dz) + ',' + (addCells[i].l + dl)] = 1;
      }
    }
    var inside = [], insideKey = {};
    for (i = 0; i < state.pieces.length; i++) {
      p = state.pieces[i];
      if (win[p.x + ',' + p.z + ',' + p.l]) { inside.push(p); insideKey[p.key] = 1; }
    }
    var P2 = [], frozen = {};
    function addSrc(src) {
      if (!src || insideKey[src.key] || frozen[src.key]) return;
      var v = SUPC.map[src.key];
      if (v == null) return;
      frozen[src.key] = 1;
      P2.push({ key: src.key, kind: src.kind, x: src.x, z: src.z, l: src.l, g: src.g, sup: v, fz: 1 });
    }
    var NB = [[1, 0], [-1, 0], [0, 1], [0, -1]];
    for (i = 0; i < inside.length; i++) {
      p = inside[i];
      addSrc(floorAt(p.x, p.z, p.l));
      addSrc(floorAt(p.x, p.z, p.l - 1));
      addSrc(at(cellKey(p.x, p.z, p.l - 1, 'pillar')));
      for (k = 0; k < 4; k++) {
        var nx = p.x + NB[k][0], nz = p.z + NB[k][1];
        addSrc(at(cellKey(nx, nz, p.l, 'floor')));
        addSrc(at(cellKey(nx, nz, p.l, 'stairs')));
        addSrc(at(cellKey(nx, nz, p.l, 'platform')));
        addSrc(at(cellKey(nx, nz, p.l, 'ramp')));
        addSrc(at(cellKey(nx, nz, p.l - 1, 'pillar')));
      }
    }
    for (i = 0; i < inside.length; i++) {
      P2.push({ key: inside[i].key, kind: inside[i].kind, x: inside[i].x, z: inside[i].z, l: inside[i].l, g: inside[i].g, sup: 0 });
    }
    var res = supportPure(P2, STAB.decay), n = 0;
    for (i = 0; i < inside.length; i++) {
      var kk = inside[i].key;
      if (frozen[kk]) continue;
      if (res[kk] != null) { SUPC.map[kk] = res[kk]; n++; }
    }
    return n;
  }
  function supSig(list) {
    var h = 5381, i, k;
    for (i = 0; i < list.length; i++) {
      k = list[i].key + '|' + (list[i].kind || '') + '|' + (list[i].g == null ? 0 : list[i].g);
      for (var j = 0; j < k.length; j++) h = ((h * 33) ^ k.charCodeAt(j)) | 0;
    }
    return list.length + ':' + (STAB.decay | 0) + ':' + h;
  }
  function recomputeSupport() {
    var t0 = nowMs();
    loadStabCfg();
    var list = supList(), sig = supSig(list), hit = (SUPC.sig === sig && SUPC.map);
    if (hit) {
      STAB.mode = 'cache'; STAB_STAT.cache++;
    } else if (STAB.fast && SUPC.map && !SUPL.del && SUPL.add.length && SUPL.add.length <= 6 && list.length > 120) {
      supLocal(SUPL.add);
      SUPC.sig = sig;
      STAB.mode = 'local'; STAB_STAT.local++;
    } else {
      SUPC.map = supportPure(list, STAB.decay);
      SUPC.sig = sig;
      STAB.mode = 'full'; STAB_STAT.full++;
    }
    SUPL.add.length = 0; SUPL.del = false;
    applySup(SUPC.map);
    STAB.ms = Math.max(1, Math.round(nowMs() - t0));
    refreshHud();
    refreshUnstable();
    refreshSolo();
  }
  // ---- #3888 大建筑把重算丢给后台线程 ----
  var stabW = null, stabJob = 0;
  function ensureStabWorker() {
    if (stabW || typeof Worker === 'undefined' || typeof Blob === 'undefined' || !URL.createObjectURL) return stabW;
    try {
      var src = 'var supportPure=' + supportPure.toString() + ';\n' +
        'onmessage=function(e){var d=e.data,t=Date.now();var r=supportPure(d.list,d.decay);' +
        'postMessage({id:d.id,sup:r,ms:Date.now()-t});};';
      stabW = new Worker(URL.createObjectURL(new Blob([src], { type: 'text/javascript' })));
    } catch (e) { stabW = null; }
    return stabW;
  }
  function stabAsync(cb) {
    var w = ensureStabWorker();
    if (!w) { if (cb) cb(null); return; }
    var id = ++stabJob, list = supList(), n0 = state.pieces.length;
    var onMsg = function (e) {
      if (!e.data || e.data.id !== id) return;
      w.removeEventListener('message', onMsg);
      if (state.pieces.length !== n0) { if (cb) cb(null); return; }   // 期间动过场景，结果作废
      applySup(e.data.sup);
      STAB.wMs = e.data.ms;
      refreshHud(); refreshUnstable(); refreshSolo();
      if (cb) cb(e.data);
    };
    w.addEventListener('message', onMsg);
    var t0 = nowMs();
    w.postMessage({ id: id, list: list, decay: STAB.decay });
    STAB.wLoad = 0;
    return t0;
  }
  // ---- #3886 稳定性热力图 ----
  var HEAT = { on: false }, heatCache = {};
  function heatMatOf(grade, stab) {
    var band = stab >= 82 ? 0 : (stab >= 50 ? 1 : 2);
    var k = 'h' + grade + ':' + band;
    if (!heatCache[k]) {
      var m = matOf(grade, 0).clone();
      m.color = new THREE.Color(band === 0 ? 0x46d98a : (band === 1 ? 0xf2c14e : 0xe4574f));
      m.emissive = new THREE.Color(band === 0 ? 0x0b3a22 : (band === 1 ? 0x3a2a06 : 0x3a0c0a));
      m.emissiveIntensity = 0.55;
      heatCache[k] = m;
    }
    return heatCache[k];
  }
  function toggleHeat() {
    HEAT.on = !HEAT.on;
    state.pieces.forEach(function (p) { if (p.mesh && !isDeploy(p.kind)) { p._look = null; applyLook(p); } });
    toast(HEAT.on ? '热力图：开（绿稳 / 黄偏弱 / 红危险）' : '热力图关了');
    if (sheetLast && document.getElementById('sheet').className.indexOf('on') >= 0) unsSheet();
  }
  // ---- #3889 结构分层视图 ----
  function refreshSolo() {
    var on = STAB.solo >= 0;
    state.pieces.forEach(function (p) {
      if (!p.mesh) return;
      p.mesh.visible = !on || (p.l | 0) === STAB.solo;
    });
  }
  function setDecay(d) {
    STAB.decay = d | 0; saveStabCfg();
    recomputeSupport();
    toast('支撑衰减 ×' + STAB.decay + ' · 重算 ' + STAB.ms + 'ms');
    unsSheet();
  }
  function setSpan(n) {
    STAB.span = n | 0; saveStabCfg();
    toast('悬挑上限 ' + STAB.span + ' 格');
    unsSheet();
  }
  function stabRun() {
    var n0 = state.pieces.length;
    var t0 = nowMs();
    stabAsync(function (res) {
      if (!res) return toast('这个环境跑不了后台线程，已用主线程算');
      unsSheet();
      toast('后台算完 ' + res.ms + 'ms（' + n0 + ' 块，主线程只等结果）');
    });
  }
  function weakChain() {
    var p = weakest();
    if (!p) return toast('场上还没有块');
    var path = chainShow(p);
    closeSheet();
    if (!path || path.length < 2) return toast('这块下面没有可追的承重链');
    var lines = path.map(function (q, i) {
      return '<div style="display:flex;gap:8px;padding:5px 0;border-top:1px solid rgba(255,255,255,.07);font-size:11.5px">' +
        '<span style="flex:0 0 16px;opacity:.55">' + (i + 1) + '</span>' +
        '<span style="flex:1">第 ' + (q.l + 1) + ' 层 · ' + nameOf(q.kind) + '</span>' +
        '<span style="opacity:.7">支撑 ' + (q.support <= -50 ? '—' : Math.max(0, q.support)) + '</span></div>';
    }).join('');
    openSheet('<h3>承重链</h3>' +
      '<p style="font-size:11.5px;opacity:.75;margin:0 0 8px">从这块一路往下追到地基，链路上任何一环被炸，上面就跟着塌。</p>' +
      lines +
      '<div class="row" style="margin-top:10px"><button class="sb" onclick="window.__h3d.clearChain();window.__h3d.unsSheet()">收起链路</button>' +
      '<button class="gray" onclick="window.__h3d.clearChain();window.__h3d.closeSheet()">关闭</button></div>');
  }
  function setSolo(l) {
    STAB.solo = (l == null ? -1 : (l | 0));
    refreshSolo();
    toast(STAB.solo < 0 ? '显示全部层' : ('只看第 ' + (STAB.solo + 1) + ' 层'));
    if (sheetLast && document.getElementById('sheet').className.indexOf('on') >= 0) unsSheet();
  }
  // 1.45.0（#3803）：悬空构件提示——没支撑的块会画红，HUD 给一条可点的警示
  function unstableList() {
    var out = [];
    for (var i = 0; i < state.pieces.length; i++) {
      var p = state.pieces[i];
      if (!isDeploy(p.kind) && p.support <= 0) out.push(p);
    }
    return out;
  }
  function refreshUnstable() {
    if (typeof DRILL !== 'undefined' && DRILL.on) drillTick();
    var el = document.getElementById('unsChip');
    if (!el) return;
    var n = unstableList().length;
    el.textContent = n ? (LANG === 'en' ? '⚠ ' + n + ' floating' : '⚠ ' + n + ' 块悬空') : '';
    el.style.display = n ? 'block' : 'none';
  }
  // ---- #3890 承重链：从这块往下追到地基 ----
  function chainOf(p) {
    var path = [], cur = p, guard = 0, NB = [[1, 0], [-1, 0], [0, 1], [0, -1]];
    var isFloor = function (q) { return q.kind === 'floor' || q.kind === 'stairs' || q.kind === 'roof' || q.kind === 'platform' || q.kind === 'ramp'; };
    while (cur && guard++ < 24) {
      path.push(cur);
      if (cur.kind === 'foundation' || cur.kind === 'tri') break;
      var cands = [];
      var cg = floorAt(cur.x, cur.z, cur.l);
      if (cg && cg !== cur) cands.push(cg);
      if (isFloor(cur)) {
        var below = floorAt(cur.x, cur.z, cur.l - 1);
        if (below) cands.push(below);
      }
      var pv = at(cellKey(cur.x, cur.z, cur.l - 1, 'pillar'));
      if (pv) cands.push(pv);
      for (var k = 0; k < 4; k++) {
        var nx = cur.x + NB[k][0], nz = cur.z + NB[k][1];
        var q = at(cellKey(nx, nz, cur.l, 'floor')) || at(cellKey(nx, nz, cur.l, 'stairs')) ||
          at(cellKey(nx, nz, cur.l, 'platform')) || at(cellKey(nx, nz, cur.l, 'ramp'));
        if (q) cands.push(q);
        var pl = at(cellKey(nx, nz, cur.l - 1, 'pillar'));
        if (pl) cands.push(pl);
        if (cur.kind === 'wall' || cur.kind === 'doorway' || cur.kind === 'window') {
          for (var d2 = 0; d2 < 4; d2++) {
            var wq = at(wallKey(nx, nz, cur.l, d2));
            if (wq) cands.push(wq);
          }
        }
      }
      var nxt = null, bv = cur.support;
      for (var j = 0; j < cands.length; j++) {
        if (cands[j] === cur) continue;
        if (cands[j].support > bv) { bv = cands[j].support; nxt = cands[j]; }
      }
      if (!nxt) break;
      cur = nxt;
    }
    return path;
  }
  var chainGrp = null;
  function clearChain() {
    if (!chainGrp) return;
    scene.remove(chainGrp);
    chainGrp = null;
    markDirty();
  }
  function chainShow(p) {
    clearChain();
    if (!p) return;
    var path = chainOf(p);
    var pts = [], i, q;
    for (i = 0; i < path.length; i++) {
      q = path[i];
      pts.push(new THREE.Vector3(q.x * CELL + CELL / 2, q.l * H + H / 2, q.z * CELL + CELL / 2));
    }
    if (pts.length < 2) return false;
    var grp = new THREE.Group();
    var geo = new THREE.BufferGeometry().setFromPoints(pts);
    var mat = new THREE.LineBasicMaterial({ color: 0x39e6ff, transparent: true, opacity: 0.98, depthTest: false });
    grp.add(new THREE.Line(geo, mat));
    var sg = new THREE.SphereGeometry(0.17, 12, 10);
    for (i = 0; i < pts.length; i++) {
      var dot = new THREE.Mesh(sg, new THREE.MeshBasicMaterial({ color: i === 0 ? 0xff4d6d : (i === pts.length - 1 ? ((path[i].kind === 'foundation' || path[i].kind === 'tri') ? 0x46d98a : 0xffa22e) : 0x39e6ff), depthTest: false, transparent: true, opacity: 0.99 }));
      dot.position.copy(pts[i]);
      dot.renderOrder = 9;
      grp.add(dot);
    }
    chainGrp = grp;
    scene.add(chainGrp);
    markDirty();
    return path;
  }
  // ---- #3887 一键加固建议：加一根柱子能救回几块 ----
  function reinforceScan() {
    var base = supportPure(supList(), STAB.decay);
    var seen = {}, cands = [];
    state.pieces.forEach(function (p) {
      if (p.kind !== 'foundation' && p.kind !== 'tri') return;
      var kk = p.x + ',' + p.z + ',' + p.l;
      if (seen[kk]) return;
      if (at(cellKey(p.x, p.z, p.l, 'pillar'))) return;   // 已经有柱子
      seen[kk] = 1;
      cands.push(p);
    });
    var out = [];
    for (var i = 0; i < cands.length && i < 18; i++) {
      var c = cands[i];
      var list = supList();
      list.push({ key: 'c:' + c.x + ',' + c.z + ',' + c.l + ':pillar', kind: 'pillar', x: c.x, z: c.z, l: c.l, sup: 0 });
      var sup = supportPure(list, STAB.decay);
      var gain = 0, fix = 0, low = 0;
      state.pieces.forEach(function (p) {
        var a = base[p.key] == null ? -99 : base[p.key], b = sup[p.key] == null ? -99 : sup[p.key];
        if (b > a) { gain += (b - a); if (a <= 0 && b > 0) fix++; }
        if (a <= 0) low++;
      });
      if (gain > 0) out.push({ x: c.x, z: c.z, l: c.l, gain: gain, fix: fix, low: low });
    }
    out.sort(function (a, b) { return b.fix - a.fix || b.gain - a.gain; });
    return out;
  }
  function reinforceSheet() {
    var list = reinforceScan();
    var h = '<h3>一键加固建议</h3>';
    if (!list.length) {
      h += '<p style="font-size:12.5px;opacity:.85">现在没有能靠加柱子救回来的块——要么全稳，要么缺的是地基而不是柱子。</p>' +
        '<div class="row"><button class="gray" onclick="window.__h3d.unsSheet()">回结构诊断</button></div>';
      return openSheet(h);
    }
    h += '<p style="font-size:11.5px;opacity:.75;margin:0 0 8px">按「加一根柱子能救回几块」排的，柱子落在该格地基上。</p>';
    list.slice(0, 6).forEach(function (r, i) {
      var t = (r.fix > 0 ? ('救回 <b>' + r.fix + '</b> 块') : ('支撑合计 +' + r.gain));
      h += '<div style="display:flex;align-items:center;gap:8px;padding:7px 0;border-top:1px solid rgba(255,255,255,.07)">' +
        '<span style="flex:0 0 20px;opacity:.6;font-size:11px">' + (i + 1) + '</span>' +
        '<span style="flex:1;font-size:12px">第 ' + (r.l + 1) + ' 层 · 格 (' + r.x + ', ' + r.z + ') → ' + t + '</span>' +
        '<button class="sb" style="flex:0 0 58px;height:30px;font-size:11px" onclick="window.__h3d.reinforceGo(' + r.x + ',' + r.z + ',' + r.l + ')">去放</button></div>';
    });
    h += '<div class="row" style="margin-top:10px"><button class="gray" onclick="window.__h3d.unsSheet()">回结构诊断</button></div>';
    openSheet(h);
  }
  function reinforceGo(x, z, l) {
    closeSheet();
    curPart = 'pillar'; tool = 'place';
    buildParts();
    cam.tx = x * CELL + CELL / 2; cam.tz = z * CELL + CELL / 2; cam.ty = l * H + 1.4;
    cam.pitch = 0.5; cam.dist = 14; placeCamera(); markDirty();
    toast('已切到支柱，镜头对准 (' + x + ', ' + z + ')');
  }
  // 1.55.0（#3881）：不光给总分，直接指出「最薄弱的一块」是哪块、缺什么
  function weakest() {
    var best = null, bs = 1e9;
    for (var i = 0; i < state.pieces.length; i++) {
      var p = state.pieces[i];
      if (isDeploy(p.kind) || !p.mesh) continue;
      var v = p.dang ? -1 : (p.support <= 0 ? 0 : p.stab);
      if (v < bs) { bs = v; best = p; }
    }
    return best;
  }
  function weakWhy(p) {
    if (!p) return '';
    if (p.kind === 'foundation' || p.kind === 'tri') return '地基，本身就满支撑';
    if (p.dang) return '跟地基彻底断链，孤悬在空中';
    if (p.support <= 0) return '下面和四周都没接上承重';
    return '支撑只有 ' + Math.max(0, p.support) + '/6，比常规少一档';
  }
  function weakFocus() {
    var p = weakest();
    if (!p) return toast(LANG === 'en' ? 'Nothing built yet' : '场上还没有块');
    closeSheet();
    cam.tx = p.x * CELL + CELL / 2; cam.tz = p.z * CELL + CELL / 2;
    cam.ty = Math.max(1.2, p.l * H + 1.2); cam.pitch = 0.42; cam.dist = 12;
    placeCamera(); markDirty();
    toast((LANG === 'en' ? 'Weakest: ' : '最薄弱：') + nameOf(p.kind) + ' · 第 ' + (p.l + 1) + ' 层');
  }
  // ============ 1.57.0（#3894）：拆这块会连带塌几块 ============
  function removeImpact(p) {
    if (!p) return 0;
    if (p.kind === 'tri' || isDeploy(p.kind)) return 0;
    var list = [], i, q;
    for (i = 0; i < state.pieces.length; i++) {
      q = state.pieces[i];
      if (q.key === p.key) continue;
      list.push({ key: q.key, kind: q.kind, x: q.x, z: q.z, l: q.l, g: (q.g | 0), sup: 0 });
    }
    var after = supportPure(list, STAB.decay), n = 0;
    for (i = 0; i < state.pieces.length; i++) {
      q = state.pieces[i];
      if (q.key === p.key) continue;
      var now = after[q.key];
      if (now == null) continue;
      if ((q.support > -50) && now <= -50) n++;
    }
    return n;
  }
  var ASKP = null;
  function fallWarnSheet(p, n) {
    ASKP = p;
    openSheet('<h3>拆之前先说清楚</h3>' +
      '<div style="background:rgba(240,163,94,.12);border-radius:12px;padding:10px 12px;margin:0 0 12px">' +
      '<div style="font-size:13.5px;line-height:1.7">拆掉这块 <b>' + nameOf(p.kind) + ' · 第 ' + (p.l + 1) + ' 层</b>，' +
      '会连带 <b style="color:#f0a35e">' + n + ' 块</b>跟着塌。</div>' +
      '<div style="font-size:11px;color:#9fb0c6;margin-top:5px">它们靠这块撑着，拆完就整片掉下来。</div></div>' +
      '<div class="row"><button class="pri" onclick="window.__h3d.delConfirm()">还是拆（连带 ' + n + ' 块）</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.delCancel()">先留着</button>' +
      '<button class="sb" onclick="window.__h3d.weakChain()">看承重链</button></div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.toggleWarn()">以后不再提醒（可在诊断里开回来）</button></div>');
  }
  function delConfirm() {
    var p = ASKP; ASKP = null; closeSheet();
    if (!p) return;
    doDelPiece(p);
  }
  function delCancel() { ASKP = null; closeSheet(); toast('没拆'); }
  function toggleWarn(v) {
    STAB.warn = (v == null) ? !STAB.warn : !!v;
    saveStabCfg();
    closeSheet();
    toast('塌方预警：' + (STAB.warn ? '开' : '关'));
    return STAB.warn;
  }
  function doDelPiece(pc) {
    if (!pc) return;
    pushHistory(); eraHist = true;
    delFlash(pc); snd('break'); vib(12);
    removePiece(pc); refreshCost();
    eraCnt++; lastEraCell = { x: pc.x, z: pc.z, l: pc.l };
  }
  // ============ 1.57.0（#3895）：结构快照，改造前后对比分数 ============
  var SNAPS = [], SNAP_MAX = 8;
  (function () {
    try {
      var a = JSON.parse(localStorage.getItem('ik_h3d_snaps') || '[]');
      if (Object.prototype.toString.call(a) === '[object Array]') SNAPS = a.slice(-SNAP_MAX);
    } catch (e) {}
  })();
  function snapPersist() { try { localStorage.setItem('ik_h3d_snaps', JSON.stringify(SNAPS.slice(-SNAP_MAX))); } catch (e) {} }
  function stabScore() {
    var n = state.pieces.length;
    if (!n) return 0;
    var sum = 0, bad = 0;
    for (var i = 0; i < n; i++) {
      var p = state.pieces[i];
      sum += Math.max(0, Math.min(100, p.stab || 0));
      if (p.dang) bad++;
    }
    return Math.max(0, Math.min(100, Math.round(sum / n - bad * 2)));
  }
  function snapCount() { return SNAPS.length; }
  function snapSave() {
    var d = 0;
    state.pieces.forEach(function (p) { if (p.dang) d++; });
    SNAPS.push({ t: Date.now(), n: state.pieces.length, sc: stabScore(), dang: d });
    if (SNAPS.length > SNAP_MAX) SNAPS.shift();
    snapPersist();
    toast('存了快照：' + SNAPS[SNAPS.length - 1].sc + ' 分');
    snapSheet();
    return SNAPS.length;
  }
  function snapDelAll() { SNAPS = []; snapPersist(); snapSheet(); return 0; }
  function snapSheet() {
    var now = stabScore(), n0 = state.pieces.length;
    var h = '<h3>结构快照</h3>' +
      '<p style="font-size:12px;opacity:.8;margin:0 0 10px">现在：<b>' + now + ' 分</b> · ' + n0 + ' 块。存一张，改造完再对比。</p>';
    if (!SNAPS.length) {
      h += '<p style="font-size:12.5px;opacity:.7">还没存过快照。</p>';
    } else {
      h += SNAPS.slice().reverse().map(function (s) {
        var d = now - s.sc;
        var col = d > 0 ? '#46d98a' : (d < 0 ? '#ff6b6b' : '#9fb0c6');
        var ds = (d > 0 ? '+' : '') + d;
        return '<div style="background:rgba(255,255,255,.05);border-radius:10px;padding:8px 11px;margin:0 0 7px;font-size:12px">' +
          '<b>' + s.sc + ' 分</b> · ' + s.n + ' 块 · 悬空 ' + s.dang + '<span style="float:right;color:' + col + '">现在 ' + now + '（' + ds + '）</span></div>';
      }).join('');
    }
    h += '<div class="row"><button class="pri" onclick="window.__h3d.snapSave()">存当前快照</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button>' +
      (SNAPS.length ? '<button class="sb" onclick="window.__h3d.snapDelAll()">清空快照</button>' : '') + '</div>';
    openSheet(h);
  }

  // ============ 1.57.0（#3896）：承重柱自动补齐 ============
  function autoPillarFill(maxN) {
    var list = reinforceScan().filter(function (r) { return r.fix > 0; });
    if (!list.length) return toast('没有需要补柱的格位');
    maxN = maxN || 3;
    var n = 0, i, r;
    pushHistory();
    for (i = 0; i < list.length && i < maxN; i++) {
      r = list[i];
      if (at(cellKey(r.x, r.z, r.l, 'pillar'))) continue;
      if (addPiece({ kind: 'pillar', x: r.x, z: r.z, l: r.l, g: Math.max(1, Math.min(4, curGrade | 0)), d: 0, t: 0 }, true)) n++;
    }
    recomputeSupport(); refreshCost(); refreshHud(); markDirty(); closeSheet();
    toast('补了 ' + n + ' 根柱子');
    return n;
  }
  // ============ 1.57.0（#3898）：结构允许的最大层数 ============
  function maxHeight() {
    var dec = Math.max(1, STAB.decay | 0);
    var cap = Math.ceil(6 / dec);            // 地基支撑 6，每上一层掉 dec 档
    var top = 0, grounded = 0;
    state.pieces.forEach(function (p) {
      if (p.l + 1 > top) top = p.l + 1;
      if (p.kind === 'foundation' || p.kind === 'tri') grounded++;
    });
    return { cap: cap, top: top, left: Math.max(0, cap - top), grounded: grounded };
  }
  // ============ 1.57.0（#3897）：按层管理 ============
  function floorRows() {
    var map = {};
    state.pieces.forEach(function (p) {
      var r = map[p.l] || (map[p.l] = { n: 0, dang: 0, sum: 0 });
      r.n++;
      if (p.dang) r.dang++;
      r.sum += Math.max(0, Math.min(100, p.stab || 0));
    });
    return Object.keys(map).sort(function (a, b) { return a - b; }).map(function (l) {
      var r = map[l];
      return { l: l | 0, n: r.n, dang: r.dang, avg: Math.round(r.sum / r.n) };
    });
  }
  function floorSheet() {
    var li = floorRows(), mh = maxHeight();
    var h = '<h3>楼层管理</h3>' +
      '<p style="font-size:12px;opacity:.82;margin:0 0 10px">最高 <b>' + mh.top + '</b> 层 · 结构允许 <b>' + mh.cap + '</b> 层 · 还能加 <b>' + mh.left + '</b> 层（衰减 ×' + STAB.decay + '）</p>';
    if (!li.length) h += '<p style="font-size:12.5px;opacity:.7">还没有任何块。</p>';
    else h += li.map(function (r) {
      return '<div class="row"><button class="sb" onclick="window.__h3d.floorPick(' + r.l + ')">第 ' + (r.l + 1) + ' 层 · ' + r.n + ' 块 · ' + r.avg + ' 分' +
        (r.dang ? ' · 悬空 ' + r.dang : '') + '</button>' +
        '<button class="sb" style="flex:0 0 60px" onclick="window.__h3d.setSolo(' + r.l + ')">只看</button></div>';
    }).join('');
    h += '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button>' +
      '<button class="sb" onclick="window.__h3d.setSolo(-1)">全看</button></div>';
    openSheet(h);
  }
  function floorPick(l) {
    closeSheet();
    cam.tx = 0; cam.tz = 0; cam.ty = l * H + 1.2; cam.pitch = 0.5; cam.dist = 26;
    placeCamera(); markDirty();
    toast('镜头对准第 ' + (l + 1) + ' 层');
    return l;
  }
  // ============ 1.57.0（#3899）：地震测试 ============
  function shakeCam(ms) {
    var el = (typeof canvas !== 'undefined' && canvas) ? canvas : null;
    if (!el) return;
    var t0 = nowMs(), dur = ms || 460;
    (function step() {
      var k = (nowMs() - t0) / dur;
      if (k >= 1) { el.style.transform = ''; return; }
      var amp = (1 - k) * 7;
      el.style.transform = 'translate(' + ((Math.random() * 2 - 1) * amp).toFixed(1) + 'px,' +
        ((Math.random() * 2 - 1) * amp).toFixed(1) + 'px)';
      requestAnimationFrame(step);
    })();
  }
  function quakeRun(n) {
    if (COL.busy) return 0;
    closeSheet();
    shakeCam(560); snd('boom'); vib(26);
    var cand = [];
    state.pieces.forEach(function (p) {
      if (p.kind === 'tri' || isDeploy(p.kind)) return;
      if (p.kind !== 'foundation' && p.support <= -50) return;      // 本来就悬着的不算震裂
      cand.push(p);
    });
    cand.sort(function (a, b) { return (a.support - b.support) || ((a.l | 0) - (b.l | 0)); });
    var crack = cand.slice(0, Math.max(1, n || 3));
    if (!crack.length) { toast('空场，没得震'); return 0; }
    pushHistory();
    crack.forEach(function (p) { delFlash(p); removePiece(p, true); });
    recomputeSupport(); refreshCost(); refreshHud();
    setTimeout(function () {
      var before = unstableList().length;
      collapseRun();
      if (before > 0) toast('地震：震裂 ' + crack.length + ' 处，连锁塌落');
      else toast('地震：震裂 ' + crack.length + ' 处，其余都还站得住');
    }, 220);
    return crack.length;
  }
  // ============ 1.57.0（#3900）：稳定性影响因子 ============
  var NB4 = [[1, 0], [-1, 0], [0, 1], [0, -1]];
  function factorStats() {
    var dec = Math.max(1, STAB.decay | 0), mh = maxHeight();
    var walls = 0, links = 0, spans = 0, k, d, nx, nz;
    state.pieces.forEach(function (p) {
      var w = (p.kind === 'wall' || p.kind === 'doorway' || p.kind === 'window' || p.kind === 'door');
      if (!w) {
        if ((p.kind === 'floor' || p.kind === 'roof' || p.kind === 'platform' || p.kind === 'ramp' || p.kind === 'stairs') &&
            spanDist(p.x, p.z, p.l) >= 2) spans++;
        return;
      }
      walls++;
      for (k = 0; k < 4; k++) {
        nx = p.x + NB4[k][0]; nz = p.z + NB4[k][1];
        for (d = 0; d < 4; d++) {
          if (at(wallKey(nx, nz, p.l, d)) || at(doorKey(nx, nz, p.l, d))) links++;
        }
      }
    });
    return { layers: mh.top, cap: mh.cap, walls: walls, links: Math.round(links / 2), spans: spans, dec: dec, score: stabScore() };
  }
  function factorSheet() {
    var f = factorStats();
    function row(t, v, d, bad) {
      return '<div style="background:rgba(255,255,255,.05);border-radius:12px;padding:9px 11px;margin:0 0 8px">' +
        '<div style="font-size:11px;opacity:.62">' + t + '</div>' +
        '<div style="font-size:14px;margin:1px 0 3px;color:' + (bad ? '#f0a35e' : '#dfe9f3') + '">' + v + '</div>' +
        '<div style="font-size:11px;color:#9fb0c6;line-height:1.6">' + d + '</div></div>';
    }
    openSheet('<h3>稳定性影响因子</h3>' +
      '<p style="font-size:12px;opacity:.82;margin:0 0 10px">当前 <b>' + f.score + ' 分</b>。压着你分数的三件事：</p>' +
      row('层数', f.layers + ' / ' + f.cap + ' 层', '每上一层，支撑掉 ' + f.dec + ' 档；到底就是悬空。', f.layers >= f.cap) +
      row('悬挑', f.spans + ' 块超过 2 格', '离最近支撑越远越脆，上限 ' + STAB.span + ' 格，超了不让放。', f.spans > 0) +
      row('连接', f.links + ' 处墙/门相连', '相邻墙、门框、窗互相传支撑，围成一圈最稳。', f.links === 0 && f.walls > 3) +
      '<div class="row"><button class="sb" onclick="window.__h3d.unsSheet()">回结构诊断</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>');
  }

  // ============ 1.58.0（#3905）：稳定性排行，最脆弱的 10 块 ============
  function weakTop(n) {
    n = n || 10;
    var arr = [];
    state.pieces.forEach(function (p) {
      if (p.kind === 'foundation' || p.kind === 'tri' || isDeploy(p.kind)) return;
      arr.push(p);
    });
    arr.sort(function (a, b) {
      var sa = (a.dang ? -1000 : 0) + (a.support | 0), sb = (b.dang ? -1000 : 0) + (b.support | 0);
      if (sa !== sb) return sa - sb;
      return (b.l | 0) - (a.l | 0);
    });
    return arr.slice(0, n).map(function (p) {
      return { key: p.key, kind: p.kind, x: p.x, z: p.z, l: p.l, g: p.g, sup: p.support, stab: p.stab, dang: !!p.dang, why: weakWhy(p) };
    });
  }
  function rankSheet() {
    var list = weakTop(10), mh = maxHeight();
    var h = '<h3>稳定性排行</h3>' +
      '<p style="font-size:12px;opacity:.82;margin:0 0 10px">最脆弱的 10 块 · 全楼 ' + state.pieces.length + ' 块 · ' + mh.top + ' 层</p>';
    if (!list.length) h += '<p style="font-size:12.5px;opacity:.7">还没有可排的块。</p>';
    else h += list.map(function (r, i) {
      return '<div class="row"><button class="sb" onclick="window.__h3d.rankGo(' + r.x + ',' + r.z + ',' + r.l + ')">' +
        (i + 1) + '. ' + nameOf(r.kind) + ' · 第 ' + (r.l + 1) + ' 层 · ' + (r.g === 0 ? '树枝' : GRADES[Math.max(0, Math.min(4, r.g | 0))].name) +
        ' · 支撑 ' + r.sup + (r.dang ? ' · 孤悬' : '') + '</button></div>';
    }).join('');
    h += '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button>' +
      '<button class="sb" onclick="window.__h3d.unsSheet()">结构诊断</button></div>';
    openSheet(h);
  }
  function rankGo(x, z, l) {
    closeSheet();
    cam.tx = x * CELL + CELL / 2; cam.tz = z * CELL + CELL / 2;
    cam.ty = Math.max(1.2, l * H + 1.4); cam.pitch = 0.42; cam.dist = 12;
    placeCamera(); markDirty();
    return true;
  }
  // ============ 1.58.0（#3906）：加固前后对比 ============
  function meanStabOf(map, pieces) {
    var sum = 0, n = 0;
    pieces.forEach(function (p) {
      var v = map[p.key];
      if (v == null) return;
      if (isDeploy(p.kind)) v = 6;
      sum += Math.max(0, Math.min(100, 100 + (v - 6) * 18));
      n++;
    });
    return n ? Math.round(sum / n) : 0;
  }
  function reinforceCompare() {
    var base = supportPure(supList(), STAB.decay);
    var before = meanStabOf(base, state.pieces);
    var cands = reinforceScan().filter(function (r) { return r.fix > 0; }).slice(0, 3);
    if (!cands.length) return { before: before, after: before, gain: 0, pillars: 0 };
    var list = supList(), i, r;
    for (i = 0; i < cands.length; i++) {
      r = cands[i];
      list.push({ key: cellKey(r.x, r.z, r.l, 'pillar'), kind: 'pillar', x: r.x, z: r.z, l: r.l, sup: 0 });
    }
    var after = meanStabOf(supportPure(list, STAB.decay), state.pieces);
    return { before: before, after: after, gain: after - before, pillars: cands.length };
  }
  function reinforceCompareSheet() {
    var c = reinforceCompare();
    var col = c.gain > 0 ? '#46d98a' : '#9fb0c6';
    openSheet('<h3>加固前后对比</h3>' +
      '<p style="font-size:12px;opacity:.82;margin:0 0 12px">' + (c.pillars ? ('按「在建议位置补 ' + c.pillars + ' 根柱子」模拟：') : '现在没有需要补柱的格位。') + '</p>' +
      '<div style="display:flex;gap:10px;margin:0 0 12px">' +
      '<div style="flex:1;background:rgba(255,255,255,.05);border-radius:12px;padding:10px 12px">' +
      '<div style="font-size:11px;opacity:.62">现在</div><div style="font-size:20px">' + c.before + '</div></div>' +
      '<div style="flex:1;background:rgba(70,217,138,.10);border-radius:12px;padding:10px 12px">' +
      '<div style="font-size:11px;opacity:.62">加固后</div><div style="font-size:20px;color:' + col + '">' + c.after + '</div></div>' +
      '</div>' +
      '<p style="font-size:12.5px">提升 <b style="color:' + col + '">' + (c.gain > 0 ? '+' : '') + c.gain + ' 分</b>' +
      (c.pillars ? ' · 补 ' + c.pillars + ' 根柱子' : ' · 换『一键加固建议』看看别的位置') + '</p>' +
      (c.pillars
        ? '<div class="row"><button class="pri" onclick="window.__h3d.autoPillarFill(3)">直接补上</button></div>'
        : '<div class="row"><button class="sb" onclick="window.__h3d.reinforceSheet()">看一键加固建议</button></div>') +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button>' +
      '<button class="sb" onclick="window.__h3d.unsSheet()">结构诊断</button></div>');
  }
  // ============ 1.58.0（#3907）：稳定性算法自检（5 个固定样例） ============
  var STAB_CASES = [
    { name: '地基单块', decay: 1, want: 'f=6', list: function () { return [{ key: 'c:0,0,0:foundation', kind: 'foundation', x: 0, z: 0, l: 0, sup: 0, g: 2 }]; } },
    { name: '地基 + 一层墙', decay: 1, want: 'w=5', list: function () { return [{ key: 'c:0,0,0:foundation', kind: 'foundation', x: 0, z: 0, l: 0, sup: 0, g: 2 }, { key: 'w:0,0,0,0', kind: 'wall', x: 0, z: 0, l: 0, sup: 0, g: 2 }]; } },
    { name: '地基 + 两层楼板递减', decay: 1, want: 'f2=5,f3=4', list: function () { return [{ key: 'c:0,0,0:foundation', kind: 'foundation', x: 0, z: 0, l: 0, sup: 0, g: 2 }, { key: 'c:0,0,1:floor', kind: 'floor', x: 0, z: 0, l: 1, sup: 0, g: 2 }, { key: 'c:0,0,2:floor', kind: 'floor', x: 0, z: 0, l: 2, sup: 0, g: 2 }]; } },
    { name: '木结构比石结构掉得快', decay: 1, want: 'wood<stone', list: function () { return [{ key: 'c:0,0,0:foundation', kind: 'foundation', x: 0, z: 0, l: 0, sup: 0, g: 2 }, { key: 'c:0,0,1:floor', kind: 'floor', x: 0, z: 0, l: 1, sup: 0, g: 2 }, { key: 'c:1,0,0:foundation', kind: 'foundation', x: 1, z: 0, l: 0, sup: 0, g: 2 }, { key: 'c:1,0,1:floor', kind: 'floor', x: 1, z: 0, l: 1, sup: 0, g: 2 }, { key: 'w:0,0,1,0', kind: 'wall', x: 0, z: 0, l: 1, sup: 0, g: 1 }, { key: 'w:1,0,1,0', kind: 'wall', x: 1, z: 0, l: 1, sup: 0, g: 2 }]; } },
    { name: '悬空块判负（无支撑）', decay: 1, want: 'solo<=-50', list: function () { return [{ key: 'w:5,5,3,0', kind: 'wall', x: 5, z: 5, l: 3, sup: 0, g: 2 }]; } }
  ];
  function runStabTests() {
    var out = [], pass = 0;
    STAB_CASES.forEach(function (c) {
      var r = null, ok = false, got = '';
      try {
        r = supportPure(c.list(), c.decay);
        var m = {};
        Object.keys(r).forEach(function (k) { m[k] = r[k]; });
        if (c.name === '地基单块') { got = 'f=' + m['c:0,0,0:foundation']; ok = m['c:0,0,0:foundation'] === 6; }
        else if (c.name === '地基 + 一层墙') { got = 'w=' + m['w:0,0,0,0']; ok = m['w:0,0,0,0'] === 5; }
        else if (c.name === '地基 + 两层楼板递减') { got = 'f2=' + m['c:0,0,1:floor'] + ',f3=' + m['c:0,0,2:floor']; ok = m['c:0,0,1:floor'] === 5 && m['c:0,0,2:floor'] === 4; }
        else if (c.name === '木结构比石结构掉得快') { got = 'wood=' + m['w:0,0,1,0'] + ',stone=' + m['w:1,0,1,0']; ok = m['w:0,0,1,0'] < m['w:1,0,1,0']; }
        else { got = 'solo=' + m['w:5,5,3,0']; ok = m['w:5,5,3,0'] <= -50; }
      } catch (e) { got = 'ERR ' + e.message; ok = false; }
      if (ok) pass++;
      out.push({ name: c.name, ok: ok, got: got, want: c.want });
    });
    out.push({ name: '合计', ok: pass === STAB_CASES.length, got: pass + '/' + STAB_CASES.length, want: 'all' });
    return out;
  }
  function stabTestSheet() {
    var r = runStabTests(), bad = 0;
    r.forEach(function (x) { if (!x.ok && x.name !== '合计') bad++; });
    var h = '<h3>稳定性算法自检</h3>' +
      '<p style="font-size:12px;opacity:.82;margin:0 0 10px">固定 ' + STAB_CASES.length + ' 个样例建筑，跑一遍 supportPure 看结果对不对。' +
      (bad ? ' <b style="color:#ff6b6b">' + bad + ' 项没通过</b>' : ' <b style="color:#46d98a">全通过</b>') + '</p>';
    h += r.map(function (x) {
      return '<div style="display:flex;align-items:center;gap:8px;font-size:12px;padding:7px 2px;border-bottom:1px solid rgba(255,255,255,.07)">' +
        '<span style="color:' + (x.ok ? '#46d98a' : '#ff6b6b') + ';width:14px">' + (x.ok ? '✓' : '✕') + '</span>' +
        '<span style="flex:1">' + x.name + '</span>' +
        '<span style="opacity:.7;font-size:11px">' + x.got + '</span></div>';
    }).join('');
    h += '<div class="row"><button class="sb" onclick="window.__h3d.stabTestSheet()">再跑一遍</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
  }
  // ============ 1.58.0（#3904）：结构导出 ============
  function structuralExport() {
    var mh = maxHeight();
    return {
      app: 'house3d', ver: (typeof VER !== 'undefined' ? VER : ''), at: Date.now(),
      count: state.pieces.length, layers: mh.top, cap: mh.cap, score: stabScore(),
      decay: STAB.decay, span: STAB.span, free: !!STAB.free,
      pieces: state.pieces.map(function (p) {
        return { x: p.x, z: p.z, l: p.l, kind: p.kind, g: (p.g | 0), sup: (p.support | 0), stab: (p.stab | 0), dang: !!p.dang };
      })
    };
  }
  function copyText(t) {
    try {
      if (navigator.clipboard && navigator.clipboard.writeText) { navigator.clipboard.writeText(t); return true; }
    } catch (e) {}
    try {
      var ta = document.createElement('textarea');
      ta.value = t; ta.style.position = 'fixed'; ta.style.opacity = '0';
      document.body.appendChild(ta); ta.select();
      var ok = document.execCommand('copy');
      document.body.removeChild(ta);
      return ok;
    } catch (e2) { return false; }
  }
  function exportCopy() {
    var t = JSON.stringify(structuralExport());
    var ok = copyText(t);
    toast(ok ? ('已复制 ' + t.length + ' 字符的结构数据') : '复制失败：长按下面的文本手动复制');
    return ok;
  }
  function exportSheet() {
    var d = structuralExport(), t = JSON.stringify(d, null, 1);
    var head = '// ' + d.count + ' 块 · ' + d.layers + ' 层 · ' + d.score + ' 分 · 衰减 ×' + d.decay + String.fromCharCode(10);
    openSheet('<h3>结构导出</h3>' +
      '<p style="font-size:12px;opacity:.82;margin:0 0 10px">块坐标 + 材质 + 支撑/稳定度，可直接粘到别处分析。</p>' +
      '<textarea id="expTa" readonly style="width:100%;height:220px;box-sizing:border-box;background:rgba(255,255,255,.05);' +
      'border:1px solid rgba(255,255,255,.12);border-radius:12px;color:#dfe9f3;font-size:10.5px;padding:9px;line-height:1.5">' +
      (head + t).replace(/</g, '&lt;') + '</textarea>' +
      '<div class="row"><button class="pri" onclick="window.__h3d.exportCopy()">复制 JSON</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button>' +
      '<button class="sb" onclick="window.__h3d.rankSheet()">稳定性排行</button></div>');
  }
  // ============ 1.58.0（#3908）：自由模式开关 ============
  function toggleFree(v) {
    STAB.free = (v == null) ? !STAB.free : !!v;
    saveStabCfg();
    recomputeSupport(); refreshHud(); refreshUnstable();
    closeSheet();
    toast('结构模式：' + (STAB.free ? '自由搭建（不限制悬空）' : '正常（按支撑判定）'));
    return STAB.free;
  }
  function toggleFast(v) {
    STAB.fast = (v == null) ? !STAB.fast : !!v;
    saveStabCfg();
    toast('结构计算缓存：' + (STAB.fast ? '开' : '关'));
    return STAB.fast;
  }

  function unsSheet() {
    var list = unstableList();
    var h = '<h3>' + (LANG === 'en' ? 'Structure check' : '结构诊断') + '</h3>';
    var wp = weakest();
    if (wp && (wp.dang || wp.support <= 4)) {
      var gi = Math.max(0, Math.min(GRADES.length - 1, wp.g | 0));
      h += '<div style="background:rgba(255,255,255,.05);border-radius:12px;padding:9px 11px;margin:0 0 10px">' +
        '<div style="font-size:10.5px;opacity:.62;margin:0 0 2px">当前最薄弱的一块</div>' +
        '<div style="font-size:13.5px;margin:0 0 3px"><b>' + nameOf(wp.kind) + '</b> · 第 ' + (wp.l + 1) + ' 层 · ' +
        (wp.kind === 'door' ? '木' : GRADES[gi].name) + '</div>' +
        '<div style="font-size:11px;color:' + (wp.dang || wp.support <= 0 ? '#f0a35e' : '#9fc6e8') + '">' + weakWhy(wp) + '</div>' +
        '<div class="row" style="margin-top:8px"><button class="sb" onclick="window.__h3d.weakFocus()">跳到这一块</button>' +
        '<button class="sb" onclick="window.__h3d.weakChain()">看承重链</button></div>' +
        '</div>';
    }
    if (!list.length) {
      h += '<p style="font-size:12.5px;opacity:.85">现在没有悬空块，整栋都有支撑。</p>';
    } else {
      var byL = {};
      list.forEach(function (p) { byL[p.l] = (byL[p.l] || 0) + 1; });
      var rows = Object.keys(byL).sort().map(function (l) {
        return '第 ' + (Number(l) + 1) + ' 层 ' + byL[l] + ' 块';
      }).join(' · ');
      h += '<p style="font-size:12.5px;line-height:1.9;margin:0 0 8px">共 <b>' + list.length + '</b> 块没有支撑，抄家时先炸这些就整片塌。<br>' +
        '<span style="color:#9fb0c6;font-size:11px">' + rows + '</span></p>' +
        '<p style="font-size:11px;color:#9fb0c6;line-height:1.8">底下补地基 / 楼板、或者和相邻的墙连上，支撑值就会回正。</p>';
    }
    // 1.56.0（#3885 #3886 #3887 #3888 #3889）：结构诊断中枢
    h += '<div style="height:1px;background:rgba(255,255,255,.1);margin:6px 0 10px"></div>' +
      '<div style="font-size:11px;opacity:.7;margin:0 0 5px">最高 ' + maxHeight().top + ' 层 · 结构允许 ' + maxHeight().cap + ' 层 · 还能加 ' + maxHeight().left + ' 层</div>' +
      '<div style="font-size:11px;opacity:.7;margin:0 0 5px">支撑衰减 · 每上一层掉几档（' + STAB.ms + 'ms · ' + (STAB.mode === 'cache' ? '缓存命中' : (STAB.mode === 'local' ? '增量重算' : '全量重算')) + '）</div>' +
      '<div class="row"><button class="sb' + (STAB.decay === 1 ? ' on' : '') + '" onclick="window.__h3d.setDecay(1)">×1（6 层见底）</button>' +
      '<button class="sb' + (STAB.decay === 2 ? ' on' : '') + '" onclick="window.__h3d.setDecay(2)">×2（3 层见底）</button>' +
      '<button class="sb' + (STAB.decay === 3 ? ' on' : '') + '" onclick="window.__h3d.setDecay(3)">×3（2 层见底）</button></div>' +
      '<div style="font-size:11px;opacity:.7;margin:8px 0 5px">悬挑上限 · 离最近支撑最多几格</div>' +
      '<div class="row"><button class="sb' + (STAB.span === 2 ? ' on' : '') + '" onclick="window.__h3d.setSpan(2)">2 格</button>' +
      '<button class="sb' + (STAB.span === 3 ? ' on' : '') + '" onclick="window.__h3d.setSpan(3)">3 格</button>' +
      '<button class="sb' + (STAB.span === 4 ? ' on' : '') + '" onclick="window.__h3d.setSpan(4)">4 格</button>' +
      '<button class="sb' + (STAB.span === 6 ? ' on' : '') + '" onclick="window.__h3d.setSpan(6)">6 格</button></div>' +
      '<div class="row"><button class="' + (HEAT.on ? '' : 'gray') + '" onclick="window.__h3d.toggleHeat()">热力图：' + (HEAT.on ? '开' : '关') + '</button>' +
      '<button class="sb" onclick="window.__h3d.reinforceSheet()">一键加固建议</button></div>' +
      '<div style="font-size:11px;opacity:.7;margin:8px 0 5px">结构分层视图 · 只看一层（看穿复杂的楼）</div>' +
      '<div class="row"><button class="' + (STAB.solo < 0 ? '' : 'gray') + '" onclick="window.__h3d.setSolo(-1)">全看</button>' +
      layerList().slice(0, 4).map(function (n) {
        return '<button class="sb' + (STAB.solo === n ? ' on' : '') + '" onclick="window.__h3d.setSolo(' + n + ')">' + (n + 1) + ' 层</button>';
      }).join('') + '</div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.stabRun()">后台重算（' + state.pieces.length + ' 块）</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.snapSheet()">结构快照（' + SNAPS.length + '）</button>' +
      '<button class="sb" onclick="window.__h3d.factorSheet()">影响因子</button></div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.autoPillarFill(3)">自动补柱（前 3 处）</button>' +
      '<button class="sb" onclick="window.__h3d.floorSheet()">楼层管理</button></div>' +
      '<div class="row"><button class="' + (STAB.warn ? '' : 'gray') + '" onclick="window.__h3d.toggleWarn()">塌方预警：' + (STAB.warn ? '开' : '关') + '</button>' +
      '<button class="sb" onclick="window.__h3d.quakeRun()">地震测试</button></div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.rankSheet()">稳定性排行</button>' +
      '<button class="sb" onclick="window.__h3d.reinforceCompareSheet()">加固前后对比</button></div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.exportSheet()">结构导出</button>' +
      '<button class="sb" onclick="window.__h3d.stabTestSheet()">算法自检</button></div>' +
      '<div class="row"><button class="' + (STAB.free ? 'pri' : 'gray') + '" onclick="window.__h3d.toggleFree()">自由模式：' + (STAB.free ? '开（不限悬空）' : '关') + '</button>' +
      '<button class="gray" onclick="window.__h3d.clearDebris()">清残骸（' + DEB.length + '）</button></div>' +
      '<div class="row"><button class="pri" onclick="window.__h3d.collapseRun()">' +
      (LANG === 'en' ? 'Collapse now' : '直接塌给我看') + '</button></div>';
    openSheet(h);
  }
  function unsFocus() {
    var list = unstableList();
    if (!list.length) return toast(LANG === 'en' ? 'Nothing floating' : '没有悬空块');
    var p = list[0];
    closeSheet();
    cam.tx = p.x * CELL + CELL / 2; cam.tz = p.z * CELL + CELL / 2;
    cam.ty = Math.max(1.2, p.l * H + 1.4); cam.pitch = 0.45; cam.dist = 13;
    placeCamera(); markDirty();
  }

  // ---------------- 造价 ----------------
  function costOf(p) {
    if (isDeploy(p.kind)) return { wood: 0, stone: 0, metal: 0, hqm: 0 };
    var r = RECIPE[p.kind] || RECIPE.wall, out = { wood: 0, stone: 0, metal: 0, hqm: 0 };
    out.wood += r.wood;
    if (p.g >= 1) out.wood += r.wood;
    if (p.g >= 2) out.stone += r.stone;
    if (p.g >= 3) out.metal += r.metal;
    if (p.g >= 4) out.hqm += r.hqm;
    return out;
  }
  function totalCost() {
    var t = { wood: 0, stone: 0, metal: 0, hqm: 0 };
    state.pieces.forEach(function (p) {
      var c = costOf(p);
      t.wood += c.wood; t.stone += c.stone; t.metal += c.metal; t.hqm += c.hqm;
    });
    return t;
  }

  // ---------------- 拾取 ----------------
  var raycaster = new THREE.Raycaster();
  var ndc = new THREE.Vector2();
  function pick(clientX, clientY) {
    var r = canvas.getBoundingClientRect();
    ndc.x = ((clientX - r.left) / r.width) * 2 - 1;
    ndc.y = -((clientY - r.top) / r.height) * 2 + 1;
    raycaster.setFromCamera(ndc, camera);
    var meshes = [];
    for (var i = 0; i < state.pieces.length; i++) if (state.pieces[i].mesh) meshes.push(state.pieces[i].mesh);
    var hits = raycaster.intersectObjects(meshes, false);
    if (hits.length) {
      return { point: hits[0].point.clone(), normal: hits[0].face ? hits[0].face.normal.clone() : new THREE.Vector3(0, 1, 0), piece: hits[0].object.userData.piece };
    }
    var plane = new THREE.Plane(new THREE.Vector3(0, 1, 0), 0);
    var pt = new THREE.Vector3();
    if (raycaster.ray.intersectPlane(plane, pt)) return { point: pt, normal: new THREE.Vector3(0, 1, 0), piece: null, ground: true };
    return null;
  }

  // ---------------- 放置解析 ----------------
  // ============ 1.49.0（#3832）：吸附 —— 点墙时沿已有的那面墙接着铺 ============
  function wallAlong(p) {                       // 这条边两端有没有同向的墙
    var along = ((p.d || 0) === 0 || (p.d || 0) === 2) ? [[1, 0], [-1, 0]] : [[0, 1], [0, -1]];
    for (var i = 0; i < 2; i++) {
      var nb = at(wallKey(p.x + along[i][0], p.z + along[i][1], p.l, p.d || 0));
      if (nb && (nb.kind === 'wall' || nb.kind === 'window' || nb.kind === 'doorway')) return true;
    }
    return false;
  }
  function autoAlign(p) {
    if (!AUTO.on || !p) return p;
    if (p.kind !== 'wall' && p.kind !== 'window' && p.kind !== 'doorway') return p;
    if (!canPlace(p) && wallAlong(p)) return p;      // 能放、而且已经接着那面墙
    for (var dd = 0; dd < 4; dd++) {
      if (dd === (p.d || 0)) continue;
      var q = Object.assign({}, p, { d: dd });
      if (canPlace(q)) continue;                     // 这一边有冲突，换下一个
      if (!floorAt(q.x, q.z, q.l)) continue;         // 站不住
      if (wallAlong(q)) return q;                    // 能放 + 沿已有墙 → 吸过去
    }
    return p;
  }

  // ============ 1.49.0（#3834）：放一块，对称位置上跟着放一块 ============
  function mirrorPut(p) {
    if (!MIR.on || !p) return 0;
    if (p.kind === 'door') return 0;            // 门跟门框一起镜像，不单独来
    var q = Object.assign({}, p);
    if (MIR.axis === 'x') { q.x = -p.x; q.d = (4 - (p.d || 0)) % 4; }
    else { q.z = -p.z; q.d = ((p.d || 0) + 2) % 4; }
    if (!canPlace(q)) return 0;
    if (!addPiece(q, true)) return 0;
    mirrorCnt++;
    var dr = null;
    if (p.kind === 'doorway') {
      dr = Object.assign({}, q, { kind: 'door', g: 0 });
      if (!canPlace(dr)) { addPiece(dr, true); dr = null; }
    }
    recomputeSupport();                     // 镜像的块也要重算支撑，不然 HUD 报假悬空
    return 1;
  }

  // ============ 1.49.0（#3831）：一键铺满地基（以镜头中心为准） ============
  function fillBase(n) {
    n = n || 5;
    var cx = Math.round(cam.tx / CELL - 0.5), cz = Math.round(cam.tz / CELL - 0.5);
    var l = curLayer(), g = curGrade, half = (n - 1) / 2, added = 0;
    pushHistory();
    for (var ix = -half; ix <= half; ix++) for (var iz = -half; iz <= half; iz++) {
      var p = { kind: 'foundation', x: cx + ix, z: cz + iz, l: l, g: g, d: 0, t: 0 };
      if (at(cellKey(p.x, p.z, p.l, 'foundation'))) continue;
      if (addPiece(p, true)) { added++; }
    }
    recomputeSupport(); refreshCost(); closeSheet();
    toast((LANG === 'en' ? 'Foundation ' : '铺了 ') + n + '×' + n + (LANG === 'en' ? ' · ' + added + ' new' : ' 地基，新加 ' + added + ' 块'));
    return added;
  }

  function resolvePlace(kind, hit) {
    var p = hit.point;
    var gx = Math.floor(p.x / CELL), gz = Math.floor(p.z / CELL);
    if (kind === 'foundation' || kind === 'tri') {
      return { x: gx, z: gz, l: 0, g: curGrade, kind: kind, t: kind === 'tri' ? curTri : 0, d: 0 };
    }
    if (isDeploy(kind)) {
      var lv = Math.max(0, Math.floor(p.y / H));
      return { x: gx, z: gz, l: lv, g: -1, kind: kind, t: 0, d: curDir };
    }
    if (kind === 'ladder') {
      var lg = [];
      lg.push(box(0.1, H, 0.1, -0.42, 0, 0), box(0.1, H, 0.1, 0.42, 0, 0));
      for (var ri = 0; ri < 9; ri++) lg.push(box(0.94, 0.07, 0.07, 0, -H / 2 + 0.18 + ri * (H - 0.36) / 8, 0));
      return mergeGeos(lg);
    }
    if (kind === 'ramp') {
      var rg = box(CELL, 0.16, CELL * 1.5, 0, 0, 0);
      rg.rotateX(-0.54); rg.translate(0, H / 2 - 0.5, 0);
      return rg;
    }
    if (kind === 'platform') return box(CELL, 0.18, CELL, 0, 0, 0);
    if (kind === 'roof') {
      return { x: gx, z: gz, l: Math.max(0, Math.floor(p.y / H)), g: curGrade, kind: kind, t: 0, d: curDir };
    }
    if (kind === 'floor' || kind === 'stairs' || kind === 'ramp' || kind === 'platform') {
      var l = Math.max(1, Math.floor(p.y / H) + 1);
      // 1.20.0（清单 #2870）：楼梯/坡道自动对齐上一段，接着上一段的方向继续走
      return { x: gx, z: gz, l: l, g: curGrade, kind: kind, t: 0, d: (kind === 'stairs' || kind === 'ramp') ? alignDir(gx, gz, l) : 0 };
    }
    // 墙类：找最近的格边
    var lx = p.x - gx * CELL, lz = p.z - gz * CELL;
    var cand = [
      { d: 0, v: lz, x: gx, z: gz },
      { d: 1, v: CELL - lx, x: gx, z: gz },
      { d: 2, v: CELL - lz, x: gx, z: gz },
      { d: 3, v: lx, x: gx, z: gz }
    ].sort(function (a, b) { return a.v - b.v; })[0];
    var lvl = Math.max(0, Math.floor(p.y / H));
    // 1.20.0（清单 #2822）：最近的边已经有墙时，准星自动挪到最近的一条空边，不让人原地干瞪眼
    if (kind === 'wall' || kind === 'doorway' || kind === 'window') {
      var all = [
        { d: 0, v: lz, x: gx, z: gz },
        { d: 1, v: CELL - lx, x: gx, z: gz },
        { d: 2, v: CELL - lz, x: gx, z: gz },
        { d: 3, v: lx, x: gx, z: gz }
      ].sort(function (a, b) { return a.v - b.v; });
      for (var ci2 = 0; ci2 < all.length; ci2++) {
        if (!at(wallKey(all[ci2].x, all[ci2].z, lvl, all[ci2].d))) { cand = all[ci2]; break; }
      }
    }
    return { x: cand.x, z: cand.z, l: lvl, g: curGrade, kind: kind, t: 0, d: cand.d };
  }

  // 1.56.0（#3891）：这块楼板离「下方有支撑」的最近格有几格（0 = 正下方有）
  function spanDist(x, z, l) {
    var q = [[x, z, 0]], seen = {}, NB = [[1, 0], [-1, 0], [0, 1], [0, -1]];
    seen[x + ',' + z] = 1;
    while (q.length) {
      var cur = q.shift();
      if (floorAt(cur[0], cur[1], l - 1)) return cur[2];
      if (cur[2] >= 9) continue;
      for (var k = 0; k < 4; k++) {
        var nx = cur[0] + NB[k][0], nz = cur[1] + NB[k][1];
        if (seen[nx + ',' + nz]) continue;
        seen[nx + ',' + nz] = 1;
        q.push([nx, nz, cur[2] + 1]);
      }
    }
    return -1;
  }
  function canPlace(p) {
    // 1.20.0（清单 #2855）：锁住的层不允许放置，连滑动铺设也一并挡住
    if (lockedAt(p.l)) return '第 ' + (p.l + 1) + ' 层已锁定（先在「层」面板解锁）';
    if (isDeploy(p.kind)) {
      if (at(keyOf(p))) return '这一格已经有' + nameOf(p.kind) + '了';
      if (!floorAt(p.x, p.z, p.l)) return '部署物要放在地基或楼板上';
      return null;
    }
    if (p.kind === 'ladder') {
      var wl = at(wallKey(p.x, p.z, p.l, p.d));
      if (!wl || (wl.kind !== 'wall' && wl.kind !== 'doorway' && wl.kind !== 'window')) return '梯子要贴着一面墙装';
      if (at(keyOf(p))) return '这条边上已经有' + nameOf(at(keyOf(p)).kind) + '了，梯子换个位置';
      return null;
    }
    if (p.kind === 'door') {
      var frame = at(wallKey(p.x, p.z, p.l, p.d));
      if (!frame) return '先放门框';
      if (frame.kind !== 'doorway') return '这里不是门框';
      if (at(doorKey(p.x, p.z, p.l, p.d))) return '这个门框上已经有门了';
      return null;
    }
    if (p.kind === 'wall' || p.kind === 'doorway' || p.kind === 'window') {
      var same = at(wallKey(p.x, p.z, p.l, p.d));
      if (same) return '这条边上已经有' + nameOf(same.kind) + '了（换一面或先拆）';
      if (!floorAt(p.x, p.z, p.l)) return p.l > 0 ? '这一层还没有地板（先在第' + p.l + '层铺楼板）' : '先放地基';
      return null;
    }
    if (p.kind === 'floor' || p.kind === 'stairs' || p.kind === 'ramp' || p.kind === 'platform') {
      if (at(cellKey(p.x, p.z, p.l, p.kind))) return '这一格已经有' + nameOf(p.kind) + '了';
      if (floorAt(p.x, p.z, p.l - 1)) return null;
      if (STAB.free) return null;                 // #3908：自由模式不限制悬空
      // 1.56.0（#3891）：悬挑上限可调，超过就拦
      var sp = spanDist(p.x, p.z, p.l);
      if (sp < 0) return '下面没有支撑，四周也找不到能挂的楼板（悬挑上限 ' + STAB.span + ' 格）';
      if (sp > STAB.span) return '悬挑太长：这块离最近的支撑 ' + sp + ' 格，上限 ' + STAB.span + ' 格';
      return null;
    }
    if (p.kind === 'roof') {
      if (at(cellKey(p.x, p.z, p.l, 'roof'))) return '这一格已经有屋顶了';
      if (!floorAt(p.x, p.z, p.l)) return '屋顶要放在楼板或地基上';
      return null;
    }
    return null;
  }

  // ---------------- 地面对接暗角（墙脚 AO，全基地合成 1 个 draw call） ----------------
  var aoMesh = null, aoTex = null, aoTimer = 0;
  function aoTexture() {
    if (aoTex) return aoTex;
    var S = 128, c = cv(S), x = c.getContext('2d');
    x.clearRect(0, 0, S, S);
    var w = S * 0.30;
    function edge(x0, y0, x1, y1) {
      var g = x.createLinearGradient(x0, y0, x1, y1);
      g.addColorStop(0, 'rgba(10,9,7,.62)');
      g.addColorStop(.45, 'rgba(10,9,7,.22)');
      g.addColorStop(1, 'rgba(10,9,7,0)');
      return g;
    }
    x.fillStyle = edge(0, 0, w, 0); x.fillRect(0, 0, w, S);
    x.fillStyle = edge(S, 0, S - w, 0); x.fillRect(S - w, 0, w, S);
    x.fillStyle = edge(0, 0, 0, w); x.fillRect(0, 0, S, w);
    x.fillStyle = edge(0, S, 0, S - w); x.fillRect(0, S - w, S, w);
    aoTex = new THREE.CanvasTexture(c);
    if (THREE.SRGBColorSpace) aoTex.colorSpace = THREE.SRGBColorSpace;
    aoTex.anisotropy = 4;
    return aoTex;
  }
  function rebuildAO() {
    if (aoMesh) { scene.remove(aoMesh); aoMesh.geometry.dispose(); aoMesh = null; }
    var tiles = state.pieces.filter(function (q) { return q.kind === 'foundation' || q.kind === 'floor'; });
    if (!tiles.length || tiles.length > 420) return;
    var n = tiles.length, pos = new Float32Array(n * 12), uv = new Float32Array(n * 8), idx = new Uint16Array(n * 6);
    var half = CELL / 2 + 0.01;
    for (var i = 0; i < n; i++) {
      var q = tiles[i];
      var cx2 = q.x * CELL + CELL / 2, cz2 = q.z * CELL + CELL / 2;
      var y = (q.kind === 'foundation' ? q.l * H + 0.302 : q.l * H + 0.078);
      var b = i * 12;
      pos[b] = cx2 - half; pos[b + 1] = y; pos[b + 2] = cz2 - half;
      pos[b + 3] = cx2 + half; pos[b + 4] = y; pos[b + 5] = cz2 - half;
      pos[b + 6] = cx2 + half; pos[b + 7] = y; pos[b + 8] = cz2 + half;
      pos[b + 9] = cx2 - half; pos[b + 10] = y; pos[b + 11] = cz2 + half;
      var u = i * 8;
      uv[u] = 0; uv[u + 1] = 0; uv[u + 2] = 1; uv[u + 3] = 0;
      uv[u + 4] = 1; uv[u + 5] = 1; uv[u + 6] = 0; uv[u + 7] = 1;
      var k = i * 6, v0 = i * 4;
      idx[k] = v0; idx[k + 1] = v0 + 1; idx[k + 2] = v0 + 2;
      idx[k + 3] = v0; idx[k + 4] = v0 + 2; idx[k + 5] = v0 + 3;
    }
    var g = new THREE.BufferGeometry();
    g.setAttribute('position', new THREE.BufferAttribute(pos, 3));
    g.setAttribute('uv', new THREE.BufferAttribute(uv, 2));
    g.setIndex(new THREE.BufferAttribute(idx, 1));
    g.computeVertexNormals();
    var mat = new THREE.MeshBasicMaterial({
      map: aoTexture(), transparent: true, depthWrite: false,
      polygonOffset: true, polygonOffsetFactor: -1, polygonOffsetUnits: -1
    });
    aoMesh = new THREE.Mesh(g, mat);
    aoMesh.renderOrder = 3;
    aoMesh.frustumCulled = false;
    scene.add(aoMesh);
  }
  // 墙根落地阴影：沿外露的地基边向外铺一条渐隐暗带，房子不再像浮在草地上
  var gsMesh = null, gsTex = null;
  function gsTexture() {
    if (gsTex) return gsTex;
    var c = cv(8, 64), x = c.getContext('2d');
    var g = x.createLinearGradient(0, 0, 0, 64);
    g.addColorStop(0, 'rgba(8,8,6,.46)');
    g.addColorStop(.35, 'rgba(8,8,6,.22)');
    g.addColorStop(1, 'rgba(8,8,6,0)');
    x.fillStyle = g; x.fillRect(0, 0, 8, 64);
    gsTex = new THREE.CanvasTexture(c);
    if (THREE.SRGBColorSpace) gsTex.colorSpace = THREE.SRGBColorSpace;
    return gsTex;
  }
  function rebuildGroundShadow() {
    if (gsMesh) { scene.remove(gsMesh); gsMesh.geometry.dispose(); gsMesh = null; }
    var fs = {}, list = [];
    state.pieces.forEach(function (q) {
      if (q.kind !== 'foundation') return;
      fs[q.x + ',' + q.z + ',' + q.l] = 1; list.push(q);
    });
    if (!list.length) return;
    var W = 1.5, verts = [], uvs = [], ind = [], vi = 0;
    function strip(x0, z0, x1, z1, nx, nz) {
      // 内边贴地基边，外边向外推 W
      var ax = x0, az = z0, bx = x1, bz = z1;
      var cx2 = x0 + nx * W, cz2 = z0 + nz * W, dx2 = x1 + nx * W, dz2 = z1 + nz * W;
      verts.push(ax, 0.006, az, bx, 0.006, bz, dx2, 0.006, dz2, cx2, 0.006, cz2);
      uvs.push(0, 0, 1, 0, 1, 1, 0, 1);
      ind.push(vi, vi + 1, vi + 2, vi, vi + 2, vi + 3); vi += 4;
    }
    list.forEach(function (q) {
      var x0 = q.x * CELL, z0 = q.z * CELL, x1 = x0 + CELL, z1 = z0 + CELL;
      if (!fs[q.x + ',' + (q.z - 1) + ',' + q.l]) strip(x0, z0, x1, z0, 0, -1);
      if (!fs[q.x + ',' + (q.z + 1) + ',' + q.l]) strip(x0, z1, x1, z1, 0, 1);
      if (!fs[(q.x - 1) + ',' + q.z + ',' + q.l]) strip(x0, z0, x0, z1, -1, 0);
      if (!fs[(q.x + 1) + ',' + q.z + ',' + q.l]) strip(x1, z0, x1, z1, 1, 0);
    });
    if (!verts.length) return;
    var g = new THREE.BufferGeometry();
    g.setAttribute('position', new THREE.Float32BufferAttribute(verts, 3));
    g.setAttribute('uv', new THREE.Float32BufferAttribute(uvs, 2));
    g.setIndex(ind);
    var m = new THREE.Mesh(g, new THREE.MeshBasicMaterial({
      map: gsTexture(), transparent: true, depthWrite: false,
      polygonOffset: true, polygonOffsetFactor: -1, polygonOffsetUnits: -1
    }));
    m.renderOrder = 2;
    m.frustumCulled = false;
    gsMesh = m;
    scene.add(m);
  }
  function scheduleAO() {
    if (aoTimer) clearTimeout(aoTimer);
    aoTimer = setTimeout(function () {
      aoTimer = 0;
      try { rebuildAO(); rebuildGroundShadow(); } catch (e) { }
    }, 90);
  }

  // ---------------- 幽灵 ----------------
  var ghost = null;
  function showGhost(p) {
    if (!p) { hideGhost(); return; }
    if (!ghost) { ghost = { mesh: null, key: '' }; }
    var pos = posOf(p);
    var gk = p.kind + ':' + (p.t || 0);
    if (!ghost.mesh || ghost.key !== gk) {
      if (ghost.mesh) scene.remove(ghost.mesh);
      ghost.mesh = new THREE.Mesh(geoOf(p.kind, p.t), ghostMat);
      ghost.key = gk;
      scene.add(ghost.mesh);
    }
    ghost.mesh.position.set(pos.x, pos.y, pos.z);
    ghost.mesh.rotation.y = pos.rot;
    var bad = canPlace(p);
    ghostMat.color.setHex(bad ? 0xe2483f : 0x4fc08d);
    ghostTip(p, bad);
    // 1.21.0（#2847 / #2848）：放部署物时直接画出它的有效半径，炮塔再叠加扇形射界
    deployPreview(p, true);
    // 1.20.0（清单 #2833）：施工边界圈一直画着，不用等超范围才提示
    ensureBoundRing().visible = true;
  }
  function hideGhost() {
    ghostMat.opacity = 0.42;
    if (ghost && ghost.mesh) { scene.remove(ghost.mesh); ghost.mesh = null; ghost.key = ''; }
    var t = document.getElementById('ghostTip'); if (t) t.classList.remove('on');
    if (boundRing) boundRing.visible = false;
    if (dvRing) { dvRing.visible = false; dvFanG.visible = false; }
  }

  // 1.20.0（清单 #2832）：放置前就给出这块的材料与血量，以及连放档位
  var tipEl0 = null;
  function ghostTip(p, bad) {
    if (!tipEl0) tipEl0 = document.getElementById('ghostTip');
    if (!tipEl0) return;
    if (bad) {
      tipEl0.innerHTML = '<b>' + bad + '</b>';
      tipEl0.classList.add('bad'); tipEl0.classList.add('on');
      return;
    }
    var c = costOf(p), bits = [];
    if (c.wood) bits.push('木 ' + c.wood);
    if (c.stone) bits.push('石 ' + c.stone);
    if (c.metal) bits.push('金 ' + c.metal);
    if (c.hqm) bits.push('高金 ' + c.hqm);
    var hp = hpOf(p.kind, p.g);
    var line = '(' + p.x + ', ' + p.z + ') 第' + (p.l + 1) + '层｜' +
      nameOf(p.kind) + (isDeploy(p.kind) ? '' : ' · ' + GRADES[p.g].name) +
      '｜' + (bits.length ? bits.join(' · ') : '无材料') + '｜' + hp + ' HP';
    if (chainN > 1 && !isDeploy(p.kind)) line += '｜<em>连放 ×' + chainN + '</em>';
    // 1.21.0（#2847 / #2848）：部署物把有效范围写进提示
    if (p.kind === 'tc') line += '｜<em>保护圈 ' + TC_R + 'm</em>';
    if (p.kind === 'turret') line += '｜<em>射界 120° · ' + DEPLOY_MAP.turret.range + 'm（朝 ' + DIRN[p.d || 0] + '）</em>';
    // 1.21.0（#2849）：地雷会踩到自己人
    if (p.kind === 'trap') line += '｜<b>自己人也会踩到</b>';
    // 1.21.0（#2864）：整栋还没有门的时候继续封墙，先提醒一句（不拦）
    if (p.kind === 'wall' || p.kind === 'doorway' || p.kind === 'window') {
      var opens = 0, wallsN = 0;
      state.pieces.forEach(function (q) {
        if (q.kind === 'door' || q.kind === 'doorway') opens++;
        else if (q.kind === 'wall' || q.kind === 'window') wallsN++;
      });
      if (opens === 0 && wallsN >= 6) line += '｜<b>整栋还没有门，再封就进不去了</b>';
    }
    tipEl0.innerHTML = line;
    tipEl0.classList.remove('bad'); tipEl0.classList.add('on');
  }

  // 施工边界（半径 31.5m 的平地圈）
  var boundRing = null;
  function ensureBoundRing() {
    if (boundRing) return boundRing;
    var g = new THREE.RingGeometry(31.32, 31.5, 128);
    var m = new THREE.MeshBasicMaterial({ color: 0xe8a33d, transparent: true, opacity: .34, side: THREE.DoubleSide, depthWrite: false });
    boundRing = new THREE.Mesh(g, m);
    boundRing.rotation.x = -Math.PI / 2;
    boundRing.position.y = 0.06;
    boundRing.visible = false;
    scene.add(boundRing);
    return boundRing;
  }

  // ---------------- 交互 ----------------
  // 1.20.0：连放档位 / 楼层锁 / 每构件材质记忆
  var chainN = 1, layerLock = {}, gradeMemo = {};
  (function () {
    try {
      var gm = localStorage.getItem('ik_h3d_gm'); if (gm) gradeMemo = JSON.parse(gm) || {};
      var cn = parseInt(localStorage.getItem('ik_h3d_chain') || '1', 10); if (cn > 0) chainN = cn;
      var kl = localStorage.getItem('ik_h3d_lock'); if (kl) layerLock = JSON.parse(kl) || {};
    } catch (e) {}
  })();
  function saveChain() { try { localStorage.setItem('ik_h3d_chain', String(chainN)); } catch (e) {} }
  function saveGradeMemo() { try { localStorage.setItem('ik_h3d_gm', JSON.stringify(gradeMemo)); } catch (e) {} }
  function saveLock() { try { localStorage.setItem('ik_h3d_lock', JSON.stringify(layerLock)); } catch (e) {} }
  function lockedAt(l) { return !!layerLock[l]; }
  function lockWarn(l) { toast('第 ' + (l + 1) + ' 层已锁定：先在「层」面板解锁再动它'); }
  function layerCount(l) { var n = 0; state.pieces.forEach(function (p) { if (p.l === l) n++; }); return n; }
  function layerList() {
    var seen = {}, order = [];
    state.pieces.forEach(function (p) { if (!seen[p.l]) { seen[p.l] = 1; order.push(p.l); } });
    order.sort(function (a, b) { return a - b; });
    return order;
  }
  function curLayer() {
    var l = Math.floor((cam.ty || 0) / H);
    return isFinite(l) ? Math.max(0, l) : 0;
  }
  function faceStep() {
    var dx = Math.sin(cam.yaw), dz = Math.cos(cam.yaw);
    if (Math.abs(dx) > Math.abs(dz)) return { dx: dx > 0 ? 1 : -1, dz: 0 };
    return { dx: 0, dz: dz > 0 ? 1 : -1 };
  }
  // 清单 #2870：楼梯/坡道接着上一段的方向
  function alignDir(x, z, l) {
    var nb = [[1, 0], [-1, 0], [0, 1], [0, -1]];
    for (var i = 0; i < nb.length; i++) {
      var q = at(cellKey(x + nb[i][0], z + nb[i][1], l, 'stairs')) || at(cellKey(x + nb[i][0], z + nb[i][1], l, 'ramp'));
      if (q) return q.d || 0;
    }
    return curDir;
  }
  // 清单 #2854：本层复制到上一层
  function copyLayerTo(src, dst) {
    if (lockedAt(src) || lockedAt(dst)) { lockWarn(lockedAt(src) ? src : dst); return 0; }
    var list = state.pieces.filter(function (p) { return p.l === src; });
    if (!list.length) { toast('第 ' + (src + 1) + ' 层还没有东西可复制'); return 0; }
    pushHistory();
    var n = 0;
    list.forEach(function (o) {
      var np = { kind: o.kind, x: o.x, z: o.z, l: dst, g: o.g, d: o.d || 0, t: o.t || 0 };
      if (canPlace(np) === null && addPiece(np, true)) n++;
    });
    recomputeSupport(); refreshCost(); refreshHud(); markDirty();
    toast(n ? ('第 ' + (src + 1) + ' 层复制了 ' + n + ' 块到第 ' + (dst + 1) + ' 层') : '目标层已经放满了，没地方复制');
    return n;
  }
  // 清单 #2878 / #2879：整栋抬高 / 下沉一层
  function shiftAll(delta) {
    if (!state.pieces.length) { toast('还没有建筑可以移动'); return 0; }
    var arr = state.pieces.map(function (p) {
      return { kind: p.kind, x: p.x, z: p.z, l: p.l + delta, g: p.g, d: p.d || 0, t: p.t || 0 };
    });
    for (var i = 0; i < arr.length; i++) if (arr[i].l < 0) { toast('已经在最底层了，没法再往下'); return 0; }
    for (var j = 0; j < arr.length; j++) if (lockedAt(arr[j].l - delta)) { lockWarn(arr[j].l - delta); return 0; }
    pushHistory();
    state.pieces.slice().forEach(function (p) { removePiece(p, true); });
    state.pieces = []; state.index = {}; state.seq = 1;
    var n = 0;
    arr.forEach(function (a) { if (addPiece({ kind: a.kind, x: a.x, z: a.z, l: a.l, g: a.g, d: a.d, t: a.t }, true)) n++; });
    recomputeSupport(); refreshCost(); refreshHud(); markDirty(); updateGroundShadow(); planVisSync();
    toast(delta > 0 ? ('整栋抬高了 1 层（' + n + ' 块）') : ('整栋下沉了 1 层（' + n + ' 块）'));
    return n;
  }
  // 清单 #2900：清空本层（二次确认）
  function clearLayer(l) {
    if (lockedAt(l)) { lockWarn(l); return 0; }
    var list = state.pieces.filter(function (p) { return p.l === l; });
    if (!list.length) { toast('第 ' + (l + 1) + ' 层是空的'); return 0; }
    pushHistory();
    list.forEach(function (p) { removePiece(p, true); });
    recomputeSupport(); refreshCost(); refreshHud(); markDirty();
    toast('已清空第 ' + (l + 1) + ' 层（' + list.length + ' 块，可撤销）');
    return list.length;
  }
  function clearLayerAsk(l) {
    openSheet('<h3>清空第 ' + (l + 1) + ' 层？</h3><p style="font-size:12px;opacity:.8;margin:0 0 10px">' +
      '这一层现在有 ' + layerCount(l) + ' 块，清完还能用撤销按钮撤回来。</p>' +
      '<div class="row"><button class="pri" onclick="window.__h3d.clearLayerDo(' + l + ')">确认清空</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">算了</button></div>');
  }
  function clearLayerDo(l) { closeSheet(); clearLayer(l); }
  // 清单 #2901：本层统一材质
  function unifyLayer(l, g) {
    if (lockedAt(l)) { lockWarn(l); return 0; }
    var list = state.pieces.filter(function (p) { return p.l === l && !isDeploy(p.kind); });
    if (!list.length) { toast('第 ' + (l + 1) + ' 层没有可换材质的块'); return 0; }
    pushHistory();
    list.forEach(function (p) {
      p.g = g; p.hpMax = hpOf(p.kind, g); p.hp = p.hpMax;
      if (p.mesh) { p.mesh.material = matOf(p.kind === 'door' ? 1 : g, p.support <= 0); relook(p); }
    });
    recomputeSupport(); refreshCost(); snd('up');
    toast('第 ' + (l + 1) + ' 层换成了 ' + GRADES[g].name + '（' + list.length + ' 块）');
    return list.length;
  }
  function gotoLayer(l) { closeSheet(); cam.ty = l * H + 1.2; updateCamera(); toast('镜头移到第 ' + (l + 1) + ' 层'); }
  function toggleLock(l) { layerLock[l] = !layerLock[l]; saveLock(); toast(layerLock[l] ? ('第 ' + (l + 1) + ' 层已锁定') : ('第 ' + (l + 1) + ' 层已解锁')); layerSheet(); }
  function setChain(n) { chainN = n; saveChain(); toast('连放 ×' + n); layerSheet(); }
  // 1.21.0（#2850）：箱子改名——名字会存进存档与分享码，并在箱子上方挂标签
  function boxRenameSheet(p) {
    var name = (p && p.name) || '';
    openSheet('<h3>给箱子起个名</h3>' +
      '<p style="font-size:12px;opacity:.78;margin:0 0 10px">名字挂在箱子上方，存档 / 导出分享码都会带上；留空就是取消名字。</p>' +
      '<input id="boxNameIn" maxlength="12" placeholder="例如：硫磺 / 枪 / 备用甲" value="' + name.replace(/"/g, '&quot;') + '" ' +
      'style="width:100%;height:44px;border-radius:12px;border:1px solid rgba(255,255,255,.18);background:rgba(255,255,255,.06);color:#e8f1ff;font-size:14px;padding:0 12px;outline:none">' +
      '<div class="row"><button class="pri" onclick="window.__h3d.boxRenameDo(' + p.id + ')">保存名字</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>');
    setTimeout(function () { var i = document.getElementById('boxNameIn'); if (i) { i.focus(); i.select(); } }, 120);
  }
  function boxRenameDo(id) {
    var p = null;
    state.pieces.forEach(function (q) { if (q.id === id) p = q; });
    if (!p) { closeSheet(); return toast('箱子找不到了'); }
    var i = document.getElementById('boxNameIn');
    var nm = i ? i.value.trim().slice(0, 12) : '';
    pushHistory();
    p.name = nm;
    refreshBoxLabel(p);
    closeSheet();
    toast(nm ? ('箱子改名为「' + nm + '」') : '已清空箱子名字');
  }
  // 1.21.0：部署物一览（抄家前先看对面有什么）
  function deploySheet() {
    var ds = state.pieces.filter(function (p) { return isDeploy(p.kind); });
    if (!ds.length) {
      openSheet('<h3>部署物一览</h3><p style="font-size:13px;opacity:.8">现在一个部署物都没有：部署栏里可以放领地柜、箱子、炮塔、地雷。</p>' +
        '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>');
      return;
    }
    window.__deployList = ds;
    var rows = ds.slice(0, 30).map(function (p, i) {
      var extra = p.kind === 'turret' ? ('电量 ' + Math.round(p.power) + '% · 备弹 ' + p.shots) : (Math.round(p.hp) + ' / ' + p.hpMax + ' HP');
      return '<div style="display:flex;gap:6px;align-items:center;margin:0 0 4px;padding:6px 8px;border-radius:10px;background:rgba(255,255,255,.055);text-align:left">' +
        '<div style="flex:1;min-width:0;font-size:11.5px;line-height:1.4"><b>' + nameOf(p.kind) + (p.name ? '「' + p.name + '」' : '') + '</b>' +
        ' <span style="opacity:.58">' + p.x + ',' + p.z + '·L' + (p.l + 1) + '</span> <span style="opacity:.66">' + extra + '</span></div>' +
        (p.kind === 'box' ? '<button class="sb" style="flex:0 0 40px;min-height:26px;padding:0" onclick="window.__h3d.boxRenameById(' + p.id + ')">改名</button>' : '') +
        '<button class="sb" style="flex:0 0 36px;min-height:26px;padding:0" onclick="window.__h3d.lookAtDeploy(' + i + ')">看</button></div>';
    }).join('');
    var tc = tcPiece();
    openSheet('<h3>部署物一览</h3>' +
      '<p style="font-size:11.5px;opacity:.76;margin:0 0 7px">共 ' + ds.length + ' 个' + (tc ? '，领地柜在 ' + tc.x + ',' + tc.z : '，还没有领地柜（没有保护圈）') + '。</p>' +
      rows + '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>');
  }
  // 部署物一览里直接改名：点箱子容易偏到地基上，这里给一条稳的路
  function boxRenameById(id) {
    var p = null;
    state.pieces.forEach(function (q) { if (q.id === id) p = q; });
    if (!p || p.kind !== 'box') return toast('这个箱子已经不在了');
    boxRenameSheet(p);
  }
  function lookAtDeploy(i) {
    var p = (window.__deployList || [])[i];
    if (!p) return;
    closeSheet(); focusCell(p.x, p.z, p.l);
    toast(nameOf(p.kind) + (p.name ? '「' + p.name + '」' : '') + ' 已定位');
  }
  // 1.21.0（#2852 / #2853）：整栋镜像 / 旋转 90°，都是一次重建
  function rebuildPieces(arr, label) {
    pushHistory();
    state.pieces.slice().forEach(function (p) { removePiece(p, true); });
    state.pieces = []; state.index = {}; state.seq = 1;
    var n = 0;
    arr.forEach(function (a) {
      var np = { kind: a.kind, x: a.x, z: a.z, l: a.l, g: a.g, d: a.d || 0, t: a.t || 0, name: a.name };
      var made = addPiece(np, true);
      if (made) { n++; if (a.name) { made.name = a.name; refreshBoxLabel(made); } }
    });
    recomputeSupport(); refreshCost(); refreshHud(); markDirty(); updateGroundShadow();
    toast(label + '（' + n + ' / ' + arr.length + ' 块）');
    return n;
  }
  function mirrorBase() {
    if (!state.pieces.length) { toast('还没有建筑可以镜像'); return 0; }
    var sx = 0, n = 0;
    state.pieces.forEach(function (p) { sx += p.x; n++; });
    var m = Math.round(sx / n);
    var DM = [2, 3, 0, 1];
    var arr = state.pieces.map(function (p) {
      return { kind: p.kind, x: 2 * m - 1 - p.x, z: p.z, l: p.l, g: p.g, d: DM[p.d || 0], t: p.t || 0, name: p.name };
    });
    return rebuildPieces(arr, '整栋已左右镜像');
  }
  function rotateBase() {
    if (!state.pieces.length) { toast('还没有建筑可以旋转'); return 0; }
    var sx = 0, sz = 0, n = 0;
    state.pieces.forEach(function (p) { sx += p.x; sz += p.z; n++; });
    var m = Math.round(sx / n), k = Math.round(sz / n);
    var arr = state.pieces.map(function (p) {
      var dx = p.x - m, dz = p.z - k;
      return { kind: p.kind, x: m - dz, z: k + dx, l: p.l, g: p.g, d: ((p.d || 0) + 1) % 4, t: p.t || 0, name: p.name };
    });
    return rebuildPieces(arr, '整栋已旋转 90°');
  }

  function layerSheet() {
    var l = curLayer();
    var rows = layerList().map(function (n) {
      var on = lockedAt(n);
      return '<div class="row"><button' + (on ? ' class="gray"' : '') + ' onclick="window.__h3d.gotoLayer(' + n + ')">第 ' + (n + 1) + ' 层 · ' + layerCount(n) + ' 块' + (on ? '（已锁）' : '') + '</button>' +
        '<button class="sb" style="flex:0 0 64px" onclick="window.__h3d.toggleLock(' + n + ')">' + (on ? '解锁' : '锁') + '</button></div>';
    }).join('') || '<p style="font-size:13px;opacity:.8">还没有任何块。</p>';
    var chain = [1, 3, 5].map(function (n) {
      return '<button class="sb' + (chainN === n ? ' on' : '') + '" onclick="window.__h3d.setChain(' + n + ')">×' + n + '</button>';
    }).join('');
    openSheet('<h3>楼层与批量</h3>' +
      '<p style="font-size:12px;opacity:.78;margin:0 0 10px">镜头在第 <b>' + (l + 1) + '</b> 层 · 全场 ' + state.pieces.length + ' 块。锁住的层不会被放、拆、炸、换材质。</p>' +
      '<div style="font-size:11px;opacity:.7;margin:0 0 6px">连放档位：一次点击沿朝向连放几格</div>' +
      '<div class="row">' + chain + '</div>' +
      '<div class="row"><button onclick="window.__h3d.copyLayerTo(' + l + ',' + (l + 1) + ')">第 ' + (l + 1) + ' 层复制到第 ' + (l + 2) + ' 层</button></div>' +
      '<div class="row"><button onclick="window.__h3d.toggleLock(' + l + ')">' + (lockedAt(l) ? '解锁本层' : '锁住本层') + '</button>' +
      '<button class="sb" onclick="window.__h3d.clearLayerAsk(' + l + ')">清空本层</button></div>' +
      '<div style="font-size:11px;opacity:.7;margin:10px 0 0">本层统一材质</div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.unifyLayer(' + l + ',1)">木</button>' +
      '<button class="sb" onclick="window.__h3d.unifyLayer(' + l + ',2)">石</button>' +
      '<button class="sb" onclick="window.__h3d.unifyLayer(' + l + ',3)">金属</button>' +
      '<button class="sb" onclick="window.__h3d.unifyLayer(' + l + ',4)">装甲</button></div>' +
      '<div class="row"><button onclick="window.__h3d.mirrorBase()">整栋左右镜像</button>' +
      '<button class="sb" onclick="window.__h3d.rotateBase()">旋转 90°</button></div>' +
      '<div style="font-size:11px;opacity:.7;margin:10px 0 0">整片铺地基（以镜头中心为准）</div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.fillBase(5)">5×5</button>' +
      '<button class="sb" onclick="window.__h3d.fillBase(7)">7×7</button>' +
      '<button class="sb" onclick="window.__h3d.fillBase(9)">9×9</button></div>' +
      '<div style="font-size:11px;opacity:.7;margin:10px 0 0">放置辅助</div>' +
      '<div class="row"><button class="' + (AUTO.on ? '' : 'gray') + '" onclick="window.__h3d.toggleAuto()">吸附：' + (AUTO.on ? '开' : '关') + '</button>' +
      '<button class="' + (MIR.on ? '' : 'gray') + '" onclick="window.__h3d.toggleMirror()">镜像：' + (MIR.on ? (MIR.axis === 'x' ? '左右' : '前后') : '关') + '</button></div>' +
      '<div style="font-size:11px;opacity:.7;margin:10px 0 0">整栋移动（会重建所有块的网格）</div>' +
      '<div class="row"><button onclick="window.__h3d.shiftAll(1)">整栋抬高一层</button>' +
      '<button class="sb" onclick="window.__h3d.shiftAll(-1)">整栋下沉</button></div>' +
      '<div style="font-size:11px;opacity:.7;margin:12px 0 0">材质与显示</div>' +
      '<div class="row"><button onclick="window.__h3d.costSheet()">材质成本表</button>' +
      '<button class="sb" onclick="window.__h3d.switchesSheet()">显示开关</button></div>' +
      '<div class="row"><button onclick="window.__h3d.bulkSheet()">批量升级 · 预算</button>' +
      '<button class="sb" onclick="window.__h3d.statsSheet()">材质统计</button></div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.ceilingSheet()">屋顶/地板/地基材质</button>' +
      '<button class="sb" onclick="window.__h3d.mixSheet()">夹层提示</button></div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.costCompareSheet()">材质成本对比</button>' +
      '<button class="sb" onclick="window.__h3d.filterSheet()">按材质筛选</button></div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.numSheet()">数值表（' + (RUST_NUM.custom ? '自定义' : '官方') + '）</button>' +
      '<button class="sb" onclick="window.__h3d.ammoSheet()">弹药伤害表</button></div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.bldSheet()">建造回放（' + BLD.length + ' 步）</button>' +
      '<button class="sb" onclick="window.__h3d.unsSheet()">结构诊断</button></div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.floorSheet()">楼层管理（最高 ' + maxHeight().top + ' 层）</button>' +
      '<button class="sb" onclick="window.__h3d.factorSheet()">影响因子</button></div>' +
      '<div style="font-size:11px;opacity:.7;margin:12px 0 6px">各层一览</div>' + rows +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>');
  }

  var curPart = 'foundation', curGrade = 1, curTri = 0, curDir = 0;
  // 1.49.0（#3832 / #3834）：放墙时贴已有墙自动共线 / 边放边镜像
  var AUTO = { on: true }, MIR = { on: false, axis: 'x' }, mirrorCnt = 0, triClickAt = 0;
  // 1.50.0：上限提示 / 振动 / 预设 / 长按菜单 / 批量升级
  var VIB = { on: true }, capWarned = 0, holdMenuTim = 0, PRESET = { on: null };
  // 1.51.0：建造记录 / 随机材质 / 轮廓线 / 模拟库存
  var BLD = [], bldRec = true, bldTim = 0, bldMax = 500;
  var RAND = { on: false }, EDGE2 = { on: false };
  var INV_CAP = [99999, 26000, 20000, 12000, 6000];   // 树枝 / 木 / 石 / 金属 / 装甲 的模拟持有上限
  var upHist = false, upCnt = 0, upAt2 = 0, upDone = null;
  var mode = 'build', tool = 'place', wpn = 'c4';
  var raidStats = { swings: 0, sulfur: 0, broke: 0, by: {} };
  var raidLog = [], raidBase = null, replay = null;

  var pointers = {}, dragging = false, moved = 0, lastX = 0, lastY = 0, pinchD = 0, downTime = 0;
  var tapEarly = null;
  // ---------------- 1.39.0（#3749 #3750 #3752）：老内核降级 / 低内存关粒子 / 手势条留白 ----------------
  var LITE = { on: false, why: [], fx: true, mem: 0 };
  (function () {
    try { if (localStorage.getItem('ik_h3d_fx') === '0') LITE.fx = false; } catch (err) {}
    var why = [];
    try {
      var ua = navigator.userAgent || '';
      var m = /Chrome\/(\d+)/.exec(ua);
      if (!window.PointerEvent) why.push('无 Pointer 事件');
      if (m && parseInt(m[1], 10) > 0 && parseInt(m[1], 10) < 90) why.push('Chrome ' + m[1] + ' 老内核');
      if (!window.THREE || !THREE.WebGLRenderer) why.push('无 WebGL');
      var blurOk = !!(window.CSS && CSS.supports &&
        (CSS.supports('backdrop-filter', 'blur(2px)') || CSS.supports('-webkit-backdrop-filter', 'blur(2px)')));
      if (!blurOk) why.push('不支持毛玻璃');
      LITE.mem = navigator.deviceMemory || 0;
      if (LITE.mem && LITE.mem <= 2) why.push('内存 ' + LITE.mem + 'G');
    } catch (err) { why.push('检测失败'); }
    LITE.on = why.length > 0;
    LITE.why = why;
    LITE.fx = !(LITE.mem && LITE.mem <= 2) && why.indexOf('无 WebGL') < 0;
    try {
      if (LITE.on) document.body.classList.add('lite');
      var pr = document.createElement('div');
      pr.style.cssText = 'position:absolute;left:-9px;bottom:-9px;width:1px;height:1px;padding-bottom:env(safe-area-inset-bottom);';
      document.body.appendChild(pr);
      var pb = parseFloat(getComputedStyle(pr).paddingBottom) || 0;
      document.body.removeChild(pr);
      // 全面屏手势条机型有的不给 safe-area，这里补一段，别让建造条压在小横条上
      if (pb < 1) document.body.classList.add('nogest');
    } catch (err) {}
  })();
  var lastAvg = null;                                     // 双指中心（旋转用）
  var holdStart = 0, holdLast = 0, holdKey = '', holdHist = false;
  var holdCell = null, holdDirv = null, holdTurnAt = 0;   // 连铺方向锁定
  // 1.16.0：手机上「点一下再点一下」是最大抱怨——单指滑动直接沿手指铺，不再要求先点一次
  var dragBuild = true, dragHist = false, dragPlaced = false, dragLast = 0, dragCnt = 0;
  var lastDragCell = null;                                // 上一格，用来补齐划太快跳过的格子
  var multiUsed = false;        // 本次手势用过双指（缩放），抬手不能算点击
  var ghostAt = 0;              // 幽灵方块的最小重绘间隔
  // 1.48.0（#3825 / #3826）：删除/擦除这条线
  var eraHist = false, eraCnt = 0, lastEraCell = null, eraAt = 0, delGhostM = null;

  function pointDist(a, b) { return Math.hypot(a.x - b.x, a.y - b.y); }

  canvas.addEventListener('pointerdown', function (e) {
    // 1.37.0（#3739）：接了鼠标的平板/桌面——右键拆、左键放，和电脑上一样
    if (e.pointerType === 'mouse' && e.button === 2) { e.preventDefault(); mouseDel(e); return; }
    // 1.51.0（#3846）：手指从底栏边缘滑到画布上，不算建造——先看是不是贴着停靠栏
    var dkEl = document.querySelector('.dock');
    if (dkEl && !(mode === 'raid')) {
      var dkR = dkEl.getBoundingClientRect();
      if (dkR.height && e.clientY >= dkR.top - 4) return;
    }
    // 1.41.0（#3765）：模板放置模式——按下即预览落点，抬手落下
    if (TPLP.on) {
      try { canvas.setPointerCapture && canvas.setPointerCapture(e.pointerId); } catch (err) {}
      pointers[e.pointerId] = { x: e.clientX, y: e.clientY };
      if (Object.keys(pointers).length === 1) {
        dragging = true; moved = 0; lastX = e.clientX; lastY = e.clientY; downTime = Date.now(); multiUsed = false;
        tplpHover(e.clientX, e.clientY);
      } else {
        multiUsed = true; dragging = false;
      }
      return;
    }
    if (walk.on) return;
    if (SIM.on) return;
    try { canvas.setPointerCapture && canvas.setPointerCapture(e.pointerId); } catch (err) {}
    pointers[e.pointerId] = { x: e.clientX, y: e.clientY };
    if (e.pointerType === 'pen') penP = { p: (typeof e.pressure === 'number' ? e.pressure : 0.5), t: Date.now() };
    var n = Object.keys(pointers).length;
    if (n === 1) {
      dragging = true; moved = 0; lastX = e.clientX; lastY = e.clientY; downTime = Date.now();
      holdStart = Date.now(); holdKey = ''; holdHist = false; multiUsed = false; lastDragCell = null;
      // 1.39.0（#3751）：打炸药 / 拆 / 升级这三种不用等抬手，按下就动。
      // 拆和升级留了后悔药——手指一划超过 12px 就当误触，立刻撤回；炸出去的收不回。
      tapEarly = null;
      if (holdMenuTim) { clearTimeout(holdMenuTim); holdMenuTim = 0; }
      if (mode === 'build' && tool === 'place') {          // #3838：按住一块别动，700ms 弹菜单
        var mpx = e.clientX, mpy = e.clientY;
        holdMenuTim = setTimeout(function () {
          holdMenuTim = 0;
          if (!dragging || moved > 12) return;
          var mh = pick(mpx, mpy);
          if (mh && mh.piece) { actionSheet(mh.piece); vib(12); }
        }, 700);
      }
      if (!(SCAN && SCAN.on) && !(SIM && SIM.on) && cam && !(TRACE && TRACE.on) &&
          (mode === 'raid' || (mode === 'build' && (tool === 'del' || tool === 'upgrade')))) {
        tapEarly = { x: e.clientX, y: e.clientY, undoable: mode === 'build' && tool !== 'del' };
        onTap(e.clientX, e.clientY);
      }
    }
    if (n === 2) {
      var ids = Object.keys(pointers);
      pinchD = pointDist(pointers[ids[0]], pointers[ids[1]]);
      // 5.6.38：一根手指按着、第二根补上来缩放，抬手时曾被判成一次「点击」，
      // 于是缩放手势会顺手放下一个方块 / 打出一发炸药。这里把本次手势标记成双指，
      // 后面一律不再触发 tap。
      multiUsed = true; dragging = false; holdCell = null; holdDirv = null; hideGhost();
      var ax0 = 0, ay0 = 0;
      for (var jj = 0; jj < ids.length; jj++) { ax0 += pointers[ids[jj]].x; ay0 += pointers[ids[jj]].y; }
      lastAvg = { x: ax0 / ids.length, y: ay0 / ids.length };
    }
  });

  canvas.addEventListener('pointermove', function (e) {
    if (!pointers[e.pointerId]) return;
    pointers[e.pointerId] = { x: e.clientX, y: e.clientY };
    var ids = Object.keys(pointers), n = ids.length;
    if (TPLP.on) {
      if (n === 1 && dragging) {
        moved += Math.abs(e.clientX - lastX) + Math.abs(e.clientY - lastY);
        lastX = e.clientX; lastY = e.clientY;
        tplpHover(e.clientX, e.clientY);
      }
      return;
    }
    if (n === 1 && dragging) {
      var dx = e.clientX - lastX, dy = e.clientY - lastY;
      moved += Math.abs(dx) + Math.abs(dy);
      if (tapEarly && moved > 12) {                 // #3751 误触回滚
        // 1.50.0（#3839）：升级模式划一片要连续升，不能一划就把第一块撤回去
        if (tapEarly.undoable && tool !== 'upgrade') { try { undo(); } catch (err) {} }
        tapEarly = null;
      }
      if (mode === 'build' && tool === 'place' && dragBuild && moved > 10) {
        // 手指落在地面/建筑上就顺着铺；指到天空才当转视角，手指不会被「抢」走
        var dh = pick(e.clientX, e.clientY);
        if (dh) { dragPaint(e.clientX, e.clientY); lastX = e.clientX; lastY = e.clientY; return; }
        dragLog.push('sky'); if (dragLog.length > 40) dragLog.shift();
      }
      cam.yaw -= dx * 0.006;
      cam.pitch = Math.max(0.18, Math.min(1.42, cam.pitch + dy * 0.005));
      lastX = e.clientX; lastY = e.clientY;
      updateCamera();
    } else if (n === 2) {
      // 两根手指：缩放 + 旋转（单指已用于建造，转视角交给双指）
      if (lastAvg) {
        var ax = 0, ay = 0;
        for (var ii = 0; ii < ids.length; ii++) { ax += pointers[ids[ii]].x; ay += pointers[ids[ii]].y; }
        ax /= ids.length; ay /= ids.length;
        cam.yaw -= (ax - lastAvg.x) * 0.005;
        cam.pitch = Math.max(0.18, Math.min(1.42, cam.pitch + (ay - lastAvg.y) * 0.004));
        lastAvg = { x: ax, y: ay };
        updateCamera();
      }
      var d = pointDist(pointers[ids[0]], pointers[ids[1]]);
      if (pinchD > 0) {
        cam.dist = Math.max(7, Math.min(96, cam.dist * (pinchD / Math.max(1, d))));
        updateCamera();
      }
      pinchD = d;
    }
    if (mode === 'build' && tool === 'del' && dragging && moved > 8) {
      dragErase(e.clientX, e.clientY);          // #3826：按住划一片，划过就拆
      return;
    }
    if (mode === 'build' && tool === 'upgrade' && dragging && moved > 8) {
      dragUpgrade(e.clientX, e.clientY);        // #3839：升级模式划过一片 = 一片一起升
      return;
    }
    if (mode === 'build' && tool === 'place' && dragging) {
      // 按住连铺：超过 380ms 且指针基本没移动，就在经过的格子上连续放
      var held = Date.now() - holdStart;
      if (!dragBuild && held > 380 && moved < 400) {   // 拖动建造开着时不再走「长按连铺」，避免一次手势放两套
        var now = Date.now();
        if (now - holdLast > 120) {
          holdLast = now;
          var hit2 = pick(e.clientX, e.clientY);
          var pp = hit2 ? resolvePlace(curPart, hit2) : null;
          if (pp) {
            // 方向锁定：指针跳格时沿已锁方向逐格推进，避免快速拖动连成一片
            if (holdCell && pp.l === holdCell.l) {
              var sdx = pp.x - holdCell.x, sdz = pp.z - holdCell.z;
              var step = Math.abs(sdx) + Math.abs(sdz);
              if (step === 1) {
                var same = holdDirv && holdDirv.dx === sdx && holdDirv.dz === sdz;
                // #3822：方向锁定窗口 260 → 900ms，连铺时手指抖一下不会把一排墙摆歪
                if (!same && now - holdTurnAt > 900) { holdDirv = { dx: sdx, dz: sdz }; holdTurnAt = now; }
              } else if (step > 1 && holdDirv) {
                pp = Object.assign({}, pp, { x: holdCell.x + holdDirv.dx, z: holdCell.z + holdDirv.dz });
              }
            }
            if (!canPlace(pp)) {
              var k2 = keyOf(pp);
              if (k2 !== holdKey && !state.index[k2]) {
                if (!holdHist) { pushHistory(); holdHist = true; }
                if (addPiece(pp)) {
                  refreshCost(); holdKey = k2; holdCell = { x: pp.x, z: pp.z, l: pp.l }; hideGhost();
                }
              }
            }
          }
        }
        return;
      }
      if (moved < 12) {
        var tnow = Date.now();
        if (tnow - ghostAt >= 32) {
          ghostAt = tnow;
          var hit = pick(e.clientX, e.clientY);
          showGhost(hit ? resolvePlace(curPart, hit) : null);
        }
      }
    }
  });

  canvas.addEventListener('pointerup', function (e) {
    if (TPLP.on) {
      var idsP = Object.keys(pointers);
      delete pointers[e.pointerId];
      releaseCapture(e);
      if (idsP.length <= 1) {
        dragging = false;
        if (moved < 12 && !multiUsed) tplpDrop(e.clientX, e.clientY);
      }
      return;
    }
    if (walk.on) return;
    var ids = Object.keys(pointers);
    delete pointers[e.pointerId];
    releaseCapture(e);
    if (ids.length === 2 && !walk.on) {
      // 两指缩放后先抬起一根：剩下的那根继续当拖动用（转视角），但本次手势已标记为双指，
      // 不会在最后一次抬手时变成点击放方块。
      dragging = true; lastX = e.clientX; lastY = e.clientY; pinchD = 0;
      return;
    }
    if (ids.length <= 1) {
      var isTap = dragging && !multiUsed && moved < 10 && (Date.now() - downTime) < 500;
      var didDrag = dragPlaced;
      var early = tapEarly;
      tapEarly = null;
      dragging = false; pinchD = 0; holdKey = ''; holdCell = null; holdDirv = null;
      lastAvg = null;
      if (eraCnt) toast((LANG === 'en' ? 'Erased ' + eraCnt + ' · one undo brings them back' : '拆了 ' + eraCnt + ' 块，撤销一次全退回来'));
      if (upCnt) toast('升了 ' + upCnt + ' 块，撤销一次全退回来');
      eraHist = false; eraCnt = 0; lastEraCell = null; eraAt = 0; delGhostOf(null);
      upHist = false; upCnt = 0; upAt2 = 0; upDone = null;
      if (holdMenuTim) { clearTimeout(holdMenuTim); holdMenuTim = 0; }
      if (didDrag) { dragPlaced = false; dragHist = false; dragCnt = 0; lastDragCell = null; refreshCost(); }
      else if (isTap) { if (!early) onTap(e.clientX, e.clientY); penAfterTap(e); }
    }
  });
  // 1.16.0：滑动铺设——同格不重复放，一次手势只压一条撤销记录
  var dragLog = [];
  // ============ 1.48.0（#3825）：拆掉的块闪一下 ============
  function delFlash(piece) {
    try {
      if (!piece || !piece.mesh) return;
      var mat = new THREE.MeshBasicMaterial({ color: 0xfff3c4, transparent: true, opacity: 0.5, depthWrite: false });
      var m = new THREE.Mesh(piece.mesh.geometry, mat);
      m.position.copy(piece.mesh.position); m.rotation.copy(piece.mesh.rotation); m.scale.copy(piece.mesh.scale);
      scene.add(m);
      var t0 = Date.now();
      (function fade() {
        var k = (Date.now() - t0) / 300;
        if (k >= 1) { scene.remove(m); mat.dispose(); return; }
        mat.opacity = 0.55 * (1 - k);
        m.scale.multiplyScalar(0.994);
        if (window.requestAnimationFrame) requestAnimationFrame(fade);
      })();
    } catch (e) {}
  }

  // ============ 1.48.0（#3828）：拆之前先红一下，告诉你拆的是这块 ============
  function delGhostOf(piece) {
    try {
      if (!piece) { if (delGhostM) { scene.remove(delGhostM); delGhostM = null; } return; }
      if (!delGhostM) {
        delGhostM = new THREE.Mesh(piece.mesh.geometry,
          new THREE.MeshBasicMaterial({ color: 0xff5a4a, transparent: true, opacity: 0.4, depthWrite: false }));
        scene.add(delGhostM);
      }
      delGhostM.geometry = piece.mesh.geometry;
      delGhostM.position.copy(piece.mesh.position); delGhostM.rotation.copy(piece.mesh.rotation); delGhostM.scale.copy(piece.mesh.scale);
    } catch (e) {}
  }

  // ============ 1.51.0（#3850）：两侧面板收起 ============
  function foldL() {
    var g = document.getElementById('grades'), b = document.getElementById('foldL');
    if (!g || !b) return;
    var on = g.classList.toggle('fold');
    b.textContent = on ? '›' : '‹';
    b.classList.toggle('act', on);
  }
  function foldR() {
    var t = document.querySelector('.right .tools'), b = document.getElementById('foldR');
    if (!t || !b) return;
    var on = t.classList.toggle('fold');
    b.textContent = on ? '‹' : '›';
    b.classList.toggle('act', on);
  }
  // ============ 1.54.0（#3875 / #3876）：数值表外置 + 可改 ============
  // 一张表把「按哪一版 Rust、每种材质多少血、每种炸药多少伤害」放在一起，改数值只碰这里。
  var RUST_NUM = {
    version: 'Rust 2026-12 现行',
    base: 'Rust 2026-12 现行',
    doorRatio: 0.6,
    hp: {},
    dmg: {},
    custom: false
  };
  GRADES.forEach(function (g) { RUST_NUM.hp[g.id] = g.hp; });
  Object.keys(EXPL).forEach(function (k) { RUST_NUM.dmg[k] = EXPL[k].dmg.slice(); });
  (function loadNum() {
    try {
      var raw = localStorage.getItem('ik_h3d_num');
      if (!raw) return;
      var o = JSON.parse(raw);
      if (o && o.hp) Object.keys(o.hp).forEach(function (k) {
        if (RUST_NUM.hp[k] != null && +o.hp[k] > 0) RUST_NUM.hp[k] = +o.hp[k];
      });
      if (o && o.dmg) Object.keys(o.dmg).forEach(function (k) {
        if (!RUST_NUM.dmg[k] || !Array.isArray(o.dmg[k])) return;
        for (var i = 0; i < 5; i++) if (+o.dmg[k][i] > 0) RUST_NUM.dmg[k][i] = +o.dmg[k][i];
      });
      RUST_NUM.custom = true;
      if (o.version) RUST_NUM.version = o.version;
    } catch (e) {}
  })();
  function numHp(g) {
    var G = GRADES[g < 0 ? 1 : g] || GRADES[1];
    var v = RUST_NUM.hp[G.id];
    return v != null ? v : G.hp;
  }
  function numDmg(w, g) {
    var a = RUST_NUM.dmg[w];
    if (a && a[g] != null) return a[g];
    return EXPL[w] ? EXPL[w].dmg[g] : 250;
  }
  function saveNum() {
    try {
      localStorage.setItem('ik_h3d_num', JSON.stringify({ version: RUST_NUM.version, hp: RUST_NUM.hp, dmg: RUST_NUM.dmg }));
    } catch (e) {}
  }
  function resetNum() {
    GRADES.forEach(function (g) { RUST_NUM.hp[g.id] = g.hp; });
    Object.keys(EXPL).forEach(function (k) { RUST_NUM.dmg[k] = EXPL[k].dmg.slice(); });
    RUST_NUM.custom = false; RUST_NUM.version = 'Rust 2026-12 现行';
    try { localStorage.removeItem('ik_h3d_num'); } catch (e) {}
    closeSheet(); toast('数值已恢复官方');
  }
  function numSheet() {
    var E = LANG === 'en';
    var hpRows = GRADES.map(function (g, i) {
      var id = (g.id || ('g' + i));
      return '<div style="display:flex;align-items:center;gap:8px;margin:0 0 6px">' +
        '<i class="sw" style="flex:0 0 20px;width:20px;height:20px;border-radius:6px;background:' + g.sw + '"></i>' +
        '<span style="flex:0 0 44px;font-size:12px">' + g.name + '</span>' +
        '<input data-nk="hp:' + id + '" type="number" min="1" step="10" value="' + numHp(i) + '" style="flex:1;height:34px;border-radius:10px;border:1px solid rgba(255,255,255,.16);background:rgba(255,255,255,.05);color:#e8f1ff;font-size:13px;padding:0 8px;outline:none">' +
        '</div>';
    }).join('');
    var dmgRows = ['c4', 'rocket', 'satchel'].map(function (w) {
      var arr = RUST_NUM.dmg[w] || [];
      var cells = [1, 2, 3, 4].map(function (g) {
        return '<input data-nk="dmg:' + w + ':' + g + '" type="number" min="1" step="5" value="' + (arr[g] || 0) + '" style="flex:1;min-width:0;height:30px;border-radius:8px;border:1px solid rgba(255,255,255,.14);background:rgba(255,255,255,.05);color:#e8f1ff;font-size:12px;padding:0 5px;outline:none">';
      }).join('');
      return '<div style="margin:0 0 6px"><div style="font-size:10.5px;opacity:.7;margin:0 0 3px">' + (EXPL[w] ? EXPL[w].name : w) + ' · 木/石/金属/装甲</div>' +
        '<div style="display:flex;gap:4px">' + cells + '</div></div>';
    }).join('');
    openSheet('<h3>' + (E ? 'Numbers' : '数值表') + '</h3>' +
      '<div style="display:flex;align-items:center;gap:8px;margin:0 0 8px">' +
      '<span style="flex:0 0 auto;font-size:11px;opacity:.75">数值版本</span>' +
      '<input data-nk="ver" type="text" maxlength="28" value="' + (RUST_NUM.version || '').replace(/"/g, '&quot;') + '" ' +
      'placeholder="例如 Rust 2026-12 现行" style="flex:1;height:34px;border-radius:10px;border:1px solid rgba(255,255,255,.16);background:rgba(255,255,255,.05);color:#e8f1ff;font-size:12.5px;padding:0 8px;outline:none">' +
      '</div>' +
      '<p style="font-size:11.5px;opacity:.76;margin:0 0 4px">当前按 <b>' + numTag() + '</b> 算' +
      (RUST_NUM.custom ? '（你改过，只在本机生效）' : '') + '</p>' +
      '<div style="font-size:11px;opacity:.66;margin:0 0 8px">改完点「应用」：算发数、成本表、批量升级的预算全部按新值走；不动存档里的血量比例。</div>' +
      hpRows + '<div style="height:1px;background:rgba(255,255,255,.1);margin:8px 0"></div>' + dmgRows +
      '<div class="row" style="margin-top:8px"><button class="pri" onclick="window.__h3d.numApply()">应用</button>' +
      '<button class="sb" onclick="window.__h3d.resetNum()">恢复官方</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>');
  }
  function numApply() {
    var box = document.getElementById('sheetBox');
    if (!box) return;
    box.querySelectorAll('input[data-nk]').forEach(function (inp) {
      var k = inp.getAttribute('data-nk').split(':');
      var v = +inp.value;
      if (!(v > 0)) return;
      if (k[0] === 'hp') { if (RUST_NUM.hp[k[1]] != null) RUST_NUM.hp[k[1]] = v; }
      else if (k[0] === 'dmg') { if (RUST_NUM.dmg[k[1]]) RUST_NUM.dmg[k[1]][+k[2]] = v; }
    });
    var vIn = box.querySelector('input[data-nk="ver"]');
    if (vIn && vIn.value.trim()) RUST_NUM.version = vIn.value.trim();
    RUST_NUM.custom = true;
    saveNum();
    state.pieces.forEach(function (p) { if (p.mesh) relook(p); });
    refreshCost(); closeSheet();
    toast('数值已应用（' + numTag() + '）· C4 破 ' + GRADES.map(function (g, i) {
      return g.name + Math.max(1, Math.ceil(numHp(i) / numDmg('c4', i)));
    }).join(' / '));
  }
  // ---- #3877 版本标注：每个用数值的面板都写清按哪一版算 ----
  function numTag() {
    return RUST_NUM.custom ? ('自定义 · 基于 ' + (RUST_NUM.base || RUST_NUM.version)) : (RUST_NUM.version || RUST_NUM.base);
  }
  // ---- #3878 弹药伤害表 / #3879 性价比排序 ----
  function numOfAmmo(w) { return EXPL[w] ? (EXPL[w].sulfur || 0) : 0; }
  function ammoRank() {
    var out = [];
    for (var k in EXPL) {
      var e = EXPL[k];
      if (!e.dmg || !e.dmg.length) continue;
      var d1 = numDmg(k, 1);
      var per = e.sulfur > 0 ? d1 / e.sulfur : 0;
      out.push({ k: k, name: e.name, short: e.short || e.name, sulfur: e.sulfur, d1: d1, per: per });
    }
    out.sort(function (a, b) { return b.per - a.per; });
    return out;
  }
  function ammoSheet() {
    var E = LANG === 'en';
    var order = ['c4', 'rocket', 'satchel', 'incen', 'ammo', 'he', 'pick'];
    var keys = order.filter(function (k) { return EXPL[k]; });
    var head = '<tr style="font-size:10.5px;opacity:.66"><th style="text-align:left;padding:4px 2px">弹药</th>' +
      '<th>木</th><th>石</th><th>金属</th><th>装甲</th><th>硫*</th></tr>';
    var body = keys.map(function (k) {
      var e = EXPL[k];
      var cells = [1, 2, 3, 4].map(function (g) {
        var d = numDmg(k, g);
        if (!(d > 0)) return '<td style="text-align:center">—</td>';
        var n = Math.ceil(numHp(g) / d);
        var col = n <= 2 ? '#7ddc9b' : (n <= 8 ? '#e8f1ff' : '#f0a35e');
        return '<td style="text-align:center;color:' + col + '">' + n + '</td>';
      }).join('');
      return '<tr><td style="padding:5px 2px;font-size:11.5px">' + e.name + '</td>' + cells +
        '<td style="text-align:center;font-size:10.5px;opacity:.7">' + (e.sulfur || 0) + '</td></tr>';
    }).join('');
    var rank = ammoRank().map(function (r, i) {
      var medal = i === 0 ? '#ffd27a' : (i === 1 ? '#dbe6f2' : (i === 2 ? '#e0a56b' : '#9fb0c6'));
      return '<div style="display:flex;justify-content:space-between;align-items:center;padding:4px 0;font-size:11.5px' +
        (i === 0 ? ';border-bottom:1px dashed rgba(255,255,255,.12)' : '') + '">' +
        '<span style="color:' + medal + '">' + (i + 1) + '. ' + r.name + '</span>' +
        '<span style="font-size:10.5px;opacity:.8">' + r.per.toFixed(2) + ' 伤害/硫 · 打木 ' + Math.ceil(numHp(1) / Math.max(0.01, r.d1)) + ' 发</span></div>';
    }).join('');
    var top = ammoRank()[0];
    openSheet('<h3>' + (E ? 'Ammo table' : '弹药伤害表') + '</h3>' +
      '<p style="font-size:11px;opacity:.72;margin:0 0 8px">按 <b>' + numTag() + '</b> 算 · 数字是「打穿一块要几发」</p>' +
      '<table style="width:100%;border-collapse:collapse;margin:0 0 10px">' + head + body + '</table>' +
      '<p style="font-size:10.5px;opacity:.6;margin:0 0 10px;line-height:1.7">硫* 是这一发要多少硫当量（镐为 0）。数字越小越好打，绿色 = 两发以内。</p>' +
      '<div style="height:1px;background:rgba(255,255,255,.1);margin:0 0 8px"></div>' +
      '<div style="font-size:11.5px;opacity:.72;margin:0 0 4px">性价比：每 1 硫当量能打掉多少血（对木）</div>' + rank +
      (top ? '<p style="font-size:11px;opacity:.8;margin:8px 0 0;line-height:1.8">结论：<b>' + top.name + '</b> 每硫伤害最高；' +
        'C4 / 火箭贵在「一发顶多块」，算总破家成本时别只看单块。</p>' : '') +
      '<div class="row" style="margin-top:10px"><button class="pri" onclick="window.__h3d.numSheet()">改数值</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>');
  }
  // ---- #3873 按材质筛选高亮 ----
  var FILT = { g: -1 };
  function setFilter(g) {
    FILT.g = (g == null ? -1 : g);
    state.pieces.forEach(function (p) { if (p.mesh && !isDeploy(p.kind)) { p._look = null; applyLook(p); } });
    closeSheet();
    if (FILT.g < 0) return toast('筛选关了');
    var n = state.pieces.filter(function (p) { return !isDeploy(p.kind) && (p.g | 0) === FILT.g; }).length;
    toast('高亮 ' + GRADES[FILT.g].name + '：' + n + ' 块');
    return n;
  }
  function filterSheet() {
    var E = LANG === 'en';
    var bs = GRADES.map(function (g, i) {
      var n = state.pieces.filter(function (p) { return !isDeploy(p.kind) && (p.g | 0) === i; }).length;
      return '<button class="sb' + (FILT.g === i ? ' on' : '') + '" onclick="window.__h3d.setFilter(' + i + ')">' + g.name + ' ' + n + '</button>';
    }).join('');
    openSheet('<h3>' + (E ? 'Filter by material' : '按材质筛选') + '</h3>' +
      '<p style="font-size:11.5px;opacity:.76;margin:0 0 8px">' +
      (E ? 'Highlights one grade in the scene; press again to turn it off.'
         : '选一种材质，场上这类块会亮起来，其余的保持原样——找木墙补升级最快。') + '</p>' +
      '<div class="row">' + bs + '</div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.setFilter(-1)">关掉高亮</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>');
  }
  // ---- #3874 材质成本对比 ----
  function cmpHtml() {
    var inv = { wood: 0, stone: 0, metal: 0, hqm: 0 };
    var cap = { wood: 99999, stone: 26000, metal: 20000, hqm: 12000 };
    var used = totalCost();
    cap.wood = 99999; // 树枝上限
    inv.wood = Math.max(0, 26000 - used.wood);
    inv.stone = Math.max(0, 18000 - used.stone);
    inv.metal = Math.max(0, 12000 - used.metal);
    inv.hqm = Math.max(0, 6000 - used.hqm);
    var rows = [1, 2, 3, 4].map(function (g) {
      var c = costOf({ kind: 'wall', g: g });
      var lim = Infinity;
      if (c.wood) lim = Math.min(lim, Math.floor(inv.wood / c.wood));
      if (c.stone) lim = Math.min(lim, Math.floor(inv.stone / c.stone));
      if (c.metal) lim = Math.min(lim, Math.floor(inv.metal / c.metal));
      if (c.hqm) lim = Math.min(lim, Math.floor(inv.hqm / c.hqm));
      if (!isFinite(lim)) lim = 0;
      var sul = c.wood * 1 + c.stone * 2 + c.metal * 4 + c.hqm * 8;
      var hp = numHp(g) * lim;
      var shots = Math.max(1, Math.ceil(numHp(g) / numDmg('c4', g))) * lim;
      return { name: GRADES[g].name, n: lim, hp: hp, shots: shots, sul: sul,
               eff: sul ? (numHp(g) / sul).toFixed(2) : '—' };
    });
    var lines = rows.map(function (r) {
      return '<div style="display:flex;justify-content:space-between;font-size:11.5px;padding:5px 6px;border-radius:9px;background:rgba(255,255,255,.05);margin:0 0 4px">' +
        '<span>' + r.name + '墙 · 单块 ' + r.sul + ' 硫当量</span>' +
        '<span style="opacity:.85">可起 ' + r.n.toLocaleString() + ' 块 · ' + Math.round(r.hp).toLocaleString() + ' HP · 挡 ' + r.shots.toLocaleString() + ' 发</span></div>';
    }).join('');
    var best = rows.slice().sort(function (a, b) { return parseFloat(b.eff) - parseFloat(a.eff); })[0];
    return '<div style="font-size:10.5px;opacity:.66;margin:0 0 8px">按当前剩余料（木 ' + Math.round(inv.wood).toLocaleString() +
      ' · 石 ' + inv.stone.toLocaleString() + ' · 金 ' + inv.metal.toLocaleString() + ' · 高金 ' + inv.hqm.toLocaleString() + '）算</div>' +
      lines +
      '<p style="font-size:11px;opacity:.8;margin:6px 0 0">每单位料换血最多的：<b>' + best.name + '</b>（' + best.eff + ' HP / 硫当量）。' +
      '木多石少就堆木墙保数量，石/金属多就往耐炸走；装甲最贵，只值给承重和门。</p>';
  }
  function costCompareSheet() {
    var E = LANG === 'en';
    openSheet('<h3>' + (E ? 'Cost compare' : '材质成本对比') + '</h3>' +
      '<p style="font-size:11.5px;opacity:.76;margin:0 0 8px">' +
      (E ? 'Same budget, more wood or more stone — what each choice buys you.'
         : '同样的料，堆木还是堆石：下面直接算这堆料各能起多少块、共多少血、挡几发。') + '</p>' +
      cmpHtml() +
      '<div class="row" style="margin-top:8px"><button onclick="window.__h3d.switchesSheet()">显示开关</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>');
  }
  // ---- #3871 降级 + 退回料 ----
  var REFUND = { wood: 0, stone: 0, metal: 0, hqm: 0 };
  (function loadRefund() {
    try {
      var o = JSON.parse(localStorage.getItem('ik_h3d_refund') || 'null');
      if (o) ['wood', 'stone', 'metal', 'hqm'].forEach(function (k) { if (+o[k] > 0) REFUND[k] = +o[k]; });
    } catch (e) {}
  })();
  function refundOf(p, targetG) {
    var a = costOf(p), b = costOf({ kind: p.kind, g: targetG });
    return {
      wood: Math.round(Math.max(0, a.wood - b.wood) * 0.6),
      stone: Math.round(Math.max(0, a.stone - b.stone) * 0.6),
      metal: Math.round(Math.max(0, a.metal - b.metal) * 0.6),
      hqm: Math.round(Math.max(0, a.hqm - b.hqm) * 0.6)
    };
  }
  function refundLine(r) {
    var bits = [];
    ['wood', 'stone', 'metal', 'hqm'].forEach(function (k) {
      if (r[k]) bits.push(({ wood: '木', stone: '石', metal: '金', hqm: '高金' })[k] + ' ' + r[k]);
    });
    return bits.length ? bits.join(' · ') : '没有可退的料';
  }
  function actDown(k) {
    var q = at(k); if (!q) return closeSheet();
    if (lockedAt(q.l)) return toast('这一层锁着');
    if (isDeploy(q.kind)) return toast('部署物不能降级');
    if ((q.g | 0) <= 1) return toast('已经是最低档了');
    if (q.matLock) return toast('这块材质锁着');
    var old = q.mesh && q.mesh.material && q.mesh.material.color ? q.mesh.material.color.getHex() : null;
    var r = refundOf(q, q.g - 1);
    pushHistory();
    q.g = q.g - 1;
    q.hpMax = hpOf(q.kind, q.g); q.hp = q.hpMax;
    if (q.mesh) { q.mesh.material = matOf(q.kind === 'door' ? 1 : q.g, q.unstable | 0, q._dv | 0); relook(q); upAnim(q, old); }
    ['wood', 'stone', 'metal', 'hqm'].forEach(function (kk) { REFUND[kk] += r[kk]; });
    try { localStorage.setItem('ik_h3d_refund', JSON.stringify(REFUND)); } catch (e) {}
    recomputeSupport(); refreshCost(); snd('up'); closeSheet();
    toast('降到 ' + GRADES[q.g].name + ' · 退回 ' + refundLine(r) + '（60% 折）');
    return q.g;
  }
  // ---- #3872 材质锁 ----
  function toggleMatLock(k) {
    var q = at(k); if (!q) return closeSheet();
    q.matLock = !q.matLock;
    toast((q.matLock ? '这块材质锁住了：批量升级/降级/筛选替换都不动它' : '解除材质锁'));
    return !!q.matLock;
  }
  // ---- #3870 升级动画（0.2 秒从旧色渐变） ----
  function upAnim(p, fromHex) {
    if (!p || !p.mesh || !p.mesh.material || !p.mesh.material.color) return;
    p._anim = { t: 0, from: new THREE.Color(fromHex == null ? 0xffffff : fromHex), to: p.mesh.material.color.clone() };
  }
  function stepUpAnim(dt) {
    var any = false;
    for (var i = 0; i < state.pieces.length; i++) {
      var p = state.pieces[i];
      if (!p._anim) continue;
      any = true;
      p._anim.t += dt;
      var k = Math.min(1, p._anim.t / 0.2);
      if (p.mesh && p.mesh.material && p.mesh.material.color) {
        p.mesh.material.color = p._anim.from.clone().lerp(p._anim.to, k);
      }
      if (k >= 1) {
        if (p.mesh && p.mesh.material) p.mesh.material.color = p._anim.to.clone();
        p._anim = null;
      }
    }
    if (any) dirty = true;
  }
  // ---- #3869 材质快捷键 ----
  function setGrade(i) {
    i = Math.max(0, Math.min(GRADES.length - 1, i | 0));
    curGrade = i;
    if (typeof curPart !== 'undefined' && !isDeploy(curPart)) { gradeMemo[curPart] = i; if (typeof saveGradeMemo === 'function') saveGradeMemo(); }
    var els = document.querySelectorAll('.grade');
    for (var k = 0; k < els.length; k++) els[k].classList.toggle('on', k === i);
    return curGrade;
  }
  function gradeByKey(digit) {
    var i = digit - 1;
    if (i < 0 || i > 4) return;
    setGrade(i);
    toast('材质：' + GRADES[i].name);
  }

  // ============ 1.53.0（#3861–#3868）：批量升级 / 预算 / 材质分工 ============
  /** #3862：把「升到某材质」要花的料算出来（只算还没到那级的块，锁住层跳过） */
  function upBudget(targetG, onlyKind) {
    var out = { n: 0, wood: 0, stone: 0, metal: 0, hqm: 0 };
    state.pieces.forEach(function (p) {
      if (isDeploy(p.kind) || p.g >= targetG || lockedAt(p.l) || p.matLock) return;
      if (onlyKind && p.kind !== onlyKind) return;
      var a = costOf(p), b = costOf({ kind: p.kind, g: targetG });
      out.n++;
      out.wood += Math.max(0, b.wood - a.wood);
      out.stone += Math.max(0, b.stone - a.stone);
      out.metal += Math.max(0, b.metal - a.metal);
      out.hqm += Math.max(0, b.hqm - a.hqm);
    });
    return out;
  }
  function budLine(b) {
    var bits = [];
    if (b.wood) bits.push('木 ' + b.wood.toLocaleString());
    if (b.stone) bits.push('石 ' + b.stone.toLocaleString());
    if (b.metal) bits.push('金 ' + b.metal.toLocaleString());
    if (b.hqm) bits.push('高金 ' + b.hqm.toLocaleString());
    return bits.length ? bits.join(' · ') : '不用料';
  }
  /** #3861：一键把全场升到目标材质（锁住的层不动） */
  function bulkUpgradeTo(g) {
    var b = upBudget(g);
    if (!b.n) { toast('没有需要升到 ' + GRADES[g].name + ' 的块'); return 0; }
    pushHistory();
    var n = 0;
    state.pieces.forEach(function (p) {
      if (isDeploy(p.kind) || p.g >= g || lockedAt(p.l) || p.matLock) return;
      p.g = g; p.hpMax = hpOf(p.kind, g); p.hp = p.hpMax;
      if (p.mesh) { p.mesh.material = matOf(p.kind === 'door' ? 1 : g, p.unstable | 0, p._dv | 0); relook(p); }
      n++;
    });
    recomputeSupport(); refreshCost(); snd('up'); vib(12); closeSheet();
    toast(n + ' 块升到 ' + GRADES[g].name + ' · 花 ' + budLine(b));
    return n;
  }
  function bulkSheet() {
    var E = LANG === 'en';
    var rows = [1, 2, 3, 4].map(function (g) {
      var b = upBudget(g);
      return '<div class="row"><button' + (b.n ? '' : ' class="gray"') + ' onclick="window.__h3d.bulkUpgradeTo(' + g + ')">升到 ' + GRADES[g].name +
        (b.n ? '（' + b.n + ' 块）' : '（无需）') + '</button></div>' +
        '<div style="font-size:10.5px;opacity:.7;margin:-4px 0 6px 6px">预算：' + budLine(b) + ' · C4 打穿 ' +
        Math.ceil(hpOf('wall', g) / EXPL.c4.dmg[g]) + ' 发</div>';
    }).join('');
    openSheet('<h3>' + (E ? 'Bulk upgrade' : '批量升级 · 预算') + '</h3>' +
      '<p style="font-size:11.5px;opacity:.76;margin:0 0 8px">' +
      (E ? 'Upgrades everything below the target grade; locked layers and deployables are skipped.'
         : '把全场低于目标材质的块一次升上去，锁住的层和部署物跳过。锁层可以留着做对比。') + '</p>' + rows +
      '<div class="row"><button onclick="window.__h3d.statsSheet()">材质统计</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>');
  }
  // ---- #3865 / #3866：屋顶、地板、地基各自一套材质 ----
  function unifyKind(kind, g) {
    var n = 0;
    pushHistory();
    state.pieces.forEach(function (p) {
      if (p.kind !== kind || lockedAt(p.l) || p.matLock) return;
      p.g = g; p.hpMax = hpOf(p.kind, g); p.hp = p.hpMax;
      if (p.mesh) { p.mesh.material = matOf(p.kind === 'door' ? 1 : g, p.unstable | 0, p._dv | 0); relook(p); }
      n++;
    });
    recomputeSupport(); refreshCost(); closeSheet();
    toast(KIND_NAME[kind] + ' 换成 ' + GRADES[g].name + '（' + n + ' 块）');
    return n;
  }
  function ceilingSheet() {
    var E = LANG === 'en';
    function line(kind, label, tip) {
      var cnt = state.pieces.filter(function (p) { return p.kind === kind; }).length;
      var bs = [1, 2, 3, 4].map(function (g) {
        return '<button class="sb" onclick="window.__h3d.unifyKind(\'' + kind + '\',' + g + ')">' + GRADES[g].name + '</button>';
      }).join('');
      return '<div style="font-size:11px;opacity:.7;margin:8px 0 4px">' + label + ' · ' + cnt + ' 块' +
        (tip ? '<span style="opacity:.7">（' + tip + '）</span>' : '') + '</div><div class="row">' + bs + '</div>';
    }
    openSheet('<h3>' + (E ? 'Ceiling / floor / base' : '屋顶 · 地板 · 地基材质') + '</h3>' +
      '<p style="font-size:11.5px;opacity:.76;margin:0 0 4px">' +
      (E ? 'These three keep their own material; changing walls never drags them along.'
         : '这三类各留一套材质，换墙的材质不会带着它们一起变。') + '</p>' +
      line('roof', '屋顶', '只防上方炸穿') + line('floor', '地板', '上下都算') + line('foundation', '地基', '越硬越难被从上炸穿') +
      '<p style="font-size:10.5px;opacity:.62;margin:8px 0 0">地基通常不升级：料贵，但被抄家时地基才是最后一道。石地基吃 2 发 C4，装甲 8 发。</p>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>');
  }
  // ---- #3868：材质统计 ----
  function matStats() {
    var out = [];
    GRADES.forEach(function (g, i) { out.push({ g: i, name: g.name, n: 0, hp: 0, hpMax: 0, sw: g.sw }); });
    var dep = 0, depHp = 0;
    state.pieces.forEach(function (p) {
      if (isDeploy(p.kind)) { dep++; depHp += (p.hp || 0); return; }
      var i = p.g < 0 ? 1 : p.g;
      out[i].n++; out[i].hp += Math.max(0, p.hp || 0); out[i].hpMax += (p.hpMax || 0);
    });
    return { rows: out, dep: dep, depHp: depHp, total: state.pieces.length };
  }
  function statsSheet() {
    var E = LANG === 'en';
    var st = matStats();
    var maxN = Math.max(1, Math.max.apply(null, st.rows.map(function (r) { return r.n; })));
    var bars = st.rows.map(function (r) {
      var w = Math.round(r.n / maxN * 100);
      return '<div style="margin:0 0 7px">' +
        '<div style="display:flex;justify-content:space-between;font-size:11.5px;margin-bottom:3px">' +
        '<span><i class="sw" style="display:inline-block;width:12px;height:12px;border-radius:4px;vertical-align:-1px;background:' + r.sw + '"></i> ' + r.name + '</span>' +
        '<span style="opacity:.75">' + r.n + ' 块 · ' + Math.round(r.hp).toLocaleString() + ' / ' + r.hpMax.toLocaleString() + ' HP</span></div>' +
        '<div style="height:6px;border-radius:4px;background:rgba(255,255,255,.09)"><div style="height:6px;border-radius:4px;width:' + w + '%;background:' + (r.n ? 'linear-gradient(90deg,#6fd0ff,#a6f0b6)' : 'transparent') + '"></div></div>' +
        '</div>';
    }).join('');
    var totalHp = st.rows.reduce(function (a, r) { return a + r.hp; }, 0);
    var totalMax = st.rows.reduce(function (a, r) { return a + r.hpMax; }, 0);
    openSheet('<h3>' + (E ? 'Material stats' : '材质统计') + '</h3>' +
      '<p style="font-size:11.5px;opacity:.78;margin:0 0 10px">全场 <b>' + st.total + '</b> 块（含部署 ' + st.dep + '）· 建筑总血量 <b>' +
      Math.round(totalHp).toLocaleString() + ' / ' + totalMax.toLocaleString() + ' HP</b></p>' + bars +
      '<div class="row"><button onclick="window.__h3d.bulkSheet()">批量升级 · 预算</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>');
  }
  // ---- #3864：混合材质（夹层）提示 ----
  function mixScan() {
    var byCol = {}, out = { n: 0, hq: 0, samples: [] };
    state.pieces.forEach(function (p) {
      if (isDeploy(p.kind) || p.kind === 'foundation') return;
      var k = p.kind + ':' + p.x + ',' + p.z;
      (byCol[k] = byCol[k] || []).push(p);
    });
    Object.keys(byCol).forEach(function (k) {
      var list = byCol[k].sort(function (a, b) { return a.l - b.l; });
      for (var i = 1; i < list.length; i++) {
        var lo = list[i - 1], hi = list[i];
        if (hi.l !== lo.l + 1) continue;
        if (Math.abs((hi.g | 0) - (lo.g | 0)) >= 1) {
          out.n++;
          if (lo.g >= 2 || hi.g >= 2) out.hq++;
          if (out.samples.length < 3) out.samples.push(GRADES[Math.min(lo.g, hi.g)].name + '+' + GRADES[Math.max(lo.g, hi.g)].name + ' 第' + (lo.l + 1) + '/' + (hi.l + 1) + ' 层');
        }
      }
    });
    return out;
  }
  function mixSheet() {
    var E = LANG === 'en';
    var m = mixScan();
    openSheet('<h3>' + (E ? 'Layered walls' : '混合材质 · 夹层') + '</h3>' +
      '<p style="font-size:11.5px;opacity:.78;margin:0 0 8px">' +
      (E ? 'Wood outside, stone inside: the outer skin eats the first C4, the stone takes two more.'
         : '外层木、内层石：外面那一层先吃一发 C4，里面的石再吃两发——同一面墙要 3 发才通。纯木 1 发、纯石 2 发，夹层挡得更多，但料也要两套。') + '</p>' +
      '<div style="font-size:12px;margin:0 0 6px">当前建筑夹层：<b>' + m.n + '</b> 处（其中含石/金属/装甲 <b>' + m.hq + '</b> 处）</div>' +
      (m.samples.length ? '<div style="font-size:10.5px;opacity:.66">例如：' + m.samples.join(' · ') + '</div>' : '') +
      '<p style="font-size:10.5px;opacity:.6;margin:10px 0 0">做法：内墙用石、外墙用木，或者一层木一层石往上叠；拆的时候从外层开始拆，否则内层就白挡了。</p>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>');
  }
  /** #3863：这块升级一级之后，C4 打穿发数怎么变 */
  function upPreview(piece) {
    if (!piece || isDeploy(piece.kind) || piece.g >= 4) return '';
    var now = c4Shots(piece), nx = piece.g + 1;
    var after = Math.max(1, Math.ceil(hpOf(piece.kind, nx) / (EXPL.c4.dmg[nx] || 250)));
    return '升到 ' + GRADES[nx].name + '：C4 ' + now + ' 发 → ' + after + ' 发';
  }

  // ============ 1.52.0（#3853–#3860）：材质信息可视化 + 血量口径对齐 ============
  var DOOR_RATIO = 0.6;            // #3858：门比同材质墙薄，血量按 60%
  function hpOf(kind, g) {          // #3855–#3858：唯一血量入口（Rust 真值：木 250 / 石 500 / 金属 1000 / 装甲 2000）
    if (isDeploy(kind)) return DEPLOY_MAP[kind].hp;
    var base = numHp(g < 0 ? 1 : g);
    return kind === 'door' ? Math.round(base * DOOR_RATIO) : base;
  }
  /** #3853：这块现在满血打穿要几发 C4（跟着当前血量走，不是初始血量） */
  function c4Shots(p) {
    if (!p || isDeploy(p.kind)) return 0;
    var g = p.g < 0 ? 1 : p.g;
    var d = numDmg('c4', g);
    var hp = (p.hp != null ? p.hp : hpOf(p.kind, p.g));
    return Math.max(1, Math.ceil(Math.max(0, hp) / d));
  }
  function canvasTex2(w, h, draw) {
    var c = document.createElement('canvas'); c.width = w; c.height = h;
    var x = c.getContext('2d'); draw(x, w, h);
    var t = new THREE.CanvasTexture(c); t.anisotropy = 2; t.needsUpdate = true; return t;
  }
  // ---- #3853 块上标 C4 发数（按发数共享贴图，几百块也只有十几张） ----
  var C4TAG = { on: false, cache: {} };
  function c4Mat(n) {
    var k = 'c' + n;
    if (C4TAG.cache[k]) return C4TAG.cache[k];
    var tex = canvasTex2(144, 56, function (x, w, h) {
      x.clearRect(0, 0, w, h);
      x.fillStyle = 'rgba(8,12,18,.84)';
      rrect(x, 3, 3, w - 6, h - 6, 16); x.fill();
      x.lineWidth = 3.5;
      x.strokeStyle = n <= 1 ? 'rgba(122,230,168,.9)' : n <= 2 ? 'rgba(160,220,255,.9)' : n <= 4 ? 'rgba(255,206,120,.92)' : 'rgba(255,116,104,.95)';
      rrect(x, 3, 3, w - 6, h - 6, 16); x.stroke();
      x.fillStyle = '#fff'; x.textAlign = 'center'; x.textBaseline = 'middle';
      x.font = 'bold 26px -apple-system,system-ui,sans-serif';
      x.fillText(n + (n === 1 ? ' 发' : ' 发'), w / 2, h / 2 + 1);
    });
    var m = new THREE.SpriteMaterial({ map: tex, transparent: true, depthTest: false, depthWrite: false });
    C4TAG.cache[k] = m; return m;
  }
  function c4TagOf(p) {
    if (!p || !p.mesh || isDeploy(p.kind)) return null;
    if (!p._c4spr) {
      var sp = new THREE.Sprite(c4Mat(c4Shots(p)));
      sp.scale.set(1.35, 0.52, 1); sp.position.set(0, 1.62, 0); sp.renderOrder = 8;
      p.mesh.add(sp); p._c4spr = sp;
    }
    return p._c4spr;
  }
  function refreshC4(p) {
    if (!p || !p._c4spr || !C4TAG.on) return;
    p._c4spr.material = c4Mat(c4Shots(p));
  }
  function toggleC4() {
    C4TAG.on = !C4TAG.on;
    state.pieces.forEach(function (p) {
      if (!p.mesh || isDeploy(p.kind)) return;
      if (C4TAG.on) c4TagOf(p);
      else if (p._c4spr) { p.mesh.remove(p._c4spr); p._c4spr = null; }
    });
    toast(C4TAG.on ? '块上标 C4 发数：开（数字 = 这块当前血量还要几发 C4）' : '块上标 C4 发数：关');
    closeSheet();
    return C4TAG.on;
  }
  // ---- #3859 耐久条（受损块才出现） ----
  var HPBAR = { on: false, cache: {} };
  function hpBarMat(p) {
    var r = (p.hpMax ? Math.max(0, Math.min(1, p.hp / p.hpMax)) : 1);
    var k = 'h' + Math.round(r * 20);
    if (HPBAR.cache[k]) return HPBAR.cache[k];
    var col = r >= 0.6 ? ['#2fbf71', '#7ef0b0'] : r >= 0.3 ? ['#d9a13a', '#ffe08a'] : ['#c8362c', '#ff8b7e'];
    var tex = canvasTex2(176, 30, function (x, w, h) {
      x.clearRect(0, 0, w, h);
      x.fillStyle = 'rgba(6,10,16,.82)'; rrect(x, 2, 2, w - 4, h - 4, 13); x.fill();
      var fw = Math.max(0, Math.round((w - 12) * r));
      if (fw > 0) {
        var gr = x.createLinearGradient(0, 0, w, 0); gr.addColorStop(0, col[0]); gr.addColorStop(1, col[1]);
        x.fillStyle = gr; rrect(x, 6, 6, fw, h - 12, 8); x.fill();
      }
      x.fillStyle = '#fff'; x.textAlign = 'center'; x.textBaseline = 'middle';
      x.font = 'bold 15px -apple-system,system-ui,sans-serif';
      var pct = Math.round(r * 100) + '%';
      if (r > 0.28) x.fillText(pct, w / 2, h / 2 + 1);
      else { x.fillStyle = '#ffb3ab'; x.fillText(pct, w / 2, h / 2 + 1); x.fillStyle = '#fff'; }
    });
    var m = new THREE.SpriteMaterial({ map: tex, transparent: true, depthTest: false, depthWrite: false });
    HPBAR.cache[k] = m; return m;
  }
  function hpBarOf(p) {
    if (!p || !p.mesh || isDeploy(p.kind)) return null;
    var r = (p.hpMax ? p.hp / p.hpMax : 1);
    if (r >= 0.995) {                       // 满血不画条
      if (p._hpspr) { p.mesh.remove(p._hpspr); p._hpspr = null; }
      return null;
    }
    if (!p._hpspr) {
      var sp = new THREE.Sprite(hpBarMat(p));
      sp.scale.set(1.7, 0.30, 1); sp.position.set(0, 1.18, 0); sp.renderOrder = 9;
      p.mesh.add(sp); p._hpspr = sp;
    } else p._hpspr.material = hpBarMat(p);
    return p._hpspr;
  }
  function refreshHpBar(p) { if (!p || !p.mesh) return; if (HPBAR.on) hpBarOf(p); }
  function toggleHpBar() {
    HPBAR.on = !HPBAR.on;
    state.pieces.forEach(function (p) {
      if (!p.mesh || isDeploy(p.kind)) return;
      if (HPBAR.on) hpBarOf(p);
      else if (p._hpspr) { p.mesh.remove(p._hpspr); p._hpspr = null; }
    });
    toast(HPBAR.on ? '耐久条：开（受损的块顶上显示剩余血量 %）' : '耐久条：关');
    closeSheet();
    return HPBAR.on;
  }
  // ---- #3860 三档着色：完好 / 受损（偏黄）/ 危险（偏红） ----
  function dmgTier(p) {
    if (!p || !p.hpMax || isDeploy(p.kind)) return 0;
    var r = p.hp / p.hpMax;
    return r >= 0.995 ? 0 : (r >= 0.4 ? 1 : 2);
  }
  var DMG_COL = { 1: new THREE.Color(0xffcc70), 2: new THREE.Color(0xff5348) };
  var PART_HI = 0x58b6ff;   // 1.54.0（#3873）：筛选命中的块发蓝光
  function applyLook(p) {
    if (!p || !p.mesh || isDeploy(p.kind)) return;
    // 1.55.0（#3882）：孤悬块优先压成洋红，别被随机着色/损坏着色刷回去
    if (p.dang) {
      if (p._look !== 'dang') { p._look = 'dang'; p.mesh.material = dangMatOf(p.kind === 'door' ? 1 : p.g); p._tint = false; }
      return;
    }
    // 1.56.0（#3886）：热力图——绿稳 / 黄偏弱 / 红危险
    if (typeof HEAT !== 'undefined' && HEAT.on) {
      var hk = 'h' + (p.stab | 0);
      if (p._look !== hk) { p._look = hk; p.mesh.material = heatMatOf(p.kind === 'door' ? 1 : p.g, p.stab || 0); p._tint = false; }
      return;
    }
    var bad = p.support <= 0;
    var tier = dmgTier(p), hits = Math.min(5, p.hits | 0), key = (RAND.on ? 'r' : '-') + tier + ':h' + hits + (FILT.g >= 0 ? ':f' + FILT.g : '') + (bad ? ':u' : '');
    if (p._look === key) return;
    p._look = key;
    if (!RAND.on && tier === 0 && !hits && FILT.g < 0) { p.mesh.material = matOf(p.kind === 'door' ? 1 : p.g, bad ? 1 : 0, p._dv | 0); p._tint = false; return; }
    var m = matOf(p.kind === 'door' ? 1 : p.g, bad ? 1 : 0, p._dv | 0).clone();
    m.color = m.color.clone();
    if (RAND.on) {
      var h = Math.abs((p.x * 13 + p.z * 29 + p.l * 7)) % 12;
      m.color.offsetHSL((h / 12) - 0.45, 0.22, (h % 3 - 1) * 0.1);
    }
    if (tier === 1) m.color.lerp(DMG_COL[1], 0.20);
    else if (tier === 2) { m.color.lerp(DMG_COL[2], 0.46); m.color.multiplyScalar(0.88); }
    if (hits) {                       // #3867：挨过炸的块越打越旧——更粗糙、更不发亮、更暗
      m.roughness = Math.min(1, (m.roughness == null ? 0.9 : m.roughness) + hits * 0.035);
      m.metalness = Math.max(0, (m.metalness || 0) * (1 - hits * 0.18));
      m.color.multiplyScalar(1 - hits * 0.022);
    }
    if (FILT.g >= 0) {
      m.emissive = new THREE.Color(PART_HI);
      m.emissiveIntensity = ((p.g | 0) === FILT.g) ? 0.95 : 0.0;
    } else if (m.emissive) { m.emissiveIntensity = 0; }
    p.mesh.material = m;
    p._tint = (RAND.on || tier > 0 || FILT.g >= 0);
  }
  /** 一块的任何可见状态变了（血量/材质/随机），统一走这里 */
  function relook(p) { if (!p || !p.mesh) return; p._look = null; applyLook(p); refreshC4(p); refreshHpBar(p); }
  // ---- #3854 材质成本表 / 显示开关 ----
  function hpAudit() {
    var need = [1, 1, 2, 4, 8];
    return GRADES.map(function (g, i) {
      var sh = Math.ceil(numHp(i) / numDmg('c4', i));
      var door = Math.round(g.hp * DOOR_RATIO);
      return { name: g.name, hp: numHp(i), c4: sh, c4ok: sh === need[i], door: door,
               doorC4: Math.max(1, Math.ceil(door / EXPL.c4.dmg[i])),
               rocket: Math.ceil(numHp(i) / numDmg('rocket', i)),
               satchel: Math.ceil(numHp(i) / numDmg('satchel', i)) };
    });
  }
  function costSheet() {
    var E = LANG === 'en';
    var adv = hpAudit();
    var rows = adv.map(function (a, i) {
      var c = costOf({ kind: 'wall', g: i, x: 0, z: 0, l: 0 });
      var bits = [];
      if (c.wood) bits.push('木 ' + c.wood);
      if (c.stone) bits.push('石 ' + c.stone);
      if (c.metal) bits.push('金 ' + c.metal);
      if (c.hqm) bits.push('高金 ' + c.hqm);
      var r = a.hp / 250;
      return '<div style="display:flex;align-items:center;gap:6px;padding:6px 6px;border-radius:10px;background:rgba(255,255,255,.05);margin:0 0 4px">' +
        '<i class="sw" style="flex:0 0 22px;width:22px;height:22px;border-radius:7px;background:' + GRADES[i].sw + '"></i>' +
        '<div style="flex:1;min-width:0">' +
          '<div style="font-size:12.5px;font-weight:600">' + GRADES[i].name + ' · ' + a.hp + ' HP <span style="opacity:.6;font-weight:400">（C4 ' + a.c4 + ' 发 · 火箭 ' + a.rocket + ' · 布袋 ' + a.satchel + '）</span></div>' +
          '<div style="font-size:11px;opacity:.72;margin-top:2px">' + (bits.length ? bits.join(' · ') : '无材料') +
          ' · 门 ' + a.door + ' HP（' + a.doorC4 + ' 发） · 耐炸 ×' + r.toFixed(1) + '</div>' +
        '</div></div>';
    }).join('');
    var bad = adv.filter(function (a) { return !a.c4ok; });
    openSheet('<h3>' + (E ? 'Material table' : '材质成本表') + '</h3>' +
      '<p style="font-size:11.5px;opacity:.76;margin:0 0 8px">' +
      (E ? 'HP follows Rust live values; C4 = one C4 (550 vs wood/twig, 250 vs stone and above).'
         : '血量按 Rust 现行真值：树枝 10 / 木 250 / 石 500 / 金属 1000 / 装甲 2000。C4 对木类是 550，对石及以上是 250。门是同材质墙的 60%。') + '</p>' +
      rows +
      '<p style="font-size:11px;margin:8px 0 0;color:' + (bad.length ? '#ff9b8f' : '#7be0a8') + '">' +
      (bad.length ? ('血量自检异常：' + bad.map(function (a) { return a.name; }).join('、'))
                  : '血量自检通过：木 1 发 / 石 2 发 / 金属 4 发 / 装甲 8 发') + '</p>' +
      '<div class="row" style="margin-top:10px"><button onclick="window.__h3d.switchesSheet()">显示开关</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>');
  }
  /** 诊断/自测用：读一格里每块的血量、档位、发数、贴图状态 */
  function probe(x, z, l) {
    return piecesInCell(x, z, l).map(function (p) {
      return { key: p.key, kind: p.kind, g: p.g, hp: Math.round(p.hp), hpMax: p.hpMax, tier: dmgTier(p),
               c4: c4Shots(p), spriteC4: !!p._c4spr, spriteHp: !!p._hpspr, hits: (p.hits | 0),
               rough: p.mesh && p.mesh.material ? +(p.mesh.material.roughness || 0).toFixed(3) : null,
               glow: p.mesh && p.mesh.material ? +(p.mesh.material.emissiveIntensity || 0).toFixed(2) : 0,
               lock: !!p.matLock, sup: p.support, dang: !!p.dang, vis: !!(p.mesh && p.mesh.visible),
               color: (p.mesh && p.mesh.material && p.mesh.material.color) ? p.mesh.material.color.getHex() : null };
    });
  }
  function switchesSheet() {
    var E = LANG === 'en';
    openSheet('<h3>' + (E ? 'Display' : '显示开关') + '</h3>' +
      '<p style="font-size:11.5px;opacity:.76;margin:0 0 8px">' +
      (E ? 'These only change what you see; hp, cost and saves are untouched.'
         : '这几个只改显示，不动血量、造价和存档。') + '</p>' +
      '<div class="row"><button class="' + (C4TAG.on ? '' : 'gray') + '" onclick="window.__h3d.toggleC4()">C4 发数：' + (C4TAG.on ? '开' : '关') + '</button>' +
      '<button class="' + (HPBAR.on ? '' : 'gray') + '" onclick="window.__h3d.toggleHpBar()">耐久条：' + (HPBAR.on ? '开' : '关') + '</button></div>' +
      '<div class="row"><button class="' + (RAND.on ? '' : 'gray') + '" onclick="window.__h3d.toggleRand()">随机材质：' + (RAND.on ? '开' : '关') + '</button>' +
      '<button class="' + (EDGE2.on ? '' : 'gray') + '" onclick="window.__h3d.toggleEdge()">轮廓线：' + (EDGE2.on ? '开' : '关') + '</button></div>' +
      '<div class="row"><button onclick="window.__h3d.costSheet()">材质成本表</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>');
  }

  function buildFold() {
    if (document.getElementById('foldL')) return;
    var a = document.createElement('button');
    a.id = 'foldL'; a.className = 'foldbtn'; a.textContent = '‹'; a.setAttribute('aria-label', '收起材质条');
    a.onclick = foldL; document.body.appendChild(a);
    var b = document.createElement('button');
    b.id = 'foldR'; b.className = 'foldbtn right'; b.textContent = '›'; b.setAttribute('aria-label', '收起工具条');
    b.onclick = foldR; document.body.appendChild(b);
  }

  // ============ 1.51.0（#3847）：建造回放——把这次搭建录成操作时间线 ============
  function bldNote(op, p, silent) {
    if (!bldRec || !p || silent) return;
    BLD.push({ op: op, k: p.kind, x: p.x, z: p.z, l: p.l, g: p.g, d: p.d, t: p.t });
    if (BLD.length > bldMax) BLD.shift();
  }
  function bldSheet() {
    var E = LANG === 'en';
    openSheet('<h3>' + (E ? 'Build replay · ' : '建造回放 · ') + BLD.length + (E ? ' steps' : ' 步') + '</h3>' +
      '<p style="font-size:12px;opacity:.78;margin:0 0 10px">' +
      (E ? 'Every piece you put down or tore off in this session, in order. Playing it back clears the ground first.'
        : '这一局里你放下的每一块、拆掉的每一块都按顺序记着。回放会先清空地面，再一步一步还原出来。') + '</p>' +
      '<div class="row"><button' + (BLD.length ? '' : ' class="gray" disabled') + ' onclick="window.__h3d.bldPlay()">' + (E ? 'Replay all' : '回放这次搭建') + '</button>' +
      '<button onclick="window.__h3d.bldPlay(60)">' + (E ? 'Last 60' : '只看最后 60 步') + '</button></div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.bldClear()">' + (E ? 'Clear log' : '清空记录') + '</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">' + (E ? 'Close' : '关闭') + '</button></div>');
  }
  function bldClear() { BLD.length = 0; closeSheet(); toast('记录清空了'); }
  function bldPlay(lastN) {
    var list = lastN ? BLD.slice(-lastN) : BLD.slice();
    if (!list.length) return toast('还没有记录');
    closeSheet();
    if (bldTim) { clearInterval(bldTim); bldTim = 0; }
    clearAll();
    bldRec = false;
    var i = 0, total = list.length;
    bldTim = setInterval(function () {
      if (i >= total) {
        clearInterval(bldTim); bldTim = 0; bldRec = true;
        recomputeSupport(); refreshCost(); refreshHud();
        toast('回放完了 · ' + total + ' 步');
        return;
      }
      var e = list[i++];
      if (e.op === 'add') addPiece({ kind: e.k, x: e.x, z: e.z, l: e.l, g: e.g, d: e.d, t: e.t }, true);
      if (i % 8 === 0) { recomputeSupport(); refreshHud(); }
    }, 46);
  }
  function bldStop() { if (bldTim) { clearInterval(bldTim); bldTim = 0; bldRec = true; toast('回放停了'); } }

  // ============ 1.51.0（#3848）：随机化材质——看清结构分块 ============
  function randTint(p) { applyLook(p); }
  function toggleRand() {
    RAND.on = !RAND.on;
    state.pieces.forEach(function (p) {
      if (!p.mesh || isDeploy(p.kind)) return;
      p._look = null;
      applyLook(p);
    });
    toast(RAND.on ? '随机材质：开（看清分块，关掉即恢复）' : '随机材质：关');
    return RAND.on;
  }

  // ============ 1.51.0（#3849）：结构轮廓线 ============
  function toggleEdge() {
    EDGE2.on = !EDGE2.on;
    if (EDGE2.on) { edgeMat.color.setHex(0xd8f0ff); edgeMat.opacity = 0.62; }
    else { edgeMat.color.setHex(0x0a1018); edgeMat.opacity = 0.18; }
    toast(EDGE2.on ? '轮廓线：开（暗光下看边界）' : '轮廓线：关');
    return EDGE2.on;
  }

  // ============ 1.51.0（#3845）：斜顶预设 ============
  function roofSlope(l) {
    var cells = {}, minx = 1e9, maxx = -1e9, minz = 1e9, maxz = -1e9, any = 0;
    state.pieces.forEach(function (p) {
      if (p.l !== l) return;
      if (p.kind !== 'foundation' && p.kind !== 'floor' && p.kind !== 'platform') return;
      if (cells[p.x + ',' + p.z]) return;
      cells[p.x + ',' + p.z] = 1; any++;
      if (p.x < minx) minx = p.x; if (p.x > maxx) maxx = p.x;
      if (p.z < minz) minz = p.z; if (p.z > maxz) maxz = p.z;
    });
    if (!any) { toast('第 ' + (l + 1) + ' 层还没有地基或楼板'); return 0; }
    pushHistory();
    var n = fillRoof(l) || 0, m = 0;
    var cx = Math.round((minx + maxx) / 2);
    for (var z = minz; z <= maxz; z++) {
      var pf = { kind: 'floor', x: cx, z: z, l: l, g: curGrade, d: 0, t: 0 };
      if (!at(cellKey(cx, z, l, 'floor'))) addPiece(pf, true);   // 先垫一块楼板，脊才有地方站
      var q = { kind: 'roof', x: cx, z: z, l: l + 1, g: curGrade, d: 0, t: 0 };
      if (addPiece(q, true)) m++;
    }
    recomputeSupport(); refreshCost(); snd('place', curGrade); vib(14);
    toast('斜顶：平铺 ' + n + ' 块 + 起脊 ' + m + ' 块');
    return n + m;
  }

  // ============ 1.51.0（#3851 #3852）：模拟持有量 / 材质性价比 ============
  function refreshInv() {
    var t = totalCost();
    var used = [0, t.wood, t.stone, t.metal, t.hqm];
    var bs = document.querySelectorAll('#grades .grade');
    for (var i = 0; i < bs.length; i++) {
      var sm = bs[i].querySelector('small.inv');
      if (!sm) continue;
      var cap = INV_CAP[i] || 0;
      if (i === 0) { sm.textContent = '∞'; sm.classList.remove('low'); continue; }
      var left = cap - used[i];
      sm.textContent = fmtN(Math.abs(left)) + (left < 0 ? ' 缺' : '');
      sm.classList.toggle('low', left < 0 || left < cap * 0.15);
    }
  }
  function matAdvice() {
    var price = [0, 60, 130, 300, 700];
    return [1, 2, 3, 4].map(function (g) {
      return GRADES[g].name + ' ' + (numHp(g) / price[g]).toFixed(1);
    }).join(' ｜ ');
  }

  // ============ 1.50.0（#3838）：长按一块，问要升级 / 拆掉 / 照它复制 ============
  function actionSheet(piece) {
    if (!piece) return;
    var E = LANG === 'en';
    var gname = piece.g > 0 ? GRADES[piece.g].name : '部署';
    openSheet('<h3>' + (E ? 'Piece · ' : '这一块：') + nameOf(piece.kind) + ' · ' + gname + '</h3>' +
      '<p style="font-size:11px;opacity:.72;margin:0 0 4px">第 ' + (piece.l + 1) + ' 层｜(' + piece.x + ', ' + piece.z + ')｜' + (piece.hp | 0) + ' / ' + (piece.hpMax | 0) + ' HP</p>' +
      '<p style="font-size:10.5px;opacity:.6;margin:0 0 8px">血／材料：' + matAdvice() + '（越往后越贵）</p>' +
      (upPreview(piece) ? '<p style="font-size:10.5px;opacity:.72;margin:0 0 6px">' + upPreview(piece) + '</p>' : '') +
      '<div class="row"><button onclick="window.__h3d.actUp(\'' + piece.key + '\')">' + (E ? 'Upgrade' : '升一级') + '</button>' +
      '<button class="sb" onclick="window.__h3d.actDel(\'' + piece.key + '\')">' + (E ? 'Remove' : '拆掉') + '</button></div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.actDown(\'' + piece.key + '\')">' + (E ? 'Downgrade' : '降一级（退料 60%）') + '</button></div>' +
      '<div class="row"><button class="' + (piece.matLock ? 'pri' : 'sb') + '" onclick="window.__h3d.toggleMatLock(\'' + piece.key + '\')">' +
      (piece.matLock ? '材质已锁 · 点一下解开' : '锁住这块材质') + '</button></div>' +
      '<div class="row"><button onclick="window.__h3d.actCopy(\'' + piece.key + '\')">' + (E ? 'Copy as brush' : '照它复制（当画笔）') + '</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">' + (E ? 'Close' : '关闭') + '</button></div>');
  }
  function actUp(k) {
    var q = at(k); if (!q) return closeSheet();
    if (lockedAt(q.l)) return toast('这一层锁着');
    if (isDeploy(q.kind)) return toast('部署物不能升级');
    if (q.g >= 4) return toast('已经是装甲了');
    pushHistory();
    var _old = q.mesh && q.mesh.material && q.mesh.material.color ? q.mesh.material.color.getHex() : null;
    q.g = Math.min(4, q.g + 1); q.hpMax = hpOf(q.kind, q.g); q.hp = q.hpMax;
    q.mesh.material = matOf(q.g, q.unstable | 0, q._dv | 0); relook(q); upAnim(q, _old);
    recomputeSupport(); refreshCost(); snd('up'); vib(10); closeSheet();
    toast('升到 ' + GRADES[q.g].name);
  }
  function actDel(k) {
    var q = at(k); if (!q) return closeSheet();
    if (lockedAt(q.l)) return toast('这一层锁着');
    pushHistory(); delFlash(q); snd('break'); vib(14);
    removePiece(q); refreshCost(); closeSheet();
  }
  function actCopy(k) {
    var q = at(k); if (!q) return closeSheet();
    curPart = q.kind; tool = 'place'; curDir = q.d || 0;
    if (isDeploy(q.kind)) curGrade = -1; else if (q.g > 0) curGrade = q.g;
    closeSheet(); buildParts();
    toast('画笔换成 ' + nameOf(q.kind) + (q.g > 0 ? ' · ' + GRADES[q.g].name : ''));
  }

  // ============ 1.50.0（#3839）：升级模式划一片，一片一起升 ============
  function upgradeAt(x, z, l) {
    var arr = piecesInCell(x, z, l), n = 0;
    for (var i = 0; i < arr.length; i++) {
      var q = arr[i];
      if (lockedAt(q.l) || isDeploy(q.kind) || q.g >= 4 || q.matLock) continue;
      if (!upHist) { upHist = true; pushHistory(); }
      var _old = q.mesh && q.mesh.material && q.mesh.material.color ? q.mesh.material.color.getHex() : null;
      q.g = Math.min(4, q.g + 1); q.hpMax = hpOf(q.kind, q.g); q.hp = q.hpMax;
      q.mesh.material = matOf(q.g); relook(q); upAnim(q, _old); n++;
    }
    upCnt += n;
    return n;
  }
  function dragUpgrade(cx, cy) {
    var now = Date.now();
    if (now - upAt2 < 60) return;
    upAt2 = now;
    var hit = pick(cx, cy);
    if (!hit || !hit.piece) { delGhostOf(null); return; }
    var pc = hit.piece, cell = { x: pc.x, z: pc.z, l: pc.l };
    delGhostOf(pc);
    if (!upDone) upDone = {};
    var uk = cell.x + ',' + cell.z + ',' + cell.l;
    if (upDone[uk]) { lastEraCell = cell; return; }   // 一次手势同一格只升一级
    upDone[uk] = 1;
    if (lastEraCell && lastEraCell.l === cell.l) {
      var sx = cell.x - lastEraCell.x, sz = cell.z - lastEraCell.z, steps = Math.max(Math.abs(sx), Math.abs(sz));
      if (steps > 1 && steps <= 8) {
        for (var i = 1; i < steps; i++) upgradeAt(lastEraCell.x + Math.round(sx * i / steps), lastEraCell.z + Math.round(sz * i / steps), cell.l);
      }
    }
    upgradeAt(cell.x, cell.z, cell.l);
    if (upCnt) { snd('up'); refreshCost(); }
    lastEraCell = cell;
  }

  // ============ 1.50.0（#3843 #3844）：门洞 / 直梯 / 转梯 预设 ============
  function presetBtnGo(kind) {
    PRESET.on = kind; tool = 'place';
    toast(kind === 'door3' ? '点一格：沿当前朝向放三格门洞' : kind === 'stair' ? '点一格：沿当前朝向放三格直梯' : '点一格：放一套转角梯');
  }
  function applyPreset(hit) {
    PRESET.dbg = { base: null, fails: [] };
    var base = (hit && hit.piece) ? { x: hit.piece.x, z: hit.piece.z, l: hit.piece.l, g: curGrade, d: (hit.piece.d != null ? hit.piece.d : curDir), t: 0 }
                                  : resolvePlace('wall', hit);
    PRESET.dbg.base = base ? { x: base.x, z: base.z, l: base.l, d: base.d } : null;
    if (!base) { PRESET.on = null; toast('这里放不了'); return PRESET.dbg; }
    var d = base.d || 0, horiz = (d === 0 || d === 2);
    var try1 = function (q) {
      var r = canPlace(q);
      if (r) { PRESET.dbg.fails.push(q.kind + '@' + q.x + ',' + q.z + ',L' + q.l + ':' + r); return false; }
      if (!addPiece(q, true)) { PRESET.dbg.fails.push(q.kind + '@' + q.x + ',' + q.z + ',L' + q.l + ':add-null'); return false; }
      return true;
    };
    var dx = horiz ? 1 : 0, dz = horiz ? 0 : 1, i, q, n = 0;
    pushHistory();
    if (PRESET.on === 'door3') {
      for (i = -1; i <= 1; i++) {
        q = { kind: i === 0 ? 'doorway' : 'wall', x: base.x + dx * i, z: base.z + dz * i, l: base.l, g: curGrade, d: d, t: 0 };
        if (try1(q)) n++;
      }
      q = { kind: 'door', x: base.x, z: base.z, l: base.l, g: 0, d: d, t: 0 };
      if (try1(q)) n++;
    } else if (PRESET.on === 'stair') {
      var ls = Math.max(1, base.l);
      for (i = 0; i < 3; i++) {
        q = { kind: 'stairs', x: base.x + dx * i, z: base.z + dz * i, l: ls, g: curGrade, d: d, t: 0 };
        if (try1(q)) n++;
      }
    } else {
      var lt = Math.max(1, base.l);
      for (i = 0; i < 2; i++) {
        q = { kind: 'stairs', x: base.x + dx * i, z: base.z + dz * i, l: lt, g: curGrade, d: d, t: 0 };
        if (try1(q)) n++;
      }
      var nx = horiz ? 0 : 1, nz = horiz ? 1 : 0;   // 侧向一格，摆转向那一段
      q = { kind: 'stairs', x: base.x + dx + nx, z: base.z + dz + nz, l: lt, g: curGrade, d: (d + 1) % 4, t: 0 };
      if (try1(q)) n++;
    }
    recomputeSupport(); refreshCost(); snd('place', curGrade); vib(12);
    PRESET.on = null;
    toast(n ? '放了 ' + n + ' 块' : '这里放不下');
    return PRESET.dbg;
  }

  function piecesInCell(x, z, l) {
    var out = [];
    for (var i = 0; i < state.pieces.length; i++) {
      var q = state.pieces[i];
      if (q.x === x && q.z === z && q.l === l) out.push(q);
    }
    return out;
  }

  // ============ 1.48.0（#3826）：一格全拆（墙、门、楼板、部署一起） ============
  function eraseAt(x, z, l) {
    var arr = piecesInCell(x, z, l), n = 0;
    for (var i = 0; i < arr.length; i++) {
      var q = arr[i];
      if (lockedAt(q.l)) continue;
      if (!eraHist) { eraHist = true; pushHistory(); }
      delFlash(q); removePiece(q, true); n++;
    }
    eraCnt += n;
    return n;
  }

  // ============ 1.48.0（#3826）：划一片删一片，跳格按直线补齐 ============
  function dragErase(cx, cy) {
    var now = Date.now();
    if (now - eraAt < 40) return;
    eraAt = now;
    var hit = pick(cx, cy);
    if (!hit || !hit.piece) { delGhostOf(null); return; }
    var pc = hit.piece, cell = { x: pc.x, z: pc.z, l: pc.l };
    delGhostOf(pc);
    if (lastEraCell && lastEraCell.l === cell.l) {
      var sx = cell.x - lastEraCell.x, sz = cell.z - lastEraCell.z;
      var steps = Math.max(Math.abs(sx), Math.abs(sz));
      if (steps > 1 && steps <= 10) {
        for (var i = 1; i < steps; i++) {
          eraseAt(lastEraCell.x + Math.round(sx * i / steps), lastEraCell.z + Math.round(sz * i / steps), cell.l);
        }
      }
    }
    eraseAt(cell.x, cell.z, cell.l);
    if (eraCnt) { snd('break'); refreshCost(); }
    lastEraCell = cell;
  }

  function dragPaint(cx, cy) {
    var now = Date.now();
    if (now - dragLast < 28) return;
    dragLast = now;
    var hit = pick(cx, cy);
    if (!hit) return;
    var pp = resolvePlace(curPart, hit);
    if (!pp) return;
    // 手指一划跳过好几格时，把中间缺的格子补齐（快速滑动也能连成一排，而不是一串断续的洞）
    var prevC = lastDragCell, list = [];
    if (prevC && prevC.l === pp.l) {
      var sx = pp.x - prevC.x, sz = pp.z - prevC.z, steps = Math.max(Math.abs(sx), Math.abs(sz));
      if (steps > 1 && steps <= 14) {
        for (var q2 = 1; q2 < steps; q2++) {
          list.push(Object.assign({}, pp, {
            x: prevC.x + Math.round(sx * q2 / steps),
            z: prevC.z + Math.round(sz * q2 / steps)
          }));
        }
      }
    }
    list.push(pp);
    for (var li = 0; li < list.length; li++) putOne(list[li]);
    lastDragCell = { x: pp.x, z: pp.z, l: pp.l };
  }

  // 放一格：重复格、放不了、非法都安静跳过
  function putOne(pp) {
    pp = autoAlign(pp);                           // #3832
    var k = keyOf(pp);
    if (state.index[k]) return;
    if (canPlace(pp)) return;
    if (!dragHist) { dragHist = true; pushHistory(); }
    if (addPiece(pp)) { mirrorPut(pp); dragPlaced = true; dragCnt++; snd('place', pp.g); vib(8); if (dragCnt % 4 === 0) refreshCost(); dragLog.push('+' + pp.kind + '@' + pp.x + ',' + pp.z); }
    else dragLog.push('miss:' + pp.kind + '@' + pp.x + ',' + pp.z);
    if (dragLog.length > 30) dragLog.shift();
  }

  function releaseCapture(e) {
    try { if (canvas.releasePointerCapture && canvas.hasPointerCapture && canvas.hasPointerCapture(e.pointerId)) canvas.releasePointerCapture(e.pointerId); } catch (err) {}
  }
  canvas.addEventListener('pointercancel', function (e) {
    releaseCapture(e);
    delete pointers[e.pointerId]; dragging = false; pinchD = 0; holdKey = ''; holdCell = null; holdDirv = null;
    eraHist = false; eraCnt = 0; lastEraCell = null; eraAt = 0; delGhostOf(null);
    if (!Object.keys(pointers).length) multiUsed = false;
  });

  function onTap(cx, cy) {
    if (SCAN.on) {
      var sh = pick(cx, cy);
      if (!sh) return;
      if (sh.piece) {
        var pc = sh.piece;                      // 点到哪块就抄哪块，不用先选构件
        scanMark({ kind: pc.kind, x: pc.x, z: pc.z, l: pc.l, g: pc.g, d: pc.d || 0, t: pc.t || 0 });
      } else {
        scanMark(scanResolve(curPart, sh));
      }
      return;
    }
    if (PRESET.on) { var hpz = pick(cx, cy); if (hpz) applyPreset(hpz); else { PRESET.on = null; toast('点在地面上'); } return; }
    if (mode !== 'raid' && tool !== 'del' && tool !== 'upgrade' && fixTap(cx, cy)) return;
    var hit = pick(cx, cy);
    if (!hit) return;
    if (mode === 'raid') {
      if (hit.piece) doExplode(hit.piece, wpn); else toast('点在建筑上才能打');
      return;
    }
    if (tool === 'upgrade') {
      if (!hit.piece) return toast('点一块建筑升级');
      if (lockedAt(hit.piece.l)) return lockWarn(hit.piece.l);
      if (isDeploy(hit.piece.kind)) return toast('部署物不能升级');
      if (hit.piece.g >= 4) return toast('已经是装甲了');
      // 1.20.0（清单 #2839）：原地替换材质——材质栏选了更高的档就直接换到那档，不用先拆再放
      var want = Math.min(4, Math.max(hit.piece.g + 1, curGrade));
      if (want === hit.piece.g) return toast('这一块已经是 ' + GRADES[hit.piece.g].name + ' 了');
      // 1.19.0：先记历史再改，原来 pushHistory 写在改动之后，撤销等于什么都没撤
      pushHistory();
      hit.piece.g = want;
      hit.piece.hpMax = GRADES[hit.piece.g].hp;
      hit.piece.hp = hit.piece.hpMax;
      hit.piece.mesh.material = matOf(hit.piece.g);
      recomputeSupport(); refreshCost(); snd('up');
      toast((want > 0 && want >= hit.piece.g ? '原地换成 ' : '升级为 ') + GRADES[hit.piece.g].name);
      return;
    }
    if (tool === 'del') {
      if (!hit.piece) return;
      if (lockedAt(hit.piece.l)) return lockWarn(hit.piece.l);
      var impact = STAB.warn ? removeImpact(hit.piece) : 0;   // #3894：先算这一拆会连带塌几块
      if (impact > 0) return fallWarnSheet(hit.piece, impact);
      doDelPiece(hit.piece);
      return;
    }
    // 1.21.0（清单 #2850）：部署栏选着「箱子」时，点箱子本体或它脚下那一格 = 给它改名
    if (curPart === 'box') {
      if (hit.piece && hit.piece.kind === 'box') return boxRenameSheet(hit.piece);
      var cbox = resolvePlace('box', hit);
      var found = cbox ? at(keyOf(cbox)) : null;
      if (found && found.kind === 'box') return boxRenameSheet(found);
    }
    var p = autoAlign(resolvePlace(curPart, hit));       // #3832：贴已有墙自动共线
    var bad = canPlace(p);
    if (bad) return toast(bad);
    // 1.20.0（清单 #2835 / #2851）：连放档位——一次点击顺着镜头朝向连放 N 格
    var batch = [p];
    if (chainN > 1 && !isDeploy(p.kind)) {
      var st = faceStep();
      for (var ci = 1; ci < chainN; ci++) {
        var q = Object.assign({}, p, { x: p.x + st.dx * ci, z: p.z + st.dz * ci });
        if (canPlace(q)) break;
        batch.push(q);
      }
    }
    pushHistory();
    var placedN = 0;
    batch.forEach(function (q) { if (addPiece(q, true)) { placedN++; mirrorPut(q); } });   // #3834
    if (!placedN) return toast('这里已经有同类构件了');
    recomputeSupport(); refreshCost(); snd('place', p.g); vib(10);
    if (placedN > 1) toast('一次放了 ' + placedN + ' 块' + (placedN < chainN ? '（后面有阻碍，只放到这）' : ''));
  }

  function doExplode(piece, w, quiet) {
    if (!piece || !piece.mesh) return;
    if (lockedAt(piece.l)) { if (!quiet) lockWarn(piece.l); return; }
    var gi = piece.g < 0 ? 1 : piece.g;
    var d = EXPL[w].dmg[gi];
    piece.hp -= d;
    piece.hits = (piece.hits || 0) + 1;   // #3867：留痕，外观会变旧
    if (!quiet) {
      if (!raidBase) raidBase = snapshot();
      raidStats.swings++;
      raidStats.sulfur += EXPL[w].sulfur;
      raidStats.by[w] = (raidStats.by[w] || 0) + 1;
      raidLog.push({ w: w, key: piece.key });
    }
    snd(w === 'he' ? 'break' : 'boom');
    // 爆炸特效：位置要在用之前先取——以前 var c 写在下面，这里永远拿到 undefined，特效其实一直没放
    var c = piece.mesh ? piece.mesh.position : null;
    if (c) burst(c, piece.g, w === 'he' ? 1.25 : 1);
    // 溅射：贴墙角打能带伤相邻墙（1.6m 内 50%，2.8m 内 22%），部署物不参与
    if (c) {
      state.pieces.forEach(function (o) {
        if (o === piece || !o.mesh || isDeploy(o.kind)) return;
        var dist = o.mesh.position.distanceTo(c);
        if (dist < 3.15 && dist > 0.01) {
          var f = dist < 1.7 ? 0.5 : 0.3;
          o.hp -= d * f;
          o.hits = (o.hits || 0) + 1;
        }
      });
    }
    if (piece.hp <= 0) {
      if (!quiet) raidStats.broke++;
      removePiece(piece, true);
      if (!quiet) {
        var _lv = lootOf(piece);
        // 1.22.0（清单 #3234）：破的这块值多少 vs 这一发花了多少，记进拆家账，汇总那条一起说
        if (_lv) raidStats.lastGain = { loot: _lv, cost: EXPL[w].sulfur, name: breachName({ piece: piece }) };
        toast('打穿一块（' + EXPL[w].name + ' ×' + raidStats.swings + '）' +
          (_lv ? ' · 箱里约 ' + _lv.toLocaleString() + ' 硫，这一发花 ' + EXPL[w].sulfur.toLocaleString() + '，' +
            (_lv >= EXPL[w].sulfur ? '赚了' : '亏了') : ''));
      }
    } else if (!quiet) {
      toast(GRADES[piece.g < 0 ? 1 : piece.g].name + ' 剩 ' + Math.max(0, Math.round(piece.hp)) + ' / ' + piece.hpMax +
        '，还差 ' + Math.ceil(piece.hp / d) + ' 发');
    }
    // 清理被打碎的邻居
    state.pieces.slice().forEach(function (o) { if (o.hp <= 0) { if (!quiet) raidStats.broke++; removePiece(o, true); } });
    recomputeSupport(); if (!quiet) refreshRaid();
    // 1.52.0 / 1.53.0：这一发之后的重算——放在 support/raid 之后，否则材质又被它们刷回原样
    if (piece.mesh) relook(piece);
    state.pieces.forEach(function (o) { if (o.mesh && !isDeploy(o.kind) && (dmgTier(o) > 0 || (o.hits | 0) > 0)) relook(o); });
  }

  // ---------------- 撤销 ----------------
  function snapshot() {
    return JSON.stringify(state.pieces.map(function (p) {
      // 1.21.0（#2850）：第 9 位带箱子名字，老存档/老分享码没有这一位也照常读
      return [p.kind, p.x, p.z, p.l, p.g, p.d || 0, p.t || 0, p.hp | 0, p.name || ''];
    }));
  }
  function pushHistory() {
    history.push(snapshot());
    if (history.length > 80) history.shift();   // #3823：60 → 80 步
    future.length = 0;
  }
  function restore(json) {
    var arr = JSON.parse(json);
    state.pieces.slice().forEach(function (p) { removePiece(p, true); });
    state.pieces = []; state.index = {}; state.seq = 1;
    arr.forEach(function (a) {
      var p = { kind: a[0], x: a[1], z: a[2], l: a[3], g: a[4], d: a[5], t: a[6], hp: a[7], name: a[8] || '' };
      var made = addPiece(p, true);
      if (made && a[7] != null && a[7] > 0) made.hp = a[7];
      if (made && a[8]) { made.name = a[8]; refreshBoxLabel(made); }
    });
    recomputeSupport(); refreshCost();
    state.pieces.forEach(relook);      // 1.52.0：读档/撤销后，损伤着色与标签跟血量对齐
    _lastCostSul = null;
  }
  function undo() {
    if (!history.length) return toast('没有可撤销的操作');
    future.push(snapshot());
    restore(history.pop());
    if (history.length) toast((LANG === 'en' ? 'Undone · ' : '撤销了 · 还能退 ') + history.length + (LANG === 'en' ? ' left' : ' 步'));
  }
  function redo() {
    if (!future.length) return;
    history.push(snapshot());
    restore(future.pop());
  }

  // ---------------- 存档 ----------------
  function save() {
    var data = { v: 2, name: state.name, at: Date.now(), pieces: JSON.parse(snapshot()) };
    try {
      var a = localStorage.getItem('ik_h3d_a');
      if (a) localStorage.setItem('ik_h3d_b', a);
      localStorage.setItem('ik_h3d_a', JSON.stringify(data));
    } catch (e) {}
    idbSet('a', data).then(function () { toast('已存档（IndexedDB + 本地双写）'); },
      function () { toast('已存档（本地槽，IndexedDB 不可用）'); });
  }
  function load() {
    idbGet('a').then(function (d) {
      if (d && d.pieces) { restore(JSON.stringify(d.pieces)); toast('已读档 ' + new Date(d.at).toLocaleString()); return; }
      throw new Error('empty');
    }).catch(function () {
      try {
        var raw = localStorage.getItem('ik_h3d_a');
        if (!raw) return toast('还没有存档');
        var data = JSON.parse(raw);
        restore(JSON.stringify(data.pieces || []));
        toast('已读档（本地槽）' + new Date(data.at).toLocaleString());
      } catch (e) { toast('读档失败'); }
    });
  }
  // ---------------- 房屋体检 ----------------
  // 只报「按你自己放置规则本来就不该存在」的块，不瞎猜：
  // 墙/门框/窗 缺地板支撑、楼板悬空、屋顶没落在楼板地基上、门没装在门框上、梯子没贴墙
  function focusCell(x, z, l) {
    cam.tx = (x + 0.5) * CELL; cam.tz = (z + 0.5) * CELL;
    cam.ty = (l || 0) * H + 1.2;
    cam.dist = Math.max(12, Math.min(22, cam.dist * 0.55));
    if (mode === 'walk' && walk.on) exitWalk();
    updateCamera();
  }
  // ---------------- 1.19.0 新增：一键盖满本层屋顶 / 3×3 地基 ----------------
  // 清单 #2827：屋顶按「本层已有地板范围」自动铺满，不再一格一格点
  function roofPlan(l) {
    var cells = {}, list = [];
    state.pieces.forEach(function (p) {
      if (p.l !== l) return;
      if (p.kind !== 'foundation' && p.kind !== 'floor' && p.kind !== 'platform' && p.kind !== 'ramp' && p.kind !== 'stairs') return;
      var k = p.x + ',' + p.z;
      if (cells[k]) return;
      cells[k] = 1;
      if (!at(cellKey(p.x, p.z, l, 'roof'))) list.push({ x: p.x, z: p.z });
    });
    return list;
  }
  function fillRoof(l) {
    var list = roofPlan(l);
    if (!list.length) { toast('第 ' + (l + 1) + ' 层已经盖满了'); return 0; }
    pushHistory();
    var n = 0;
    list.forEach(function (c) {
      var p = { kind: 'roof', x: c.x, z: c.z, l: l, g: curGrade, d: curDir, t: 0 };
      if (canPlace(p) === null) { if (addPiece(p, true)) n++; }
    });
    recomputeSupport(); refreshCost(); refreshHud(); markDirty(); snd('place');
    toast('第 ' + (l + 1) + ' 层补了 ' + n + ' 块屋顶');
    return n;
  }
  function fillRoofSheet() {
    var lv = {}, order = [];
    state.pieces.forEach(function (p) {
      if (p.kind !== 'foundation' && p.kind !== 'floor' && p.kind !== 'platform' && p.kind !== 'ramp' && p.kind !== 'stairs') return;
      if (lv[p.l] == null) { lv[p.l] = 0; order.push(p.l); }
      lv[p.l]++;
    });
    order.sort(function (a, b) { return a - b; });
    var rows = order.map(function (l) {
      var left = roofPlan(l).length;
      return '<div class="row"><button' + (left ? '' : ' class="gray" disabled') + ' onclick="window.__h3d.fillRoofInto(' + l + ')">第 ' + (l + 1) + ' 层：' +
        (left ? '盖满屋顶（还差 ' + left + ' 块 / 共 ' + lv[l] + ' 格）' : '已经盖满（' + lv[l] + ' 格）') + '</button></div>';
    }).join('');
    openSheet('<h3>一键盖满屋顶</h3><p style="font-size:12px;opacity:.8;margin:0 0 10px">按本层已有地基/楼板的范围自动铺屋顶，铺完可以撤销。斜顶＝先平铺，再沿中线起一道脊。</p>' +
      (rows || '<p style="font-size:13px;opacity:.8">现在还没有地基或楼板，先铺一层再回来。</p>') +
      '<div class="row"><button onclick="window.__h3d.roofSlopeInto(' + (order.length ? order[order.length - 1] : 0) + ')">斜顶（中间起脊）</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>');
  }
  function fillRoofInto(l) { closeSheet(); fillRoof(l); }
  function roofSlopeInto(l) { closeSheet(); roofSlope(l); }

  // 清单 #2866：地基 3×3 一次铺（以镜头中心格为正中）
  function floorPatch() {
    var gx = Math.floor(cam.tx / CELL), gz = Math.floor(cam.tz / CELL), n = 0;
    if (!isFinite(gx) || !isFinite(gz)) { toast('先把镜头对准要铺的位置'); return 0; }
    pushHistory();
    for (var dz = -1; dz <= 1; dz++) for (var dx = -1; dx <= 1; dx++) {
      var p = { kind: 'foundation', x: gx + dx, z: gz + dz, l: 0, g: curGrade, d: 0, t: 0 };
      if (canPlace(p) === null && addPiece(p, true)) n++;
    }
    recomputeSupport(); refreshCost(); refreshHud(); markDirty(); snd('place');
    toast(n ? ('3×3 地基铺了 ' + n + ' 块') : '这 9 格都已有地基');
    return n;
  }
  function patchInto() { closeSheet(); floorPatch(); }

  function checkHouse() {
    var out = [], walls = 0, fnd = 0;
    state.pieces.forEach(function (p) {
      if (p.kind === 'foundation') { fnd++; return; }
      if (p.kind === 'wall' || p.kind === 'doorway' || p.kind === 'window') {
        walls++;
        if (!floorAt(p.x, p.z, p.l)) out.push({ p: p, why: '缺地板支撑（悬空墙）' });
        return;
      }
      if (p.kind === 'floor') {
        if (p.l > 0 && !floorAt(p.x, p.z, p.l - 1) && !at(cellKey(p.x, p.z, p.l - 1, 'floor')))
          out.push({ p: p, why: '悬空楼板（下面空着）' });
        return;
      }
      if (p.kind === 'roof') {
        if (!floorAt(p.x, p.z, p.l)) out.push({ p: p, why: '屋顶没落在楼板/地基上' });
        return;
      }
      if (p.kind === 'door') {
        var fr = at(wallKey(p.x, p.z, p.l, p.d));
        if (!fr || fr.kind !== 'doorway') out.push({ p: p, why: '门没装在门框上' });
        return;
      }
      if (p.kind === 'ladder') {
        var wl = at(wallKey(p.x, p.z, p.l, p.d));
        if (!wl || (wl.kind !== 'wall' && wl.kind !== 'doorway' && wl.kind !== 'window'))
          out.push({ p: p, why: '梯子没贴着墙' });
        return;
      }
    });
    return { total: state.pieces.length, walls: walls, fnd: fnd, bad: out };
  }
  function checkSheet() {
    var r = checkHouse(), bad = r.bad;
    var head = '共 ' + r.total + ' 块：地基 ' + r.fnd + ' · 墙系 ' + r.walls + ' · 问题 <b>' + bad.length + '</b>';
    // 1.19.0（清单 #2857）：出入口单独查一遍——墙全封死没装门，是最常见的一类「看着像房子、其实进不去」
    var doors = 0, frames = 0;
    state.pieces.forEach(function (p) { if (p.kind === 'door') doors++; else if (p.kind === 'doorway') frames++; });
    var openWarn = '';
    if (r.walls > 0 && frames === 0) openWarn = '整栋没有门框：现在一个口子都没有，补一个门框再装门。';
    else if (r.walls > 0 && doors === 0) openWarn = '有 ' + frames + ' 个门框但一扇门都没装：门框能过人，但拆家时一炸就穿。';
    else if (r.walls > 0) openWarn = '';
    var rows = bad.slice(0, 14).map(function (b, i) {
      var p = b.p;
      return '<div style="display:flex;gap:6px;align-items:center;margin:0 0 6px;padding:7px 9px;border-radius:10px;background:rgba(255,255,255,.06);text-align:left">' +
        '<div style="flex:1;font-size:12px;line-height:1.45"><b>' + (b.p.kind === 'wall' ? '墙' : b.p.kind) + '</b> ' +
        p.x + ',' + p.z + ' 第' + (p.l + 1) + '层<br><span style="opacity:.7">' + b.why + '</span></div>' +
        '<button class="sb" style="flex:0 0 46px" onclick="window.__h3d.lookAtPiece(' + i + ')">看</button></div>';
    }).join('');
    window.__badList = bad;
    openSheet('<h3>房屋体检</h3>' +
      '<p style="font-size:12px;opacity:.78;margin:0 0 10px">' + head + (bad.length > 14 ? '（下面只列前 14 处）' : '') + '</p>' +
      (openWarn ? '<p style="font-size:12px;line-height:1.5;margin:0 0 10px;padding:8px 10px;border-radius:10px;background:rgba(226,72,63,.14);color:#ffb4ae">出入口：' + openWarn + '</p>' : '') +
      (bad.length ? rows : '<p style="font-size:13px;opacity:.8">没有不合规的块，这房子结构上是干净的。</p>') +
      (r.fnd === 0 ? '<p style="font-size:12px;opacity:.7">提示：一块地基都没有，先铺地基再往上盖。</p>' : '') +
      '<div class="row"><button onclick="window.__h3d.patchInto()">3×3 地基（镜头中心）</button></div>' +
      '<div class="row"><button onclick="window.__h3d.fillRoofSheet()">一键盖满屋顶</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>');
  }
  function lookAtPiece(i) {
    var b = (window.__badList || [])[i];
    if (!b) return;
    closeSheet();
    focusCell(b.p.x, b.p.z, b.p.l);
    toast('已定位到 ' + b.p.x + ',' + b.p.z + ' 第' + (b.p.l + 1) + '层');
  }

  // ---------------- 一键统一材质 ----------------
  function unifySheet() {
    var cnt = {};
    state.pieces.forEach(function (p) {
      if (p.kind === 'wall' || p.kind === 'doorway' || p.kind === 'window') cnt[p.g] = (cnt[p.g] || 0) + 1;
    });
    var list = [1, 2, 3, 4].map(function (g) {
      var n = cnt[g] || 0;
      return '<div class="row"><button onclick="window.__h3d.unifyGrade(' + g + ')">全部换成 ' +
        WB_GRADE[g] + '（现在 ' + n + ' 块）</button></div>';
    }).join('');
    openSheet('<h3>统一材质</h3>' +
      '<p style="font-size:12px;opacity:.75;margin:0 0 8px">把全场的墙 / 门框 / 窗 一次性换成同一种材质，换完可「撤回上一次」。硫磺和血量按新材质重算。</p>' +
      list + '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>');
  }
  function unifyGrade(g) {
    g = g | 0;
    if (g < 1 || g > 4) return;
    var list = state.pieces.filter(function (p) {
      return (p.kind === 'wall' || p.kind === 'doorway' || p.kind === 'window') && p.g !== g;
    });
    if (!list.length) return toast('已经是 ' + WB_GRADE[g] + ' 了');
    pushHistory();
    var n = 0;
    list.forEach(function (p) {
      var keep = { kind: p.kind, x: p.x, z: p.z, l: p.l, g: g, d: p.d || 0, t: p.t || 0 };
      removePiece(p, true);
      if (addPiece(keep, true)) n++;
    });
    recomputeSupport(); refreshCost(); refreshHud(); markDirty();
    closeSheet();
    toast('换成 ' + WB_GRADE[g] + '：' + n + ' 块');
  }

  // ---------------- 左手模式 ----------------
  try { if (localStorage.getItem('ik_h3d_hand') === 'L') document.body.classList.add('lefty'); } catch (e) {}
  function handToggle() {
    var on = document.body.classList.toggle('lefty');
    try { localStorage.setItem('ik_h3d_hand', on ? 'L' : 'R'); } catch (e) {}
    toast(on ? '左手模式：摇杆在右、建造条在左' : '右手模式：摇杆在左、建造条在右');
  }

  // ---------------- 三槽存档 ----------------
  function slotKey(n) { return 'ik_h3d_slot' + n; }
  function slotMeta(n) {
    try {
      var raw = localStorage.getItem(slotKey(n));
      if (!raw && n === 1) raw = localStorage.getItem('ik_h3d_a');   // 老版本单槽，算槽 1
      if (!raw) return null;
      var d = JSON.parse(raw);
      return { at: d.at || 0, cnt: (d.pieces || []).length };
    } catch (e) { return null; }
  }
  function slotSave(n) {
    var data = { v: 2, name: state.name, at: Date.now(), pieces: JSON.parse(snapshot()) };
    try { localStorage.setItem(slotKey(n), JSON.stringify(data)); }
    catch (e) { return toast('存档失败：本机空间不够'); }
    if (n === 1) { try { idbSet('a', data); } catch (e) {} }
    toast('已存到槽 ' + n + ' · ' + data.pieces.length + ' 块');
    openSlots();
  }
  function slotLoad(n) {
    try {
      var raw = localStorage.getItem(slotKey(n));
      if (!raw && n === 1) raw = localStorage.getItem('ik_h3d_a');
      if (!raw) return toast('槽 ' + n + ' 还是空的');
      var d = JSON.parse(raw);
      restore(JSON.stringify(d.pieces || [])); pushHistory();
      closeSheet();
      toast('已读槽 ' + n + ' · ' + (d.pieces || []).length + ' 块 · ' + new Date(d.at).toLocaleString());
    } catch (e) { toast('读档失败'); }
  }
  function slotClear(n) {
    try { localStorage.removeItem(slotKey(n)); } catch (e) {}
    if (n === 1) { try { localStorage.removeItem('ik_h3d_a'); } catch (e) {} }
    toast('槽 ' + n + ' 已清空'); openSlots();
  }
  function openSlots() {
    var rows = [1, 2, 3].map(function (n) {
      var m = slotMeta(n);
      var line = m ? (m.cnt + ' 块 · ' + new Date(m.at).toLocaleString()) : '空';
      return '<div style="display:flex;align-items:center;gap:6px;margin:0 0 8px;padding:8px 10px;border-radius:12px;background:rgba(255,255,255,.06)">' +
        '<div style="flex:1;text-align:left"><b>槽 ' + n + '</b>' +
        '<div style="font-size:12px;opacity:.7;margin-top:2px">' + line + '</div></div>' +
        '<button class="sb" style="flex:0 0 46px" onclick="window.__h3d.slotSave(' + n + ')">存</button>' +
        '<button class="sb" style="flex:0 0 46px" onclick="window.__h3d.slotLoad(' + n + ')">读</button>' +
        '<button class="sb" style="flex:0 0 46px" onclick="window.__h3d.slotClear(' + n + ')">清</button>' +
        '</div>';
    }).join('');
    openSheet('<h3>存档</h3>' +
      '<p style="font-size:12px;opacity:.75;margin:0 0 10px">三个槽各放一套房子，随时来回换。槽 1 会另外写一份到浏览器持久存储，清缓存也不至于全丢。</p>' +
      rows +
      '<div class="row"><button onclick="window.__h3d.share()">分享码</button>' +
      '<button onclick="window.__h3d.importSheet()">导入码</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>');
  }

  // ---------------- 材料换算（#3634） ----------------
  function matSheet() {
    var tplLines = Object.keys(TPL_BUD).map(function (k) {
      var n = (TPL.filter(function (x) { return x.k === k; })[0] || { n: k }).n, b = TPL_BUD[k];
      return '<div style="font-size:10.5px;color:#9fb0c6;margin:0 0 3px">' + n + '：≈' + fmtN(b.sul) + ' 硫 · 木 ' +
        fmtN(b.mats.wood) + ' · 石 ' + fmtN(b.mats.stone) + (b.mats.metal ? ' · 金属 ' + fmtN(b.mats.metal) : '') + '</div>';
    }).join('');
    openSheet('<h3>材料换算</h3>' +
      '<div style="font-size:11px;color:#8fa0b8;margin:0 0 8px">按熔炉近似：木 1 · 石 2 · 金属 4 · 高金 8 硫每单位（只用来比贵贱）</div>' +
      '<div class="row"><input id="msSul" type="number" min="0" step="100" placeholder="有多少硫" ' +
      'style="flex:1;height:38px;border-radius:12px;border:1px solid rgba(255,255,255,.16);background:rgba(255,255,255,.05);color:#e8f1ff;font-size:13px;padding:0 10px;outline:none" ' +
      'oninput="window.__h3d.matCalc()"><button class="sb" style="flex:0 0 62px" onclick="window.__h3d.matCalc()">算</button></div>' +
      '<div id="msOut" style="font-size:12px;color:#dbe6f5;margin:6px 0 2px;line-height:1.7">输入硫磺总量，换成木/石/金属/高金各能买多少</div>' +
      (tplLines ? '<div style="margin-top:8px"><div style="font-size:10px;color:#8fa0b8;margin-bottom:3px">模板整栋的料（本机算出来的）</div>' + tplLines + '</div>' : '') +
      '<div style="font-size:10.5px;color:#8fa0b8;margin-top:8px">反向：' +
      '<span style="cursor:pointer;text-decoration:underline" onclick="window.__h3d.matCalc(1000)">1k 石</span> / ' +
      '<span style="cursor:pointer;text-decoration:underline" onclick="window.__h3d.matCalc(5000)">5k 石</span> 换成硫看看</div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>');
  }
  function matCalc(stoneN) {
    var out = document.getElementById('msOut');
    if (!out) return;
    if (stoneN) {
      out.innerHTML = '石 ' + stoneN.toLocaleString() + ' ≈ <b>' + (stoneN * SUL_RATE.stone).toLocaleString() + '</b> 硫当量' +
        '<div style="font-size:10.5px;color:#8fa0b8;margin-top:4px">同样的硫去换：木 ' + (stoneN * 2).toLocaleString() +
        ' · 金属 ' + Math.round(stoneN / 2).toLocaleString() + ' · 高金 ' + Math.round(stoneN / 4).toLocaleString() + '</div>';
      return;
    }
    var i = document.getElementById('msSul');
    var n = Math.max(0, Math.round(+((i && i.value) || 0)));
    if (!n) { out.textContent = '输入硫磺总量，换成木/石/金属/高金各能买多少'; return; }
    out.innerHTML = '硫 ' + n.toLocaleString() + ' 能换：木 <b>' + n.toLocaleString() + '</b> · 石 <b>' +
      Math.floor(n / 2).toLocaleString() + '</b> · 金属 <b>' + Math.floor(n / 4).toLocaleString() + '</b> · 高金 <b>' +
      Math.floor(n / 8).toLocaleString() + '</b>';
  }

  // ---------------- 分享码 v2：LZW + base64url + CRC16 ----------------
  // 1.18 及以前是小写不动的裸 base64（= JSON），块一多能到一两万字符，抄错一位也只会静默导入半座房子。
  // 现在：IK3D1.<CRC16>.<LZW 压缩后 base64url>，400 块从 1.6 万字符压到 4 千，抄错直接报校验不过。
  var SHARE_TAG = 'IK3D1';
  function crc16(str) {
    var crc = 0xFFFF;
    for (var i = 0; i < str.length; i++) {
      crc ^= str.charCodeAt(i) & 0xFF;
      for (var k = 0; k < 8; k++) crc = (crc & 1) ? ((crc >>> 1) ^ 0x8408) : (crc >>> 1);
    }
    return crc & 0xFFFF;
  }
  function lzwPack(s) {
    var dict = {}, out = [], code = 256;
    if (!s.length) return '';
    var w = s.charAt(0);
    for (var i = 1; i < s.length; i++) {
      var ch = s.charAt(i), wc = w + ch;
      if (dict[wc] !== undefined) { w = wc; continue; }
      out.push(w.length === 1 ? w.charCodeAt(0) : dict[w]);
      dict[wc] = code++;
      w = ch;
    }
    out.push(w.length === 1 ? w.charCodeAt(0) : dict[w]);
    var bin = '';
    for (var j = 0; j < out.length; j++) { var v = out[j] & 0xFFFF; bin += String.fromCharCode(v >> 8, v & 0xFF); }
    return bin;
  }
  function lzwUnpack(bin) {
    var dict = [], out = '', prev = null, next = 256;
    for (var i = 0; i < 256; i++) dict[i] = String.fromCharCode(i);
    for (var p = 0; p + 1 < bin.length; p += 2) {
      var code = (bin.charCodeAt(p) << 8) | bin.charCodeAt(p + 1), entry;
      if (code < next && dict[code] !== undefined) entry = dict[code];
      else if (code === next && prev) entry = prev + prev.charAt(0);
      else return null;
      out += entry;
      if (prev != null && next < 65535) dict[next++] = prev + entry.charAt(0);
      prev = entry;
    }
    return out;
  }
  // 1.21.0（#2850）：箱子名字是中文，LZW 只认 0–255，先转成 UTF-8 字节串再压；
  // 老码全是 ASCII，字节串与原串一致，所以旧码照常能解
  function utf8Of(s) { try { return unescape(encodeURIComponent(s)); } catch (e) { return s; } }
  function strOfBytes(b) { try { return decodeURIComponent(escape(b)); } catch (e) { return b; } }
  function shareEncode(json) {
    var bin = lzwPack(utf8Of(json));
    var b64 = btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
    return SHARE_TAG + '.' + crc16(bin).toString(36).toUpperCase() + '.' + b64;
  }
  function shareDecode(raw) {
    var code = String(raw || '').replace(/[\s\u0000]+/g, '');
    if (!code) return { ok: false, why: '码是空的' };
    if (code.indexOf(SHARE_TAG + '.') === 0) {
      var rest = code.slice(SHARE_TAG.length + 1);
      var m = rest.match(/^([0-9A-Z]{1,5})\.([A-Za-z0-9\-_]+)$/);
      if (!m) return { ok: false, why: 'IK3D1 码格式不对（少了校验段或字符不合法）' };
      var bin;
      try { bin = atob(m[2].replace(/-/g, '+').replace(/_/g, '/')); } catch (e) { return { ok: false, why: '字符不合法，不是完整码' }; }
      if (crc16(bin).toString(36).toUpperCase() !== m[1]) return { ok: false, why: '校验不过——码被截断或抄错了' };
      var json = lzwUnpack(bin);
      if (!json) return { ok: false, why: '解压失败，码不完整' };
      json = strOfBytes(json);
      try { JSON.parse(json); } catch (e) { return { ok: false, why: '内容损坏' }; }
      return { ok: true, json: json, v: 2 };
    }
    // 兼容 1.18 及以前的旧码（裸 base64 JSON）
    try {
      var j2 = decodeURIComponent(escape(atob(code)));
      JSON.parse(j2);
      return { ok: true, json: j2, v: 1 };
    } catch (e) {
      return { ok: false, why: '既不是新版 IK3D1 码，也不是旧版分享码' };
    }
  }
  function shareCount(json) {
    try { return JSON.parse(json).length; } catch (e) { return 0; }
  }
  function share() {
    var s = snapshot();
    var code = shareEncode(s);
    var n = shareCount(s);
    openSheet('<h3>分享码</h3>' +
      '<p style="margin:0 0 6px;font-size:12px;opacity:.72">IK3D1 码 · ' + n + ' 块 · ' + code.length +
      ' 字符（旧的裸 base64 同规模要 ' + btoa(unescape(encodeURIComponent(s))).length + ' 字符）</p>' +
      '<textarea readonly>' + code + '</textarea>' +
      '<div class="row"><button class="pri" onclick="window.__h3d.copyShare()">复制</button>' +
      '<button onclick="window.__h3d.closeSheet()">关闭</button></div>' +
      '<div style="font-size:10.5px;color:#8fa0b8;margin:8px 0 2px">接力改同一栋：先记基准，改完导补丁发到另一台</div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.collabMark()">记基准</button>' +
      '<button class="sb" onclick="window.__h3d.collabExport()">导补丁</button>' +
      '<button class="sb" onclick="window.__h3d.collabApplySheet()">套补丁</button></div>');
    window.__h3d._shareCode = code;
    return code;
  }
  function importCode() {
    var ta = document.querySelector('#sheetBox textarea');
    if (!ta) return;
    var r = shareDecode(ta.value);
    if (!r.ok) return toast('导入失败：' + r.why);
    var n = shareCount(r.json);
    if (!n) return toast('导入失败：码里没有构件');
    restore(r.json); pushHistory(); closeSheet();
    toast('导入 ' + n + ' 块' + (r.v === 1 ? '（旧版码，建议重新导出成 IK3D1 码）' : ''));
  }

  // ---------------- 最省炸家路线 ----------------
  var routeGroup = null;
  function clearRouteVisual() {
    if (typeof seqStop === 'function') seqStop();
    if (typeof clearSquad === 'function') clearSquad();
    lastRoute = null; routeView = 'seq'; seqBoxes = []; seqRows = [];
    if (routeGroup) { scene.remove(routeGroup); routeGroup.traverse(function (o) { if (o.geometry) o.geometry.dispose(); }); routeGroup = null; }
    var card = document.getElementById('routeCard');
    if (card) card.classList.remove('on');
    var btn = document.getElementById('btnRoute');
    if (btn) btn.classList.remove('on');
  }
  var raidMode = 'cheap';                       // cheap = 省硫磺 | fast = 省时间
  // ---------------- 爆破碎块 / 粉尘 ----------------
  var FX = [], fxGroup = null, fxDebrisGeo = null, fxDustTex = null;
  var shakeT = 0, shakeAmp = 0, shakeOff = null;
  function fxReady() {
    if (fxGroup) return;
    fxGroup = new THREE.Group(); scene.add(fxGroup);
    fxDebrisGeo = new THREE.BoxGeometry(1, 1, 1);
    var S = 128, c = cv(S), x = c.getContext('2d');
    var g = x.createRadialGradient(S / 2, S / 2, 2, S / 2, S / 2, S / 2);
    g.addColorStop(0, 'rgba(226,218,200,.92)');
    g.addColorStop(.45, 'rgba(196,188,170,.5)');
    g.addColorStop(1, 'rgba(180,172,156,0)');
    x.fillStyle = g; x.fillRect(0, 0, S, S);
    fxDustTex = new THREE.CanvasTexture(c);
    if (THREE.SRGBColorSpace) fxDustTex.colorSpace = THREE.SRGBColorSpace;
  }
  var GRADE_COL = [0x9a6b3f, 0x8f8b80, 0x8c8f92, 0x9aa0a6];
  function burst(pos, g, power) {
    fxReady();
    shakeT = 0.3; shakeAmp = 0.16 * (power || 1);
    var p = power || 1;
    var gi = (g == null || g < 0) ? 1 : Math.min(3, g);
    // 1.39.0（#3749）：2G 内存机 / 老内核只留 3 块碎屑，震屏和塌方照旧，帧率优先
    var n = LITE.fx ? (9 + Math.round(Math.random() * 4)) : 3;
    for (var i = 0; i < n; i++) {
      var sz = (0.16 + Math.random() * 0.26) * p;
      var m = new THREE.Mesh(fxDebrisGeo, new THREE.MeshStandardMaterial({
        color: GRADE_COL[gi], roughness: .92, metalness: 0.02
      }));
      m.scale.set(sz * (0.7 + Math.random() * 0.9), sz * (0.5 + Math.random() * 0.7), sz * (0.7 + Math.random() * 0.8));
      m.position.set(pos.x + (Math.random() - .5) * .6, pos.y + (Math.random() - .5) * .8, pos.z + (Math.random() - .5) * .6);
      m.castShadow = true;
      fxGroup.add(m);
      var sp = 2.2 + Math.random() * 3.4;
      FX.push({
        o: m, t: 0, ttl: 1.1 + Math.random() * .7,
        v: new THREE.Vector3((Math.random() - .5) * sp, 1.6 + Math.random() * 3.2, (Math.random() - .5) * sp),
        w: new THREE.Vector3((Math.random() - .5) * 9, (Math.random() - .5) * 9, (Math.random() - .5) * 9),
        dust: false
      });
    }
    // 粉尘
    for (var j = 0; j < (LITE.fx ? 5 : 1); j++) {
      var sp2 = new THREE.Sprite(new THREE.SpriteMaterial({
        map: fxDustTex, transparent: true, opacity: .55, depthWrite: false, fog: true
      }));
      sp2.position.set(pos.x + (Math.random() - .5) * 1.1, pos.y + (Math.random() - .5) * .9, pos.z + (Math.random() - .5) * 1.1);
      var s0 = 0.7 + Math.random() * 0.7;
      sp2.scale.set(s0, s0, 1);
      fxGroup.add(sp2);
      FX.push({
        o: sp2, t: 0, ttl: 1.0 + Math.random() * .6,
        v: new THREE.Vector3((Math.random() - .5) * 1.2, .5 + Math.random() * .9, (Math.random() - .5) * 1.2),
        w: null, dust: true, grow: 2.2 + Math.random() * 1.6
      });
    }
    snd('break');
  }
  function updateFX(dt) {
    if (!FX.length) return;
    for (var i = FX.length - 1; i >= 0; i--) {
      var f = FX[i]; f.t += dt;
      var k = f.t / f.ttl;
      if (f.dust) {
        f.o.position.addScaledVector(f.v, dt);
        var s2 = f.o.scale.x + f.grow * dt;
        f.o.scale.set(s2, s2, 1);
        f.o.material.opacity = Math.max(0, 0.55 * (1 - k * k));
      } else {
        f.v.y -= 15 * dt;
        f.o.position.addScaledVector(f.v, dt);
        f.o.rotation.x += f.w.x * dt; f.o.rotation.y += f.w.y * dt; f.o.rotation.z += f.w.z * dt;
        if (f.o.position.y < 0.06) { f.o.position.y = 0.06; f.v.y *= -0.32; f.v.x *= .6; f.v.z *= .6; f.w.multiplyScalar(.6); }
        if (k > .72) f.o.scale.multiplyScalar(1 - Math.min(0.9, (k - .72) * 3.2 * dt * 6));
      }
      if (k >= 1) {
        fxGroup.remove(f.o);
        if (f.o.material) f.o.material.dispose();
        if (!f.dust) f.o.geometry = null;
        FX.splice(i, 1);
      }
    }
  }

  var _routeSig = '', _routeCache = '__none__';
  // 1.16.0：参考公开拆家计算器的三条口径——(1) 逐块选最省的炸药组合；(2) 允许搭梯/搭 twig 从顶上进（0 硫）；
  // (3) 能打到破口的炮塔要先清掉再算钱。两条开关都能关，关了就是「只能从地面炸墙进」。
  var routeOpts = { boost: true, turrets: true };

  /** 一块建筑最省的打法：按硫磺挑工具，返回 {w, shots, sulfur, sec} */
  function bestMix(piece) {
    var gi = (piece.g == null || piece.g < 0) ? 1 : Math.min(4, piece.g);
    var hp = piece.hpMax || piece.hp || (GRADES[gi] ? GRADES[gi].hp : 250);
    var best = null;
    for (var i = 0; i < BLAST.length; i++) {
      var k = BLAST[i], e = EXPL[k], d = e.dmg[gi];
      if (!d || d <= 0) continue;
      var shots = Math.ceil(hp / d);
      var sul = shots * e.sulfur;
      if (!best || sul < best.sulfur) best = { w: k, shots: shots, sulfur: sul, sec: shots * e.sec };
    }
    return best || { w: 'c4', shots: 1, sulfur: EXPL.c4.sulfur, sec: EXPL.c4.sec };
  }
  // 1.22.0（清单 #3183 / #3214）：这一发组合下去这块剩多少血
  function pieceAfterHp(b) {
    var gi = (b.piece.g == null || b.piece.g < 0) ? 1 : Math.min(4, b.piece.g);
    var hp = b.piece.hp != null ? b.piece.hp : (b.piece.hpMax || 0);
    var d = ((EXPL[b.w] || {}).dmg ? EXPL[b.w].dmg[gi] : 0) * (b.shots || 1);
    return Math.max(0, Math.round(hp - d));
  }
  // 1.22.0（清单 #3232）：这块在不在领地柜保护圈里（圈内才炸得到柜）
  function inTcCircle(p) {
    var tc = tcPiece();
    if (!tc || !p) return false;
    return Math.hypot((p.x - tc.x) * CELL, (p.z - tc.z) * CELL) <= TC_R + 0.01;
  }
  // 1.22.0（清单 #3182 / #3228）：只用一种炸药要几发、多少硫
  function ammoAlt(rt, k) {
    var n = 0, sul = 0, bad = false;
    (rt.seq || []).forEach(function (b) {
      var gi = (b.piece.g == null || b.piece.g < 0) ? 1 : Math.min(4, b.piece.g);
      var d = EXPL[k] ? EXPL[k].dmg[gi] : 0;
      if (!d) { bad = true; return; }
      var hp = b.piece.hp != null ? b.piece.hp : (b.piece.hpMax || 0);
      var sh = Math.ceil(hp / d);
      n += sh; sul += sh * EXPL[k].sulfur;
    });
    return { n: n, sulfur: sul, bad: bad };
  }
  function brkOfPiece(piece) {
    var m = bestMix(piece);
    return { key: piece.key, piece: piece, w: m.w, shots: m.shots, sulfur: m.sulfur, sec: m.sec };
  }
  function baseSignature() {
    var a = [routeOpts.boost ? 'B1' : 'B0', routeOpts.turrets ? 'T1' : 'T0'];
    for (var i = 0; i < state.pieces.length; i++) {
      var p = state.pieces[i];
      a.push(p.kind.charAt(0) + p.x + ',' + p.z + ',' + p.l + ',' + p.g + ',' + (p.d || 0));
    }
    return a.join(';');
  }
  // ---------------- 路线搜索（Worker + 二叉堆） ----------------
  // 纯图算法：输入节点数 n、扁平边表 e=[a,b,c,...]、起点集、目标点，输出最短代价与前驱。
  // 主线程直接调用同一份函数，WebView 支持 Worker 时丢到 Blob Worker 里跑，避免大基地算路线卡 UI。
  var ROUTE_DIJ = function (m) {
    var n = m.n, E = m.e, S = m.starts, G = m.goal;
    var cost = new Float64Array(n), prev = new Int32Array(n), i;
    for (i = 0; i < n; i++) { cost[i] = Infinity; prev[i] = -1; }
    var head = new Int32Array(n);
    for (i = 0; i < n; i++) head[i] = -1;
    var ec = (E.length / 3) | 0, to = new Int32Array(ec), nxt = new Int32Array(ec), w = new Float64Array(ec);
    for (i = 0; i < ec; i++) {
      var a = E[i * 3], b = E[i * 3 + 1];
      to[i] = b; w[i] = E[i * 3 + 2]; nxt[i] = head[a]; head[a] = i;
    }
    var heapI = [], heapC = [];
    function hpush(idx, c) {
      var k = heapI.length;
      heapI.push(idx); heapC.push(c);
      while (k > 0) {
        var p = (k - 1) >> 1;
        if (heapC[p] <= heapC[k]) break;
        var ti = heapI[p], tc = heapC[p];
        heapI[p] = heapI[k]; heapC[p] = heapC[k]; heapI[k] = ti; heapC[k] = tc;
        k = p;
      }
    }
    function hpop() {
      if (!heapI.length) return -1;
      var top = heapI[0], li = heapI.length - 1;
      heapI[0] = heapI[li]; heapC[0] = heapC[li];
      heapI.pop(); heapC.pop();
      var k = 0, len = heapI.length;
      for (;;) {
        var l = k * 2 + 1, r = l + 1, s = k;
        if (l < len && heapC[l] < heapC[s]) s = l;
        if (r < len && heapC[r] < heapC[s]) s = r;
        if (s === k) break;
        var ti = heapI[s], tc = heapC[s];
        heapI[s] = heapI[k]; heapC[s] = heapC[k]; heapI[k] = ti; heapC[k] = tc;
        k = s;
      }
      return top;
    }
    for (i = 0; i < S.length; i++) { var st = S[i]; if (cost[st] > 0) { cost[st] = 0; hpush(st, 0); } }
    var done = new Uint8Array(n), guard = 0;
    while (heapI.length && guard++ < n * 16) {
      var cur = hpop();
      if (cur < 0) break;
      if (done[cur]) continue;
      done[cur] = 1;
      if (cur === G) break;
      var base = cost[cur];
      for (var e2 = head[cur]; e2 >= 0; e2 = nxt[e2]) {
        var nb = to[e2];
        if (done[nb]) continue;
        var nc = base + w[e2];
        if (nc < cost[nb]) { cost[nb] = nc; prev[nb] = cur; hpush(nb, nc); }
      }
    }
    return { cost: Array.prototype.slice.call(cost), prev: Array.prototype.slice.call(prev) };
  };
  var ROUTE_DIJ_SRC = ROUTE_DIJ.toString();
  var routeWorker = null, routeJob = 0;
  (function bootRouteWorker() {
    try {
      if (typeof Worker === 'undefined' || typeof Blob === 'undefined' || typeof URL === 'undefined') return;
      var src = 'self.onmessage=function(ev){try{var f=(' + ROUTE_DIJ_SRC + ');var r=f(ev.data);self.postMessage(r);}catch(e){self.postMessage({err:String(e&&e.message||e)});}};';
      var url = URL.createObjectURL(new Blob([src], { type: 'application/javascript' }));
      routeWorker = new Worker(url);
      routeWorker.onmessage = function (ev) {
        var g = routeWorker._g, cb = routeWorker._cb, sig = routeWorker._sig;
        routeWorker._g = null; routeWorker._cb = null;
        if (!g || !cb) return;
        var d = ev.data;
        if (!d || d.err) { cb(null); return; }
        try {
          var rt = finishRoute(g, d);
          _routeSig = sig; _routeCache = rt;
          cb(rt);
        } catch (e) { cb(null); }
      };
      routeWorker.onerror = function () { routeWorker = null; };
    } catch (e) { routeWorker = null; }
  })();

  function packDij(g) { return { n: g.n, e: g.flat, starts: g.starts, goal: g.goal }; }

  function computeRoute() {
    var sig = baseSignature();
    if (sig === _routeSig && _routeCache !== '__none__') return _routeCache;
    var g = buildRouteGraph();
    if (!g) return null;
    var rt = finishRoute(g, ROUTE_DIJ(packDij(g)));
    _routeSig = sig; _routeCache = rt;
    return rt;
  }
  // 异步版：能开 Worker 就丢后台，大基地点「最省路线」不再卡一下
  function computeRouteAsync(cb) {
    var sig = baseSignature();
    if (sig === _routeSig && _routeCache !== '__none__') { cb(_routeCache); return; }
    var g = buildRouteGraph();
    if (!g) { cb(null); return; }
    var job = ++routeJob;
    if (routeWorker && g.n >= 500) {
      routeWorker._g = g; routeWorker._cb = function (rt) { if (job === routeJob) cb(rt); }; routeWorker._sig = sig;
      try { routeWorker.postMessage(packDij(g)); return; } catch (e) { routeWorker = null; }
    }
    var rt = finishRoute(g, ROUTE_DIJ(packDij(g)));
    _routeSig = sig; _routeCache = rt;
    cb(rt);
  }
  // 兜底入口：老调用点仍可同步拿结果
  // 把当前基地压成一张图（节点 + 边代价），搜索本身交给 ROUTE_DIJ
  function buildRouteGraph() {
    var bp = state.pieces.filter(function (p) { return !isDeploy(p.kind); });
    if (!bp.length) { toast('先搭点东西'); return null; }
    var minX = 1e9, maxX = -1e9, minZ = 1e9, maxZ = -1e9, maxL = 0;
    bp.forEach(function (p) {
      minX = Math.min(minX, p.x); maxX = Math.max(maxX, p.x);
      minZ = Math.min(minZ, p.z); maxZ = Math.max(maxZ, p.z);
      maxL = Math.max(maxL, p.l);
    });
    minX -= 2; maxX += 2; minZ -= 2; maxZ += 2;
    var L0 = 0, L1 = maxL + 1;
    var tc = state.pieces.filter(function (p) { return p.kind === 'tc'; })[0];
    var goal = tc ? { x: tc.x, z: tc.z, l: tc.l }
                  : { x: Math.round((minX + maxX) / 2), z: Math.round((minZ + maxZ) / 2), l: 0 };

    var nodes = [], map = {}, n = 0, x, z, l;
    function idAt(px, pz, pl) {
      var k = px + ',' + pz + ',' + pl;
      var v = map[k];
      if (v === undefined) { v = n++; map[k] = v; nodes.push({ x: px, z: pz, l: pl }); }
      return v;
    }
    for (x = minX; x <= maxX; x++) for (z = minZ; z <= maxZ; z++) for (l = L0; l <= L1; l++) idAt(x, z, l);
    var starts = [];
    // 起点只在地面（人是从外面走进来的）；「顶上进」开着才允许从任意高度的外圈塔上出发
    for (x = minX; x <= maxX; x++) for (z = minZ; z <= maxZ; z++) {
      if (!(x === minX || x === maxX || z === minZ || z === maxZ)) continue;
      starts.push(idAt(x, z, L0));
      if (routeOpts.boost) for (l = L0 + 1; l <= L1; l++) starts.push(idAt(x, z, l));
    }
    var goalI = idAt(goal.x, goal.z, goal.l);

    var flat = [], brkOf = {}, dirs = [[1, 0], [-1, 0], [0, 1], [0, -1]];
    function link(a, b, ei) {
      if (a === b || !ei) return;
      flat.push(a, b, ei.cost);
      if (ei.breaks && ei.breaks.length) brkOf[a + '>' + b] = ei.breaks;
    }
    for (var i = 0; i < nodes.length; i++) {
      var cur = nodes[i];
      for (var d = 0; d < 4; d++) {
        var nx = cur.x + dirs[d][0], nz = cur.z + dirs[d][1];
        if (nx < minX || nx > maxX || nz < minZ || nz > maxZ) continue;
        link(i, idAt(nx, nz, cur.l), edgeInfo(cur, { x: nx, z: nz, l: cur.l }));
      }
      (function (c, ci) {
        [-1, 1].forEach(function (dl) {
          var nl = c.l + dl;
          if (nl < L0 || nl > L1) return;
          var ladders = ['ld:' + c.x + ',' + c.z + ',' + c.l + ',0', 'ld:' + c.x + ',' + c.z + ',' + c.l + ',1',
            'ld:' + c.x + ',' + c.z + ',' + c.l + ',2', 'ld:' + c.x + ',' + c.z + ',' + c.l + ',3'];
          var hasPass = !!(at(cellKey(c.x, c.z, c.l, 'stairs')) || at(cellKey(c.x, c.z, c.l, 'ramp')) ||
            ladders.some(function (k) { return at(k); }));
          var hasSlab = !!(at(cellKey(c.x, c.z, nl, 'floor')) || at(cellKey(c.x, c.z, nl, 'roof')));
          // 往下永远能跳下去（破洞/露天的顶）；往上必须手里有梯子楼梯，或者「顶上进」开着
          if (nl > c.l && !hasPass && !hasSlab && !routeOpts.boost) return;
          link(ci, idAt(c.x, c.z, nl), edgeInfo(c, { x: c.x, z: c.z, l: nl }));
        });
      })(cur, i);
    }
    // 1.16.0：能搭梯/twig 塔从顶上进的时候，顶上是「不要钱的入口」——只加时间，不加硫磺
    if (routeOpts.boost) {
      for (x = minX; x <= maxX; x++) for (z = minZ; z <= maxZ; z++) {
        if (!(x === minX || x === maxX || z === minZ || z === maxZ)) continue;
        for (l = L0; l < L1; l++) link(idAt(x, z, l), idAt(x, z, l + 1), { cost: 2 });
      }
    }
    return { n: n, nodes: nodes, flat: flat, brkOf: brkOf, starts: starts, goal: goalI, goalInfo: goal };
  }

  // 相邻两格之间要付什么代价：门 → 墙/窗 → 楼板/屋顶，都没有就是通的
  function edgeInfo(a, b) {
    if (a.l !== b.l) {
      var up = b.l > a.l, lo = up ? a : b, hi = up ? b : a;
      var pass = !!(at(cellKey(lo.x, lo.z, lo.l, 'stairs')) || at(cellKey(lo.x, lo.z, lo.l, 'ramp')) ||
        at(cellKey(hi.x, hi.z, hi.l, 'stairs')) || at(cellKey(hi.x, hi.z, hi.l, 'ramp')));
      if (!pass) {
        for (var q = 0; q < 4; q++) {
          if (at('ld:' + lo.x + ',' + lo.z + ',' + lo.l + ',' + q) || at('ld:' + hi.x + ',' + hi.z + ',' + hi.l + ',' + q)) { pass = 1; break; }
        }
      }
      if (pass) return { cost: 1 };            // 楼梯/梯子走上去，只算时间
      var f = at(cellKey(hi.x, hi.z, hi.l, 'floor')) || at(cellKey(hi.x, hi.z, hi.l, 'roof')) ||
        at(cellKey(lo.x, lo.z, lo.l, 'platform'));
      if (!f) return { cost: 1 };              // 头顶是空的，直接翻上去
      var pb = brkOfPiece(f);
      return { cost: pb.sulfur + 1, breaks: [pb] };
    }
    var dx = b.x - a.x, dz = b.z - a.z, dA, dB;
    if (dx === 1) { dA = 1; dB = 3; } else if (dx === -1) { dA = 3; dB = 1; }
    else if (dz === 1) { dA = 2; dB = 0; } else { dA = 0; dB = 2; }
    var door = at(doorKey(a.x, a.z, a.l, dA)) || at(doorKey(b.x, b.z, b.l, dB));
    var wall = at(wallKey(a.x, a.z, a.l, dA)) || at(wallKey(b.x, b.z, b.l, dB));
    if (!door && !wall) return { cost: 1 };
    if (!door && wall.kind === 'doorway') return { cost: 1 };   // 门框是通的
    var blk = door || wall, bp = brkOfPiece(blk);
    return { cost: bp.sulfur + 1, breaks: [bp] };
  }

  // 把搜索结果还原成路线 / 破拆清单
  function finishRoute(g, res) {
    var prev = res.prev, cost = res.cost, nodes = g.nodes, goalI = g.goal;
    if (goalI < 0 || !isFinite(cost[goalI])) return { ok: false, reason: '没找到能进去的路线（可能四周没有落脚点）' };
    var chain = [], i = goalI, guard = 0;
    while (i >= 0 && guard++ < 200000) { chain.push(i); i = prev[i]; }
    chain.reverse();
    var cells = [], seq = [], seen = {};
    chain.forEach(function (idx, k) {
      var nd = nodes[idx];
      cells.push({ x: nd.x, z: nd.z, l: nd.l });
      if (k > 0) {
        var pb = g.brkOf[chain[k - 1] + '>' + idx];
        if (pb) pb.forEach(function (b) { if (!seen[b.key]) { seen[b.key] = 1; seq.push(b); } });
      }
    });
    // 1.16.0：能看见破口的炮塔必须先清掉，钱要算进总价（可以关）
    if (routeOpts.turrets && seq.length) {
      var ts = activeTurrets(), hit = {}, pre = [];
      seq.forEach(function (b) {
        var sp = breachSpot(b), bp = sp || { x: b.piece.x * CELL, z: b.piece.z * CELL, y: b.piece.l * H };
        ts.forEach(function (tp) {
          if (hit[tp.key]) return;
          var d = Math.hypot(bp.x - (tp.x + 0.5) * CELL, bp.z - (tp.z + 0.5) * CELL);
          if (d > 26) return;
          hit[tp.key] = 1;
          var m = bestMix(tp);
          pre.push({ key: 't' + tp.id, piece: tp, w: m.w, shots: m.shots, sulfur: m.sulfur, sec: m.sec, turret: true });
        });
      });
      if (pre.length) {
        pre.forEach(function (b) { b.order = 0; b.prep = true; });
        seq = pre.concat(seq);
      }
    }
    seq.forEach(function (b, k) { b.order = k + 1; });
    var breaks = seq.slice().sort(function (a, b) { return b.sulfur - a.sulfur; });
    var sulfurSum = 0, secSum = 0;
    breaks.forEach(function (b) { sulfurSum += b.sulfur; secSum += (b.sec || 0); });
    secSum += Math.max(0, cells.length - 1) * 3 + 25;    // 走位 + 集合准备
    return { ok: true, total: cost[goalI], sulfur: sulfurSum, sec: secSum, cells: cells, breaks: breaks, seq: seq, goal: g.goalInfo };
  }

  function fmtT(sec) {
    sec = Math.max(0, Math.round(sec));
    var m = Math.floor(sec / 60), s = sec % 60;
    return m ? (m + '分' + (s < 10 ? '0' : '') + s + '秒') : (s + '秒');
  }
  function routeExposure(cells) {
    var ts = activeTurrets();
    if (!ts.length || !cells) return 0;
    var hit = {}, n = 0;
    cells.forEach(function (c) {
      var cx = c.x * CELL + CELL / 2, cz = c.z * CELL + CELL / 2;
      ts.forEach(function (t, i) { if (!hit[i] && turretSees(t, cx, cz, c.l)) { hit[i] = 1; n++; } });
    });
    return n;
  }
  var lastRoute = null, seqBoxes = [], seqRows = [], seqIdx = -1, seqTimer = null, routeView = 'seq', squadGroup = null, arrowTex = null;

  function labelSprite(text, color, px) {
    var c = document.createElement('canvas'); c.width = 96; c.height = 96;
    var g = c.getContext('2d');
    g.beginPath(); g.arc(48, 48, 39, 0, Math.PI * 2);
    g.fillStyle = 'rgba(7,12,20,.9)'; g.fill();
    g.lineWidth = 6; g.strokeStyle = color; g.stroke();
    g.fillStyle = color; g.font = 'bold 46px -apple-system,"PingFang SC",sans-serif';
    g.textAlign = 'center'; g.textBaseline = 'middle'; g.fillText(text, 48, 53);
    var t = new THREE.CanvasTexture(c);
    if (THREE.SRGBColorSpace) t.colorSpace = THREE.SRGBColorSpace;
    var sp = new THREE.Sprite(new THREE.SpriteMaterial({ map: t, transparent: true, depthTest: false, depthWrite: false }));
    sp.scale.set(px || 0.82, px || 0.82, 1);
    sp.renderOrder = 9;
    return sp;
  }
  function clearSquad() {
    if (squadGroup) {
      scene.remove(squadGroup);
      squadGroup.traverse(function (o) { if (o.geometry) o.geometry.dispose(); });
      squadGroup = null;
    }
  }
  function roleMark(x, z, y, color, ch) {
    var g = new THREE.Group();
    var mat = new THREE.MeshStandardMaterial({ color: color, emissive: color, emissiveIntensity: 0.45, roughness: 0.42, metalness: 0.15 });
    var body = new THREE.Mesh(new THREE.CylinderGeometry(0.29, 0.33, 1.05, 14), mat);
    body.position.y = 0.53; g.add(body);
    var head = new THREE.Mesh(new THREE.SphereGeometry(0.23, 14, 10), mat);
    head.position.y = 1.2; g.add(head);
    var ring = new THREE.Mesh(new THREE.RingGeometry(0.42, 0.55, 26),
      new THREE.MeshBasicMaterial({ color: color, transparent: true, opacity: 0.5, side: THREE.DoubleSide }));
    ring.rotation.x = -Math.PI / 2; ring.position.y = 0.04; g.add(ring);
    var lab = labelSprite(ch, color, 0.78); lab.position.y = 1.92; g.add(lab);
    g.position.set(x, y, z);
    return g;
  }
  function breachSpot(b) {
    var p = b.piece, c = posOf(p), nx = 0, nz = 0;
    if (p.d === 0) nz = -1; else if (p.d === 1) nx = 1; else if (p.d === 2) nz = 1; else nx = -1;
    return { x: c.x + nx * 1.4, z: c.z + nz * 1.4, y: p.l * H + 0.02, piece: p };
  }
  function buildSquad(rt) {
    clearSquad(); squadGroup = new THREE.Group();
    var seq = rt.seq || [], spots = seq.map(breachSpot);
    if (spots.length) squadGroup.add(roleMark(spots[0].x, spots[0].z, spots[0].y, '#ff7364', '爆'));
    // 掩护手：进路上靠外侧、又不被炮塔看到的位置；都看得到就退到入口侧后方
    var ts2 = turrets(), guard = null, firstSeen = null;
    for (var i = 0; i < rt.cells.length; i++) {
      var c = rt.cells[i], cx = c.x * CELL + CELL / 2, cz = c.z * CELL + CELL / 2, seen = false;
      for (var j = 0; j < ts2.length; j++) if (turretSees(ts2[j], cx, cz, c.l)) { seen = true; break; }
      if (seen) { if (!firstSeen) firstSeen = { x: cx, z: cz, y: c.l * H + 0.02 }; continue; }
      if (i >= 1) { guard = { x: cx, z: cz, y: c.l * H + 0.02 }; break; }
    }
    if (!guard) {
      var e1 = rt.cells[Math.min(1, rt.cells.length - 1)];
      var bx = e1.x * CELL + CELL / 2, bz = e1.z * CELL + CELL / 2;
      guard = { x: bx - 1.5, z: bz - 1.5, y: e1.l * H + 0.02 };
    }
    squadGroup.add(roleMark(guard.x, guard.z, guard.y, '#7fd6ff', '掩'));
    if (firstSeen && Math.hypot(firstSeen.x - guard.x, firstSeen.z - guard.z) < 1.2)
      guard.x += 1.4;
    var gx = rt.goal.x * CELL + CELL / 2, gz = rt.goal.z * CELL + CELL / 2;
    squadGroup.add(roleMark(gx + 0.55, gz + 0.55, rt.goal.l * H + 0.02, '#f3cb84', '收'));
    var e0 = rt.cells[0];
    squadGroup.add(roleMark(e0.x * CELL + CELL / 2, e0.z * CELL + CELL / 2, e0.l * H + 0.02, '#b98bff', '守'));
    var pts = [];
    pts.push(new THREE.Vector3(e0.x * CELL + CELL / 2, e0.l * H + 1.9, e0.z * CELL + CELL / 2));
    spots.forEach(function (sp) { pts.push(new THREE.Vector3(sp.x, sp.y + 1.9, sp.z)); });
    pts.push(new THREE.Vector3(gx, rt.goal.l * H + 1.9, gz));
    var lm = new THREE.LineDashedMaterial({ color: 0xb98bff, transparent: true, opacity: 0.6, dashSize: 0.5, gapSize: 0.35 });
    var line = new THREE.Line(new THREE.BufferGeometry().setFromPoints(pts), lm);
    line.computeLineDistances(); line.renderOrder = 4;
    squadGroup.add(line);
    scene.add(squadGroup);
  }
  function seqStop() { if (seqTimer) { clearInterval(seqTimer); seqTimer = null; } }
  function seqPaint() {
    var cap = document.getElementById('seqCap');
    seqBoxes.forEach(function (b, i) {
      var on = (seqIdx < 0) || (i === seqIdx);
      if (b.material) {
        b.material.color.set(on && seqIdx >= 0 ? 0xffe0a0 : 0xff4d4d);
        b.material.opacity = on ? 0.95 : 0.35;
      }
    });
    seqRows.forEach(function (r, i) { if (r) r.classList.toggle('hit', i === seqIdx); });
    if (!cap) return;
    if (seqIdx < 0 || !lastRoute) { cap.classList.remove('on'); return; }
    var b = lastRoute.seq[seqIdx];
    if (!b) { cap.classList.remove('on'); return; }
    cap.classList.add('on');
    cap.innerHTML = '第 ' + (seqIdx + 1) + ' / ' + lastRoute.seq.length + ' 步 · ' + breachName(b) +
      ' · ' + EXPL[b.w].short + '×' + b.shots + ' · ' + (b.sec || 0) + ' 秒';
  }
  function seqPlay() {
    if (!lastRoute || !lastRoute.seq || !lastRoute.seq.length) return toast('这条路线不用炸墙');
    if (seqTimer) { seqStop(); seqIdx = -1; seqPaint(); toast('已暂停'); return; }
    seqIdx = 0; seqPaint();
    seqTimer = setInterval(function () {
      seqIdx++;
      if (seqIdx >= lastRoute.seq.length) { seqStop(); seqIdx = lastRoute.seq.length - 1; seqPaint(); return; }
      seqPaint();
    }, 1600);
    renderRouteCard();
  }
  function breachName(b) {
    if (DEPLOY_MAP[b.piece.kind]) return DEPLOY_MAP[b.piece.kind].n;
    if (b.piece.kind === 'door') return '门（250）';
    if (b.piece.kind === 'doorway') return '门框';
    var gn = GRADES[b.piece.g] ? GRADES[b.piece.g].name : '';
    return gn + (b.piece.kind === 'wall' ? '墙' : b.piece.kind === 'window' ? '窗' :
      b.piece.kind === 'floor' ? '楼板' : b.piece.kind === 'roof' ? '屋顶' :
      b.piece.kind === 'stairs' ? '楼梯' : b.piece.kind);
  }
  function focusBreach(i) {
    if (!lastRoute || !lastRoute.seq[i]) return;
    var sp = breachSpot(lastRoute.seq[i]);
    cam.tx = sp.x; cam.tz = sp.z; cam.ty = sp.y + 1.2;
    cam.dist = Math.max(13, Math.min(20, cam.dist * 0.5));
    updateCamera();
    seqIdx = i; seqPaint();
  }
  function optToggle(k) {
    routeOpts[k] = !routeOpts[k];
    _routeSig = ''; _routeCache = '__none__';
    routeOn();
  }
  // 1.22.0（清单 #3237 / #3222）：路线一键复制成文字，方便发群里
  function routeText(rt) {
    if (!rt || !rt.ok) return '';
    var L = [];
    L.push('【最省炸家路线 · house3d】');
    L.push('总硫磺 ' + rt.sulfur.toLocaleString() + ' · 炸 ' + rt.seq.length + ' 块 · 单人约 ' + fmtT(rt.sec));
    var byTool = {};
    rt.seq.forEach(function (b) { byTool[b.w] = (byTool[b.w] || 0) + b.shots; });
    var ammo = Object.keys(byTool).map(function (k) { return EXPL[k].name + '×' + byTool[k]; }).join('，');
    if (ammo) L.push('带：' + ammo);
    var c4 = ammoAlt(rt, 'c4'), rk = ammoAlt(rt, 'rocket');
    L.push('只带 C4：' + c4.n + ' 发（' + c4.sulfur.toLocaleString() + ' 硫）／只带火箭：' + rk.n + ' 发（' + rk.sulfur.toLocaleString() + ' 硫）');
    var tc = tcPiece(), inN = tc ? rt.seq.filter(function (b) { return inTcCircle(b.piece); }).length : 0;
    if (tc) L.push('领地柜在 ' + tc.x + ',' + tc.z + ' · 圈内破口 ' + inN + '/' + rt.seq.length);
    rt.seq.forEach(function (b, i) {
      var sp = breachSpot(b);
      L.push((i + 1) + (b.prep ? '（先）' : '') + ' ' + breachName(b) + ' ' + EXPL[b.w].short + '×' + b.shots +
        ' · ' + b.sulfur.toLocaleString() + ' 硫 · 破口 ' + sp.x.toFixed(1) + ',' + sp.z.toFixed(1) + ' · L' + (b.piece.l + 1) +
        ' · 打完剩 ' + pieceAfterHp(b) + ' 血' + (inTcCircle(b.piece) ? ' · 圈内' : ''));
    });
    var loot = totalLoot();
    L.push('箱子战利品约 ' + loot.toLocaleString() + ' 硫当量 · ' +
      (rt.sulfur ? '回本 ' + Math.round(loot * 100 / rt.sulfur) + '%' : '不用炸，走进去就有'));
    return L.join('\n');
  }
  function routeCopy() {
    var t = routeText(lastRoute);
    if (!t) return toast('先算一条路线再复制');
    var done = function () { toast('路线已复制，直接发群'); };
    var fail = function () {
      var ta = document.createElement('textarea');
      ta.value = t; ta.style.position = 'fixed'; ta.style.opacity = '0';
      document.body.appendChild(ta); ta.select();
      try { document.execCommand('copy'); done(); } catch (e) { toast('复制失败，长按路线卡自己抄一下'); }
      document.body.removeChild(ta);
    };
    if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(t).then(done, fail);
    else fail();
  }
  function squadOn() {
    if (!lastRoute) return;
    routeView = 'squad'; buildSquad(lastRoute); renderRouteCard();
  }
  function squadOff() {
    routeView = 'seq'; clearSquad(); renderRouteCard();
  }
  function renderRouteCard() {
    var rt = lastRoute, card = document.getElementById('routeCard');
    if (!rt || !card) return;
    var html = '<span class="x" onclick="window.__h3d.routeOff()">✕</span>';
    if (routeView === 'squad') {
      html += '<h4>小队分工</h4><button class="back" onclick="window.__h3d.squadOff()">← 回路线</button>';
      html += squadHtml(rt);
      card.innerHTML = html; card.classList.add('on'); return;
    }
    html += '<h4>最省炸家路线</h4>';
    html += '<div class="seg2" style="margin-bottom:4px">' +
      '<button class="' + (routeOpts.boost ? 'on' : '') + '" onclick="window.__h3d.opt(\'boost\')">' +
      (routeOpts.boost ? '✓ ' : '') + '顶上进</button>' +
      '<button class="' + (routeOpts.turrets ? 'on' : '') + '" onclick="window.__h3d.opt(\'turrets\')">' +
      (routeOpts.turrets ? '✓ ' : '') + '先清炮塔</button></div>';
    html += '<div class="seg2">' +
      '<button class="' + (raidMode === 'cheap' ? 'on' : '') + '" onclick="window.__h3d.raidMode(\'cheap\')">省钱</button>' +
      '<button class="' + (raidMode === 'fast' ? 'on' : '') + '" onclick="window.__h3d.raidMode(\'fast\')">省时</button></div>';
    // 1.23.0（清单 #3636）：施工清单 ⇄ 最省路线互跳，按钮放顶部，滚动也看得见
    html += '<div class="row2" style="margin:2px 0 6px"><button class="sb" onclick="window.__h3d.buildPlan()">看这栋的施工清单</button></div>';
    if (!rt.ok) {
      html += '<div class="sum">' + rt.reason + '</div>';
    } else if (!rt.seq.length) {
      html += '<div class="sum">总硫磺 <b>0</b> · 不用炸<br><span style="color:#8fa0b8">从外面直接走进去就行（门/门框是通的）</span></div>';
    } else {
      var shots = 0;
      rt.seq.forEach(function (b) { shots += b.shots; });
      html += '<div class="sum">总硫磺 <b>' + rt.sulfur.toLocaleString() + '</b><br>' +
        '炸 ' + rt.seq.length + ' 块 · 共 ' + shots + ' 发</div>';
      var preN = rt.seq.filter(function (b) { return b.prep; }).length;
      if (preN) html += '<div class="sum" style="color:#ffb3a9">先清 <b>' + preN + '</b> 座炮塔（已在总价里）</div>';
      var t1 = rt.sec;
      var byTool = {};
      rt.seq.forEach(function (b) { byTool[b.w] = (byTool[b.w] || 0) + b.shots; });   // 炮塔的弹药也要带
      var ammoTxt = Object.keys(byTool).map(function (k) {
        return EXPL[k].short + '×' + byTool[k] + (k === 'ammo' ? ' 发' : '');
      }).join(' · ');
      if (ammoTxt) html += '<div class="sum dim">带：' + ammoTxt + '</div>';
      // 1.22.0（清单 #3182 / #3228）：单一弹药的两套答案
      var c4o = ammoAlt(rt, 'c4'), rko = ammoAlt(rt, 'rocket');
      html += '<div class="sum dim">只带 C4：<b style="font-size:12px">' + c4o.n + '</b> 发 · ' +
        c4o.sulfur.toLocaleString() + ' 硫</div>';
      html += '<div class="sum dim">只带火箭：<b style="font-size:12px">' + rko.n + '</b> 发 · ' +
        rko.sulfur.toLocaleString() + ' 硫</div>';
      // 1.22.0（清单 #3232）：圈内外统计
      var _tc = tcPiece();
      if (_tc) {
        var inN = rt.seq.filter(function (b) { return inTcCircle(b.piece); }).length;
        html += '<div class="sum dim">柜在 ' + _tc.x + ',' + _tc.z + ' · 破口在保护圈内 <b style="font-size:12px">' +
          inN + '/' + rt.seq.length + '</b>' + (inN < rt.seq.length ? '（圈外的只是开路）' : '') + '</div>';
      }
      html += '<div class="sum dim">含准备走位 · 单人 <b style="color:#e8c46a">' + fmtT(t1) + '</b> · 2 人 ' + fmtT(t1 / 2) +
        ' · 4 人 ' + fmtT(t1 / 4) + '</div><ol>';
      rt.seq.forEach(function (b, i) {
        var _sp = breachSpot(b), _left = pieceAfterHp(b);
        html += '<li class="' + (b.prep ? 'prep' : '') + '" onclick="window.__h3d.focusBreach(' + i + ')">' +
          (b.prep ? '<i>先</i>' : '') + '<b>' + breachName(b) + '</b> ' + EXPL[b.w].short + '×' + b.shots +
          ' · ' + b.sulfur.toLocaleString() + ' 硫 · ' + fmtT(b.sec || 0) +
          '<span style="display:block;font-size:9px;color:#8fa0b8;margin-top:1px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis">破口 ' +
          _sp.x.toFixed(1) + ',' + _sp.z.toFixed(1) + ' · L' + (b.piece.l + 1) + ' · 打完剩 ' + _left + '/' + (b.piece.hpMax || 0) +
          (inTcCircle(b.piece) ? ' · 柜圈内' : '') + '</span></li>';
      });
      html += '</ol><div class="cap' + (seqIdx >= 0 ? ' on' : '') + '" id="seqCap"></div>';
      html += '<div class="row2"><button class="g" onclick="window.__h3d.simStart()">▶ 实战推演</button></div>';
      html += '<div class="row2"><button class="' + (seqTimer ? 'g' : '') + '" onclick="window.__h3d.seqPlay()">' +
        (seqTimer ? '❙❙ 暂停' : '▶ 顺序演示') + '</button>' +
        '<button onclick="window.__h3d.squadOn()">小队分工</button></div>';
    }
    var exN = rt.ok ? routeExposure(rt.cells) : 0;
    if (exN) html += '<div class="sum" style="color:#ff8d84;margin-top:4px">⚠ 这条进路会穿过 ' + exN + ' 座炮塔的射界</div>';
    if (rt.ok) {
      var loot = totalLoot(), cost = rt.sulfur || 0;
      var pct = cost ? Math.round(loot * 100 / cost) : 0;
      var boxN = state.pieces.filter(function (q) { return q.kind === 'box'; }).length;
      html += '<div class="sum dim" style="margin-top:3px">箱子 ' + boxN + ' 个 · 战利品约 ' + loot.toLocaleString() + ' 硫当量 · ' +
        (cost ? '回本 <b style="color:' + (pct >= 100 ? '#7ee0a8' : '#ff9e93') + '">' + pct + '%</b>'
              : '<b style="color:#7ee0a8">不用炸，走进去就有</b>') + '</div>';
      if (rt.ok && rt.seq.length) {
        html += '<div class="row2" style="margin-top:6px">' +
          '<button onclick="window.__h3d.budget(500)">预算 500</button>' +
          '<button onclick="window.__h3d.budget(2000)">2000</button>' +
          '<button onclick="window.__h3d.budget(5000)">5000</button></div>';
        html += '<div class="cap" id="budCap" style="margin-top:6px"></div>';
      }
      // 1.22.0（清单 #3219）：地形/炮塔多时给一句偏差说明，别让人以为是精确值
      if (rt.cells.length > 40 || turrets().length >= 2)
        html += '<div class="sum dim" style="color:#9aa8bd">地形/炮塔较多，这条是按最短代价估的，实际可能偏差约 ±10%</div>';
      if (rt.seq.length) html += '<div class="row2"><button onclick="window.__h3d.routeCopy()">复制路线文字</button></div>';
      html += '<div class="row2"><button onclick="window.__h3d.score()">给基地打分</button>' +
        '<button onclick="window.__h3d.defense()">验防</button></div>';
    }
    card.innerHTML = html;
    card.classList.add('on');
    var rb = document.getElementById('btnRoute');
    if (rb) rb.classList.add('on');
    seqRows = Array.prototype.slice.call(card.querySelectorAll('ol li'));
    seqPaint();
  }
  function squadHtml(rt) {
    var seq = rt.seq || [], shots = 0, sulfur = 0, bsec = 0;
    seq.forEach(function (b) { shots += b.shots; sulfur += b.sulfur; bsec += (b.sec || 0); });
    var walk = Math.max(0, rt.cells.length - 1) * 3;
    var exN = routeExposure(rt.cells), tN = turrets().length;
    var h = '<ol class="sq">';
    if (seq.length) h += '<li><i style="--c:#ff7364">爆</i><div><b>破墙手 · 第一破口外侧</b><span>' +
      seq.length + ' 处破口 · ' + shots + ' 发 · ' + sulfur.toLocaleString() + ' 硫 · 约 ' + fmtT(6 + bsec) +
      ' 炸完</span></div></li>';
    h += '<li><i style="--c:#7fd6ff">掩</i><div><b>掩护手 · 进路上第一个掩体</b><span>' +
      (tN ? ('压住射界内的 ' + exN + '/' + tN + ' 座炮塔，破墙那几秒替队友挡枪') : '场上没炮塔，盯窗外和背后') +
      '</span></div></li>';
    h += '<li><i style="--c:#f3cb84">收</i><div><b>收箱手 · 领地柜旁</b><span>破开就贴上去先搬贵的，被反打先撤，约 ' +
      fmtT(walk + 6) + ' 到位</span></div></li>';
    h += '<li><i style="--c:#b98bff">守</i><div><b>断后 · 入口外圈</b><span>守退路和炸开的洞，防对面复活抄后路，全程 ' +
      fmtT(rt.sec) + '</span></div></li></ol>';
    h += '<div class="sum dim">单人就把这四件事按顺序自己做，时间按 ' + fmtT(rt.sec) + ' 算；4 人分工后按最慢一环走，' +
      '实际约 ' + fmtT(Math.max(6 + bsec, walk + 6)) + ' 能进柜。</div>';
    if (exN) h += '<div class="sum" style="color:#ff8d84">⚠ 进路穿过 ' + exN + ' 座炮塔射界，掩护手先解决或被它打</div>';
    return h;
  }

  function drawRoute(rt) {
    clearRouteVisual();
    routeGroup = new THREE.Group();
    var dotGeo = new THREE.BoxGeometry(0.34, 0.05, 0.34);
    var dotMat = new THREE.MeshBasicMaterial({ color: 0xffd68a, transparent: true, opacity: 0.5 });
    var pts = [];
    rt.cells.forEach(function (c) {
      var y = floorTopAt(c.x, c.z, c.l) + 0.09;
      var m = new THREE.Mesh(dotGeo, dotMat);
      m.position.set(c.x * CELL + CELL / 2, y, c.z * CELL + CELL / 2);
      routeGroup.add(m);
      pts.push(new THREE.Vector3(c.x * CELL + CELL / 2, y + 0.35, c.z * CELL + CELL / 2));
    });
    if (pts.length > 1) {
      // 地面流光箭头带：比一条细线更像"作战路线"
      var verts = [], uvs = [], idx = [], dist = 0;
      for (var i = 0; i < pts.length - 1; i++) {
        var a = pts[i], b2 = pts[i + 1];
        var dx = b2.x - a.x, dz = b2.z - a.z, len = Math.hypot(dx, dz) || 0.001;
        var nx = -dz / len * 0.32, nz = dx / len * 0.32;
        var y0 = a.y - 0.35 + 0.02, y1 = b2.y - 0.35 + 0.02;
        var vi = verts.length / 3;
        verts.push(a.x + nx, y0, a.z + nz, a.x - nx, y0, a.z - nz,
                   b2.x + nx, y1, b2.z + nz, b2.x - nx, y1, b2.z - nz);
        var v0 = dist / 1.5, v1 = (dist + len) / 1.5;
        uvs.push(0, v0, 1, v0, 0, v1, 1, v1);
        idx.push(vi, vi + 1, vi + 2, vi + 1, vi + 3, vi + 2);
        dist += len;
      }
      var rg = new THREE.BufferGeometry();
      rg.setAttribute('position', new THREE.Float32BufferAttribute(verts, 3));
      rg.setAttribute('uv', new THREE.Float32BufferAttribute(uvs, 2));
      rg.setIndex(idx);
      if (!arrowTex) {
        var ac = cv(64), ax = ac.getContext('2d');
        ax.clearRect(0, 0, 64, 64);
        ax.strokeStyle = 'rgba(255,214,138,0.95)'; ax.lineWidth = 13; ax.lineCap = 'round'; ax.lineJoin = 'round';
        ax.beginPath(); ax.moveTo(16, 44); ax.lineTo(42, 22); ax.lineTo(16, 0); ax.stroke();
        ax.globalCompositeOperation = 'destination-out';
        ax.fillRect(0, 52, 64, 12);
        arrowTex = new THREE.CanvasTexture(ac);
        arrowTex.wrapS = arrowTex.wrapT = THREE.RepeatWrapping;
        if (THREE.SRGBColorSpace) arrowTex.colorSpace = THREE.SRGBColorSpace;
      }
      var rm = new THREE.MeshBasicMaterial({
        map: arrowTex, color: 0xffcf7a, transparent: true, opacity: 1, depthWrite: false,
        blending: THREE.AdditiveBlending, side: THREE.DoubleSide,
        polygonOffset: true, polygonOffsetFactor: -2
      });
      var rib = new THREE.Mesh(rg, rm);
      rib.renderOrder = 5;
      routeGroup.add(rib);
    }
    seqBoxes = [];
    (rt.seq || []).forEach(function (b, i) {
      if (!b.piece || !b.piece.mesh) return;
      var bb = new THREE.BoxHelper(b.piece.mesh, 0xff4d4d);
      bb.material.depthTest = false;
      bb.material.transparent = true;
      bb.material.opacity = 0.9;
      bb.renderOrder = 6;
      bb.userData.ord = i;
      seqBoxes[i] = bb;
      routeGroup.add(bb);
      var c = posOf(b.piece);
      var sp = labelSprite(String(i + 1), '#ffd08a', 0.9);
      sp.position.set(c.x, b.piece.l * H + H + 0.42, c.z);
      routeGroup.add(sp);
    });
    var gx = rt.goal.x * CELL + CELL / 2, gz = rt.goal.z * CELL + CELL / 2;
    var base = floorTopAt(rt.goal.x, rt.goal.z, rt.goal.l);
    var pole = new THREE.Mesh(new THREE.CylinderGeometry(0.05, 0.05, 2.2, 8),
      new THREE.MeshBasicMaterial({ color: 0xb06bff, transparent: true, opacity: 0.55 }));
    pole.position.set(gx, base + 1.1, gz);
    routeGroup.add(pole);
    var knob = new THREE.Mesh(new THREE.SphereGeometry(0.16, 10, 8),
      new THREE.MeshBasicMaterial({ color: 0xb06bff, transparent: true, opacity: 0.85 }));
    knob.position.set(gx, base + 2.25, gz);
    routeGroup.add(knob);
    var ring = new THREE.Mesh(new THREE.RingGeometry(0.5, 0.62, 24),
      new THREE.MeshBasicMaterial({ color: 0xb06bff, transparent: true, opacity: 0.5, side: THREE.DoubleSide }));
    ring.rotation.x = -Math.PI / 2;
    ring.position.set(gx, base + 0.03, gz);
    routeGroup.add(ring);
    scene.add(routeGroup);
    lastRoute = rt; routeView = 'seq'; seqIdx = -1;
    renderRouteCard();
  }
  // ---------------- 炮塔火力覆盖 ----------------
  var TURRET_RANGE = 30;
  var fireGroup = null;
  function turrets() { return state.pieces.filter(function (p) { return p.kind === 'turret'; }); }
  function activeTurrets() {
    return turrets().filter(function (p) {
      var pw = p.power == null ? 100 : p.power, sh = p.shots == null ? 30 : p.shots;
      return pw > 0 && sh > 0;
    });
  }
  function wallBlock(x0, z0, x1, z1, lv) {
    var dx = x1 - x0, dz = z1 - z0, len = Math.hypot(dx, dz);
    var steps = Math.max(2, Math.ceil(len / 0.4));
    for (var s = 1; s < steps; s++) {
      var t = s / steps, x = x0 + dx * t, z = z0 + dz * t;
      for (var i = 0; i < state.pieces.length; i++) {
        var p = state.pieces[i];
        if (p._simHole) continue;
        if (p.l !== lv) continue;
        if (p.kind !== 'wall' && p.kind !== 'window' && p.kind !== 'door') continue;
        var rc = wallRect(p);
        if (x > rc.x0 - 0.12 && x < rc.x1 + 0.12 && z > rc.z0 - 0.12 && z < rc.z1 + 0.12) return true;
      }
    }
    return false;
  }
  function floorCrossBlock(x0, y0, z0, x1, y1, z1) {
    if (Math.abs(y1 - y0) < 0.02) return false;
    var lo = Math.min(y0, y1), hi = Math.max(y0, y1);
    for (var lv = Math.floor(lo / H); lv <= Math.ceil(hi / H); lv++) {
      var yp = lv * H + 0.2;
      if (yp < lo + 0.05 || yp > hi - 0.05) continue;
      var t = (yp - y0) / (y1 - y0);
      if (t <= 0.02 || t >= 0.98) continue;
      var X = x0 + (x1 - x0) * t, Z = z0 + (z1 - z0) * t;
      var gx = Math.floor(X / CELL), gz = Math.floor(Z / CELL);
      var fp = floorAt(gx, gz, lv);
      if (fp && !fp._simHole) return true;
    }
    return false;
  }
  function blockedSeg3(x0, y0, z0, x1, y1, z1) {
    if (floorCrossBlock(x0, y0, z0, x1, y1, z1)) return true;
    var len = Math.hypot(x1 - x0, y1 - y0, z1 - z0);
    var steps = Math.max(3, Math.ceil(len / 0.45));
    var levels = {};
    for (var i = 0; i < state.pieces.length; i++) {
      var p = state.pieces[i];
      if (p._simHole) continue;
      if (p.kind !== 'wall' && p.kind !== 'window' && p.kind !== 'door') continue;
      (levels[p.l] || (levels[p.l] = [])).push(p);
    }
    for (var s = 1; s < steps; s++) {
      var t = s / steps;
      var X = x0 + (x1 - x0) * t, Y = y0 + (y1 - y0) * t, Z = z0 + (z1 - z0) * t;
      var lv = Math.floor(Y / H), ly = Y - lv * H;
      var arr = levels[lv];
      if (arr) {
        for (var j = 0; j < arr.length; j++) {
          var rc = wallRect(arr[j]);
          if (X > rc.x0 - 0.12 && X < rc.x1 + 0.12 && Z > rc.z0 - 0.12 && Z < rc.z1 + 0.12) return true;
        }
      }
    }
    return false;
  }
  function turretSees(t, x, z, l) {
    var cx = t.x * CELL + CELL / 2, cz = t.z * CELL + CELL / 2;
    var y0 = t.l * H + 1.2, y1 = l * H + 1.2;
    if (Math.hypot(x - cx, z - cz, y1 - y0) > TURRET_RANGE) return false;
    return !blockedSeg3(cx, y0, cz, x, y1, z);
  }
  function coverAt(x, z, l) {
    var hits = [];
    activeTurrets().forEach(function (t) { if (turretSees(t, x, z, l)) hits.push(t); });
    return hits;
  }
  function clearFire() {
    if (fireGroup) {
      scene.remove(fireGroup);
      fireGroup.traverse(function (o) { if (o.geometry) o.geometry.dispose(); });
      fireGroup = null;
    }
    var btn = document.getElementById('btnFire');
    if (btn) btn.classList.remove('on');
  }
  function fireOn() {
    var all = turrets();
    if (!all.length) { toast('先到「部署」放一座炮塔'); return; }
    var ts = activeTurrets();
    if (!ts.length) return toast('炮塔都没电/没弹了，先满电复位');
    clearRouteVisual();
    clearFire();
    fireGroup = new THREE.Group();
    ts.forEach(function (t) {
      var cx = t.x * CELL + CELL / 2, cz = t.z * CELL + CELL / 2, y = t.l * H + 0.05;
      var disc = new THREE.Mesh(new THREE.CircleGeometry(TURRET_RANGE, 64),
        new THREE.MeshBasicMaterial({ color: 0xff6a55, transparent: true, opacity: 0.018, side: THREE.DoubleSide, depthWrite: false }));
      disc.rotation.x = -Math.PI / 2; disc.position.set(cx, y, cz);
      fireGroup.add(disc);
      var ring = new THREE.Mesh(new THREE.RingGeometry(TURRET_RANGE - 0.28, TURRET_RANGE, 72),
        new THREE.MeshBasicMaterial({ color: 0xff8a70, transparent: true, opacity: 0.32, side: THREE.DoubleSide, depthWrite: false }));
      ring.rotation.x = -Math.PI / 2; ring.position.set(cx, y + 0.01, cz);
      fireGroup.add(ring);
      var no = ts.indexOf(t) + 1;
      var sp = labelSprite(String(no), '#ff9c86', 0.8);
      sp.position.set(cx, t.l * H + 1.85, cz);
      fireGroup.add(sp);
    });
    scene.add(fireGroup);

    var tc = state.pieces.filter(function (p) { return p.kind === 'tc'; })[0];
    var card = document.getElementById('routeCard');
    var html = '<span class="x" onclick="window.__h3d.fireOff()">✕</span><h4>炮塔火力覆盖</h4>';
    html += '<div class="sum">' + ts.length + ' 座 · 射程 <b>' + TURRET_RANGE + 'm</b>（墙和楼板会挡，可跨层）</div>';
    var rt = computeRoute();
    if (rt && rt.ok && rt.cells && rt.cells.length) {
      var expo = 0;
      rt.cells.forEach(function (c) {
        var cx = c.x * CELL + CELL / 2, cz = c.z * CELL + CELL / 2;
        for (var i = 0; i < ts.length; i++) if (turretSees(ts[i], cx, cz, c.l)) { expo++; break; }
      });
      html += expo
        ? '<div class="sum" style="color:#ff8d84">抄家进路 <b>' + expo + '/' + rt.cells.length + '</b> 步在射界内（' +
          Math.round(expo * 100 / rt.cells.length) + '%）</div>'
        : '<div class="sum" style="color:#7ee0a8">抄家进路完全在死角里（0/' + rt.cells.length + ' 步暴露）</div>';
    }
    if (tc) {
      var gx = tc.x * CELL + CELL / 2, gz = tc.z * CELL + CELL / 2, cov = coverAt(gx, gz, tc.l);
      html += cov.length
        ? '<div class="sum">领地柜同层被 <b>' + cov.length + '</b> 座炮塔看到</div>'
        : '<div class="sum" style="color:#8fa0b8">领地柜被墙或楼板挡住，不在射界内</div>';
    } else {
      html += '<div class="sum" style="color:#8fa0b8">还没放领地柜</div>';
    }
    html += '<ol>';
    ts.forEach(function (t, i) {
      var pw = t.power == null ? 100 : t.power, sh = t.shots == null ? 30 : t.shots;
      html += '<li>炮塔 #' + (i + 1) + ' @' + t.x + ',' + t.z + ' · ' + (t.l + 1) + 'F · 电 ' + pw + '% · 弹 ' + sh + '</li>';
    });
    html += '</ol>';
    html += '<div class="row2"><button onclick="window.__h3d.powerCut()">断电测试</button>' +
      '<button onclick="window.__h3d.powerFull()">满电复位</button></div>';
    html += '<div class="sum dim" style="margin-top:4px">断电/空弹药 = 这座炮塔不参与射界与暴露计算</div>';
    card.innerHTML = html;
    card.classList.add('on');
    document.getElementById('btnFire').classList.add('on');
    toast(ts.length + ' 座炮塔射界已画出');
  }
  function setRaidMode(m) {
    raidMode = m === 'fast' ? 'fast' : 'cheap';
    clearRouteVisual();
    var rt = computeRoute();
    if (rt) drawRoute(rt);
    toast(raidMode === 'fast' ? '按“省时间”算：优先用 C4' : '按“省硫磺”算：能用布袋就不用 C4');
  }
  function fireOff() {
    clearFire();
    var card = document.getElementById('routeCard');
    if (card) card.classList.remove('on');
  }


  // ================================================================
  //  实战推演：4 人小队沿最省路线走一遍，炮塔真开火，柜子真搬空
  // ================================================================
  var SIM = {
    on: false, done: false, t: 0, speed: 2, paused: false, follow: true,
    actors: [], pts: [], cum: [], total: 0, phase: '接近', bi: 0, wait: 0,
    holes: [], loot: 0, sulfur: 0, boxes: 0, raf: 0, last: 0, tick: 0,
    fx: [], c4: null, events: []
  };
  var simGroup = null;

  function simPathFromCells(cells) {
    var pts = [], cum = [0];
    cells.forEach(function (c) {
      pts.push(new THREE.Vector3(c.x * CELL + CELL / 2, floorTopAt(c.x, c.z, c.l) + 0.04, c.z * CELL + CELL / 2));
    });
    for (var i = 1; i < pts.length; i++) cum.push(cum[i - 1] + pts[i].distanceTo(pts[i - 1]));
    return { pts: pts, cum: cum, total: cum.length ? cum[cum.length - 1] : 0 };
  }
  function simPointAt(s) {
    var pts = SIM.pts, cum = SIM.cum;
    if (!pts.length) return new THREE.Vector3();
    if (s <= 0) return pts[0].clone();
    if (s >= SIM.total) return pts[pts.length - 1].clone();
    for (var i = 1; i < pts.length; i++) {
      if (s <= cum[i]) {
        var t = (s - cum[i - 1]) / Math.max(0.001, cum[i] - cum[i - 1]);
        return pts[i - 1].clone().lerp(pts[i], t);
      }
    }
    return pts[pts.length - 1].clone();
  }
  function simDirAt(s) {
    var a = simPointAt(Math.max(0, s - 0.45)), b = simPointAt(Math.min(SIM.total, s + 0.45));
    var d = b.sub(a); d.y = 0;
    if (d.lengthSq() < 0.0001) return new THREE.Vector3(0, 0, 1);
    return d.normalize();
  }

  // 小人：躯干 + 头 + 枪，颜色区分分工
  function simBody(color) {
    var g = new THREE.Group();
    var body = new THREE.Mesh(new THREE.CylinderGeometry(0.26, 0.3, 1.06, 10),
      new THREE.MeshStandardMaterial({ color: color, roughness: .72, metalness: .12 }));
    body.position.y = 0.86; body.castShadow = true;
    var head = new THREE.Mesh(new THREE.SphereGeometry(0.2, 12, 10),
      new THREE.MeshStandardMaterial({ color: 0xe8d6bd, roughness: .8 }));
    head.position.y = 1.6; head.castShadow = true;
    var helm = new THREE.Mesh(new THREE.SphereGeometry(0.225, 12, 8, 0, Math.PI * 2, 0, Math.PI * 0.58),
      new THREE.MeshStandardMaterial({ color: 0x2b323c, roughness: .55, metalness: .5 }));
    helm.position.y = 1.63;
    var gun = new THREE.Mesh(new THREE.BoxGeometry(0.09, 0.09, 0.78),
      new THREE.MeshStandardMaterial({ color: 0x22272e, roughness: .5, metalness: .6 }));
    gun.position.set(0.26, 1.06, 0.36);
    var lm = new THREE.MeshStandardMaterial({ color: 0x2e3540, roughness: .8 });
    var l1 = new THREE.Mesh(new THREE.BoxGeometry(0.15, 0.62, 0.17), lm);
    l1.position.set(-0.11, 0.31, 0);
    var l2 = l1.clone(); l2.position.x = 0.11;
    var pack = new THREE.Mesh(new THREE.BoxGeometry(0.34, 0.42, 0.2), lm);
    pack.position.set(0, 1.02, -0.24);
    l1.castShadow = l2.castShadow = true;
    g.add(body); g.add(head); g.add(helm); g.add(gun); g.add(l1); g.add(l2); g.add(pack);
    return g;
  }

  function simStart() {
    if (SIM.on) return;
    var rt = lastRoute;
    if (!rt || !rt.ok) {
      rt = computeRoute();
      if (!rt || !rt.ok) { toast('先搭到领地柜、能算出路线再推演'); return; }
      lastRoute = rt;
    }
    if (!rt.cells || rt.cells.length < 2) { toast('路线太短，先离远一点'); return; }
    var p = simPathFromCells(rt.cells);
    if (p.total < 1) { toast('路线太短'); return; }
    SIM.on = true; SIM.done = false; SIM.t = 0; SIM.paused = false; SIM.follow = true;
    SIM.pts = p.pts; SIM.cum = p.cum; SIM.total = p.total;
    SIM.rt = rt;
    SIM.bi = 0; SIM.wait = 0; SIM.phase = '接近'; SIM.loot = 0; SIM.boxes = 0;
    SIM.sulfur = rt.sulfur || 0; SIM.holes = []; SIM.events = []; SIM.tick = 0;
    SIM.fx = []; SIM.c4 = null; SIM.last = performance.now();
    simGroup = new THREE.Group(); scene.add(simGroup);
    var roles = [
      { n: '爆', c: 0xff7364, off: -1.35, hp: 100 },
      { n: '掩', c: 0x7fd6ff, off: -0.45, hp: 110 },
      { n: '收', c: 0xf3cb84, off: 0.45, hp: 90 },
      { n: '守', c: 0xb98bff, off: 1.35, hp: 140 }
    ];
    SIM.actors = roles.map(function (r, i) {
      var m = simBody(r.c);
      simGroup.add(m);
      return { role: r.n, color: r.c, off: r.off, hp: r.hp, hpMax: r.hp, dead: false, s: -i * 1.5, mesh: m, hurt: 0 };
    });
    SIM.boxes = state.pieces.filter(function (q) { return q.kind === 'box'; }).length;
    var card = document.getElementById('routeCard');
    if (card) card.classList.remove('on');
    clearRouteVisual();
    var bb = new THREE.Box3();
    state.pieces.forEach(function (q) { if (q.mesh) bb.expandByObject(q.mesh); });
    SIM.center = bb.isEmpty() ? new THREE.Vector3() : bb.getCenter(new THREE.Vector3());
    cam.dist = Math.max(cam.dist, 30); cam.pitch = Math.max(cam.pitch, 0.56);
    simSyncActors(0);
    var bar = document.getElementById('simBar');
    if (bar) bar.classList.add('on');
    simHud();
    var btn = document.getElementById('btnSim');
    if (btn) btn.classList.add('on');
    SIM.raf = requestAnimationFrame(simLoop);
  }

  function simRestoreHoles() {
    SIM.holes.forEach(function (p) {
      p._simHole = false;
      if (p.mesh) p.mesh.visible = true;
    });
    SIM.holes = [];
  }
  function simClear() {
    if (SIM.raf) cancelAnimationFrame(SIM.raf);
    SIM.raf = 0; SIM.on = false;
    simRestoreHoles();
    if (SIM.c4) { simGroup && simGroup.remove(SIM.c4); SIM.c4 = null; }
    (SIM.fx || []).forEach(function (f) { if (f.mesh) simGroup && simGroup.remove(f.mesh); });
    SIM.fx = [];
    if (simGroup) {
      scene.remove(simGroup);
      simGroup.traverse(function (o) { if (o.geometry) o.geometry.dispose(); });
    }
    simGroup = null; SIM.actors = [];
    var bar = document.getElementById('simBar'); if (bar) bar.classList.remove('on');
    var btn = document.getElementById('btnSim'); if (btn) btn.classList.remove('on');
  }
  function simStop() {
    simClear();
    var card = document.getElementById('routeCard');
    if (card) card.classList.remove('on');
    var rb = document.getElementById('btnRoute'); if (rb) rb.classList.remove('on');
  }

  function simSyncActors(dt) {
    var dir = simDirAt(0);
    SIM.actors.forEach(function (a) {
      var pos = simPointAt(a.s);
      var d = simDirAt(a.s);
      var nx = -d.z, nz = d.x;
      a.mesh.position.set(pos.x + nx * a.off, pos.y, pos.z + nz * a.off);
      a.mesh.rotation.y = Math.atan2(d.x, d.z);
      if (a.dead) {
        a.mesh.rotation.z = Math.PI * 0.46;
        a.mesh.position.y = pos.y + 0.16;
      }
    });
  }

  function simFx(x, y, z, color, size, ttl) {
    var m = new THREE.Mesh(new THREE.SphereGeometry(1, 14, 10),
      new THREE.MeshBasicMaterial({ color: color, transparent: true, opacity: 0.85, depthWrite: false, blending: THREE.AdditiveBlending }));
    m.position.set(x, y, z);
    m.scale.setScalar(size * 0.25);
    simGroup.add(m);
    SIM.fx.push({ mesh: m, t: 0, ttl: ttl || 0.55, size: size });
  }
  function simTracer(a, b, color) {
    var g = new THREE.BufferGeometry().setFromPoints([a, b]);
    var l = new THREE.Line(g, new THREE.LineBasicMaterial({ color: color || 0xffb26a, transparent: true, opacity: 0.9 }));
    simGroup.add(l);
    SIM.fx.push({ mesh: l, t: 0, ttl: 0.12, size: 0, line: true });
  }

  function simHud() {
    var bar = document.getElementById('simBar');
    if (!bar) return;
    var hp = SIM.actors.map(function (a) {
      var c = '#' + ('000000' + a.color.toString(16)).slice(-6);
      return '<span class="who" style="--c:' + c + ';' + (a.dead ? 'opacity:.42;text-decoration:line-through' : '') + '">' +
        a.role + '<b>' + (a.dead ? '✕' : Math.round(a.hp)) + '</b></span>';
    }).join('');
    var ph = document.getElementById('simPhase');
    if (ph) ph.textContent = SIM.phase;
    var tm = document.getElementById('simTime');
    if (tm) tm.textContent = '演示 ' + Math.floor(SIM.t / 60) + ':' + ('0' + Math.floor(SIM.t % 60)).slice(-2);
    var hv = document.getElementById('simHp');
    if (hv) hv.innerHTML = hp;
    var pg = document.getElementById('simProg');
    if (pg) pg.style.width = Math.max(0, Math.min(100, 100 * simProgress())) + '%';
    var pb = document.getElementById('simPause');
    if (pb) pb.textContent = SIM.paused ? '继续' : '暂停';
    var sb = document.getElementById('simSpeed');
    if (sb) sb.textContent = SIM.speed + '×';
    var fb = document.getElementById('simFollow');
    if (fb) fb.classList.toggle('on', SIM.follow);
  }
  function simProgress() {
    var st = (SIM.phase === '撤离' ? 60 : 0);
    return Math.min(100, st + 40 * Math.min(1, (SIM.actors[0] ? Math.max(0, SIM.actors[0].s) : 0) / Math.max(1, SIM.total)) + (SIM.done ? 40 : 0));
  }

  function simNextBreak() {
    var seq = (SIM.rt && SIM.rt.seq) || [];
    return seq[SIM.bi] || null;
  }

  function simLoop(now) {
    if (!SIM.on) return;
    SIM.raf = requestAnimationFrame(simLoop);
    var raw = Math.min(0.05, (now - SIM.last) / 1000 || 0.016);
    SIM.last = now;
    if (SIM.paused || SIM.done) { simUpdateFx(raw * SIM.speed); return; }
    var dt = raw * SIM.speed;
    SIM.t += dt;

    // ---- 阶段机 ----
    var seq = (SIM.rt && SIM.rt.seq) || [];
    if (SIM.phase === '接近') {
      var speed = 3.6;
      SIM.actors.forEach(function (a) { if (!a.dead) a.s = Math.min(SIM.total, a.s + speed * dt); });
      var lead = SIM.actors[0];
      var brk = simNextBreak();
      if (brk) {
        var sp = breachSpot(brk);
        var lx = lead.mesh.position.x, lz = lead.mesh.position.z;
        var span = seq.length + 1;
        var frac = SIM.total * (SIM.bi + 1) / span;
        if (Math.hypot(sp.x - lx, sp.z - lz) < 2.6 || lead.s >= frac) {
          SIM.phase = '破墙'; SIM.wait = Math.min(2.6, Math.max(1.2, (brk.sec || 3) * 0.32));
          SIM.events.push('破口 ' + (SIM.bi + 1) + '：' + breachName(brk) + ' · ' + EXPL[brk.w].short + '×' + brk.shots);
          // C4 贴在墙上
          var c4 = new THREE.Mesh(new THREE.BoxGeometry(0.3, 0.22, 0.5),
            new THREE.MeshStandardMaterial({ color: 0x9aa3ad, roughness: .6, metalness: .3, emissive: 0x662211, emissiveIntensity: 0.8 }));
          c4.position.set(sp.x, sp.y + 1.1, sp.z);
          simGroup.add(c4); SIM.c4 = c4;
          simHud();
        }
      } else if (lead.s >= SIM.total - 0.01) {
        SIM.phase = '搜刮'; SIM.wait = Math.max(1.0, SIM.boxes * 0.85);
        simHud();
      }
    } else if (SIM.phase === '破墙') {
      SIM.wait -= dt;
      if (SIM.c4) {
        var k = 0.5 + 0.5 * Math.sin(SIM.t * 14);
        SIM.c4.material.emissiveIntensity = 0.6 + k * 1.4;
        SIM.c4.scale.setScalar(1 + 0.04 * k);
      }
      if (SIM.wait <= 0) {
        var brk2 = simNextBreak();
        if (brk2 && brk2.piece) {
          var m = brk2.piece.mesh;
          var c = m ? m.position.clone() : new THREE.Vector3();
          simFx(c.x, c.y, c.z, 0xffb066, 3.2, 0.6);
          simFx(c.x, c.y, c.z, 0xfff0c8, 1.6, 0.35);
          brk2.piece._simHole = true;
          if (m) m.visible = false;
          SIM.holes.push(brk2.piece);
          snd('boom');
        }
        if (SIM.c4) { simGroup.remove(SIM.c4); SIM.c4 = null; }
        SIM.bi++;
        if (simNextBreak()) { SIM.phase = '接近'; }
        else { SIM.phase = '搜刮'; SIM.wait = Math.max(1.0, SIM.boxes * 0.85); SIM.actors.forEach(function (a) { a.s = Math.min(SIM.total, a.s + 0.6); }); }
        simHud();
      }
    } else if (SIM.phase === '搜刮') {
      SIM.actors.forEach(function (a) { if (!a.dead) a.s = Math.min(SIM.total, a.s + 1.2 * dt); });
      SIM.wait -= dt;
      if (SIM.wait <= 0) {
        var alive = SIM.actors.filter(function (a) { return !a.dead; });
        SIM.loot = alive.length ? totalLoot() : 0;
        SIM.phase = '撤离'; SIM.wait = 0;
        SIM.pts = SIM.pts.slice().reverse();
        SIM.cum = [0];
        for (var i = 1; i < SIM.pts.length; i++) SIM.cum.push(SIM.cum[i - 1] + SIM.pts[i].distanceTo(SIM.pts[i - 1]));
        SIM.total = SIM.cum[SIM.cum.length - 1];
        SIM.actors.forEach(function (a) { a.s = 0; });
        SIM.events.push('进柜：' + (SIM.loot ? '搬走 ' + SIM.loot.toLocaleString() + ' 硫当量' : '没抢到东西'));
        simHud();
      }
    } else if (SIM.phase === '撤离') {
      SIM.actors.forEach(function (a) { if (!a.dead) a.s = Math.min(SIM.total, a.s + 3.9 * dt); });
      if (SIM.actors.every(function (a) { return a.dead || a.s >= SIM.total - 0.01; })) {
        SIM.done = true; simResult(); simHud(); return;
      }
    }

    // ---- 炮塔开火（每 0.3 秒结算一次射界） ----
    SIM.tick += dt;
    if (SIM.tick >= 0.3) {
      SIM.tick = 0;
      var ts = activeTurrets();
      if (ts.length) {
        SIM.actors.forEach(function (a) {
          if (a.dead) return;
          var px = a.mesh.position.x, pz = a.mesh.position.z;
          var lv = Math.max(0, Math.round((a.mesh.position.y) / H));
          var cover = [];
          ts.forEach(function (t) { if (turretSees(t, px, pz, lv)) cover.push(t); });
          if (!cover.length) return;
          var dmg = cover.length * 2.2;
          a.hp -= dmg; a.hurt = 0.25;
          cover.forEach(function (t) {
            var c = new THREE.Vector3(t.x * CELL + CELL / 2, t.l * H + 1.5, t.z * CELL + CELL / 2);
            simTracer(c, new THREE.Vector3(px, a.mesh.position.y + 1.3, pz));
            simFx(c.x, c.y, c.z, 0xffd9a0, 0.5, 0.1);
          });
          if (a.hp <= 0) {
            a.hp = 0; a.dead = true;
            SIM.events.push(a.role + '手倒在炮塔射界里');
            simFx(px, a.mesh.position.y + 1, pz, 0xff5566, 1.2, 0.5);
            snd('break');
          }
        });
        simHud();
      }
    }

    simUpdateFx(dt);
    simSyncActors(dt);
    if (SIM.follow) {
      var f = SIM.actors.filter(function (a) { return !a.dead; })[0] || SIM.actors[0];
      if (f) {
        var c0 = SIM.center || new THREE.Vector3();
        cam.tx = f.mesh.position.x * 0.55 + c0.x * 0.45;
        cam.tz = f.mesh.position.z * 0.55 + c0.z * 0.45;
        cam.ty = 1.1; updateCamera();
      }
    }
    SIM.tick2 = (SIM.tick2 || 0) + raw;
    if (SIM.tick2 > 0.2) { SIM.tick2 = 0; simHud(); }
  }

  function simUpdateFx(dt) {
    for (var i = SIM.fx.length - 1; i >= 0; i--) {
      var f = SIM.fx[i];
      f.t += dt;
      var k = f.t / f.ttl;
      if (k >= 1) {
        if (simGroup) simGroup.remove(f.mesh);
        if (f.mesh.geometry) f.mesh.geometry.dispose();
        if (f.mesh.material) f.mesh.material.dispose();
        SIM.fx.splice(i, 1);
        continue;
      }
      if (f.line) { f.mesh.material.opacity = 0.9 * (1 - k); }
      else {
        f.mesh.scale.setScalar(f.size * (0.35 + 1.1 * k));
        f.mesh.material.opacity = 0.85 * (1 - k);
      }
    }
  }

  function simResult() {
    var deaths = SIM.actors.filter(function (a) { return a.dead; }).length;
    var net = SIM.loot - SIM.sulfur;
    var sec = Math.round(SIM.t);
    var grade = (!SIM.boxes) ? '白跑' : ((deaths === 0 && net > 0) ? '完美' : (net > 0 ? '划算' : '亏了'));
    var col = net > 0 ? '#7ee0a8' : '#ff9e93';
    var h = '<span class="x" onclick="window.__h3d.simStop()">✕</span><h4>推演结果</h4>';
    h += '<div class="sum">综合 <b style="font-size:20px">' + grade + '</b> · 净 <b style="color:' + col + '">' + (net >= 0 ? '+' : '') + net.toLocaleString() + '</b> 硫</div>';
    h += '<ol>';
    h += '<li>演示用时 <b>' + Math.floor(sec / 60) + ':' + ('0' + (sec % 60)).slice(-2) + '</b> · 阵亡 <b>' + deaths + '/4</b></li>';
    if (SIM.rt && SIM.rt.sec) h += '<li>路线预估 <b>' + fmtT(SIM.rt.sec) + '</b>（含走位准备，演示按 2× 压缩破墙等待）</li>';
    h += '<li>抢到 <b>' + SIM.loot.toLocaleString() + '</b> 硫当量 · 弹药 <b>' + SIM.sulfur.toLocaleString() + '</b> 硫</li>';
    h += '<li>破口 <b>' + ((SIM.rt && SIM.rt.seq) ? SIM.rt.seq.length : 0) + '</b> 处 · 箱子 <b>' + SIM.boxes + '</b> 个</li>';
    h += '</ol>';
    if (SIM.events.length) {
      h += '<div class="sum dim">' + SIM.events.slice(0, 4).join('<br>') + '</div>';
    }
    h += '<div class="row2"><button class="g" onclick="window.__h3d.simRestart()">再推一遍</button>' +
      '<button onclick="window.__h3d.simStop()">关闭</button></div>';
    var card = document.getElementById('routeCard');
    if (card) { card.innerHTML = h; card.classList.add('on'); }
    window.__h3dSim = { sec: sec, deaths: deaths, loot: SIM.loot, sulfur: SIM.sulfur, net: net, grade: grade, breaks: (SIM.rt && SIM.rt.seq) ? SIM.rt.seq.length : 0 };
  }

  function simRestart() {
    var rt = SIM.rt;
    simClear();
    if (rt) { SIM.rt = rt; lastRoute = rt; }
    setTimeout(function () { simStart(); }, 30);
  }

  // ================================================================
  //  施工清单 v2（1.23.0）：按材质分组 / 勾进度 / 预算器 / 导出
  // ================================================================
  var VER = '1.58.0';
  var BUILD_SEC = [1, 3, 6, 10, 14];   // 树枝/木/石/金属/装甲 单块锤子时间（秒）
  // 清单 #3634：材料换算成硫当量（熔炉近似：木 1、石 2、金属 4、高金 8 硫/单位），只是估算口径
  var SUL_RATE = { wood: 1, stone: 2, metal: 4, hqm: 8 };
  var STAGE_ORDER = ['foundation', 'tri', 'wall', 'doorway', 'window', 'door', 'floor', 'stairs', 'roof', 'ladder', 'ramp', 'platform'];
  var planUI = { sort: 'order', budget: 0, tick: {} };
  (function loadPlanUI() {
    try {
      var j = JSON.parse(localStorage.getItem('ik_h3d_plan') || '{}');
      if (j && typeof j === 'object') {
        planUI.sort = j.sort === 'budget' ? 'budget' : 'order';
        planUI.budget = Math.max(0, j.budget | 0);
        planUI.tick = (j.tick && typeof j.tick === 'object') ? j.tick : {};
      }
    } catch (e) { }
  })();
  function savePlanUI() {
    try { localStorage.setItem('ik_h3d_plan', JSON.stringify(planUI)); } catch (e) { }
  }
  function matSul(c) {
    return c.wood * SUL_RATE.wood + c.stone * SUL_RATE.stone + c.metal * SUL_RATE.metal + c.hqm * SUL_RATE.hqm;
  }
  function planRows() {
    var rows = {};
    state.pieces.forEach(function (p) {
      if (isDeploy(p.kind)) return;
      var g = Math.max(0, Math.min(4, p.g | 0));
      var key = g + '|' + p.kind;
      var r = rows[key];
      if (!r) r = rows[key] = { key: key, g: g, kind: p.kind, n: 0, hp: 0, sec: 0, wood: 0, stone: 0, metal: 0, hqm: 0, sul: 0 };
      var c = costOf(p);
      r.n++;
      r.hp += (p.hpMax || (GRADES[g] ? GRADES[g].hp : 250));
      r.sec += (BUILD_SEC[g] || 3) + (p.kind === 'foundation' ? 2 : 0);
      r.wood += c.wood; r.stone += c.stone; r.metal += c.metal; r.hqm += c.hqm;
      r.sul += matSul(c);
    });
    return Object.keys(rows).map(function (k) { return rows[k]; });
  }
  function planLayers() {
    var out = {};
    state.pieces.forEach(function (p) {
      if (isDeploy(p.kind)) return;
      var l = p.l | 0;
      var o = out[l] || (out[l] = { l: l, n: 0, walls: 0, hp: 0 });
      o.n++; o.hp += (p.hpMax || 0);
      if (p.kind === 'wall' || p.kind === 'window' || p.kind === 'doorway' || p.kind === 'door') o.walls++;
    });
    return Object.keys(out).map(function (k) { return out[k]; }).sort(function (a, b) { return a.l - b.l; });
  }
  function planOrdered(rows) {
    if (planUI.sort === 'budget') {
      // 清单 #3632 / #3640：按预算优先 = 每块硫当量从便宜到贵，钱少时先盖能盖满的
      return rows.slice().sort(function (a, b) {
        var pa = a.sul / Math.max(1, a.n), pb = b.sul / Math.max(1, b.n);
        if (pa !== pb) return pa - pb;
        return a.n - b.n;
      });
    }
    // 清单 #3619 + #3631：先按材质分组（树枝→木→石→金属→装甲），组内按建造顺序（地基→墙→门窗→屋顶）
    return rows.slice().sort(function (a, b) {
      if (a.g !== b.g) return a.g - b.g;
      var ia = STAGE_ORDER.indexOf(a.kind), ib = STAGE_ORDER.indexOf(b.kind);
      if (ia < 0) ia = 99; if (ib < 0) ib = 99;
      return ia - ib;
    });
  }
  function planStats(rows) {
    var st = { blocks: 0, hp: 0, sec: 0, sul: 0, mats: { wood: 0, stone: 0, metal: 0, hqm: 0 }, tickN: 0, tickBlocks: 0 };
    rows.forEach(function (r) {
      st.blocks += r.n; st.hp += r.hp; st.sec += r.sec; st.sul += r.sul;
      st.mats.wood += r.wood; st.mats.stone += r.stone; st.mats.metal += r.metal; st.mats.hqm += r.hqm;
      if (planUI.tick[r.key]) { st.tickN++; st.tickBlocks += r.n; }
    });
    st.pct = st.blocks ? Math.round(st.tickBlocks * 100 / st.blocks) : 0;
    return st;
  }
  function planBudgetWalk(rows, budget) {
    // 清单 #3622 / #3623：给定硫磺总量，按当前排序从前往后盖，算出能盖到哪、还差多少
    var spent = 0, canN = 0, canBlocks = 0, partial = null, inKeys = {}, overKeys = {};
    for (var i = 0; i < rows.length; i++) {
      var r = rows[i], all = r.sul;
      if (spent + all <= budget) { spent += all; canN++; canBlocks += r.n; inKeys[r.key] = 1; continue; }
      overKeys[r.key] = 1;
      var per = r.sul / Math.max(1, r.n), left = budget - spent;
      var fit = Math.floor(left / Math.max(1, per));
      if (fit > 0) { partial = { key: r.key, fit: fit, of: r.n, name: planName(r), spent: Math.round(fit * per) }; spent += fit * per; canBlocks += fit; inKeys[r.key] = 1; }
      break;
    }
    for (var j = i + 1; j < rows.length; j++) overKeys[rows[j].key] = 1;
    var saved = 0;
    rows.forEach(function (q) {
      if (!overKeys[q.key]) return;
      if (partial && q.key === partial.key) saved += q.sul * (q.n - partial.fit) / Math.max(1, q.n);
      else saved += q.sul;
    });
    return { spent: Math.round(spent), left: Math.max(0, budget - Math.round(spent)), canN: canN, canBlocks: canBlocks, partial: partial,
      inKeys: inKeys, overKeys: overKeys, saved: Math.round(saved), over: spent > budget };
  }
  function planName(r) {
    var nm = (PARTS.filter(function (x) { return x.k === r.kind; })[0] || { n: r.kind }).n;
    return (GRADES[r.g] ? GRADES[r.g].name : '') + nm;
  }
  function buildPlan() {
    var rows = planRows();
    if (!rows.length) {
      openSheet('<h3>施工清单</h3><p style="font-size:13px;opacity:.8">现在场上没有建筑，先盖几块再看清单。</p>' +
        '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>');
      return;
    }
    var st = planStats(rows);
    var list = planOrdered(rows);
    var bud = planUI.budget ? planBudgetWalk(list, planUI.budget) : null;
    var h = '<h3>施工清单</h3>';
    h += '<div style="font-size:11px;color:#8fa0b8;margin:0 0 6px">按材质分组 · 勾掉算已完工 · 点材质名只看这一种 · 硫当量按熔炉近似 木1/石2/金属4/高金8 估</div>';
    // 清单 #3620 / #3635 / #3641：进度条 + 完成度
    h += '<div style="height:7px;border-radius:999px;background:rgba(255,255,255,.13);overflow:hidden;margin:3px 0 4px;border-radius:999px">' +
      '<div style="height:100%;width:' + st.pct + '%;background:linear-gradient(90deg,#7ee0a8,#4fb3ff)"></div></div>' +
      '<div style="font-size:11px;color:#dbe6f5;margin:0 0 8px">已完工 <b style="color:#7ee0a8">' + st.tickBlocks + '</b> / ' + st.blocks +
      ' 块（' + st.pct + '%）· 还差 <b style="color:#e8c46a">' + (st.blocks - st.tickBlocks) + '</b> 块</div>';
    // 排序切换（清单 #3631 / #3632 / #3640）
    h += '<div class="row" style="margin-bottom:4px">' +
      '<button class="sb' + (planUI.sort === 'order' ? ' on' : '') + '" onclick="window.__h3d.planSort(\'order\')">建造顺序</button>' +
      '<button class="sb' + (planUI.sort === 'budget' ? ' on' : '') + '" onclick="window.__h3d.planSort(\'budget\')">按预算优先</button></div>';
    // 1.26.0（#3647 / #3650 / #3652）：进度投到房子上 / 清空进度
    h += '<div class="row" style="margin-bottom:6px">' +
      '<button class="' + (planVis.on ? 'sb on' : 'sb') + '" onclick="window.__h3d.planVisToggle()">' + (planVis.on ? '关掉 3D 进度' : '投到房子上') + '</button>' +
      '<button class="gray" onclick="window.__h3d.planClear()">清空进度</button></div>';
    // 预算器（清单 #3622 / #3623 / #3639）
    h += '<div style="display:flex;gap:6px;margin:0 0 6px">' +
      '<input id="planBud" type="number" min="0" step="100" placeholder="手里有多少硫" value="' + (planUI.budget || '') + '" ' +
      'style="flex:1;height:38px;border-radius:11px;border:1px solid rgba(255,255,255,.16);background:rgba(255,255,255,.05);color:#e8f1ff;font-size:13px;padding:0 10px;outline:none">' +
      '<button class="sb" style="flex:0 0 62px" onclick="window.__h3d.planBudget()">算</button></div>';
    if (bud) {
      var over = bud.over;
      h += '<div style="font-size:11.5px;margin:0 0 6px;color:' + (over ? '#ff9e93' : '#cfe0f5') + '">' +
        '预算 ' + planUI.budget.toLocaleString() + ' 硫：' + (over ? '<b style="color:#ff7364">超支了</b> ' : '') +
        '能盖 <b style="color:#7ee0a8">' + bud.canBlocks + '</b> / ' + st.blocks + ' 块 · 花 <b>' + bud.spent.toLocaleString() + '</b> 硫 · 剩 ' +
        bud.left.toLocaleString() + '</div>';
      if (bud.partial) h += '<div style="font-size:11px;color:#9aa8bd;margin:0 0 6px">最后一行只能盖一半：' + bud.partial.name + ' ' +
        bud.partial.fit + '/' + bud.partial.of + ' 块（约 ' + bud.partial.spent.toLocaleString() + ' 硫）</div>';
      if (bud.saved) h += '<div style="font-size:10.5px;color:#ffad9f;margin:0 0 6px">标「先省」的部分先别盖，能省 <b>' + bud.saved.toLocaleString() + '</b> 硫（等有钱再补）</div>';
    }
    // 分组表（清单 #3619 / #3624）
    h += '<div style="overflow:auto;max-height:44vh">';
    var groupNow = -1;
    list.forEach(function (r) {
      if (r.g !== groupNow) {
        groupNow = r.g;
        var gRows = list.filter(function (x) { return x.g === groupNow; });
        var gn = 0, gs = 0, gsul = 0;
        gRows.forEach(function (x) { gn += x.n; gs += x.hp; gsul += x.sul; });
        h += '<div onclick="window.__h3d.planFocus(\'' + r.g + '\')" style="display:flex;align-items:baseline;gap:6px;margin:8px 0 3px;cursor:pointer">' +
          '<b style="font-size:12px;color:#e8c46a">' + (GRADES[r.g] ? GRADES[r.g].name : '-') + '</b>' +
          '<span style="font-size:10px;color:#8fa0b8">' + gn + ' 块 · ' + fmtN(gs) + ' 血 · ≈' + fmtN(gsul) + ' 硫</span></div>';
      }
      var on = !!planUI.tick[r.key];
      var sulPer = Math.round(r.sul / Math.max(1, r.n));
      h += '<div onclick="window.__h3d.planTick(\'' + r.key + '\')" style="display:flex;gap:8px;align-items:center;padding:6px 8px;margin:0 0 4px;border-radius:10px;' +
        'background:' + (on ? 'rgba(126,224,168,.13)' : 'rgba(255,255,255,.05)') + ';cursor:pointer">' +
        '<span style="flex:0 0 16px;height:16px;border-radius:5px;border:1px solid ' + (on ? '#7ee0a8' : 'rgba(255,255,255,.28)') +
        ';background:' + (on ? '#7ee0a8' : 'transparent') + ';color:#0b1420;font-size:12px;text-align:center;line-height:15px">' + (on ? '✓' : '') + '</span>' +
        '<span style="flex:1;min-width:0;font-size:11.5px;color:' + (on ? '#9fe8c0' : '#dbe6f5') + '">' + planName(r) +
        (on ? '<span style="font-size:9px;color:#7ee0a8"> 已完工</span>' : '') + '</span>' +
        '<span style="font-size:10.5px;color:#8fa0b8">' + r.n + ' 块 · ' + fmtN(r.hp) + ' 血 · ≈' + fmtN(r.sul) + ' 硫</span>' +
        '<span style="flex:0 0 46px;text-align:right;font-size:9.5px;color:#6f829c">' + sulPer + '/块</span>' +
        ((bud && !on) ? (bud.inKeys[r.key] ? '<span style="flex:0 0 34px;text-align:center;font-size:9px;padding:1px 0;border-radius:6px;background:rgba(126,224,168,.16);color:#8fe6b8">先盖</span>'
              : '<span style="flex:0 0 34px;text-align:center;font-size:9px;padding:1px 0;border-radius:6px;background:rgba(255,150,140,.14);color:#ffad9f">先省</span>') : '') +
        '<span onclick="event.stopPropagation();window.__h3d.planGoto(\'' + r.key + '\')" style="flex:0 0 26px;text-align:center;font-size:9.5px;color:#8fd8ff;padding:1px 0;border-radius:6px;background:rgba(79,179,255,.14)">定位</span></div>';
    });
    h += '</div>';
    // 分层（清单 #3624 / #3642）
    var lyr = planLayers();
    if (lyr.length) {
      h += '<div style="font-size:10.5px;color:#8fa0b8;margin:7px 0 3px">分层 · 层高 ' + H + 'm</div>';
      h += '<div style="display:flex;gap:5px;flex-wrap:wrap">';
      lyr.forEach(function (o) {
        h += '<span style="font-size:10px;padding:4px 8px;border-radius:9px;background:rgba(255,255,255,.06);color:#c9dbf1">第 ' +
          (o.l + 1) + ' 层 · 墙 ' + o.walls + ' · ' + fmtN(o.hp) + ' 血</span>';
      });
      h += '</div>';
    }
    // 汇总
    var mmss = function (t) { t = Math.max(0, Math.round(t)); return Math.floor(t / 60) + ':' + ('0' + (t % 60)).slice(-2); };
    h += '<div style="font-size:11.5px;color:#dbe6f5;margin:8px 0 4px">合计 <b>' + st.blocks + '</b> 块 · <b>' + fmtN(st.hp) + '</b> 血 · ≈<b>' +
      fmtN(st.sul) + '</b> 硫 · 单人锤 <b>' + mmss(st.sec) + '</b> · 4 人 ' + mmss(st.sec / 4) + '</div>';
    // 清单 #3627：哪种材质每点血最便宜
    var best = null;
    rows.forEach(function (r) {
      if (!r.hp) return;
      var v = r.sul / r.hp;
      if (!best || v < best.v) best = { v: v, g: r.g };
    });
    if (best) h += '<div style="font-size:10.5px;color:#8fa0b8">性价比最高的材质：<b style="color:#8fe6b8">' +
      (GRADES[best.g] ? GRADES[best.g].name : '-') + '</b> ≈ ' + (best.v < 10 ? best.v.toFixed(3) : best.v.toFixed(1)) + ' 硫/血</div>';
    h += '<div style="font-size:10.5px;color:#8fa0b8">备料：木 ' + fmtN(st.mats.wood) + ' · 石 ' + fmtN(st.mats.stone) +
      ' · 金属 ' + fmtN(st.mats.metal) + ' · 高金 ' + fmtN(st.mats.hqm) + '</div>';
    // 导出 + 互跳（清单 #3621 / #3637 / #3636）
    h += '<div class="row"><button class="pri" onclick="window.__h3d.planCopyText()">导出文字</button>' +
      '<button onclick="window.__h3d.planCsv()">导出 CSV</button></div>' +
      '<div class="row"><button onclick="window.__h3d.planToRoute()">看最省炸家路线</button>' +
      '<button class="sb" onclick="window.__h3d.fixSheet()">补差执行</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
    window.__h3dPlan = { blocks: st.blocks, hp: st.hp, sul: st.sul, sec: st.sec, mats: st.mats, pct: st.pct, rows: list, budget: bud };
  }
  function planTick(key) {
    planUI.tick[key] = planUI.tick[key] ? 0 : 1;
    if (!planUI.tick[key]) delete planUI.tick[key];
    savePlanUI();
    buildPlan();
    planVisSync();
  }

  // ---------------- 1.26.0（清单 #3647 – #3652）：进度直接投到 3D 房子上 ----------------
  var planVis = { on: false, focus: '', sig: '' };
  var planLayer = new THREE.Group();
  planLayer.name = 'planLayer';
  scene.add(planLayer);
  var planMatDone = new THREE.LineBasicMaterial({ color: 0x63e6a0, transparent: true, opacity: 0.95 });
  var planMatTodo = new THREE.LineBasicMaterial({ color: 0xffb457, transparent: true, opacity: 0.62 });
  var planMatDim = new THREE.LineBasicMaterial({ color: 0xffffff, transparent: true, opacity: 0.06 });
  var planVisT = 0, planVisTimer = 0;

  function planRowKeyOf(p) { return Math.max(0, Math.min(4, p.g | 0)) + '|' + p.kind; }
  function planVisSync() {
    if (!planVis.on) return;
    clearTimeout(planVisTimer);
    planVisTimer = setTimeout(planVisPaint, 120);
  }
  function planVisPaint() {
    if (!planVis.on) { planLayer.clear(); return; }
    planLayer.clear();
    var n = 0, cap = 900;
    for (var i = 0; i < state.pieces.length; i++) {
      var p = state.pieces[i];
      if (!p.mesh || isDeploy(p.kind)) continue;
      if (n >= cap) break;
      var k = planRowKeyOf(p);
      var done = !!planUI.tick[k];
      var mat = (planVis.focus !== '' && String(p.g | 0) !== planVis.focus) ? planMatDim : (done ? planMatDone : planMatTodo);
      var eg = edgeOf(p.kind, p.t);
      if (!eg) continue;
      var ln = new THREE.LineSegments(eg, mat);
      ln.position.copy(p.mesh.position);
      ln.rotation.y = p.mesh.rotation.y;
      ln.scale.setScalar(1.02);
      ln.renderOrder = 3;
      planLayer.add(ln);
      n++;
    }
    markDirty();
    planHudRefresh();
  }
  function planHudRefresh() {
    var hud = document.getElementById('planHud');
    if (!hud) return;
    hud.classList.toggle('on', planVis.on);
    if (!planVis.on) return;
    var rows = planRows(), st = planStats(rows);
    var t = document.getElementById('phTxt'), f = document.getElementById('phFill'), pc = document.getElementById('phPct');
    if (t) t.textContent = st.tickBlocks + '/' + st.blocks + ' 块';
    if (pc) pc.textContent = st.pct + '%';
    if (f) f.style.width = st.pct + '%';
    var dep = document.getElementById('phDep');
    if (dep) {
      var changed = planVis.sig && planVis.sig !== baseSignature();
      var leftSul = 0;
      rows.forEach(function (r) { if (!planUI.tick[r.key]) leftSul += r.sul; });
      dep.textContent = planVis.focus !== '' ? '只看 ' + ((GRADES[planVis.focus | 0] || {}).name || '')
        : (changed ? '方案改过 · 勾选按材质沿用' : '还差 ' + (st.blocks - st.tickBlocks) + ' 块 · ≈' + fmtN(leftSul) + ' 硫');
      dep.style.color = changed ? '#ffb98f' : '#8fa0b8';
    }
  }
  function planVisOn() {
    if (!state.pieces.length) { toast('场上还没有房子，先盖几块'); return; }
    planVis.on = true;
    planVis.sig = baseSignature();
    planVisPaint();
    toast('进度已投到房子上：绿=已盖，橙=待盖');
  }
  function planVisOff() {
    planVis.on = false; planVis.focus = '';
    clearTimeout(planVisTimer);
    planLayer.clear();
    planHudRefresh();
    markDirty();
  }
  function planVisToggle() {
    if (planVis.on) planVisOff(); else { closeSheet(); planVisOn(); }
  }
  function planFocus(g) {
    g = String(g | 0);
    planVis.focus = planVis.focus === g ? '' : g;
    if (!planVis.on) planVis.on = true;
    planVisPaint();
    var nm = (GRADES[g | 0] || {}).name || '';
    toast(planVis.focus !== '' ? '只看' + nm + '（再点一次取消）' : '显示全部材质');
  }
  function planNext() {
    var rows = planOrdered(planRows());
    var r = null;
    for (var i = 0; i < rows.length; i++) { if (!planUI.tick[rows[i].key]) { r = rows[i]; break; } }
    if (!r) { toast('全都勾完了，这一栋盖完了'); return; }
    var target = null;
    for (var j = 0; j < state.pieces.length; j++) {
      var p = state.pieces[j];
      if (isDeploy(p.kind)) continue;
      if (planRowKeyOf(p) === r.key) { target = p; break; }
    }
    if (!target) { toast('这一组还没在场上'); return; }
    if (planVis.focus !== '' && planVis.focus !== String(r.g | 0)) planVis.focus = '';
    if (planVis.on) planVisPaint();
    focusCell(target.x, target.z, target.l);
    planBeacon(target);
    toast('下一块：' + planName(r) + ' · 坐标 ' + target.x + ',' + target.z + ' · 第 ' + ((target.l | 0) + 1) + ' 层');
  }
  function planBeacon(p, col) {
    var pos = posOf(p);
    var ring = new THREE.Mesh(new THREE.RingGeometry(0.55, 0.72, 40),
      new THREE.MeshBasicMaterial({ color: col == null ? 0x7ee0a8 : col, transparent: true, opacity: .95, side: THREE.DoubleSide, depthWrite: false }));
    ring.position.set(pos.x, pos.y + 0.45, pos.z);
    ring.rotation.x = -Math.PI / 2;
    scene.add(ring);
    var t0 = performance.now();
    (function tick(now) {
      var k = Math.min(1, (now - t0) / 2000);
      ring.scale.setScalar(1 + k * 1.6);
      ring.material.opacity = 0.95 * (1 - k);
      ring.position.y = pos.y + 0.45 + k * 0.9;
      if (k < 1) requestAnimationFrame(tick);
      else { scene.remove(ring); ring.geometry.dispose(); ring.material.dispose(); }
    })(t0);
  }
  function planGoto(key) {
    var target = null;
    for (var j = 0; j < state.pieces.length; j++) {
      var p = state.pieces[j];
      if (isDeploy(p.kind)) continue;
      if (planRowKeyOf(p) === key) { target = p; break; }
    }
    if (!target) { toast('这一组还没在场上'); return; }
    closeSheet();
    if (!planVis.on) planVis.on = true;
    planVisPaint();
    focusCell(target.x, target.z, target.l);
    planBeacon(target);
    var nm = (GRADES[key.split('|')[0] | 0] || {}).name || '';
    toast(nm + ' · 坐标 ' + target.x + ',' + target.z + ' · 第 ' + ((target.l | 0) + 1) + ' 层');
  }
  function planClear() {
    planUI.tick = {};
    savePlanUI();
    if (planVis.on) planVisPaint();
    buildPlan();
    toast('进度已清空');
  }
  function planSort(mode) {
    planUI.sort = mode === 'budget' ? 'budget' : 'order';
    savePlanUI(); buildPlan();
  }
  function planBudget() {
    var i = document.getElementById('planBud');
    planUI.budget = Math.max(0, Math.round(+((i && i.value) || 0) / 10) * 10);
    savePlanUI(); buildPlan();
  }
  function planText() {
    var rows = planRows(); if (!rows.length) return '';
    var st = planStats(rows), list = planOrdered(rows), L = [];
    L.push('【施工清单 · house3d】');
    L.push('共 ' + st.blocks + ' 块 · ' + st.hp.toLocaleString() + ' 血 · ≈' + st.sul.toLocaleString() + ' 硫 · 单人锤子 ' + fmtT(st.sec));
    L.push('已完工 ' + st.tickBlocks + '/' + st.blocks + '（' + st.pct + '%）');
    L.push('备料：木 ' + st.mats.wood.toLocaleString() + ' · 石 ' + st.mats.stone.toLocaleString() + ' · 金属 ' + st.mats.metal.toLocaleString() + ' · 高金 ' + st.mats.hqm.toLocaleString());
    list.forEach(function (r) {
      L.push((planUI.tick[r.key] ? '[✓] ' : '[ ] ') + planName(r) + ' ×' + r.n + ' · ' + r.hp.toLocaleString() + ' 血 · ≈' +
        r.sul.toLocaleString() + ' 硫（' + Math.round(r.sul / Math.max(1, r.n)) + '/块）');
    });
    if (planUI.budget) {
      var b = planBudgetWalk(list, planUI.budget);
      L.push('预算 ' + planUI.budget.toLocaleString() + ' 硫：能盖 ' + b.canBlocks + ' 块，花 ' + b.spent.toLocaleString() + '，剩 ' + b.left.toLocaleString());
    }
    return L.join('\n');
  }
  function planCopyText() {
    var t = planText(); if (!t) return toast('场上没建筑');
    var done = function () { toast('清单已复制'); };
    var fail = function () {
      var ta = document.createElement('textarea'); ta.value = t; ta.style.position = 'fixed'; ta.style.opacity = '0';
      document.body.appendChild(ta); ta.select();
      try { document.execCommand('copy'); done(); } catch (e) { toast('复制失败'); }
      document.body.removeChild(ta);
    };
    if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(t).then(done, fail); else fail();
  }
  function planCsv() {
    var rows = planRows(); if (!rows.length) return toast('场上没建筑');
    var list = planOrdered(rows);
    var head = ['材质', '构件', '块数', '总血量', '硫当量', '硫/块', '木', '石', '金属', '高金', '完工'];
    var lines = [head.join(',')];
    list.forEach(function (r) {
      lines.push([(GRADES[r.g] ? GRADES[r.g].name : ''), planName(r), r.n, r.hp, r.sul,
        Math.round(r.sul / Math.max(1, r.n)), r.wood, r.stone, r.metal, r.hqm, planUI.tick[r.key] ? 1 : 0].join(','));
    });
    var blob = new Blob(['\uFEFF' + lines.join('\r\n')], { type: 'text/csv;charset=utf-8' });
    var url = URL.createObjectURL(blob);
    var a = document.createElement('a');
    a.href = url; a.download = 'house3d-施工清单.csv';
    document.body.appendChild(a); a.click();
    setTimeout(function () { document.body.removeChild(a); URL.revokeObjectURL(url); }, 800);
    toast('CSV 已导出');
  }
  function planToRoute() {
    closeSheet();
    routeOn();
  }

  // ================================================================
  //  地形皮肤（只改观感，不改射界与进路）
  // ================================================================
  var TERRAIN = [
    { k: 'grass', n: '草原', col: 0xffffff, fog: 0xb9cbd8, grid: 0, water: false },
    { k: 'snow',  n: '雪原', col: 0xffffff, fog: 0xc8d6df, grid: 0, water: false },
    { k: 'beach', n: '海边', col: 0xffffff, fog: 0xbcd0d8, grid: 0, water: true }
  ];
  var terrain = 'grass', waterPlane = null;
  var terrTex = {};
  function terrTexOf(k) {
    if (terrTex[k]) return terrTex[k];
    var S = 256, c = cv(S), x = c.getContext('2d');
    if (k === 'snow') {
      x.fillStyle = '#e6eef8'; x.fillRect(0, 0, S, S);
      for (var i = 0; i < 2600; i++) {
        var v = Math.random();
        x.fillStyle = v > .5 ? 'rgba(255,255,255,.55)' : 'rgba(176,198,222,.35)';
        x.fillRect(Math.random() * S, Math.random() * S, 1 + Math.random() * 2, 1 + Math.random() * 2);
      }
      x.strokeStyle = 'rgba(190,210,232,.35)'; x.lineWidth = 1;
      for (var j = 0; j < 9; j++) {
        x.beginPath();
        var yy = Math.random() * S;
        x.moveTo(0, yy); x.bezierCurveTo(S * .3, yy + 8, S * .6, yy - 8, S, yy + 3); x.stroke();
      }
    } else if (k === 'beach') {
      x.fillStyle = '#cdbb92'; x.fillRect(0, 0, S, S);
      for (var q = 0; q < 3000; q++) {
        var w = Math.random();
        x.fillStyle = w > .5 ? 'rgba(255,246,220,.5)' : 'rgba(140,120,86,.32)';
        x.fillRect(Math.random() * S, Math.random() * S, 1 + Math.random() * 2, 1 + Math.random() * 1.6);
      }
      x.strokeStyle = 'rgba(168,150,112,.4)'; x.lineWidth = 2;
      for (var r0 = 0; r0 < 14; r0++) {
        var y0 = r0 * 18 + Math.random() * 6;
        x.beginPath(); x.moveTo(0, y0); x.lineTo(S, y0 + Math.random() * 5 - 2); x.stroke();
      }
    }
    var tt = tex(c); tt.repeat.set(34, 34);
    terrTex[k] = tt;
    return tt;
  }
  function setTerrain(k) {
    markDirty();
    var t = TERRAIN.filter(function (x) { return x.k === k; })[0] || TERRAIN[0];
    terrain = t.k;
    groundMat.map = (t.k === 'grass') ? gtex : terrTexOf(t.k);
    groundMat.color.setHex(t.k === 'grass' ? t.col : 0xffffff);
    groundMat.needsUpdate = true;
    scene.fog.color.setHex(t.fog);
    grid.material.opacity = t.grid;
    if (dirtMat) dirtMat.color.setHex(t.k === 'snow' ? 0xc8d8e6 : (t.k === 'beach' ? 0xd9c9a2 : 0xffffff));
    if (waterPlane) { scene.remove(waterPlane); waterPlane.geometry.dispose(); waterPlane = null; }
    if (t.water) {
      var wm = new THREE.MeshStandardMaterial({ color: 0x1d4f6b, roughness: .18, metalness: .35, transparent: true, opacity: 0.82, envMapIntensity: .8 });
      waterPlane = new THREE.Mesh(new THREE.PlaneGeometry(900, 900), wm);
      waterPlane.rotation.x = -Math.PI / 2;
      waterPlane.position.set(0, -0.02, 0);
      scene.add(waterPlane);
    }
    ground.scale.setScalar(t.water ? 0.3 : 1);
    grid.visible = !t.water;
    buildScatter();
    toast('地形：' + t.n + '（只影响观感）');
    window.__h3dTerrain = t.k;
  }
  function terrainSheet() {
    var h = '<h3>地形</h3><div class="sum dim">换的是地面、雾和远景，不改炮塔射界与进路计算。</div>';
    h += '<div style="display:flex;gap:6px;margin:9px 0">' + TERRAIN.map(function (t) {
      return '<button onclick="window.__h3d.setTerrain(\'' + t.k + '\')" style="flex:1;height:38px;border-radius:11px;border:1px solid ' +
        (terrain === t.k ? 'rgba(243,203,132,.6)' : 'rgba(255,255,255,.16)') + ';background:' +
        (terrain === t.k ? 'rgba(243,203,132,.18)' : 'rgba(255,255,255,.05)') + ';color:#eaf1fb;font-family:inherit">' + t.n + '</button>';
    }).join('') + '</div>';
    h += '<div class="row"><button class="pri" onclick="window.__h3d.closeSheet()">好</button></div>';
    openSheet(h);
  }

  // 极速模式：强制低画质 + 关描边
  var perfLow = false;
  function setPerf(on) {
    perfLow = !!on;
    refreshHud();
    toast(perfLow ? '极速模式：低画质 + 关描边' : '已恢复自动画质');
    window.__h3dPerf = perfLow;
  }

  // ---------------- 现成模板 ----------------
  var TPL = [
    { k: 'solo', tag:['wood'],pplMin:1,pplMax:1,dif:1,v:'1.0',sul:820,     n: '独狼小屋',  d: '2×2 木屋 · 一个门 · 核心在里',       ppl: '1 人',  pros: '最便宜、30 秒能起', cons: '一发烧穿，别放箱子' },
    { k: 'duo', tag:['stone','two'],pplMin:2,pplMax:2,dif:2,v:'1.0',sul:20420,      n: '双人两层',  d: '3×4 石屋 · 上下两层 · 门+两窗',     ppl: '2 人',  pros: '有楼能分床，性价比高', cons: '侧面窗户是突破口' },
    { k: 'box3', tag:['stone'],pplMin:1,pplMax:2,dif:1,v:'1.1',sul:12220,     n: '3×3 石屋',  d: '9 地基 · 石墙 · 门+窗 · 二层楼板',   ppl: '1-2 人', pros: '经典尺寸，什么资源都够', cons: '一层箱位少' },
    { k: 'tri', tag:['stone','two'],pplMin:2,pplMax:2,dif:2,v:'1.0',sul:13670,      n: '三层收顶',  d: '3×3 打底 · 逐层收小 · 顶楼看视野',   ppl: '2 人',  pros: '屋顶难贴，狙击位高', cons: '内部窄，梯子占位' },
    { k: 'bunker', tag:['metal','two'],pplMin:2,pplMax:3,dif:3,v:'1.0',sul:54420,   n: '金属地堡',  d: '4×4 双层金属 · 单门无窗',            ppl: '2-3 人', pros: '门要 8 发 C4，正面最硬', cons: '只有一个门，被架就进出不了' },
    { k: 'honey', tag:['stone'],pplMin:3,pplMax:4,dif:3,v:'1.1',sul:29340,    n: '5×5 蜂窝',  d: '核心 3×3 + 外圈 16 格独立小间（要炸 16 次）', ppl: '3-4 人', pros: '外圈小间逼人一间间炸', cons: '耗料翻倍，起得慢' },
    { k: 'tower', tag:['stone'],pplMin:3,pplMax:4,dif:2,v:'1.1',sul:21520,    n: '炮塔堡垒',  d: '5×5 地基 · 金属核心 · 四角炮塔',    ppl: '3-4 人', pros: '四角交叉火力', cons: '炮塔要电，断电就哑' },
    { k: 'turret4', tag:['stone','trap'],pplMin:3,pplMax:4,dif:3,v:'1.0',sul:19520,  n: '陷阱炮阵',  d: '5×5 石墙 · 四角炮塔 + 门口陷阱',    ppl: '3-4 人', pros: '进门先踩雷，守得省人', cons: '陷阱自己也会被炸掉' },
    { k: 'uz', tag:['stone'],pplMin:2,pplMax:3,dif:1,v:'1.0',sul:15250,       n: 'U 型半开',  d: '5×4 · 南面留大口 · 北墙厚',         ppl: '2-3 人', pros: '进出快，能架枪守正面', cons: '背后无墙，抄家从后面来' },
    { k: 'cross', tag:['stone'],pplMin:4,pplMax:4,dif:2,v:'1.0',sul:20970,    n: '十字四房',  d: '5×5 · 内墙十字 · 四间各一门',        ppl: '4 人',  pros: '四人各一间，互不抢箱', cons: '墙多，材料要得多' },
    { k: 'garage', tag:['stone','garage'],pplMin:2,pplMax:3,dif:2,v:'1.0',sul:20200,   n: '车库宅',    d: '4×5 · 南面大开口 · 内停载具',        ppl: '2-3 人', pros: '载具能推进屋，出门就是路', cons: '正面大口子最好炸' },
    { k: 'trapring', tag:['stone','trap'],pplMin:2,pplMax:2,dif:1,v:'1.0',sul:4820, n: '陷阱环宅',  d: '4×4 内房 + 外圈 8 个陷阱',           ppl: '2 人',  pros: '绕着房子贴墙就会踩', cons: '占地方，外圈易被清' }
  ];

  // 1.42.0（#3777）：12 套模板的英文名与简介，保证英文版不混排
  var TPL_EN = {
    solo:     { n: 'Solo shack',  d: '2x2 wood, one door, TC inside',            ppl: '1p',   pros: 'cheapest, up in 30s',      cons: 'one C4 blows through' },
    duo:      { n: 'Duo two-story', d: '3x4 stone, two floors, door+2 windows',   ppl: '2p',   pros: 'sleep apart, good value',  cons: 'side windows are the hole' },
    box3:     { n: '3x3 stone',   d: '9 foundations, stone walls, door+window, 2nd slab', ppl: '1-2p', pros: 'classic size, fits any loot', cons: 'few box spots on floor 1' },
    tri:      { n: 'Tiered roof', d: '3x3 base shrinking upward, top lookout',   ppl: '2p',   pros: 'roof hard to raid, high angle', cons: 'tight inside, ladder eats space' },
    bunker:   { n: 'Metal bunker', d: '4x4 two-floor metal, single door no window', ppl: '2-3p', pros: 'door takes 8 C4, hardest front', cons: 'one door only, camped = stuck' },
    honey:    { n: '5x5 honeycomb', d: '3x3 core + 16 separate outer cells (16 busts)', ppl: '3-4p', pros: 'forces cell-by-cell raid', cons: 'double cost, slow to build' },
    tower:    { n: 'Turret fort', d: '5x5 base, metal core, four corner turrets', ppl: '3-4p', pros: 'crossfire on four corners', cons: 'turrets need power' },
    turret4:  { n: 'Trap turret grid', d: '5x5 stone, 4 turrets + door traps',   ppl: '3-4p', pros: 'step on a mine at the door', cons: 'traps get blown too' },
    uz:       { n: 'U-shape open', d: '5x4, wide south opening, thick north wall', ppl: '2-3p', pros: 'fast in/out, hold the front', cons: 'no back wall' },
    cross:    { n: 'Cross four-room', d: '5x5, cross inner walls, one door each', ppl: '4p',   pros: 'four rooms, own boxes',    cons: 'many walls, lots of mats' },
    garage:   { n: 'Garage home', d: '4x5, big south opening for a vehicle',     ppl: '2-3p', pros: 'drive right in',           cons: 'big front hole is the weak spot' },
    trapring: { n: 'Trap ring',   d: '4x4 room + 8 traps in a ring',             ppl: '2p',   pros: 'hugging the wall sets them off', cons: 'takes space, ring easy to clear' }
  };
  function tplName(t) { return (LANG === 'en' && TPL_EN[t.k]) ? TPL_EN[t.k].n : t.n; }
  function tplField(t, f) { return (LANG === 'en' && TPL_EN[t.k] && TPL_EN[t.k][f]) ? TPL_EN[t.k][f] : t[f]; }

  function tplBuild(k, quiet) {
    pushHistory();
    clearAll();
    var add = function (kind, x, z, l, g, d, t) {
      addPiece({ kind: kind, x: x, z: z, l: l, g: (g == null ? 2 : g), d: d || 0, t: t || 0 }, true);
    };
    // 同一段墙在相邻两格上有两个 key（A 的东面 / B 的西面），模板里按"边界"去重，避免叠墙
    var seenE = {};
    function eidOf(x, z, d, lv) {
      var t = (lv || 0) + ':';
      if (d === 0) return t + 'hz:' + x + ',' + z;
      if (d === 2) return t + 'hz:' + x + ',' + (z + 1);
      if (d === 3) return t + 'vx:' + x + ',' + z;
      return t + 'vx:' + (x + 1) + ',' + z;
    }
    function putW(x, z, d, g, lv) {
      var id = eidOf(x, z, d, lv);
      if (seenE[id]) return;
      seenE[id] = 1;
      add('wall', x, z, lv || 0, g == null ? 2 : g, d);
    }
    var doors = [];
    function markDoor(x, z, d, g, lv) {
      seenE[eidOf(x, z, d, lv)] = 1;
      doors.push({ x: x, z: z, d: d, g: g, lv: lv || 0 });
    }
    function flushDoors() {
      doors.forEach(function (o) {
        add('doorway', o.x, o.z, o.lv, o.g == null ? 2 : o.g, o.d);
        add('door', o.x, o.z, o.lv, 0, o.d);
      });
      doors = [];
    }
    function win(x, z, d, g, lv) {
      seenE[eidOf(x, z, d, lv)] = 1;
      add('window', x, z, lv || 0, g == null ? 2 : g, d);
    }
    function ring(x0, z0, w, d, g, lv) {          // 一圈墙（矩形四边）
      var i;
      for (i = 0; i < w; i++) { putW(x0 + i, z0, 0, g, lv); putW(x0 + i, z0 + d - 1, 2, g, lv); }
      for (i = 0; i < d; i++) { putW(x0, z0 + i, 3, g, lv); putW(x0 + w - 1, z0 + i, 1, g, lv); }
    }
    function slab(x0, z0, w, d, g, lv, kind) {
      for (var i = 0; i < w; i++) for (var j = 0; j < d; j++) add(kind || 'floor', x0 + i, z0 + j, lv, g);
    }
    var x, z, dd;
    if (k === 'box3') {
      for (x = 0; x < 3; x++) for (z = 0; z < 3; z++) add('foundation', x, z, 0, 2);
      markDoor(1, 2, 2);                       // 南面中间开门
      seenE[eidOf(0, 1, 3)] = 1;               // 西面中间换窗
      for (x = 0; x < 3; x++) { putW(x, 0, 0); putW(x, 2, 2); }
      for (z = 0; z < 3; z++) { putW(0, z, 3); putW(2, z, 1); }
      flushDoors();
      add('window', 0, 1, 0, 2, 3);
      for (x = 0; x < 3; x++) for (z = 0; z < 3; z++) add('floor', x, z, 1, 2);
      add('roof', 1, 1, 1, 2, 0);
      add('tc', 1, 1, 0, -1, 0);
    } else if (k === 'honey') {
      for (x = 0; x < 5; x++) for (z = 0; z < 5; z++) add('foundation', x, z, 0, 2);
      markDoor(2, 3, 2);                       // 核心内门
      markDoor(2, 4, 2);                       // 走廊外门
      for (x = 0; x < 5; x++) for (z = 0; z < 5; z++) {
        if (x >= 1 && x <= 3 && z >= 1 && z <= 3) continue;
        for (dd = 0; dd < 4; dd++) putW(x, z, dd);
      }
      flushDoors();
      add('tc', 2, 2, 0, -1, 0);
      add('box', 1, 2, 0, -1, 0); add('box', 3, 2, 0, -1, 0);
    } else if (k === 'tower') {
      for (x = 0; x < 5; x++) for (z = 0; z < 5; z++) add('foundation', x, z, 0, 2);
      markDoor(2, 3, 2, 3);
      for (x = 1; x <= 3; x++) { putW(x, 1, 0, 3); putW(x, 3, 2, 3); }
      for (z = 1; z <= 3; z++) { putW(1, z, 3, 3); putW(3, z, 1, 3); }
      flushDoors();
      add('tc', 2, 2, 0, -1, 0);
      add('turret', 0, 0, 0, -1); add('turret', 4, 0, 0, -1);
      add('turret', 0, 4, 0, -1); add('turret', 4, 4, 0, -1);
    } else if (k === 'solo') {
      slab(0, 0, 2, 2, 1, 0, 'foundation');
      markDoor(0, 1, 2, 1);
      ring(0, 0, 2, 2, 1, 0);
      flushDoors();
      add('tc', 1, 0, 0, -1);
    } else if (k === 'duo') {
      slab(0, 0, 3, 4, 2, 0, 'foundation');
      markDoor(1, 3, 2, 2);
      win(0, 1, 3, 2); win(2, 1, 1, 2);
      ring(0, 0, 3, 4, 2, 0);
      flushDoors();
      add('tc', 1, 1, 0, -1);
      slab(0, 0, 3, 4, 2, 1);                 // 二层楼板
      ring(0, 0, 3, 4, 2, 1);                 // 二层墙
      add('ladder', 0, 3, 0, 1, 0);
      add('roof', 1, 1, 2, 2, 0);
      add('box', 2, 3, 0, -1);
    } else if (k === 'tri') {
      slab(0, 0, 3, 3, 2, 0, 'foundation');
      markDoor(1, 2, 2, 2);
      ring(0, 0, 3, 3, 2, 0);
      flushDoors();
      add('tc', 1, 1, 0, -1);
      // 二层收成 2×2，三层再收 1×1，屋顶一块
      slab(1, 1, 2, 2, 2, 1);
      ring(1, 1, 2, 2, 2, 1);
      add('ladder', 0, 0, 0, 1, 0);
      slab(1, 1, 1, 1, 2, 2);
      add('roof', 1, 1, 2, 2, 0);
      add('box', 1, 1, 1, -1);
    } else if (k === 'bunker') {
      slab(0, 0, 4, 4, 3, 0, 'foundation');
      markDoor(1, 3, 2, 3);
      ring(0, 0, 4, 4, 3, 0);
      flushDoors();
      add('tc', 1, 1, 0, -1);
      slab(0, 0, 4, 4, 3, 1);
      ring(0, 0, 4, 4, 3, 1);
      add('ladder', 1, 3, 0, 3, 0);
      add('roof', 1, 1, 2, 3, 0);
      add('box', 2, 2, 0, -1);
    } else if (k === 'turret4') {
      slab(0, 0, 5, 5, 2, 0, 'foundation');
      markDoor(2, 4, 2, 2);
      ring(0, 0, 5, 5, 2, 0);
      flushDoors();
      add('tc', 2, 2, 0, -1);
      add('turret', 0, 0, 0, -1); add('turret', 4, 0, 0, -1);
      add('turret', 0, 4, 0, -1); add('turret', 4, 4, 0, -1);
      add('trap', 1, 0, 0, -1); add('trap', 3, 0, 0, -1);
      add('trap', 1, 3, 0, -1); add('trap', 3, 3, 0, -1);
      add('box', 1, 1, 0, -1);
    } else if (k === 'uz') {
      slab(0, 0, 5, 4, 2, 0, 'foundation');
      for (x = 0; x < 5; x++) putW(x, 0, 0, 2);
      for (z = 0; z < 4; z++) { putW(0, z, 3, 2); putW(4, z, 1, 2); }
      putW(0, 3, 2, 2); putW(4, 3, 2, 2);
      win(2, 0, 0, 2);
      add('tc', 2, 1, 0, -1);
      add('box', 1, 1, 0, -1); add('box', 3, 2, 0, -1);
    } else if (k === 'cross') {
      slab(0, 0, 5, 5, 2, 0, 'foundation');
      markDoor(2, 4, 2, 2);
      ring(0, 0, 5, 5, 2, 0);
      flushDoors();
      add('tc', 2, 2, 0, -1);
      // 内墙十字：纵横各一道，交叉那格留空洞，四间房都从中间进出
      for (z = 1; z <= 3; z++) { if (z !== 2) putW(2, z, 1, 2); }
      for (x = 1; x <= 3; x++) { if (x !== 2) putW(x, 2, 2, 2); }
      add('ladder', 0, 0, 0, 1, 0);
      add('box', 1, 1, 0, -1); add('box', 3, 1, 0, -1);
      add('box', 1, 3, 0, -1); add('box', 3, 3, 0, -1);
    } else if (k === 'garage') {
      slab(0, 0, 4, 5, 2, 0, 'foundation');
      for (x = 0; x < 4; x++) putW(x, 0, 0, 2);
      for (z = 0; z < 5; z++) { putW(0, z, 3, 2); putW(3, z, 1, 2); }
      // 南面只在两侧留柱，中间大开口
      putW(0, 4, 2, 2); putW(3, 4, 2, 2);
      win(1, 0, 0, 2);
      add('tc', 1, 0, 0, -1);
      add('box', 2, 0, 0, -1);
      add('box', 1, 3, 0, -1);            // 车库留空两层高，载具能开进来
      slab(0, 0, 2, 2, 2, 1);             // 车库头上搭一间小仓库
      ring(0, 0, 2, 2, 2, 1);
      add('ladder', 1, 1, 0, 2, 0);
      add('roof', 0, 0, 2, 2, 0);
    } else if (k === 'trapring') {
      slab(1, 1, 2, 2, 2, 0, 'foundation');
      markDoor(1, 2, 2, 2);
      ring(1, 1, 2, 2, 2, 0);
      flushDoors();
      add('tc', 2, 1, 0, -1);
      add('trap', 0, 1, 0, -1); add('trap', 0, 2, 0, -1);
      add('trap', 3, 1, 0, -1); add('trap', 3, 2, 0, -1);
      add('trap', 1, 0, 0, -1); add('trap', 2, 0, 0, -1);
      add('trap', 1, 3, 0, -1); add('trap', 2, 3, 0, -1);
      add('box', 2, 2, 0, -1);
    }
    recomputeSupport(); refreshCost(); focusBase();
    var tp = TPL.filter(function (t) { return t.k === k; })[0] || {};
    if (!quiet) toast('已生成 ' + (tp.n || '模板') + (tp.ppl ? '（' + tp.ppl + '）' : '') +
      ' · 共 ' + state.pieces.length + ' 块');
  }

  // ---------------- 镜像 / 复制 ----------------
  function pieceData(p, nx) {
    var o = { kind: p.kind, x: nx, z: p.z, l: p.l, g: p.g, d: p.d || 0, t: p.t || 0 };
    if (p.hp && p.hpMax) { o.hp = p.hp; o.hpMax = p.hpMax; }
    return o;
  }
  function mirrorX() {
    var bp = state.pieces.slice();
    if (!bp.length) { toast('还没有东西可镜像'); return null; }
    var mn = 1e9, mx = -1e9;
    bp.forEach(function (p) { mn = Math.min(mn, p.x); mx = Math.max(mx, p.x); });
    var data = bp.map(function (p) {
      var o = pieceData(p, mn + mx - p.x);
      if (p.kind === 'tri') o.t = [1, 0, 3, 2][p.t | 0];
      else if (p.kind === 'roof') o.d = (4 - (p.d || 0)) % 4;
      else if (isDeploy(p.kind)) o.d = (4 - (p.d || 0)) % 4;
      else o.d = [0, 3, 2, 1][p.d || 0];      // N↔N E↔W S↔S W↔E
      return o;
    });
    pushHistory();
    clearAll();
    data.forEach(function (o) { addPiece(o, true); });
    recomputeSupport(); refreshCost(); focusBase();
    toast('已沿 X 轴镜像（门/窗/三角一起翻）');
    return state.pieces.length;
  }
  function duplicate() {
    var bp = state.pieces.slice();
    if (!bp.length) { toast('还没有东西可复制'); return null; }
    var mn = 1e9, mx = -1e9;
    bp.forEach(function (p) { mn = Math.min(mn, p.x); mx = Math.max(mx, p.x); });
    var off = mx - mn + 3;
    var data = bp.map(function (p) { return pieceData(p, p.x + off); });
    pushHistory();
    data.forEach(function (o) { addPiece(o, true); });
    recomputeSupport(); refreshCost(); focusBase();
    toast('已复制一份到右边（间隔 1 格）');
    return state.pieces.length;
  }

  function focusBase() {
    fitCamera(0.8);
  }
  function routeOn() {
    if (mode === 'walk') exitWalk();
    focusBase();
    var sig = baseSignature();
    if (sig === _routeSig && _routeCache !== '__none__') { applyRoute(_routeCache); return _routeCache; }
    toast('正在算最省路线…');
    computeRouteAsync(applyRoute);
  }
  function applyRoute(rt) {
    if (!rt) { toast('这个基地算不出路线'); return; }
    drawRoute(rt);
    if (rt.ok) toast(rt.breaks.length ? '最省：' + rt.total.toLocaleString() + ' 硫 · 破 ' + rt.breaks.length + ' 块' : '不用炸，直接进去');
    else toast(rt.reason);
    markDirty();
  }
  function routeOff() { clearRouteVisual(); }

  // ---------------- 爆炸回放 ----------------
  function replayOn() {
    if (replay) { replayOff(); return; }
    if (!raidLog.length || !raidBase) return toast('还没有抄家记录，先打几发');
    restore(raidBase);
    raidLog = raidLog.slice();
    replay = { i: 0, n: raidLog.length, timer: 0, paused: false, t0: Date.now() };
    document.getElementById('replayBar').classList.add('on');
    document.getElementById('btnReplay').classList.add('on');
    tickReplay();
  }
  function tickReplay() {
    if (!replay) return;
    var bar = document.getElementById('replayBar');
    bar.querySelector('.t').innerHTML = '回放 <b>' + replay.i + '/' + replay.n + '</b>' +
      (replay.paused ? ' · 暂停' : '');
    var prog = document.getElementById('rpProg');
    prog.style.width = (replay.n ? (replay.i / replay.n * 100) : 0) + '%';
    if (replay.i >= replay.n) {
      toast('回放结束');
      setTimeout(function () { if (replay) replayOff(); }, 700);
      return;
    }
    if (replay.paused) { replay.timer = setTimeout(tickReplay, 300); return; }
    var ev = raidLog[replay.i++];
    var p = at(ev.key);
    if (p) doExplode(p, ev.w, true);
    flashBoom(p);
    replay.timer = setTimeout(tickReplay, 520);
  }
  function replayOff() {
    if (!replay) return;
    clearTimeout(replay.timer);
    replay = null;
    document.getElementById('replayBar').classList.remove('on');
    document.getElementById('btnReplay').classList.remove('on');
    refreshHud(); refreshCost();
  }
  var boomPool = [];
  function flashBoom(p) {
    if (!p || !p.mesh) return;
    var g = new THREE.Mesh(new THREE.SphereGeometry(0.6, 10, 8),
      new THREE.MeshBasicMaterial({ color: 0xffb457, transparent: true, opacity: 0.85 }));
    g.position.copy(p.mesh.position);
    scene.add(g);
    boomPool.push({ m: g, t: Date.now() });
  }
  function tickBoom() {
    var now = Date.now();
    for (var i = boomPool.length - 1; i >= 0; i--) {
      var b = boomPool[i], age = (now - b.t) / 420;
      if (age >= 1) { scene.remove(b.m); b.m.geometry.dispose(); b.m.material.dispose(); boomPool.splice(i, 1); continue; }
      b.m.scale.setScalar(1 + age * 2.2);
      b.m.material.opacity = 0.85 * (1 - age);
    }
  }

  // ---------------- 第一人称漫游 ----------------
  var walk = { on: false, x: 0, z: 0, l: 0, yaw: 0.6, pitch: -0.05, eye: 1.62, vx: 0, vz: 0, h: 0, hInit: false, stick: { x: 0, y: 0 }, _aimTick: 0 };
  function wallRect(p) {
    var t = 0.2;
    if (p.d === 0) return { x0: p.x * CELL, x1: (p.x + 1) * CELL, z0: p.z * CELL - t, z1: p.z * CELL + t };
    if (p.d === 2) return { x0: p.x * CELL, x1: (p.x + 1) * CELL, z0: (p.z + 1) * CELL - t, z1: (p.z + 1) * CELL + t };
    if (p.d === 1) return { x0: (p.x + 1) * CELL - t, x1: (p.x + 1) * CELL + t, z0: p.z * CELL, z1: (p.z + 1) * CELL };
    return { x0: p.x * CELL - t, x1: p.x * CELL + t, z0: p.z * CELL, z1: (p.z + 1) * CELL };
  }
  function hitWallAt(x, z, l) {
    var r = 0.32;
    for (var i = 0; i < state.pieces.length; i++) {
      var p = state.pieces[i];
      if (p.l !== l) continue;
      if (p.kind !== 'wall' && p.kind !== 'window') continue;
      var rc = wallRect(p);
      var cx = Math.max(rc.x0, Math.min(x, rc.x1));
      var cz = Math.max(rc.z0, Math.min(z, rc.z1));
      if (Math.hypot(x - cx, z - cz) < r) return true;
    }
    return false;
  }
  function floorTopAt(x, z, l) {
    if (at(cellKey(x, z, l, 'foundation'))) return l * H + 0.3;
    if (at(cellKey(x, z, l, 'platform'))) return l * H + 0.18;
    if (at(cellKey(x, z, l, 'ramp'))) return l * H + 0.4;
    if (at(cellKey(x, z, l, 'floor'))) return l * H + 0.075;
    if (at(cellKey(x, z, l, 'stairs'))) return l * H;
    return l * H + 0.02;
  }
  // 连续地面高度：格心双线性插值 + 地形起伏叠加。
  // 走路落脚面用它，室内外不再一格格跳变，出到外圈会顺着丘陵上下。
  function groundSmoothAt(x, z, l) {
    var cx = x / CELL - 0.5, cz = z / CELL - 0.5;
    var x0 = Math.floor(cx), z0 = Math.floor(cz);
    var fx = cx - x0, fz = cz - z0;
    var h00 = floorTopAt(x0, z0, l), h10 = floorTopAt(x0 + 1, z0, l);
    var h01 = floorTopAt(x0, z0 + 1, l), h11 = floorTopAt(x0 + 1, z0 + 1, l);
    var a = h00 + (h10 - h00) * fx, b = h01 + (h11 - h01) * fx;
    return a + (b - a) * fz + terrainY(x, z);
  }
  function enterWalk() {
    markDirty();
    if (mode === 'raid') setMode('build');
    clearRouteVisual();
    var basesAll = state.pieces.filter(function (p) { return p.kind === 'foundation' || p.kind === 'floor'; });
    // 自动选层：优先 0 层地基；只有高层楼板时站到最低的那一层，避免站在楼板下面顶着"天花板"
    var baseL = 0, bases = basesAll.filter(function (p) { return p.l === 0; });
    if (!bases.length && basesAll.length) {
      baseL = Math.min.apply(null, basesAll.map(function (p) { return p.l; }));
      bases = basesAll.filter(function (p) { return p.l === baseL; });
    }
    var cx = 0, cz = 0;
    if (bases.length) {
      // 起点放在第一块"干净"地板中心：不站柜子上，也不骑墙缝
      var cands = bases.filter(function (p) {
        for (var i = 0; i < state.pieces.length; i++) {
          var q = state.pieces[i];
          if (isDeploy(q.kind) && q.x === p.x && q.z === p.z && q.l === p.l) return false;
        }
        return true;
      });
      var f0 = cands[0] || bases[0];
      cx = f0.x * CELL + CELL / 2; cz = f0.z * CELL + CELL / 2;
    }
    walk.on = true; walk.l = baseL; walk.x = cx; walk.z = cz;
    walk.hInit = false;   // 第一帧直接落到脚下真实地面，不做从 0 开始的过渡
    // 落点卡墙就挪到格中心
    var gx = Math.floor(walk.x / CELL), gz = Math.floor(walk.z / CELL);
    if (hitWallAt(walk.x, walk.z, baseL)) { walk.x = gx * CELL + CELL / 2; walk.z = gz * CELL + CELL / 2; }
    // 朝向：有领地柜就朝柜子看，没有就挑一个前面最空旷的方向
    var tcP = state.pieces.filter(function (p) { return p.kind === 'tc'; })[0];
    var bestYaw = 0.6, bestD = -1;
    for (var k = 0; k < 8; k++) {
      var y = k * Math.PI / 4, d = 0;
      for (var t = 0.6; t <= 3.2; t += 0.4) {
        var tx = walk.x - Math.sin(y) * t, tz = walk.z - Math.cos(y) * t;
        if (hitWallAt(tx, tz, baseL)) break;
        d = t;
      }
      if (d > bestD) { bestD = d; bestYaw = y; }
    }
    if (tcP) {
      var tcx = tcP.x * CELL + CELL / 2 - walk.x, tcz = tcP.z * CELL + CELL / 2 - walk.z;
      if (Math.abs(tcx) + Math.abs(tcz) > 0.5) bestYaw = Math.atan2(-tcx, -tcz);
    }
    walk.yaw = bestYaw; walk.pitch = -0.05;
    camera.fov = 72; camera.updateProjectionMatrix();
    document.body.classList.add('walking');
    document.getElementById('walkHud').classList.add('on');
    var dk = document.querySelector('.dock');
    if (dk) dk.style.display = 'none';
    document.querySelector('.right').style.display = 'none';
    document.getElementById('btnWalk').classList.add('on');
    if (mode !== 'build') setMode('build');
    updateWalkLevel();
    toast('进屋了：左下走路、右侧拖动看，准星对准就能放构件');
  }
  // ---------------- 1.45.0（#3804）：第一人称手持工具 ----------------
  var heldTool = null, heldShown = false, heldBob = 0, heldKind = 'hammer', heldShownKind = '';
  function setHeld(k) {                            // 1.47.0（#3815）：进屋后按手里的东西切模型
    heldKind = k;
    var gh = document.getElementById('heldG');
    if (gh) gh.setAttribute('style', k === 'hammer' ? '' : 'display:none');
    var gb = document.getElementById('heldB');
    if (gb) gb.setAttribute('style', k === 'bomb' ? '' : 'display:none');
  }
  function buildHeldTool() {
    if (heldTool) return heldTool;
    var d = document.createElement('div');
    d.id = 'heldTool';
    d.style.cssText = 'position:fixed;right:6px;bottom:214px;width:104px;height:104px;pointer-events:none;' +
      'z-index:6;display:none;opacity:.86;filter:drop-shadow(0 6px 10px rgba(0,0,0,.45))';
    d.innerHTML = '<svg viewBox="0 0 132 132" width="104" height="104">' +
      '<g id="heldG">' +
      '<rect x="70" y="26" width="15" height="46" rx="4" fill="#8a6a44"/>' +
      '<rect x="74" y="30" width="4" height="40" rx="2" fill="#a5835a" opacity=".8"/>' +
      '<path d="M62 16 h30 a6 6 0 0 1 6 6 v14 a6 6 0 0 1 -6 6 h-30 a6 6 0 0 1 -6 -6 v-14 a6 6 0 0 1 6 -6z" fill="#b7c3d2"/>' +
      '<path d="M62 16 h30 a6 6 0 0 1 6 6 v4 h-42 v-4 a6 6 0 0 1 6 -6z" fill="#d7e1ee"/>' +
      '<rect x="58" y="22" width="8" height="18" rx="3" fill="#8e9aab"/>' +
      '</g>' +
      '<g id="heldB" style="display:none">' +                       // 1.47.0（#3815）：抄家时手里换成炸药
      '<rect x="56" y="30" width="24" height="44" rx="8" fill="#c8432f"/>' +
      '<rect x="56" y="30" width="24" height="12" rx="8" fill="#e2604a"/>' +
      '<rect x="64" y="40" width="8" height="26" rx="3" fill="#f2e7c8" opacity=".7"/>' +
      '<path d="M68 30 v-8 q0 -6 8 -8" stroke="#d9d2bb" stroke-width="4" fill="none" stroke-linecap="round"/>' +
      '<circle cx="77" cy="13" r="4" fill="#ffd479"/>' +
      '</g></svg>';
    document.body.appendChild(d);
    heldTool = d;
    return d;
  }
  function updateHeldTool(on, dt) {
    if (on !== heldShown) {
      var d = buildHeldTool();
      d.style.display = on ? 'block' : 'none';
      heldShown = on;
    }
    if (!on || !heldTool) return;
    if (heldKind !== heldShownKind) { heldShownKind = heldKind; setHeld(heldKind); }
    heldBob += dt * (Math.abs(walk.vx) + Math.abs(walk.vz) > 0.4 ? 6.4 : 1.2);
    var ry = Math.sin(heldBob) * 3.2, tx = Math.cos(heldBob * 0.5) * 2.4;
    var g = document.getElementById('heldG');
    if (g) g.setAttribute('transform', 'rotate(' + ry.toFixed(2) + ' 92 52) translate(0 ' + tx.toFixed(2) + ')');
  }

  function exitWalk() {
    markDirty();
    walk.on = false; walk.stick.x = 0; walk.stick.y = 0;
    camera.fov = 44; camera.updateProjectionMatrix();
    document.body.classList.remove('walking');
    document.getElementById('walkHud').classList.remove('on');
    var dk2 = document.querySelector('.dock');
    if (dk2) dk2.style.display = '';
    document.querySelector('.right').style.display = '';
    document.getElementById('btnWalk').classList.remove('on');
    var stickDot = document.querySelector('#stick i');
    stickDot.style.transform = '';
    hideGhost();
    var aimEl = document.getElementById('aim'); if (aimEl) aimEl.className = '';
    updateCamera();
  }
  function updateWalkLevel() {
    var el = document.getElementById('walkLevel');
    if (el) el.textContent = (walk.l + 1) + 'F';
    var t = document.getElementById('wtLv');
    if (t) t.textContent = (walk.l + 1) + 'F';
  }
  function walkChangeLevel(dl) {
    var nl = walk.l + dl;
    if (nl < 0) return;
    var wx = Math.floor(walk.x / CELL), wz = Math.floor(walk.z / CELL);
    var ok = floorAt(wx, wz, nl) || at(cellKey(wx, wz, nl, 'roof'));
    if (!ok) return toast(nl > walk.l ? '上面没地板' : '下面没地板');
    walk.l = nl; updateWalkLevel();
  }
  function walkStep(dt) {
    if (!walk.on) return;
    var sp = 3.6;
    var mF = -walk.stick.y, mR = walk.stick.x;
    var len = Math.hypot(mF, mR);
    if (len > 1) { mF /= len; mR /= len; len = 1; }
    if (len > 0.12) {
      var fx = -Math.sin(walk.yaw), fz = -Math.cos(walk.yaw);
      var rx = Math.cos(walk.yaw), rz = -Math.sin(walk.yaw);
      var dx = (fx * mF + rx * mR) * sp * dt;
      var dz = (fz * mF + rz * mR) * sp * dt;
      var nx = walk.x + dx, nz = walk.z + dz;
      if (!hitWallAt(nx, nz, walk.l)) { walk.x = nx; walk.z = nz; }
      else if (!hitWallAt(walk.x + dx, walk.z, walk.l)) { walk.x += dx; }
      else if (!hitWallAt(walk.x, walk.z + dz, walk.l)) { walk.z += dz; }
    }
    var gx = Math.floor(walk.x / CELL), gz = Math.floor(walk.z / CELL);
    // 真地面：插值后的连续面 + 地形起伏，再对相机高度做阻尼，上下楼不瞬移
    var gy = groundSmoothAt(walk.x, walk.z, walk.l);
    if (!walk.hInit) { walk.h = gy; walk.hInit = true; }
    else walk.h += (gy - walk.h) * Math.min(1, dt * 16);
    camera.position.set(walk.x, walk.h + walk.eye, walk.z);
    camera.rotation.order = 'YXZ';
    camera.rotation.y = walk.yaw;
    camera.rotation.x = walk.pitch;
    camera.rotation.z = 0;
    walkLight.position.set(walk.x, walk.h + 2.1, walk.z);
    walkLight.intensity = 1.7;
    if (++walk._aimTick % 3 === 0) walkAimPaint();   // 三帧一刷准星，省一点
  }

  // 摇杆
  (function bindStick() {
    var box = document.getElementById('stick'), dot = box.querySelector('i');
    var active = false, cx = 0, cy = 0, R = 36;
    function setDot(dx, dy) {
      dot.style.transform = 'translate(' + dx + 'px,' + dy + 'px)';
    }
    box.addEventListener('pointerdown', function (e) {
      active = true; box.setPointerCapture && box.setPointerCapture(e.pointerId);
      var r = box.getBoundingClientRect();
      cx = r.left + r.width / 2; cy = r.top + r.height / 2;
      onMove(e);
    });
    function onMove(e) {
      var dx = e.clientX - cx, dy = e.clientY - cy;
      var d = Math.hypot(dx, dy);
      if (d > R) { dx = dx / d * R; dy = dy / d * R; }
      setDot(dx, dy);
      walk.stick.x = dx / R; walk.stick.y = dy / R;
    }
    box.addEventListener('pointermove', function (e) { if (active) onMove(e); });
    function end() { active = false; walk.stick.x = 0; walk.stick.y = 0; setDot(0, 0); }
    box.addEventListener('pointerup', end);
    box.addEventListener('pointercancel', end);
  })();

  // 漫游转头
  canvas.addEventListener('pointerdown', function (e) {
    if (!walk.on) return;
    walk._drag = { x: e.clientX, y: e.clientY, id: e.pointerId, sx: e.clientX, sy: e.clientY, moved: 0, t: Date.now() };
    try { canvas.setPointerCapture && canvas.setPointerCapture(e.pointerId); } catch (err) {}
  });
  canvas.addEventListener('pointermove', function (e) {
    if (!walk.on || !walk._drag || e.pointerId !== walk._drag.id) return;
    var dx = e.clientX - walk._drag.x, dy = e.clientY - walk._drag.y;
    walk._drag.moved += Math.abs(dx) + Math.abs(dy);
    walk._drag.x = e.clientX; walk._drag.y = e.clientY;
    walk.yaw -= dx * 0.004;
    walk.pitch = Math.max(-1.1, Math.min(1.1, walk.pitch - dy * 0.004));
  });
  canvas.addEventListener('pointerup', function (e) {
    if (!walk._drag || e.pointerId !== walk._drag.id) return;
    var d = walk._drag; walk._drag = null;
    // 没怎么动就是「点了一下」，准星对着哪就放哪——和外面拖动建造一样，不用先点一下再点一下
    // 判断只看「有没有动」：慢机器按下抬起的间隔也能到一两秒，不能用时长当门
    if (d.moved < 12) walkPlace();
  });

  // ---------------- 第一人称建造（1.17.0） ----------------
  var wbParts = ['wall', 'doorway', 'window', 'door', 'foundation', 'floor', 'roof', 'ladder'];
  var wbIdx = 0, wbGrade = 1, wbHold = 0, wbAuto = false;
  // 上次用的构件/材质记在本地，下次进屋还是那套（换房型不用每次从头点）
  function wbRemember() {
    try { localStorage.setItem('ik_h3d_wb', JSON.stringify({ i: wbIdx, g: wbGrade })); } catch (e) {}
  }
  try {
    var _wbMem = JSON.parse(localStorage.getItem('ik_h3d_wb') || '{}');
    if (typeof _wbMem.i === 'number' && _wbMem.i >= 0 && _wbMem.i < 8) wbIdx = _wbMem.i;
    if (typeof _wbMem.g === 'number' && _wbMem.g >= 1 && _wbMem.g <= 4) wbGrade = _wbMem.g;
  } catch (e) {}
  var WB_NAME = { wall: '墙', doorway: '门框', window: '窗', door: '门', foundation: '地基', floor: '楼板', roof: '屋顶', ladder: '梯子' };
  var WB_GRADE = ['木', '木', '石', '金属', '装甲'];

  function wbRefresh() {
    var a = document.querySelector('#wbPart b'), b = document.querySelector('#wbGrade b');
    var n = WB_NAME[wbParts[wbIdx]] || '墙';
    if (a) a.textContent = n;
    if (b) b.textContent = WB_GRADE[wbGrade] || '木';
    var t = document.getElementById('wtPart');
    if (t) t.textContent = n + ' · ' + (WB_GRADE[wbGrade] || '木');
    var lv = document.getElementById('wtLv');
    if (lv) lv.textContent = (walk.l + 1) + 'F';
  }
  // 准星射线：从眼睛看出去，停在建筑或地面上
  var wbMeshes = [], wbHitList = [];
  function walkAimHit() {
    raycaster.setFromCamera(new THREE.Vector2(0, 0), camera);
    // 只对 18m 内的构件求交：上千块基地也不至于每帧把全场景射线算一遍
    wbMeshes.length = 0;
    var px = camera.position.x, pz = camera.position.z;
    for (var i = 0; i < state.pieces.length; i++) {
      var m = state.pieces[i].mesh;
      if (!m) continue;
      var dx = m.position.x - px, dz = m.position.z - pz;
      if (dx * dx + dz * dz > 324) continue;
      wbMeshes.push(m);
    }
    var hits = raycaster.intersectObjects(wbMeshes, false);
    if (hits.length) {
      return { point: hits[0].point.clone(), piece: hits[0].object.userData.piece };
    }
    var plane = new THREE.Plane(new THREE.Vector3(0, 1, 0), 0), pt = new THREE.Vector3();
    if (raycaster.ray.intersectPlane(plane, pt)) return { point: pt, piece: null, ground: true };
    return null;
  }
  // 算出准星上要放的那一块：墙类贴「朝着自己的那条边」，层数跟着眼睛高度走
  function walkTargetPiece() {
    var hit = walkAimHit();
    if (!hit) return null;
    var kind = wbParts[wbIdx];
    var p = resolvePlace(kind, hit);
    if (kind === 'wall' || kind === 'doorway' || kind === 'window' || kind === 'door' || kind === 'ladder') {
      var gx = Math.floor(hit.point.x / CELL), gz = Math.floor(hit.point.z / CELL);
      var dxp = walk.x - (gx * CELL + CELL / 2), dzp = walk.z - (gz * CELL + CELL / 2), d;
      if (Math.abs(dxp) >= Math.abs(dzp)) d = dxp >= 0 ? 1 : 3; else d = dzp >= 0 ? 2 : 0;
      p.d = d;
      if (Math.abs(p.l - walk.l) > 1) p.l = walk.l;
      if (kind === 'door') p.g = 1;
    }
    p.g = kind === 'door' ? 1 : wbGrade;
    return { piece: p, hit: hit };
  }
  function walkAimPaint() {
    var aim = document.getElementById('aim');
    if (!walk.on) { hideGhost(); if (aim) aim.className = ''; return; }
    var t = walkTargetPiece();
    if (aim) aim.className = 'on';
    if (!t) { hideGhost(); if (aim) aim.className = 'on bad'; return; }
    var why = canPlace(t.piece), taken = !!state.index[keyOf(t.piece)];
    var bad = why || taken;
    if (aim) aim.className = bad ? 'on bad' : 'on ok';
    if (taken) { hideGhost(); return; }              // 已经有块的地方不叠一层绿影子，看着糊
    ghostMat.opacity = 0.26;                          // 第一人称站位紧，影子淡一点不糊屏
    showGhost(t.piece);
    ghostMat.color.setHex(why ? 0xe2483f : 0x4fc08d);
  }
  var WB_WALLISH = { wall: 1, doorway: 1, window: 1, ladder: 1 };
  var wbLast = '';
  function walkPlace() {
    if (!walk.on) { wbLast = 'not-walking'; return false; }
    var t = walkTargetPiece();
    if (!t) { wbLast = 'no-target'; toast('准星没对着地面或建筑'); return false; }
    var p = t.piece;
    // 同一格那条边已经有了，就绕到这一格的下一条空边，按住不放能绕着围一圈
    if (state.index[keyOf(p)] && WB_WALLISH[p.kind]) {
      for (var k = 1; k <= 3; k++) {
        var q = { x: p.x, z: p.z, l: p.l, d: (p.d + k) % 4, g: p.g, kind: p.kind, t: p.t };
        if (!state.index[keyOf(q)] && !canPlace(q)) { p = q; break; }
      }
    }
    if (state.index[keyOf(p)] && WB_WALLISH[p.kind] && wbAuto) {
      // 按住不放时：这一格围满了就顺着视线方向推进到下一格，一面墙能一口气砌到底
      var fx = -Math.sin(walk.yaw), fz = -Math.cos(walk.yaw);
      var sx = Math.abs(fx) >= Math.abs(fz) ? (fx >= 0 ? 1 : -1) : 0;
      var sz = sx === 0 ? (fz >= 0 ? 1 : -1) : 0;
      for (var st = 1; st <= 2; st++) {
        var q2 = { x: p.x + sx * st, z: p.z + sz * st, l: p.l, d: p.d, g: p.g, kind: p.kind, t: p.t };
        for (var k2 = 0; k2 < 4; k2++) {
          var q3 = { x: q2.x, z: q2.z, l: q2.l, d: (q2.d + k2) % 4, g: q2.g, kind: q2.kind, t: q2.t };
          if (!state.index[keyOf(q3)] && !canPlace(q3)) { p = q3; st = 9; break; }
        }
      }
    }
    if (state.index[keyOf(p)]) {
      wbLast = 'occupied:' + keyOf(p);
      toast(WB_WALLISH[p.kind] ? '这一格四边都围满了，走两步换个位置' : '这一格已经有了');
      return false;
    }
    // 别把自己封在墙里：站位就在这一格里又贴墙，先别放
    if (WB_WALLISH[p.kind]) {
      var ccx2 = p.x * CELL + CELL / 2, ccz2 = p.z * CELL + CELL / 2;
      if (Math.abs(walk.x - ccx2) < 0.42 && Math.abs(walk.z - ccz2) < 0.42) {
        wbLast = 'self-lock';
        toast('这块会把自己封在这儿，走开半步再放');
        return false;
      }
    }
    var bad = canPlace(p);
    if (bad) { wbLast = 'rule:' + bad; toast(bad); return false; }
    pushHistory();
    var made = addPiece(p);
    if (!made) { wbLast = 'add-failed:' + keyOf(p); return false; }
    wbLast = 'ok:' + keyOf(p);
    snd('place'); refreshCost();
    return true;
  }
  function walkBlast() {
    if (!walk.on) return false;
    var hit = walkAimHit();
    var target = hit && hit.piece;
    if (!target) {
      var t2 = walkTargetPiece();
      if (t2) target = at(cellKey(t2.piece.x, t2.piece.z, t2.piece.l, t2.piece.kind));
    }
    if (!target || isDeploy(target.kind)) { toast('准星对着一块墙/门/楼板再点炸'); return false; }
    var spot = target.mesh ? target.mesh.position.clone() : new THREE.Vector3();
    // 直接把炸药贴在构件表面：炸前后各闪一次红，1.2 秒后按 C4 威力结算
    burst(spot, target.g < 0 ? 1 : target.g, 0.3);
    toast('C4 贴好了，1.2 秒引爆');
    setTimeout(function () {
      try {
        doExplode(target, 'c4');
        refreshCost();
      } catch (e) { toast('爆炸出错：' + e.message); }
    }, 1200);
    return true;
  }
  function walkBreak() {
    if (!walk.on) return false;
    var hit = walkAimHit();
    if (!hit) { toast('准星没对着建筑'); return false; }
    var target = hit.piece;
    if (!target) {
      // 准星对着地板/地面：拆脚下这一格的地基或楼板
      var gx = Math.floor(hit.point.x / CELL), gz = Math.floor(hit.point.z / CELL);
      var lv = Math.max(0, Math.round(hit.point.y / H - 0.45));
      target = at(cellKey(gx, gz, lv, 'foundation')) || at(cellKey(gx, gz, lv, 'floor')) || at(cellKey(gx, gz, 0, 'foundation'));
      if (!target) { toast('这一格没什么可拆的'); return false; }
    }
    pushHistory();
    removePiece(target);
    snd('break'); refreshCost();
    return true;
  }
  function walkTemplate() {
    if (!walk.on) return false;
    var gx = Math.floor(walk.x / CELL), gz = Math.floor(walk.z / CELL);
    var n = 1;                                   // 3×3，中心就是你脚下这一格
    pushHistory();
    var made = 0;
    for (var x = gx - n; x <= gx + n; x++) {
      for (var z = gz - n; z <= gz + n; z++) {
        if (at(cellKey(x, z, 0, 'foundation'))) continue;
        if (addPiece({ kind: 'foundation', x: x, z: z, l: 0, g: wbGrade, d: 0, t: 0 })) made++;
      }
    }
    var d = Math.abs(-Math.sin(walk.yaw)) >= Math.abs(-Math.cos(walk.yaw))
      ? (-Math.sin(walk.yaw) >= 0 ? 1 : 3) : (-Math.cos(walk.yaw) >= 0 ? 2 : 0);
    var ring = [];
    for (var i = -n; i <= n; i++) ring.push([gx + i, gz - n, 0], [gx + i, gz + n, 2], [gx - n, gz + i, 1], [gx + n, gz + i, 3]);
    ring.forEach(function (c) {
      var dd = c[2], kind = (dd === d && (c[0] === gx || c[1] === gz)) ? 'doorway' : 'wall';
      if (at(wallKey(c[0], c[1], 0, dd))) return;
      if (addPiece({ kind: kind, x: c[0], z: c[1], l: 0, g: wbGrade, d: dd, t: 0 })) made++;
    });
    recomputeSupport(); refreshCost(); snd('place');
    toast(made ? '套上 3×3 小屋，' + made + ' 块' : '这里已经有一套了');
    return made > 0;
  }
  (function bindWalkBuild() {
    var pb = document.getElementById('wbPlace'), bb = document.getElementById('wbBreak');
    if (!pb || !bb) return;
    function hold(btn, fn, gap, auto) {
      btn.addEventListener('pointerdown', function (e) {
        e.preventDefault(); wbAuto = !!auto; fn();
        clearInterval(wbHold);
        wbHold = setInterval(fn, gap);
      });
      ['pointerup', 'pointercancel', 'pointerleave'].forEach(function (ev) {
        btn.addEventListener(ev, function () { clearInterval(wbHold); wbHold = 0; wbAuto = false; });
      });
    }
    pb.addEventListener('pointerdown', function () { setHeld('hammer'); });
    bb.addEventListener('pointerdown', function () { setHeld('hammer'); });
    hold(pb, walkPlace, 170, true);   // 按住不放就一路往里堆，满格自动推进
    hold(bb, walkBreak, 200, false);
    var bl = document.getElementById('wbBlast');
    if (bl) bl.onclick = function () { walkBlast(); setHeld('bomb'); };
    var tp = document.getElementById('wbTpl');
    if (tp) tp.onclick = function () { walkTemplate(); };
    document.getElementById('wbPart').onclick = function () {
      wbIdx = (wbIdx + 1) % wbParts.length; wbRefresh(); wbRemember();
      toast('构件：' + WB_NAME[wbParts[wbIdx]]);
    };
    document.getElementById('wbGrade').onclick = function () {
      wbGrade = wbGrade >= 4 ? 1 : wbGrade + 1; wbRefresh(); wbRemember();
      toast('材质：' + WB_GRADE[wbGrade]);
    };
    document.getElementById('wbUndo').onclick = function () { undo(); };
    wbRefresh();
  })();

  document.getElementById('walkUp').onclick = function () { walkChangeLevel(1); };
  document.getElementById('walkDown').onclick = function () { walkChangeLevel(-1); };
  document.getElementById('walkExit').onclick = function () { exitWalk(); };

  // ---------------- UI ----------------
  var $ = function (s) { return document.querySelector(s); };
  var toastEl = $('#toast'), toastT = 0;
  function toast(msg) {
    msg = tr(msg);
    toastEl.textContent = msg; toastEl.classList.add('on');
    clearTimeout(toastT); toastT = setTimeout(function () { toastEl.classList.remove('on'); }, 1900);
  }
  // 1.37.0（#3737）：记住最后一张面板，屏幕尺寸一变（折叠屏展开/横竖屏切换）就按新尺寸重排，
  // 面板不关、里面填的数字也不丢——折叠屏折一下不用重新点一遍
  var sheetLast = null;
  function openSheet(html) {
    sheetLast = html; $('#sheetBox').innerHTML = html; $('#sheet').classList.add('on');
    if (LANG === 'en') { try { walkI18n(document.getElementById('sheetBox')); } catch (e) {} }
  }
  function closeSheet() { try { fixScanStop(); } catch (e) { } sheetLast = null; $('#sheet').classList.remove('on'); }
  function sheetRedraw() {
    var box = document.getElementById('sheetBox');
    if (!box || !sheetLast || document.getElementById('sheet').className.indexOf('on') < 0) return false;
    var els = box.querySelectorAll('input,select'), vals = [], i;
    for (i = 0; i < els.length; i++) vals.push({ v: els[i].value, c: els[i].checked, ty: els[i].type });
    var sc = box.scrollTop;
    box.innerHTML = sheetLast;
    var e2 = box.querySelectorAll('input,select');
    for (i = 0; i < e2.length && i < vals.length; i++) {
      if (vals[i].ty === 'checkbox' || vals[i].ty === 'radio') e2[i].checked = vals[i].c; else e2[i].value = vals[i].v;
    }
    box.scrollTop = sc;
    return true;
  }
  $('#sheet').addEventListener('click', function (e) { if (e.target.id === 'sheet') closeSheet(); });

  // 线性图标（24 网格，stroke 由 CSS 控制）
  var ICON = {
    foundation: '<rect x="4" y="12" width="16" height="7" rx="1.6"/>',
    pillar: '<rect x="9.6" y="3.4" width="4.8" height="17.2" rx="1.2"/><path d="M7.4 6.6h9.2M7.4 17.4h9.2"/>',
    tri: '<path d="M12 5.5 19.5 19h-15z"/>',
    wall: '<rect x="5" y="6.5" width="14" height="11" rx="1.6"/><path d="M5 12h14"/>',
    doorway: '<path d="M6.5 20V7.5h11V20"/><path d="M3.5 20h17"/>',
    door: '<rect x="7.5" y="4.5" width="9" height="15" rx="1.6"/><circle cx="14" cy="12" r="1"/>',
    window: '<rect x="4" y="6.5" width="16" height="11" rx="1.6"/><path d="M12 6.5v11M4 12h16"/>',
    floor: '<rect x="4" y="9" width="16" height="6" rx="1.6"/><path d="M4 12h16"/>',
    stairs: '<path d="M4 19h4.2v-4.2h4.2V10.6h4.2V6.4H20"/>',
    roof: '<path d="M4 14 12 6.2 20 14"/><path d="M6.5 19h11"/>',
    tc: '<rect x="6" y="4.5" width="12" height="15" rx="2"/><path d="M9.5 9.5h5M9.5 14h5"/>',
    box: '<rect x="4" y="7" width="16" height="12.5" rx="1.6"/><path d="M4 11h16"/>',
    turret: '<circle cx="11" cy="14.5" r="4"/><path d="M11 10.5V5h5"/>',
    trap: '<circle cx="12" cy="15" r="5.4"/><path d="M12 9.6V5.2M9.1 11.4 6.4 8M14.9 11.4 17.6 8"/>'
  };
  function ico(k) { return '<svg viewBox="0 0 24 24">' + (ICON[k] || ICON.foundation) + '</svg>'; }

  function buildParts() {
    var box = $('#parts');
    box.innerHTML = '';
    PARTS.forEach(function (p) {
      var b = document.createElement('button');
      b.className = 'part' + (p.k === curPart ? ' on' : '');
      b.dataset.k = p.k;
      b.innerHTML = ico(p.k) + '<span>' + p.n + '</span>' + (p.k === 'tri' ? '<small id="triDir">朝向 1</small>' : '');
      b.onclick = function () {
        if (p.k === 'tri' && curPart === 'tri') {   // 再点一次 = 换朝向
          var tn = Date.now();
          if (tn - triClickAt < 330) return;        // #3830：双击只转一格，别一下转两格
          triClickAt = tn;
          curTri = (curTri + 1) % 4;
          var sd = document.getElementById('triDir');
          if (sd) sd.textContent = '朝向 ' + (curTri + 1);
          toast('三角朝向 ' + (curTri + 1) + '/4');
          return;
        }
        // 1.20.0（清单 #2830）：每种构件记住上次用的材质
        if (!isDeploy(curPart)) { gradeMemo[curPart] = curGrade; saveGradeMemo(); }
        curPart = p.k; tool = 'place';
        if (!isDeploy(curPart)) {
          curGrade = gradeMemo[curPart] != null ? gradeMemo[curPart] : 1;
          buildGrades();
        }
        document.querySelectorAll('.part').forEach(function (x) { x.classList.remove('on'); });
        b.classList.add('on');
        document.querySelectorAll('.tools button').forEach(function (x) { x.classList.remove('on'); });
        if (p.k === 'tri') toast('三角地基：再点一次换朝向');
      };
      box.appendChild(b);
    });
    // 1.50.0（#3843 #3844）：门洞 / 直梯 / 转梯 预设
    var PRE = [['door3', '门洞×3'], ['stair', '直梯×3'], ['turn', '转梯']];
    for (var pi = 0; pi < PRE.length; pi++) {
      (function (pr) {
        var pb = document.createElement('button');
        pb.className = 'part' + (PRESET.on === pr[0] ? ' on' : '');
        var psvg = pr[0] === 'door3'
          ? '<svg viewBox="0 0 24 24"><path d="M4 20V8.5h5.6V20M14.4 20V8.5H20V20"/><path d="M3 20h18"/></svg>'
          : pr[0] === 'stair'
            ? '<svg viewBox="0 0 24 24"><path d="M4 19.5h4.2v-4.4h4.2v-4.4h4.2V6.3H20"/></svg>'
            : '<svg viewBox="0 0 24 24"><path d="M4 19.5h4.2v-4.4h4.2"/><path d="M12.4 15.1h4.2v-4.4H20"/></svg>';
        pb.innerHTML = psvg + '<span>' + pr[1] + '</span>';
        pb.onclick = function () { presetBtnGo(pr[0]); buildParts(); };
        box.appendChild(pb);
      })(PRE[pi]);
    }
  }
  function buildDeploys() {
    var box = $('#deploys');
    box.innerHTML = '';
    DEPLOY.forEach(function (d) {
      var b = document.createElement('button');
      b.className = 'part' + (d.k === curPart ? ' on' : '');
      b.dataset.k = d.k;
      b.innerHTML = ico(d.k) + '<span>' + d.n + '</span><small>' + d.hp + ' HP</small>';
      b.onclick = function () {
        if (!isDeploy(curPart)) { gradeMemo[curPart] = curGrade; saveGradeMemo(); }
        curPart = d.k; tool = 'place';
        document.querySelectorAll('.part').forEach(function (x) { x.classList.remove('on'); });
        b.classList.add('on');
        toast(d.n + '：' + d.note + ' · ' + d.hp + ' HP');
      };
      box.appendChild(b);
    });
  }
  // 1.25.0（清单 #3626 / #3634）：模板先算「这栋要多少料、多少硫当量」，再让人决定盖不盖
  var TPL_BUD = {};
  function mmssOf(t) { t = Math.max(0, Math.round(t)); return Math.floor(t / 60) + ':' + ('0' + (t % 60)).slice(-2); }

  // ---------------- 1.40.0（#3757–#3764）：模板库升级 ----------------
  var TPLQ = { q: '', tag: 'all', onlyWall: false, lvFrom: 0, lvTo: 99 };
  var TPL_SNAP = {};
  var TPH = {};
  var TPL_CHIPS = [
    { k: 'all', n: '全部' }, { k: 'hot', n: '本周热门' },
    { k: 'wood', n: '木屋' }, { k: 'stone', n: '石屋' }, { k: 'metal', n: '金属' },
    { k: 'trap', n: '带陷阱' }, { k: 'two', n: '双层' }, { k: 'garage', n: '车库' },
    { k: 'p12', n: '1-2 人' }, { k: 'p34', n: '3-4 人' },
    { k: 'cheap', n: '≤1 万硫' }, { k: 'big', n: '≥2.5 万硫' },
    { k: 'd1', n: '简单' }, { k: 'd2', n: '中等' }, { k: 'd3', n: '硬核' },
    { k: '__lib', n: '房型库 ★' }
  ];
  function tphLoad() {
    TPH = {};
    try {
      var j = JSON.parse(localStorage.getItem('ik_h3d_tphit') || '{}');
      var cut = Date.now() - 7 * 864e5;
      Object.keys(j).forEach(function (k) {
        var v = j[k];
        if (v && v.t > cut && v.n > 0) TPH[k] = v;
      });
    } catch (err) {}
  }
  function tphSave() { try { localStorage.setItem('ik_h3d_tphit', JSON.stringify(TPH)); } catch (err) {} }
  function tplHit(k) {
    var v = TPH[k] || { n: 0, t: 0 };
    v.n++; v.t = Date.now(); TPH[k] = v; tphSave();
  }
  function tplHotN(k) { return (TPH[k] && TPH[k].n) || 0; }
  function tplMatch(t) {
    var q = (TPLQ.q || '').trim();
    if (q) {
      var hay = (t.n + ' ' + t.d + ' ' + (t.pros || '') + ' ' + (t.cons || '') + ' ' + (t.tag || []).join(' ')).toLowerCase();
      if (hay.indexOf(q.toLowerCase()) < 0) return false;
    }
    var g = TPLQ.tag;
    if (!g || g === 'all' || g === 'hot') return true;
    if (g === 'p12') return t.pplMin <= 2 && t.pplMax <= 3 && t.pplMin <= 2;
    if (g === 'p34') return t.pplMax >= 3;
    if (g === 'cheap') return (t.sul || 0) <= 10000;
    if (g === 'big') return (t.sul || 0) >= 25000;
    if (g === 'd1') return (t.dif || 2) === 1;
    if (g === 'd2') return (t.dif || 2) === 2;
    if (g === 'd3') return (t.dif || 2) === 3;
    return (t.tag || []).indexOf(g) >= 0;
  }
  function tplVisible() {
    var list = TPL.filter(tplMatch);
    if (TPLQ.tag === 'hot') {
      list = list.slice().sort(function (a, b) { return tplHotN(b.k) - tplHotN(a.k); });
    }
    return list;
  }
  function tplBars() {
    var bar = document.getElementById('tplBar');
    var chips = document.getElementById('tplChips');
    var inp = document.getElementById('tplQ');
    var clr = document.getElementById('tplQClear');
    if (!bar || !chips || !inp) return;
    if (!chips.dataset.on) {
      chips.dataset.on = '1';
      inp.addEventListener('input', function () {
        TPLQ.q = inp.value;
        if (TPLQ.q && TPLQ.tag === 'all') {}
        buildTpl();
      });
      clr.onclick = function () { inp.value = ''; TPLQ.q = ''; buildTpl(); };
    }
    chips.innerHTML = TPL_CHIPS.map(function (c) {
      return '<button data-tg="' + c.k + '" class="' + (TPLQ.tag === c.k ? 'on' : '') + '">' + c.n + '</button>';
    }).join('');
    [].forEach.call(chips.querySelectorAll('button'), function (b) {
      b.onclick = function () {
        if (b.dataset.tg === '__lib') return libSheet();     // 1.45.0（#3801）房型库入口
        TPLQ.tag = b.dataset.tg;
        buildTpl();
      };
    });
  }
  function tplSnap(k) {
    if (TPL_SNAP[k]) return TPL_SNAP[k];
    var snap = snapshot(), hLen = history.length, fLen = future.length;
    tplBuild(k, true);                       // 静默生成，只取块
    var arr = JSON.parse(snapshot());
    restore(snap);
    history.length = hLen; future.length = fLen;
    refreshHud(); refreshCost();
    TPL_SNAP[k] = arr;
    return arr;
  }

  // ---------------- 1.41.0（#3765–#3772）：套到指定位置 / 部分套用 / 只套墙 / 存图 ----------------
  var TPLP = { on: false, k: null, snap: [], grp: null, minX: 0, minZ: 0 };
  function tplScope() {
    var arr = tplSnap(TPLQ.open) || [];
    return arr.filter(function (a) {
      if (TPLQ.onlyWall && isDeploy(a[0])) return false;
      var l = a[3] | 0;
      return l >= TPLQ.lvFrom && l <= TPLQ.lvTo;
    });
  }
  function tplScopeSet(a, b) {
    if (a < 0) { TPLQ.lvFrom = 0; TPLQ.lvTo = 99; }
    else { TPLQ.lvFrom = a; TPLQ.lvTo = b; }
    tplScopeRender();
  }
  function tplScopeWall() { TPLQ.onlyWall = !TPLQ.onlyWall; tplScopeRender(); }
  function tplScopeRender() {
    var box = document.getElementById('pjScope');
    if (!box) return;
    var arr = tplSnap(TPLQ.open) || [];
    var lvs = {};
    arr.forEach(function (a) { lvs[a[3] | 0] = 1; });
    var keys = Object.keys(lvs).map(Number).sort(function (a, b) { return a - b; });
    var all = (TPLQ.lvFrom === 0 && TPLQ.lvTo === 99);
    var h = '<button class="' + (all ? 'on' : '') + '" onclick="window.__h3d.tplScopeSet(-1,-1)">整栋</button>';
    keys.forEach(function (l) {
      var on = (TPLQ.lvFrom === l && TPLQ.lvTo === l);
      h += '<button class="' + (on ? 'on' : '') + '" onclick="window.__h3d.tplScopeSet(' + l + ',' + l + ')">' +
        (l === 0 ? '只一层' : '只 ' + (l + 1) + ' 层') + '</button>';
    });
    h += '<button class="' + (TPLQ.onlyWall ? 'on' : '') + '" onclick="window.__h3d.tplScopeWall()">' +
      (TPLQ.onlyWall ? '不带部署 ✔' : '不带部署') + '</button>';
    box.innerHTML = h;
    var cnt = tplScope().length;
    var tip = document.getElementById('pjScopeTip');
    if (tip) tip.textContent = '按这个范围套 ' + cnt + ' 段构件 · 整栋 ' + arr.length + ' 段';
  }
  function tplPlaceStart() {
    var arr = tplScope();
    if (!arr.length) { err('E-SCOPE'); return; }
    closeSheet();
    TPLP.on = true; TPLP.k = TPLQ.open; TPLP.snap = arr;
    var mnx = 1e9, mnz = 1e9, mxx = -1e9, mxz = -1e9;
    arr.forEach(function (a) {
      mnx = Math.min(mnx, a[1]); mxx = Math.max(mxx, a[1]);
      mnz = Math.min(mnz, a[2]); mxz = Math.max(mxz, a[2]);
    });
    TPLP.minX = mnx; TPLP.minZ = mnz;
    hideGhost();
    tplpGhost();
    if (!document.getElementById('placeCancel')) {
      var b = document.createElement('button');
      b.id = 'placeCancel';
      b.textContent = LANG === 'en' ? 'Cancel' : '取消放置';
      b.style.cssText = 'position:fixed;left:50%;transform:translateX(-50%);' +
        'bottom:calc(env(safe-area-inset-bottom,0px) + 152px);z-index:80;height:40px;padding:0 18px;' +
        'border:0;border-radius:12px;background:rgba(255,110,80,.94);color:#fff;font-size:12.5px;' +
        'box-shadow:0 6px 20px rgba(0,0,0,.35)';
      b.onclick = function () { tplpEnd(); toast('已取消放置'); };
      document.body.appendChild(b);
    }
    // 1.43.0（#3783）：长句拆短，英文更易读
    if (LANG === 'en') toast('Tap ground to place · ' + (mxx - mnx + 1) + '×' + (mxz - mnz + 1) + ' cells · green = landing');
    else toast('点地面放下 · ' + (mxx - mnx + 1) + '×' + (mxz - mnz + 1) + ' 格 · 绿框是落点');
  }
  function tplpKillGhost() {
    if (TPLP.grp) {
      try { scene.remove(TPLP.grp); } catch (err) {}
      TPLP.grp = null;
    }
  }
  function tplpGhost() {
    tplpKillGhost();
    var g = new THREE.Group();
    TPLP.snap.forEach(function (a) {
      var p = { kind: a[0], x: a[1], z: a[2], l: a[3], g: a[4], d: a[5] | 0 };
      var q = posOf(p);
      var sz = [CELL, H, CELL];
      if (p.kind === 'foundation' || p.kind === 'floor' || p.kind === 'roof' || p.kind === 'tri') sz = [CELL, .3, CELL];
      else if (p.kind === 'wall' || p.kind === 'doorway' || p.kind === 'window' || p.kind === 'door') sz = [CELL, H, .3];
      else if (p.kind === 'ladder') sz = [.8, H, .4];
      else if (isDeploy(p.kind)) sz = [.9, .9, .9];
      var geo = new THREE.BoxGeometry(sz[0], sz[1], sz[2]);
      var ln = new THREE.LineSegments(new THREE.EdgesGeometry(geo),
        new THREE.LineBasicMaterial({ color: 0x6bffb0, transparent: true, opacity: .8 }));
      ln.position.set(q.x, q.y, q.z);
      ln.rotation.y = q.rot || 0;
      g.add(ln);
    });
    scene.add(g);
    TPLP.grp = g;
  }
  function tplpAt(cx, cy) {
    var hit = pick(cx, cy);
    if (!hit || !hit.point) return null;
    return { gx: Math.floor(hit.point.x / CELL), gz: Math.floor(hit.point.z / CELL) };
  }
  function tplpHover(cx, cy) {
    if (!TPLP.on || !TPLP.grp) return;
    var a = tplpAt(cx, cy);
    if (!a) return;
    TPLP.grp.position.set((a.gx - TPLP.minX) * CELL, 0, (a.gz - TPLP.minZ) * CELL);
  }
  function tplpDrop(cx, cy) {
    var a = tplpAt(cx, cy);
    if (!a) { err('E-GROUND'); return; }
    var dx = a.gx - TPLP.minX, dz = a.gz - TPLP.minZ;
    var snap = TPLP.snap.slice();
    pushHistory();
    var n = 0;
    snap.forEach(function (b) {
      if (addPiece({ kind: b[0], x: b[1] + dx, z: b[2] + dz, l: b[3], g: b[4], d: b[5] | 0, t: b[6] | 0 }, true)) n++;
    });
    recomputeSupport(); refreshCost(); focusBase();
    tplpEnd();
    if (LANG === 'en') toast('Placed ' + n + '/' + snap.length + ' blocks' + (n < snap.length ? ' · rest out of range' : ''));
    else toast('已放下 ' + n + '/' + snap.length + ' 块' + (n < snap.length ? '（出界或重叠的跳过了）' : ''));
  }
  function tplpEnd() {
    TPLP.on = false;
    tplpKillGhost();
    var b = document.getElementById('placeCancel');
    if (b) b.remove();
  }
  function tplSavePng() {
    var cv = document.getElementById('pjCv');
    if (!cv) return;
    try {
      var a = document.createElement('a');
      a.download = 'house3d-' + (TPLQ.open || 'plan') + '.png';
      a.href = cv.toDataURL('image/png');
      document.body.appendChild(a); a.click(); a.remove();
      toast('平面图已导出到下载目录');
    } catch (err) { toast('导出失败：' + (err.message || err)); }
  }

  function tplDetail(k) {
    tplHit(k);
    var t = TPL.filter(function (x) { return x.k === k; })[0];
    if (!t) return;
    var b = tplBudget(k);
    TPLQ.open = k; TPLQ.lv = 0;
    var h = '<h3>' + tplName(t) + ' <span style="font-size:10px;color:#8fa0b8;font-weight:400">v' + (t.v || '1.0') + '</span></h3>' +
      '<div class="pjhd">' + (LANG === 'en'
        ? tplField(t, 'ppl') + ' · ' + b.blocks + ' blocks · ≈' + fmtN(b.sul) + ' sulfur · solo ' + mmssOf(b.sec) + ' · ' +
          new Array(4).join('★').slice(0, (t.dif || 2)) + '☆☆☆'.slice(0, 3 - (t.dif || 2))
        : (t.ppl || '') + ' · ' + b.blocks + ' 块 · ≈' + fmtN(b.sul) + ' 硫 · 单人 ' + mmssOf(b.sec) + ' · 难度 ' +
          new Array(4).join('★').slice(0, (t.dif || 2)) + '☆☆☆'.slice(0, 3 - (t.dif || 2))) + '</div>' +
      '<div style="font-size:11px;color:#9fb0c8;line-height:1.7;margin-bottom:6px">' +
      (LANG === 'en'
        ? 'Pros: ' + tplField(t, 'pros') + '<br>Cons: ' + tplField(t, 'cons') + '<br>' + tplField(t, 'd')
        : '优点：' + (t.pros || '—') + '<br>缺点：' + (t.cons || '—') + '<br>' + t.d) + '</div>' +
      '<div class="pjlv" id="pjLv"></div>' +
      '<canvas class="pjcv" id="pjCv" width="680" height="470"></canvas>' +
      '<div style="display:flex;align-items:center;gap:6px;margin:2px 0 0">' +
      '<span style="font-size:11px;color:#8fa0b8">套用范围</span>' +
      '<div class="pjlv" id="pjScope" style="margin:0"></div></div>' +
      '<div class="pjhd" id="pjScopeTip" style="margin:4px 0 8px"></div>' +
      '<div class="sugg" id="pjSugg"></div>' +
      '<div class="row"><button onclick="window.__h3d.tplGo()">原地套</button>' +
      '<button class="pri" onclick="window.__h3d.tplPlaceStart()">点场地放</button></div>' +
      '<div class="row"><button onclick="window.__h3d.tplSaveAs()">存为我的模板</button>' +
      '<button class="sb" onclick="window.__h3d.tplSavePng()">存平面图</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
    tplLvRender();
  }
  function tplLvRender() {
    var arr = tplSnap(TPLQ.open) || [];
    var lvs = {};
    arr.forEach(function (a) { lvs[a[3] | 0] = 1; });
    var keys = Object.keys(lvs).map(Number).sort(function (a, b) { return a - b; });
    var box = document.getElementById('pjLv');
    if (box) {
      box.innerHTML = keys.map(function (l) {
        return '<button class="' + (TPLQ.lv === l ? 'on' : '') + '" onclick="window.__h3d.tplLv(' + l + ')">' +
          (l === 0 ? '一层' : l === 1 ? '二层' : l + 1 + ' 层') + '</button>';
      }).join('') + '<button onclick="window.__h3d.tplLv(9)">全部层</button>';
    }
    pjDraw();
    tplScopeRender();
    pjSuggRender();
  }
  function tplLv(l) { TPLQ.lv = l; tplLvRender(); }
  function pjDraw() {
    var cv = document.getElementById('pjCv');
    if (!cv) return;
    var arr = tplSnap(TPLQ.open) || [];
    var xs = [], zs = [];
    arr.forEach(function (a) { xs.push(a[1]); zs.push(a[2]); });
    if (!xs.length) return;
    var mnx = Math.min.apply(null, xs) - 0.7, mxx = Math.max.apply(null, xs) + 1.7;
    var mnz = Math.min.apply(null, zs) - 0.7, mxz = Math.max.apply(null, zs) + 1.7;
    // 画布高度跟着房型长宽比走，别留一大片空
    var bw = mxx - mnx, bh = mxz - mnz;
    cv.height = Math.round(Math.min(560, Math.max(230, (cv.width - 60) * bh / bw + 56)));
    var ctx = cv.getContext('2d');
    var W = cv.width, H = cv.height;
    ctx.clearRect(0, 0, W, H);
    var cs = Math.min((W - 60) / (mxx - mnx), (H - 60) / (mxz - mnz));
    var ox = (W - (mxx - mnx) * cs) / 2, oz = (H - (mxz - mnz) * cs) / 2;
    function X(x) { return ox + (x - mnx) * cs; }
    function Z(z) { return oz + (z - mnz) * cs; }
    var showAll = TPLQ.lv === 9;
    var enD = LANG === 'en';
    var pjNote = enD
      ? '1 cell = 3m · ' + Math.round(mxx - mnx - 1) + ' × ' + Math.round(mxz - mnz - 1) + ' cells'
      : '1 格 = 3m · 横向 ' + Math.round(mxx - mnx - 1) + ' × 纵深 ' + Math.round(mxz - mnz - 1) + ' 格';
    // 底：地基/楼板
    arr.forEach(function (a) {
      var lv = a[3] | 0;
      if (!showAll && lv !== TPLQ.lv) return;
      var k = a[0];
      if (k !== 'foundation' && k !== 'floor' && k !== 'platform') return;
      var x = X(a[1]), z = Z(a[2]);
      ctx.fillStyle = k === 'foundation' ? 'rgba(46,62,80,.98)' : (lv ? 'rgba(88,116,146,.5)' : 'rgba(46,62,80,.75)');
      ctx.fillRect(x + 1, z + 1, cs - 2, cs - 2);
      ctx.strokeStyle = 'rgba(170,205,240,.10)';
      ctx.lineWidth = 1;
      ctx.strokeRect(x + 1, z + 1, cs - 2, cs - 2);
    });
    var GC = { 0: '#e0ab6c', 1: '#e7b878', 2: '#c6d4e3', 3: '#9fb6cc', 4: '#8290a0', '-1': '#c6d4e3' };
    // 墙 / 门 / 窗
    arr.forEach(function (a) {
      var lv = a[3] | 0, k = a[0];
      if (!showAll && lv !== TPLQ.lv) return;
      var x = X(a[1]), z = Z(a[2]), d = a[5] | 0, col = GC[a[4] == null ? 2 : a[4]] || '#9aa9ba';
      var x2 = x + cs, z2 = z + cs, lw = Math.max(4, cs * 0.17);
      ctx.lineCap = 'round';
      if (k === 'wall') {
        ctx.strokeStyle = col; ctx.lineWidth = lw;
        ctx.beginPath();
        if (d === 0) { ctx.moveTo(x, z); ctx.lineTo(x2, z); }
        else if (d === 2) { ctx.moveTo(x, z2); ctx.lineTo(x2, z2); }
        else if (d === 3) { ctx.moveTo(x, z); ctx.lineTo(x, z2); }
        else { ctx.moveTo(x2, z); ctx.lineTo(x2, z2); }
        ctx.stroke();
      } else if (k === 'doorway' || k === 'door') {
        ctx.strokeStyle = k === 'door' ? '#c8763f' : 'rgba(200,118,63,.55)';
        ctx.lineWidth = lw;
        ctx.setLineDash(k === 'door' ? [] : [cs * .22, cs * .18]);
        ctx.beginPath();
        if (d === 0) { ctx.moveTo(x, z); ctx.lineTo(x2, z); }
        else if (d === 2) { ctx.moveTo(x, z2); ctx.lineTo(x2, z2); }
        else if (d === 3) { ctx.moveTo(x, z); ctx.lineTo(x, z2); }
        else { ctx.moveTo(x2, z); ctx.lineTo(x2, z2); }
        ctx.stroke();
        ctx.setLineDash([]);
        // 1.41.0（#3772）：门朝向箭头，指在墙外侧
        if (k === 'door') {
          var mmx = (d === 0 || d === 2) ? (x + x2) / 2 : (d === 3 ? x + cs * .1 : x2 - cs * .1);
          var mmz = (d === 0 || d === 2) ? (d === 0 ? z + cs * .1 : z2 - cs * .1) : (z + z2) / 2;
          var ax = (d === 3 ? -1 : (d === 1 ? 1 : 0)), az = (d === 0 ? -1 : (d === 2 ? 1 : 0));
          var LL = cs * .34;
          ctx.fillStyle = '#ffb27a';
          ctx.beginPath();
          ctx.moveTo(mmx + ax * LL, mmz + az * LL);
          ctx.lineTo(mmx - ax * LL * .5 + az * LL * .5, mmz - az * LL * .5 + ax * LL * .5);
          ctx.lineTo(mmx - ax * LL * .5 - az * LL * .5, mmz - az * LL * .5 - ax * LL * .5);
          ctx.closePath();
          ctx.fill();
        }
      } else if (k === 'window') {
        ctx.strokeStyle = '#6fd3ff'; ctx.lineWidth = Math.max(2, lw * .8);
        ctx.beginPath();
        if (d === 0) { ctx.moveTo(x + cs * .2, z); ctx.lineTo(x2 - cs * .2, z); }
        else if (d === 2) { ctx.moveTo(x + cs * .2, z2); ctx.lineTo(x2 - cs * .2, z2); }
        else if (d === 3) { ctx.moveTo(x, z + cs * .2); ctx.lineTo(x, z2 - cs * .2); }
        else { ctx.moveTo(x2, z + cs * .2); ctx.lineTo(x2, z2 - cs * .2); }
        ctx.stroke();
      }
    });
    // 部署
    arr.forEach(function (a) {
      var lv = a[3] | 0, k = a[0];
      if (!showAll && lv !== TPLQ.lv) return;
      if (k !== 'tc' && k !== 'box' && k !== 'turret' && k !== 'trap') return;
      var cx = X(a[1]) + cs / 2, cz = Z(a[2]) + cs / 2, r = cs * .22;
      ctx.beginPath();
      ctx.arc(cx, cz, r, 0, Math.PI * 2);
      ctx.fillStyle = k === 'tc' ? '#ffffff' : k === 'box' ? '#ff9e5e' : k === 'turret' ? '#ff6b6b' : '#ffd45e';
      ctx.fill();
      if (k === 'tc') {
        ctx.strokeStyle = '#1a2430'; ctx.lineWidth = 2; ctx.stroke();
      }
    });
    ctx.fillStyle = 'rgba(160,180,200,.75)';
    ctx.font = '16px system-ui';
    ctx.fillText(enD
      ? (showAll ? 'All floors stacked' : 'Floor ' + ((TPLQ.lv | 0) + 1) + ' plan')
      : (showAll ? '全部层叠看' : (TPLQ.lv === 0 ? '一层俯视' : (TPLQ.lv + 1) + ' 层俯视')), 16, 26);
    ctx.fillStyle = 'rgba(150,172,196,.62)';
    ctx.font = '15px system-ui';
    ctx.textAlign = 'right';
    ctx.fillText(pjNote, W - 14, H - 12);
    ctx.textAlign = 'left';
  }
  function tplSuggList(k) {
    var t = TPL.filter(function (x) { return x.k === k; })[0] || {};
    var tag = t.tag || [];
    var out = [];
    var enS = LANG === 'en';
    if (tag.indexOf('trap') < 0) out.push(enS ? { id: 'trap', t: 'Add 2 traps at the door', d: 'they step on it first' } : { id: 'trap', t: '门口补 2 个陷阱', d: '贴门炸门的人先踩' });
    if (tag.indexOf('two') < 0) out.push(enS ? { id: 'floor', t: 'Add a slab as a sniper spot', d: 'look over the wall' } : { id: 'floor', t: '加一层楼板当狙击位', d: '站高处看墙外' });
    out.push(enS ? { id: 'door', t: 'Swap the door to metal', d: 'soaks 2 more C4' } : { id: 'door', t: '外门换金属门', d: '多扛 2 发 C4' });
    out.push(enS ? { id: 'box', t: 'Add 2 more boxes', d: 'spread the loot' } : { id: 'box', t: '再放 2 个箱子', d: '分散物资，别一锅端' });
    return out.slice(0, 3);
  }
  function pjSuggRender() {
    var box = document.getElementById('pjSugg');
    if (!box) return;
    var list = tplSuggList(TPLQ.open);
    box.innerHTML = '<div style="font-size:10px;color:#8fa0b8;margin:10px 0 0">一键改造建议</div>' +
      list.map(function (s) {
        return '<button onclick="window.__h3d.tplFix(\'' + s.id + '\')" class="' + (TPLQ.fixed && TPLQ.fixed[s.id] ? 'done' : '') + '">' +
          '<span>' + s.t + '</span><b>' + (TPLQ.fixed && TPLQ.fixed[s.id] ? '已加' : '套用') + '</b></button>';
      }).join('');
  }
  function tplFix(id) {
    var k = TPLQ.open;
    tplBuild(k, true);
    TPLQ.fixed = TPLQ.fixed || {};
    if (id === 'trap') {
      var doors = state.pieces.filter(function (p) { return p.kind === 'door'; });
      doors.slice(0, 2).forEach(function (p) {
        var d = p.d | 0, ox = d === 3 ? -1 : (d === 1 ? 1 : 0), oz = d === 0 ? -1 : (d === 2 ? 1 : 0);
        var tx = p.x + ox, tz = p.z + oz;
        addPiece({ kind: 'trap', x: tx, z: tz, l: 0, g: 2, d: 0 }, true);
        addPiece({ kind: 'trap', x: tx + (ox || 1), z: tz + (oz ? 0 : 1), l: 0, g: 2, d: 0 }, true);
      });
      if (!doors.length) {
        addPiece({ kind: 'trap', x: 1, z: 1, l: 0, g: 2, d: 0 }, true);
        addPiece({ kind: 'trap', x: 2, z: 1, l: 0, g: 2, d: 0 }, true);
      }
    } else if (id === 'floor') {
      var cells = {};
      state.pieces.forEach(function (p) {
        if (p.l === 0 && (p.kind === 'foundation' || p.kind === 'floor')) cells[p.x + ',' + p.z] = 1;
      });
      Object.keys(cells).forEach(function (c) {
        var xy = c.split(',');
        addPiece({ kind: 'floor', x: +xy[0], z: +xy[1], l: 1, g: 2, d: 0 }, true);
      });
    } else if (id === 'door') {
      state.pieces.forEach(function (p) { if (p.kind === 'door') p.g = 3; });
    } else if (id === 'box') {
      addPiece({ kind: 'box', x: 0, z: 0, l: 0, g: -1, d: 0 }, true);
      addPiece({ kind: 'box', x: 2, z: 2, l: 0, g: -1, d: 0 }, true);
    }
    TPLQ.fixed[id] = 1;
    recomputeSupport(); refreshCost(); focusBase();
    toast('已套用：' + (tplSuggList(k).filter(function (s) { return s.id === id; })[0] || {}).t);
    pjSuggRender();
  }
  function tplGo() {
    var k = TPLQ.open;
    closeSheet();
    tplBuild(k);
  }
  function tplSaveAs() {
    var k = TPLQ.open;
    closeSheet();
    tplBuild(k, true);
    myTplSaveSheet();
  }

  function tplBudget(k) {
    if (TPL_BUD[k]) return TPL_BUD[k];
    var snap = snapshot(), hLen = history.length, fLen = future.length;
    tplBuild(k);                       // 借真实建房流程量尺寸，量完就撤回
    var rows = planRows(), st = planStats(rows);
    var res = { blocks: st.blocks, hp: st.hp, sul: st.sul, sec: st.sec, mats: st.mats };
    restore(snap);
    history.length = hLen; future.length = fLen;
    _lastCostSul = null;
    refreshHud(); refreshCost();
    TPL_BUD[k] = res;
    return res;
  }
  // ---------------- 1.27.0（清单 #3653 – #3660）：把自家的房子存成模板 ----------------
  var TPL_MY_MAX = 12;
  var TPL_MY = [];
  function loadTplMy() {
    TPL_MY.length = 0;            // 原地清空：对外暴露的引用不能换掉
    try {
      var j = JSON.parse(localStorage.getItem('ik_h3d_mytpl') || '[]');
      if (Array.isArray(j)) {
        j.forEach(function (t) {
          if (t && Array.isArray(t.pieces) && t.pieces.length && t.name && TPL_MY.length < TPL_MY_MAX) TPL_MY.push(t);
        });
      }
    } catch (e) { }
  }
  function saveTplMy() {
    try { localStorage.setItem('ik_h3d_mytpl', JSON.stringify(TPL_MY)); return true; }
    catch (e) { toast('模板库放不下了，先删一两套'); return false; }
  }
  function myTplStats(pieces) {
    var st = { blocks: 0, hp: 0, sec: 0, sul: 0, mats: { wood: 0, stone: 0, metal: 0, hqm: 0 } };
    pieces.forEach(function (a) {
      var kind = a[0], g = Math.max(0, Math.min(4, a[4] | 0));
      if (isDeploy(kind)) return;
      var r = RECIPE[kind] || RECIPE.wall, c = { wood: r.wood, stone: 0, metal: 0, hqm: 0 };
      if (g >= 1) c.wood += r.wood;
      if (g >= 2) c.stone += r.stone;
      if (g >= 3) c.metal += r.metal;
      if (g >= 4) c.hqm += r.hqm;
      st.blocks++;
      st.hp += (GRADES[g] ? GRADES[g].hp : 250);
      st.sec += (BUILD_SEC[g] || 3) + (kind === 'foundation' ? 2 : 0);
      st.sul += matSul(c);
      st.mats.wood += c.wood; st.mats.stone += c.stone; st.mats.metal += c.metal; st.mats.hqm += c.hqm;
    });
    return st;
  }
  function myTplFind(id) {
    for (var i = 0; i < TPL_MY.length; i++) if (String(TPL_MY[i].id) === String(id)) return TPL_MY[i];
    return null;
  }
  function myTplSaveSheet() {
    if (!state.pieces.length) { toast('场上还没有房子，先盖几块'); return; }
    var st = myTplStats(JSON.parse(snapshot()));
    var def = '我的基地 ' + (TPL_MY.length + 1);
    openSheet('<h3>存为模板</h3>' +
      '<div style="font-size:11px;color:#8fa0b8;margin:0 0 8px">把现在这栋存进本机模板库（最多 ' + TPL_MY_MAX + ' 套）· 现在 ' +
      st.blocks + ' 块 · ≈' + fmtN(st.sul) + ' 硫 · 单人 ' + mmssOf(st.sec) + '</div>' +
      '<input id="tplName" style="width:100%;height:40px;border-radius:12px;border:1px solid rgba(255,255,255,.16);' +
      'background:rgba(255,255,255,.05);color:#e8f1ff;font-size:13px;padding:0 10px;outline:none" value="' + def + '">' +
      '<div class="row"><button class="pri" onclick="window.__h3d.myTplSave()">存进模板库</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">取消</button></div>');
    var i = document.getElementById('tplName');
    if (i) { i.focus(); i.select(); }
  }
  function myTplSave() {
    if (!state.pieces.length) { err('E-EMPTY'); return; }
    if (TPL_MY.length >= TPL_MY_MAX) { err('E-TPLMAX'); return; }
    var inp = document.getElementById('tplName');
    var name = String((inp && inp.value) || '').trim() || ('我的基地 ' + (TPL_MY.length + 1));
    var snap = JSON.parse(snapshot());
    var json = JSON.stringify(snap);
    for (var i = 0; i < TPL_MY.length; i++) {
      if (JSON.stringify(TPL_MY[i].pieces) === json) { err('E-EXIST', TPL_MY[i].name); return; }
    }
    var st = myTplStats(snap);
    // 1.41.0（#3768/#3769）：同名再存 = 覆盖，版本号 +1
    var oldT = null;
    for (var q2 = 0; q2 < TPL_MY.length; q2++) if (TPL_MY[q2].name === name.slice(0, 20)) oldT = TPL_MY[q2];
    var newV = oldT ? ((oldT.v || 1) + 1) : 1;
    if (oldT) TPL_MY.splice(TPL_MY.indexOf(oldT), 1);
    TPL_MY.unshift({ id: Date.now(), name: name.slice(0, 20), at: Date.now(), pieces: snap,
      blocks: st.blocks, sul: st.sul, sec: st.sec, v: newV });
    if (!saveTplMy()) { TPL_MY.shift(); return; }
    closeSheet(); buildTpl();
    toast((oldT ? '已覆盖「' : '已存为「') + name.slice(0, 20) + '」v' + newV + ' · ' + st.blocks + ' 块 · ≈' + fmtN(st.sul) + ' 硫');
  }
  function tplMoreSheet() {
    var E = LANG === 'en';
    var h = '<h3>' + (E ? 'Templates' : '模板') + '</h3>' +
      '<div style="font-size:11px;color:#8fa0b8;margin:0 0 8px">' +
      (E ? 'Built-in ones are ready to use; save your own to reuse.' : '内置的是现成的；自己盖的房子可以存进本机模板库反复用') + '</div>' +
      '<div class="row"><button class="pri" onclick="window.__h3d.myTplSaveSheet()">' +
      (E ? '+ Save current as template' : '＋ 存当前房子为模板') + '</button>' +
      '<button onclick="window.__h3d.myTplSheet()">' + (E ? 'Mine' : '我的模板') + ' ' + TPL_MY.length + '</button></div>' +
      '<div style="font-size:10.5px;color:#8fa0b8;margin:11px 0 5px">' + (E ? 'Lab' : '实验室') + '</div>' +
      '<div class="lb2"><button onclick="window.__h3d.drillSheet()">' + (E ? 'Drill raid' : '练拆') + '</button>' +
      '<button onclick="window.__h3d.seasonSheet()">' + (E ? 'Weekly season' : '本周赛季') + '</button></div>' +
      '<div class="lb2"><button onclick="window.__h3d.bpSheet()">' + (E ? 'Blueprint' : '蓝图模式') + '</button>' +
      '<button onclick="window.__h3d.slotSheet()">' + (E ? 'Multi saves' : '多存档') + '</button></div>' +
      '<div class="lb2"><button onclick="window.__h3d.cmdSheet()">' + (E ? 'Commands' : '口令') + '</button>' +
      '<button onclick="window.__h3d.favSheet()">' + (E ? 'Favourites' : '收藏') + '</button></div>' +
      '<div class="lb2"><button onclick="window.__h3d.genSheet()">' + (E ? 'Generate house' : '生成房型') + '</button>' +
      '<button onclick="window.__h3d.recSheet()">' + (E ? 'Replay' : '录像回放') + '</button></div>' +
      '<div class="lb2"><button onclick="window.__h3d.arSheet()">' + (E ? 'Projection' : '桌面投影') + '</button>' +
      '<button onclick="window.__h3d.liveSheet()">' + (E ? 'Realtime coop' : '实时共建') + '</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">' + (E ? 'Close' : '关闭') + '</button></div>';
    openSheet(h);
  }
  // ---------------- 1.45.0（#3799）：分享码自检 ----------------
  function selfCodeTest() {
    var snap = snapshot(), n = JSON.parse(snap).length;
    var code = shareEncode(snap);
    var back = shareDecode(code);
    var ok = back.ok && back.json === snap;
    return { ok: ok, n: n, len: code.length, why: ok ? '' : (back.why || '内容不一致') };
  }

  // ---------------- 1.45.0（#3800）：协作补丁（接力改房子） ----------------
  var COLLAB = { base: null, code: '' };
  function collabMark() {
    COLLAB.base = snapshot();
    toast(LANG === 'en' ? 'Base marked — build now, then export' : '已记下基准，改完再导补丁');
  }
  function keySetOf(arr) {
    var m = {};
    for (var i = 0; i < arr.length; i++) m[keyOfArr(arr[i])] = arr[i];   // 复用 keyOfArr，别另造键规则
    return m;
  }
  function collabExport() {
    if (!COLLAB.base) return toast(LANG === 'en' ? 'Mark a base first' : '先点「记基准」再改');
    var base = JSON.parse(COLLAB.base), now = JSON.parse(snapshot());
    var bm = keySetOf(base), nm = keySetOf(now), add = [], del = [];
    Object.keys(nm).forEach(function (k) { if (!bm[k]) add.push(nm[k]); });
    Object.keys(bm).forEach(function (k) { if (!nm[k]) del.push(k); });
    if (!add.length && !del.length) return toast(LANG === 'en' ? 'No change since base' : '自基准以来没改动，不用导');
    var code = 'IKC1.' + shareEncode(JSON.stringify({ a: add, r: del }));
    COLLAB.code = code;
    openSheet('<h3>' + (LANG === 'en' ? 'Collab patch' : '协作补丁') + '</h3>' +
      '<p style="font-size:11.5px;color:#9fb0c6;line-height:1.8;margin:0 0 6px">' +
      (LANG === 'en'
        ? 'Only the diff since the base: ' + add.length + ' added, ' + del.length + ' removed.'
        : '只含自基准以来的差异：新增 ' + add.length + ' 块、拆掉 ' + del.length + ' 块。') +
      '<br>' + (LANG === 'en' ? 'Send it to the other phone and apply there.' : '发到另一台手机，在那边「套用补丁」即可接力改同一栋。') + '</p>' +
      '<textarea readonly>' + code + '</textarea>' +
      '<div class="row"><button class="pri" onclick="window.__h3d.copyText(window.__h3d.collabCode())">' +
      (LANG === 'en' ? 'Copy' : '复制') + '</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">' + (LANG === 'en' ? 'Close' : '关闭') + '</button></div>');
    return code;
  }
  function collabApplySheet() {
    openSheet('<h3>' + (LANG === 'en' ? 'Apply collab patch' : '套用协作补丁') + '</h3>' +
      '<p style="font-size:11.5px;color:#9fb0c6;margin:0 0 6px">' +
      (LANG === 'en' ? 'Paste an IKC1 patch from the other phone.' : '把另一台手机发来的 IKC1 补丁粘进来。') + '</p>' +
      '<textarea placeholder="IKC1.XXXX.xxxx"></textarea>' +
      '<div class="row"><button class="pri" onclick="window.__h3d.collabApply()">' +
      (LANG === 'en' ? 'Apply' : '套用') + '</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">' + (LANG === 'en' ? 'Close' : '关闭') + '</button></div>');
  }
  function collabApply() {
    var ta = document.querySelector('#sheetBox textarea');
    if (!ta) return;
    var raw = String(ta.value || '').replace(/[\s]+/g, '');
    if (raw.indexOf('IKC1.') !== 0) return toast(LANG === 'en' ? 'Not an IKC1 patch' : '这不是 IKC1 协作补丁码');
    var r = shareDecode(raw.slice(5));
    if (!r.ok) return toast((LANG === 'en' ? 'Patch rejected: ' : '补丁解析失败：') + r.why);
    var d;
    try { d = JSON.parse(r.json); } catch (e) { return toast(LANG === 'en' ? 'Patch content broken' : '补丁内容损坏'); }
    var nd = 0, na = 0;
    (d.r || []).forEach(function (k) { var p = state.index[k]; if (p) { removePiece(p, true); nd++; } });
    (d.a || []).forEach(function (a) {
      // snapshot 顺序：[kind,x,z,l,g,d,t,hp,name]，别把 g 和 d 弄反
      var o = { kind: a[0], x: a[1], z: a[2], l: a[3], g: a[4] == null ? 1 : a[4], d: a[5] || 0, t: a[6] || 0 };
      if (a[7] != null) o.hp = a[7];
      if (a[8]) o.name = a[8];
      if (!addPiece(o, true)) return;
      na++;
    });
    recomputeSupport(); pushHistory(); closeSheet();
    toast(LANG === 'en'
      ? 'Patch applied: +' + na + ' / -' + nd
      : '补丁已套用：加 ' + na + ' 块、拆 ' + nd + ' 块');
  }

  // ============ 1.46.0（#3805）：练拆 —— 随机出一套让你炸 ============
  var DRILL = { on: false, t0: 0, dif: 2, k: '', sul0: 0, swings0: 0 };
  function drillBook() {
    try { return JSON.parse(localStorage.getItem('ik_h3d_drill') || '{}'); } catch (e) { return {}; }
  }
  function drillRecord(dif, sec, sul) {
    var b = drillBook(), k = 'd' + dif, cur = b[k];
    if (!cur || sec < cur.sec) b[k] = { sec: Math.round(sec), sul: sul, at: Date.now() };
    try { localStorage.setItem('ik_h3d_drill', JSON.stringify(b)); } catch (e) {}
  }
  function drillSheet() {
    var E = LANG === 'en', b = drillBook();
    var h = '<h3>' + (E ? 'Raid drill' : '练拆') + '</h3>' +
      '<p style="font-size:11.5px;color:#9fb0c6;line-height:1.8;margin:0 0 8px">' +
      (E ? 'A random house is rolled for you (a few walls knocked out). Blow every block to finish; time and sulfur are recorded.'
         : '随机抽一套房型、顺手敲掉几道墙，炸光所有块算完成，记用时与耗硫。') + '</p>';
    [1, 2, 3].forEach(function (d) {
      var nm = { 1: ['简单', 'Easy'], 2: ['中等', 'Medium'], 3: ['硬核', 'Hard'] }[d];
      var rec = b['d' + d];
      h += '<div class="row" style="align-items:center"><button class="sb on" style="flex:1" onclick="window.__h3d.drillStart(' + d + ')">' +
        (E ? nm[1] : nm[0]) + '</button>' +
        '<span style="flex:0 0 108px;font-size:10.5px;color:#8fa0b8;text-align:right">' +
        (rec ? (E ? 'best ' : '最好 ') + mmssOf(rec.sec) + ' · ' + fmtN(rec.sul) : (E ? 'no record' : '还没记录')) +
        '</span></div>';
    });
    h += '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">' + (E ? 'Close' : '关闭') + '</button></div>';
    openSheet(h);
  }
  function drillStart(dif) {
    var pool = TPL.filter(function (t) { return (t.dif || 2) === dif; });
    if (!pool.length) pool = TPL;
    var t = pool[Math.floor(Math.random() * pool.length)];
    clearAll();
    tplBuild(t.k, true);
    var walls = state.pieces.filter(function (p) { return p.kind === 'wall'; });
    for (var i = 0; i < 3 && walls.length > 1; i++) {
      var w = walls.splice(Math.floor(Math.random() * walls.length), 1)[0];
      removePiece(w, true);                       // 敲掉几道墙，让它不是原版
    }
    recomputeSupport(); refreshHud(); refreshCost();
    raidStats.swings = 0; raidStats.sulfur = 0; raidStats.broke = 0; raidStats.by = {};
    DRILL = { on: true, t0: Date.now(), dif: dif, k: t.k, sul0: 0, swings0: 0 };
    setMode('raid');
    closeSheet();
    toast((LANG === 'en' ? 'Drill: ' : '练拆开始：') + tplName(t) + (LANG === 'en' ? ' · blow every block' : ' · 炸光所有块'));
  }
  function drillLeft() {           // 地基炸不掉，完成条件看「还能炸的块」
    var n = 0;
    for (var i = 0; i < state.pieces.length; i++) if (state.pieces[i].kind !== 'foundation') n++;
    return n;
  }
  function drillTick() {
    if (!DRILL.on || drillLeft()) return;
    if (Date.now() - DRILL.t0 < 800) return;                 // 防开局误判
    {
      var sec = (Date.now() - DRILL.t0) / 1000;
      var sw = (typeof raidStats !== 'undefined') ? (raidStats.swings | 0) : 0;
      var sul = (typeof raidStats !== 'undefined') ? (raidStats.sulfur | 0) : 0;
      DRILL.on = false;
      if (sw > 0) {                                  // 没用炸药就清空的不算成绩，免得脏数据
        if (DRILL.season) seasonRecord(sec, sul); else drillRecord(DRILL.dif, sec, sul);
      }
      var E = LANG === 'en';
      openSheet('<h3>' + (DRILL.season ? (E ? 'Week done' : '本周打完了') : (E ? 'Drill done' : '练拆完成')) + '</h3>' +
        '<p style="font-size:13px;line-height:2;margin:0 0 8px">' +
        (E ? 'Time ' : '用时 ') + '<b>' + mmssOf(Math.round(sec)) + '</b><br>' +
        (E ? 'Sulfur ' : '耗硫 ') + '<b>' + fmtN(sul) + '</b><br>' +
        (E ? 'Swings ' : '起爆 ') + '<b>' + sw + '</b></p>' +
        (sw > 0 ? '' : '<p style="font-size:11px;color:#ffcf9f;margin:0 0 8px">' +
          (E ? 'Cleared without explosives — not counted as a record.' : '没用炸药就清空了，这一局不记成绩。') + '</p>') +
        '<div class="row"><button class="pri" onclick="window.__h3d.drillSheet()">' + (E ? 'Again' : '再来一局') + '</button>' +
        '<button class="gray" onclick="window.__h3d.closeSheet()">' + (E ? 'Close' : '关闭') + '</button></div>');
    }
  }
  function drillCheck() { return drillTick(); }
  setInterval(function () { if (DRILL.on && !drillLeft()) drillTick(); }, 500);   // 主循环会 idle 早退，独立计时兜住结算     // 兼容旧入口，实际判定走 drillTick

  // ============ 1.46.0（#3806）：口令（语音指令的接口层） ============
  var CMD_PART = {
    '地基': 'foundation', '三角': 'tri', '墙': 'wall', '门框': 'doorway', '门': 'door',
    '窗': 'window', '楼板': 'floor', '楼梯': 'stairs', '台阶': 'stairs', '屋顶': 'roof',
    '梯子': 'ladder', '坡道': 'ramp', '平台': 'platform'
  };
  function cmdRun(txt) {
    var E = LANG === 'en', t = String(txt || '').trim();
    if (!t) return toast(E ? 'Empty command' : '口令是空的');
    var low = t.toLowerCase();
    if (CMD_PART[t] || CMD_PART[low]) {
      var k = CMD_PART[t] || CMD_PART[low];
      if (tab !== 'build') { tab = 'build'; syncTab(); }
      var b = document.querySelector('#parts .part[data-k="' + k + '"]');
      if (b) { b.click(); closeSheet(); return toast((E ? 'Tool: ' : '切到构件：') + (nameOf(k) || k)); }
    }
    var acts = {
      '建造': function () { setMode('build'); }, 'build': function () { setMode('build'); },
      '抄家': function () { setMode('raid'); }, 'raid': function () { setMode('raid'); },
      '撤销': function () { undo(); }, 'undo': function () { undo(); },
      '进屋': function () { enterWalk(); }, 'walk': function () { enterWalk(); },
      '拆': function () { tool = 'remove'; toast(E ? 'Remove tool' : '切到拆除'); },
      '放': function () { tool = 'place'; toast(E ? 'Place tool' : '切到放置'); },
      '存档': function () { save(); }, 'save': function () { save(); },
      '练拆': function () { drillStart(2); }, 'drill': function () { drillStart(2); }
    };
    if (acts[t] || acts[low]) { var f = acts[t] || acts[low]; closeSheet(); return f(); }
    toast(E ? 'Unknown command: ' + t : '没听懂这个口令：' + t);
  }
  function cmdSheet() {
    var E = LANG === 'en';
    var voice = (typeof window.IKVoice !== 'undefined' && window.IKVoice && window.IKVoice.start);
    var h = '<h3>' + (E ? 'Commands' : '口令') + '</h3>' +
      '<p style="font-size:11.5px;color:#9fb0c6;line-height:1.8;margin:0 0 6px">' +
      (E ? 'Type what you would say: "wall", "door", "raid", "undo", "walk".'
         : '把要说的话打进去：门框 / 墙 / 窗 / 抄家 / 撤销 / 进屋 / 练拆。') + '<br>' +
      (E ? 'Voice input: ' : '语音输入：') +
      (voice ? (E ? 'native bridge detected — usable.' : '检测到原生桥，可直接说。')
             : (E ? 'no native bridge in this webview — text only for now.' : '本 WebView 没有原生语音桥，先只能用文字；桥接好后同一套口令即可开口说。')) +
      '</p>' +
      '<textarea style="height:62px" placeholder="' + (E ? 'e.g. doorway' : '例如：门框') + '"></textarea>' +
      '<div class="row"><button class="pri" onclick="window.__h3d.cmdRun(document.querySelector(\'#sheetBox textarea\').value)">' +
      (E ? 'Run' : '执行') + '</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">' + (E ? 'Close' : '关闭') + '</button></div>';
    openSheet(h);
  }

  // ============ 1.46.0（#3808）：蓝图模式（先按格画墙，再生成 3D） ============
  var BP = { n: 6, cells: [], on: false };
  function bpInit() {
    BP.cells = [];
    for (var i = 0; i < BP.n * BP.n; i++) BP.cells.push(0);
    BP.tool = BP.tool || 1;
    BP.hist = [];
  }
  function bpColor(v) {
    return v === 1 ? 'rgba(150,196,255,.8)' : v === 2 ? 'rgba(255,206,140,.85)'
      : v === 3 ? 'rgba(150,232,206,.8)' : v === 4 ? 'rgba(196,170,255,.75)' : 'rgba(255,255,255,.07)';
  }
  function bpSheet() {
    var E = LANG === 'en';
    if (!BP.cells.length) bpInit();
    if (!BP.cells.length) BP.hist = BP.hist || [];
    var h = '<h3>' + (E ? 'Blueprint' : '蓝图模式') + '</h3>' +
      '<p style="font-size:10.5px;color:#9fb0c6;margin:0 0 5px">' +
      (E ? 'Pick a type, tap cells, generate. Existing house is kept.'
         : '先选类型再点格子，生成会叠在现有房子上，想干净先清空。') + '</p>' +
      bpBarHtml(E) +
      '<div id="bpGrid" style="display:grid;grid-template-columns:repeat(' + BP.n + ',1fr);gap:2px;' +
      'background:rgba(255,255,255,.05);padding:3px;border-radius:10px">';
    for (var z = 0; z < BP.n; z++) for (var x = 0; x < BP.n; x++) {
      var v = BP.cells[z * BP.n + x];
      h += '<div onclick="window.__h3d.bpToggle(' + x + ',' + z + ')" style="aspect-ratio:1;border-radius:3px;cursor:pointer;' +
        'background:' + bpColor(v) + '"></div>';
    }
    h += '</div>' +
      '<div class="lb2" style="margin-top:6px"><button onclick="window.__h3d.bpSize()">' +
      (E ? 'Grid ' : '网格 ') + BP.n + '×' + BP.n + '</button>' +
      '<button onclick="window.__h3d.bpUndo()">' + (E ? 'Undo' : '撤销') + '</button>' +
      '<button onclick="window.__h3d.bpClear()">' + (E ? 'Clear' : '清空') + '</button></div>' +
      '<div class="lb2"><button class="pri" onclick="window.__h3d.bpGen()">' + (E ? 'Clear & build' : '清空后生成') + '</button>' +
      '<button onclick="window.__h3d.bpGen(1)">' + (E ? 'Stack on top' : '叠在旧房上') + '</button>' +
      '<button onclick="window.__h3d.closeSheet();window.__h3d.topView()">' + (E ? 'Top view' : '俯视看') + '</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">' + (E ? 'Close' : '关闭') + '</button></div>';
    openSheet(h);
  }
  function bpToggle(x, z) {
    if (x < 0 || z < 0 || x >= BP.n || z >= BP.n) return;
    var i = z * BP.n + x, t = BP.tool || 1;
    BP.hist = BP.hist || [];
    BP.hist.push(BP.cells.slice());
    if (BP.hist.length > 20) BP.hist.shift();
    BP.cells[i] = BP.cells[i] === t ? 0 : t;      // 再点同类型 = 擦掉
    bpSheet();
  }
  function bpSize() {
    BP.n = BP.n >= 10 ? 4 : BP.n + 2;
    bpInit(); bpSheet();
  }
  function bpClear() { bpInit(); bpSheet(); }
  function bpGen(keep) {
    var n = 0, c = 0, gb = GEN && GEN.g != null ? GEN.g : 1;
    if (!keep) clearAll();               // 默认先把旧房子清掉，不然叠成一团
    var ox = Math.floor(BP.n / 2), oz = Math.floor(BP.n / 2);
    for (var z = 0; z < BP.n; z++) for (var x = 0; x < BP.n; x++) {
      var t = BP.cells[z * BP.n + x];
      if (!t) continue;
      var gx = x - ox, gz = z - oz;
      if (!at(cellKey(gx, gz, 0, 'foundation'))) {
        if (addPiece({ kind: 'foundation', x: gx, z: gz, l: 0, g: gb, d: 0 }, true)) n++;
      }
      if (t === 1 && addPiece({ kind: 'wall', x: gx, z: gz, l: 0, g: gb, d: 0 }, true)) c++;
      if (t === 2) {                                  // 门框 + 门，两件一起放才有洞
        addPiece({ kind: 'doorway', x: gx, z: gz, l: 0, g: gb, d: 0 }, true);
        addPiece({ kind: 'door', x: gx, z: gz, l: 0, g: 0, d: 0 }, true);
        c++;
      }
      if (t === 3 && addPiece({ kind: 'window', x: gx, z: gz, l: 0, g: gb, d: 0 }, true)) c++;
      if (t === 4 && addPiece({ kind: 'floor', x: gx, z: gz, l: 0, g: gb, d: 0 }, true)) c++;
    }
    recomputeSupport(); pushHistory(); refreshHud(); refreshCost(); closeSheet();
    toast((LANG === 'en' ? 'Blueprint built: ' : '蓝图生成：') + c + (LANG === 'en' ? ' pieces' : ' 个构件') +
      (n ? (LANG === 'en' ? ', ' + n + ' floors' : '、' + n + ' 块地基') : ''));
  }

  // ============ 1.46.0（#3809）：本周赛季 ============
  function weekNo() {
    var d = new Date(), one = new Date(d.getFullYear(), 0, 1);
    return Math.ceil((((d - one) / 864e5) + one.getDay() + 1) / 7);
  }
  function seasonPick() {
    var wk = weekNo();
    return { wk: wk, k: TPL[(wk * 7) % TPL.length].k };
  }
  function seasonBook() {
    try { return JSON.parse(localStorage.getItem('ik_h3d_season') || '{}'); } catch (e) { return {}; }
  }
  function seasonSheet() {
    var E = LANG === 'en', sp = seasonPick();
    var t = TPL.filter(function (x) { return x.k === sp.k; })[0] || TPL[0];
    var book = seasonBook()['w' + sp.wk];
    var h = '<h3>' + (E ? 'Week ' + sp.wk : '第 ' + sp.wk + ' 周赛季') + '</h3>' +
      '<p style="font-size:12px;line-height:1.9;margin:0 0 8px">' +
      (E ? 'This week: ' : '本周限定：') + '<b>' + tplName(t) + '</b><br>' +
      '<span style="font-size:11px;color:#9fb0c6">' + (E ? 'Build it, then blow it up as fast as you can. Only this week counts.'
        : '先按它建出来，再自己炸光，比用时和耗硫。只算本周成绩。') + '</span></p>' +
      (book ? '<p style="font-size:11px;color:#8fe6b8">' + (E ? 'Your record: ' : '本周你的成绩：') +
        mmssOf(book.sec) + ' · ' + fmtN(book.sul) + '</p>' : '') +
      '<div class="lb2"><button class="pri" onclick="window.__h3d.seasonStart()">' + (E ? 'Start' : '开始本赛季') + '</button>' +
      '<button onclick="window.__h3d.closeSheet()">' + (E ? 'Close' : '关闭') + '</button></div>';
    var bk = seasonBook(), keys = Object.keys(bk).filter(function (k2) { return k2.indexOf('w') === 0; })
      .sort(function (a, b) { return (+b.slice(1)) - (+a.slice(1)); });
    if (keys.length) {
      h += '<div style="font-size:10.5px;color:#8fa0b8;margin:8px 0 4px">' + (E ? 'Past weeks (this phone)' : '往周成绩（本机）') + '</div>';
      keys.slice(0, 6).forEach(function (k2) {
        var r = bk[k2];
        h += '<div style="display:flex;gap:6px;padding:3px 7px;border-radius:8px;background:rgba(255,255,255,.045);margin:0 0 3px">' +
          '<span style="font-size:10.5px;color:#dbe8ff;flex:1">' + (E ? 'Week ' : '第 ') + k2.slice(1) + (E ? '' : ' 周') + '</span>' +
          '<span style="font-size:10px;color:#8fa0b8">' + mmssOf(r.sec) + ' · ' + fmtN(r.sul) + '</span></div>';
      });
    }
    openSheet(h);
  }
  function seasonStart() {
    var sp = seasonPick();
    clearAll(); tplBuild(sp.k, true);
    recomputeSupport(); refreshHud(); refreshCost();
    raidStats.swings = 0; raidStats.sulfur = 0; raidStats.broke = 0; raidStats.by = {};
    DRILL = { on: true, t0: Date.now(), dif: 0, k: sp.k, sul0: 0, swings0: 0, season: sp.wk };
    setMode('raid'); closeSheet();
    toast((LANG === 'en' ? 'Week ' + sp.wk + ' started' : '第 ' + sp.wk + ' 周开打'));
  }
  function seasonRecord(sec, sul) {
    var sp = seasonPick(), b = seasonBook(), key = 'w' + sp.wk, cur = b[key];
    if (!cur || sec < cur.sec) b[key] = { sec: Math.round(sec), sul: sul, at: Date.now() };
    try { localStorage.setItem('ik_h3d_season', JSON.stringify(b)); } catch (e) {}
  }

  // ============ 1.46.0（#3810）：多存档 ============
  function slotList() {
    var out = [];
    for (var i = 0; i < 8; i++) {
      var d = null;
      try { d = JSON.parse(localStorage.getItem('ik_h3d_slot' + i) || 'null'); } catch (e) {}
      out.push(d);
    }
    return out;
  }
  function slotSave(i) {
    var d = { v: 1, name: state.name || ('槽 ' + (i + 1)), at: Date.now(), pieces: JSON.parse(snapshot()) };
    try { localStorage.setItem('ik_h3d_slot' + i, JSON.stringify(d)); } catch (e) { return toast(LANG === 'en' ? 'Storage full' : '本地空间满了'); }
    toast((LANG === 'en' ? 'Saved to slot ' : '存进槽 ') + (i + 1));
    slotSheet();
  }
  function slotLoad(i) {
    var d = slotList()[i];
    if (!d || !d.pieces) return toast(LANG === 'en' ? 'Empty slot' : '这个槽是空的');
    restore(JSON.stringify(d.pieces)); pushHistory(); closeSheet();
    toast((LANG === 'en' ? 'Loaded slot ' : '读档槽 ') + (i + 1) + ' · ' + fmtDate(d.at));
  }
  function slotDel(i) {
    try { localStorage.removeItem('ik_h3d_slot' + i); } catch (e) {}
    toast(LANG === 'en' ? 'Slot cleared' : '已清空该槽'); slotSheet();
  }
  function slotExport(i) {
    var d = slotList()[i];
    if (!d || !d.pieces) return toast(LANG === 'en' ? 'Empty slot' : '这个槽是空的');
    var code = shareEncode(JSON.stringify(d.pieces));
    openSheet('<h3>' + (LANG === 'en' ? 'Slot code' : '槽位分享码') + '</h3>' +
      '<p style="font-size:11px;color:#9fb0c6;margin:0 0 6px">' +
      (LANG === 'en' ? 'Send it to another phone and import as a slot.' : '发到别的手机，用「导入码」存成槽。') + '</p>' +
      '<textarea readonly>' + code + '</textarea>' +
      '<div class="row"><button class="pri" onclick="window.__h3d.copyText(window.__h3d._slotCode)">' +
      (LANG === 'en' ? 'Copy' : '复制') + '</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">' + (LANG === 'en' ? 'Close' : '关闭') + '</button></div>');
    window.__h3d._slotCode = code;
  }
  function slotImport(i) {
    var ta = document.querySelector('#sheetBox textarea');
    var raw = ta ? ta.value : '';
    var r = shareDecode(raw);
    if (!r.ok) return toast((LANG === 'en' ? 'Bad code: ' : '码不对：') + r.why);
    var d = { v: 1, name: '导入 ' + (i + 1), at: Date.now(), pieces: JSON.parse(r.json) };
    try { localStorage.setItem('ik_h3d_slot' + i, JSON.stringify(d)); } catch (e) {}
    toast(LANG === 'en' ? 'Imported into slot ' + (i + 1) : '已导入到槽 ' + (i + 1)); slotSheet();
  }
  var SLOT_ALL = false;
  function slotRow(d, i, E) {
    return '<div style="display:flex;align-items:center;gap:3px;padding:3px 7px;border-radius:9px;' +
      'background:rgba(255,255,255,.045);margin:0 0 3px">' +
      '<b style="font-size:11px;color:#e8f1ff;flex:0 0 30px">' + (E ? 'S' : '槽') + (i + 1) + '</b>' +
      '<span style="font-size:9.5px;color:#8fa0b8;flex:1;line-height:1.2">' +
      (d ? (d.pieces ? d.pieces.length : 0) + (E ? ' blk ' : ' 块 ') + fmtDate(d.at) : (E ? 'empty' : '空')) + '</span>' +
      (d ? miniBtn(E ? 'Save' : '存', 'window.__h3d.slotSave(' + i + ')', 36) +
           miniBtn(E ? 'Load' : '读', 'window.__h3d.slotLoad(' + i + ')', 36) +
           miniBtn(E ? 'Code' : '码', 'window.__h3d.slotExport(' + i + ')', 36) +
           miniBtn(E ? 'Clr' : '清', 'window.__h3d.slotDel(' + i + ')', 32, '#ffad9f')
         : miniBtn(E ? 'Save here' : '存到这里', 'window.__h3d.slotSave(' + i + ')', 62)) +
      '</div>';
  }
  function slotSheet(all) {
    var E = LANG === 'en', list = slotList(), used = [];
    if (typeof all === 'boolean') SLOT_ALL = all;
    list.forEach(function (d, i) { if (d) used.push(i); });
    var h = '<h3>' + (E ? 'Multi saves' : '多存档') + '</h3>' +
      '<div style="font-size:11px;color:#8fa0b8;margin:0 0 7px">' +
      (E ? '8 slots on this phone, each keeps time and block count.' : '本机 8 个槽，各自记时间与块数。') + '</div>';
    if (!used.length) {
      for (var i = 0; i < 8; i++) h += slotRow(null, i, E);
    } else if (!SLOT_ALL) {
      used.forEach(function (i) { h += slotRow(list[i], i, E); });
      var free = 8 - used.length;
      if (free > 0) h += '<div class="row" style="margin-top:5px"><button onclick="window.__h3d.slotSheet(true)">' +
        (E ? '+ Save to a free slot (' + free + ' left)' : '＋ 存到空槽（还剩 ' + free + ' 个）') + '</button></div>';
    } else {
      for (var k = 0; k < 8; k++) h += slotRow(list[k], k, E);
      h += '<div class="row" style="margin-top:5px"><button onclick="window.__h3d.slotSheet(false)">' +
        (E ? 'Show used only' : '只看已用的') + '</button></div>';
    }
    h += '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">' + (E ? 'Close' : '关闭') + '</button></div>';
    openSheet(h);
  }

  // ============ 1.46.0（#3811）：收藏（房型市场的最小版） ============
  function miniBtn(label, onclick, w, color) {
    return '<button onclick="' + onclick + '" style="flex:0 0 ' + (w || 50) + 'px;height:27px;border-radius:8px;' +
      'font-size:10.5px;line-height:1;padding:0!important;min-height:0!important;border:1px solid rgba(255,255,255,.13);background:rgba(255,255,255,.07);' +
      'color:' + (color || '#dbe8ff') + '">' + label + '</button>';
  }
  function favList() {
    try { return JSON.parse(localStorage.getItem('ik_h3d_fav') || '[]'); } catch (e) { return []; }
  }
  function favToggle(k) {
    var a = favList(), i = a.indexOf(k);
    if (i >= 0) a.splice(i, 1); else a.push(k);
    try { localStorage.setItem('ik_h3d_fav', JSON.stringify(a)); } catch (e) {}
    var el = document.getElementById('fav_' + k);
    if (el) el.textContent = i >= 0 ? '☆' : '★';
    else libSheet();
  }
  function favSheet() {
    var E = LANG === 'en', a = favList();
    var h = '<h3>' + (E ? 'Favourites' : '收藏') + '</h3>' +
      '<div style="font-size:11px;color:#8fa0b8;margin:0 0 8px">' +
      (E ? 'Starred blueprints, in one place. Stored on this phone.'
         : '打了星标的房型都在这。只存本机，没有服务器。') + '</div>';
    if (!a.length) {
      h += '<p style="font-size:12px;opacity:.85">' + (E ? 'Nothing starred yet — open Blueprint library and tap ☆.' : '还没有收藏，去「房型库」点卡片右上角的 ☆。') + '</p>';
    }
    a.forEach(function (k) {
      var t = TPL.filter(function (x) { return x.k === k; })[0];
      if (!t) return;
      h += '<div style="display:flex;align-items:center;gap:5px;padding:5px 8px;border-radius:10px;background:rgba(255,255,255,.05);margin:0 0 4px">' +
        '<b style="font-size:11.5px;color:#e8f1ff;flex:1">' + tplName(t) + '</b>' +
        '<span style="font-size:9.5px;color:#8fa0b8">≈' + fmtN(t.sul || 0) + '</span>' +
        miniBtn(E ? 'Apply' : '套用', 'window.__h3d.tplGo(\'' + k + '\')', 44) +
        miniBtn('★', 'window.__h3d.favToggle(\'' + k + '\')', 30, '#ffd479') + '</div>';
    });
    h += '<div class="row"><button onclick="window.__h3d.libSheet()">' + (E ? 'Library' : '房型库') + '</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">' + (E ? 'Close' : '关闭') + '</button></div>';
    openSheet(h);
  }

  // ============ 1.46.0（#3807）：桌面投影（AR 的可行替代） ============
  function topView() {
    closeSheet();
    cam.yaw = 0; cam.pitch = 1.40;
    fitCamera(0.94);                 // 先按房子包围盒取全景，再从正上方压下去
    cam.pitch = 1.40; cam.yaw = 0; cam.dist *= 1.04;
    updateCamera();
    toast(LANG === 'en' ? 'Top-down projection' : '俯视投影：像把图纸摊在桌上');
  }
  function arSheet() {
    var E = LANG === 'en';
    openSheet('<h3>' + (E ? 'Projection / AR' : '桌面投影 / AR') + '</h3>' +
      '<p style="font-size:11.5px;color:#9fb0c6;line-height:1.85;margin:0 0 8px">' +
      (E ? 'Real AR needs WebXR + ARCore inside the webview, which this WebView does not expose. What works: a top-down projection you can treat as a paper plan.'
         : '真 AR 要靠 WebXR + ARCore，这个 WebView 里拿不到相机与空间锚点，做不到。能做的是「俯视投影」：把房子压成一张从上往下看的图纸。') + '</p>' +
      '<div class="row"><button class="pri" onclick="window.__h3d.topView()">' + (E ? 'Top-down' : '俯视投影') + '</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">' + (E ? 'Close' : '关闭') + '</button></div>');
  }

  // ============ 1.46.0（#3812）：实时共建说明（本版做不到） ============
  function liveSheet() {
    var E = LANG === 'en';
    openSheet('<h3>' + (E ? 'Realtime coop' : '实时共建') + '</h3>' +
      '<p style="font-size:11.5px;color:#9fb0c6;line-height:1.85;margin:0 0 8px">' +
      (E ? 'Two phones editing one house live needs a server (websocket relay) or LAN discovery; a pure web plugin cannot hold that. What exists now: collab patches — mark a base, edit, send the diff, apply on the other phone.'
         : '两台手机同屏改一栋房子，必须有服务器（WebSocket 中转）或局域网发现，纯网页插件自己撑不起来。现在能做的是「协作补丁」：记基准 → 改 → 发差异 → 另一台套用，效果是接力改，不是同时改。') + '</p>' +
      '<div class="row"><button class="pri" onclick="window.__h3d.share()">' + (E ? 'Collab patch' : '协作补丁') + '</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">' + (E ? 'Close' : '关闭') + '</button></div>');
  }

  // ============ 1.47.0（#3813）：房型生成器（本地程序化，不是大模型） ============
  var GEN = { w: 4, d: 4, style: 0, two: false, g: 2, ppl: 4 };
  function genName(i) {
    var zh = ['方屋', '带院', '长仓', '塔楼'], en = ['Box', 'Courtyard', 'Shed', 'Tower'];
    return LANG === 'en' ? en[i] : zh[i];
  }
  function genSheet() {
    var E = LANG === 'en';
    var h = '<h3>' + (E ? 'Generate house' : '生成房型') + '</h3>' +
      '<p style="font-size:11px;color:#9fb0c6;line-height:1.75;margin:0 0 7px">' +
      (E ? 'Built by rules on this phone (no server, no model): pick size, style, material, then generate. The demo house gets replaced.'
         : '本机按规则拼出来的，不联网、不走大模型：选尺寸、样式、材质，点生成会替换掉现在的房子。') + '</p>' +
      '<div class="lb2"><button class="' + (GEN.style === 0 ? 'on' : '') + '" onclick="window.__h3d.genSet(\'style\',0)">' + genName(0) + '</button>' +
      '<button class="' + (GEN.style === 1 ? 'on' : '') + '" onclick="window.__h3d.genSet(\'style\',1)">' + genName(1) + '</button></div>' +
      '<div class="lb2"><button class="' + (GEN.style === 2 ? 'on' : '') + '" onclick="window.__h3d.genSet(\'style\',2)">' + genName(2) + '</button>' +
      '<button class="' + (GEN.style === 3 ? 'on' : '') + '" onclick="window.__h3d.genSet(\'style\',3)">' + genName(3) + '</button></div>' +
      '<div class="lb2"><button onclick="window.__h3d.genSet(\'size\',-1)">' + (E ? 'Size ' : '尺寸 ') + GEN.w + '×' + GEN.d + '</button>' +
      '<button onclick="window.__h3d.genSet(\'grade\',0)">' + (E ? 'Grade ' : '材质 ') + (GRADES[GEN.g] ? GRADES[GEN.g].name : '') + '</button></div>' +
      '<div class="row" style="margin-top:6px"><button class="pri" onclick="window.__h3d.genBuild()">' +
      (E ? 'Generate' : '生成') + '</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">' + (E ? 'Close' : '关闭') + '</button></div>';
    openSheet(h);
  }
  function genSet(k, v) {
    if (k === 'style') GEN.style = v;
    if (k === 'size') { GEN.w = GEN.w >= 6 ? 3 : GEN.w + 1; GEN.d = GEN.w; }
    if (k === 'grade') GEN.g = (GEN.g + 1) % 5;
    genSheet();
  }
  function genBuild() {
    var E = LANG === 'en', G = GEN.g, w = GEN.w, d = GEN.d, st = GEN.style, n = 0, i, x, z;
    clearAll();
    var ox = Math.floor(w / 2), oz = Math.floor(d / 2);
    for (x = 0; x < w; x++) for (z = 0; z < d; z++) {
      if (st === 1 && x > 0 && x < w - 1 && z > 0 && z < d - 1) continue;   // 带院：中间空出来
      if (addPiece({ kind: 'foundation', x: x - ox, z: z - oz, l: 0, g: G }, true)) n++;
    }
    for (x = 0; x < w; x++) {
      if (st === 1 && x > 0 && x < w - 1) { /* 院子前后留空 */ } else {
        if (x !== Math.floor(w / 2)) addPiece({ kind: 'wall', x: x - ox, z: -oz, l: 0, g: G, d: 0 }, true);
      }
      if (x !== Math.floor(w / 2)) addPiece({ kind: 'wall', x: x - ox, z: d - 1 - oz, l: 0, g: G, d: 2 }, true);
    }
    for (z = 0; z < d; z++) {
      if (z !== Math.floor(d / 2)) {
        addPiece({ kind: 'wall', x: -ox, z: z - oz, l: 0, g: G, d: 3 }, true);
        addPiece({ kind: 'wall', x: w - 1 - ox, z: z - oz, l: 0, g: G, d: 1 }, true);
      } else {
        addPiece({ kind: 'window', x: -ox, z: z - oz, l: 0, g: G, d: 3 }, true);
        addPiece({ kind: 'window', x: w - 1 - ox, z: z - oz, l: 0, g: G, d: 1 }, true);
      }
    }
    // 正面门框 + 门
    addPiece({ kind: 'doorway', x: Math.floor(w / 2) - ox, z: d - 1 - oz, l: 0, g: G, d: 2 }, true);
    addPiece({ kind: 'door', x: Math.floor(w / 2) - ox, z: d - 1 - oz, l: 0, g: 0, d: 2 }, true);
    // 塔楼：铺二层楼板 + 二层墙 + 屋顶
    if (st === 3) {
      for (x = 0; x < w; x++) for (z = 0; z < d; z++) {
        addPiece({ kind: 'floor', x: x - ox, z: z - oz, l: 1, g: G }, true);
      }
      for (x = 0; x < w; x++) {
        addPiece({ kind: 'wall', x: x - ox, z: -oz, l: 1, g: G, d: 0 }, true);
        if (x !== Math.floor(w / 2)) addPiece({ kind: 'wall', x: x - ox, z: d - 1 - oz, l: 1, g: G, d: 2 }, true);
      }
      for (z = 0; z < d; z++) {
        addPiece({ kind: 'wall', x: -ox, z: z - oz, l: 1, g: G, d: 3 }, true);
        addPiece({ kind: 'wall', x: w - 1 - ox, z: z - oz, l: 1, g: G, d: 1 }, true);
      }
      addPiece({ kind: 'stairs', x: Math.floor(w / 2) - ox, z: Math.floor(d / 2) - oz, l: 0, g: G }, true);
      for (x = 0; x < w; x++) for (z = 0; z < d; z++) {
        addPiece({ kind: 'roof', x: x - ox, z: z - oz, l: 2, g: G, d: 0 }, true);   // 顶上封一层，才像个塔
      }
    }
    // 难度装备：箱子 / 炮塔
    if (d >= 3) {
      addPiece({ kind: 'box', x: -ox + 1, z: -oz + 1, l: 0, g: -1 }, true);
      if (st !== 1) addPiece({ kind: 'turret', x: w - 1 - ox, z: d - 2 - oz, l: st === 3 ? 1 : 0, g: -1 }, true);
    }
    recomputeSupport(); pushHistory(); refreshHud(); refreshCost();
    fitCamera(0.9); closeSheet();
    toast((E ? 'Generated: ' : '生成了：') + genName(st) + ' ' + w + '×' + d + (E ? ' · ' : ' · ') + state.pieces.length + (E ? ' blocks' : ' 块'));
  }

  // ============ 1.47.0（#3814）：结构塌陷（支撑不足真会掉） ============
  var COL = { busy: false, n: 0 };
  // 1.55.0（#3884）：塌方动画——失去承重的块真的往下掉、翻滚、落地压扁再淡出
  var FALL = { list: [] };
  function fallPiece(p, delay) {
    if (!p || !p.mesh) return false;
    var m = p.mesh;
    var i = state.pieces.indexOf(p);
    if (i >= 0) state.pieces.splice(i, 1);
    delete state.index[p.key];
    p.mesh = null;
    var mat = m.material, mt = null;
    try {
      mt = mat.clone(); mt.transparent = true; mt.depthWrite = false; m.material = mt; mt.opacity = 1;
    } catch (e) { mt = null; }
    FALL.list.push({
      m: m, mat: mt, t: -(delay || 0), v: 0,
      y0: m.position.y, yLand: Math.max(0.12, m.position.y - H * 0.95),
      rx: (Math.random() - .5) * 6.4, rz: (Math.random() - .5) * 6.4,
      dx: (Math.random() - .5) * 1.1, dz: (Math.random() - .5) * 1.1, land: 0
    });
    if (FALL.list.length > 48) { var f0 = FALL.list.shift(); scene.remove(f0.m); }
    return true;
  }
  // ============ 1.58.0（#3902）：塌方残骸，不再直接消失 ============
  var DEB = [], DEB_MAX = 60, DEBT_TTL = 14;
  function debrisAt(pos, mat) {
    if (!pos) return 0;
    var n = 2 + Math.floor(Math.random() * 4), i;
    for (i = 0; i < n; i++) {
      var w = 0.16 + Math.random() * 0.26, d = 0.16 + Math.random() * 0.26;
      var g2 = new THREE.BoxGeometry(w, 0.1 + Math.random() * 0.1, d);
      var m2 = null;
      try { m2 = mat ? mat.clone() : null; } catch (e) { m2 = null; }
      if (!m2) m2 = new THREE.MeshBasicMaterial({ color: 0x8d8578 });
      m2.transparent = true; m2.opacity = 1; m2.depthWrite = true;
      var mesh = new THREE.Mesh(g2, m2);
      mesh.position.set(pos.x + (Math.random() - 0.5) * 1.1, 0.07 + Math.random() * 0.1, pos.z + (Math.random() - 0.5) * 1.1);
      mesh.rotation.y = Math.random() * 6.28;
      mesh.castShadow = false; mesh.receiveShadow = true;
      scene.add(mesh);
      DEB.push({ m: mesh, t: 0 });
      if (DEB.length > DEB_MAX) { var d0 = DEB.shift(); scene.remove(d0.m); if (d0.m.geometry) d0.m.geometry.dispose(); }
    }
    return n;
  }
  function debrisCount() { return DEB.length; }
  function clearDebris() {
    DEB.forEach(function (d) { scene.remove(d.m); if (d.m.geometry) d.m.geometry.dispose(); });
    DEB.length = 0;
    markDirty();
    return 0;
  }
  function stepDebris(dt) {
    if (!DEB.length) return;
    for (var i = DEB.length - 1; i >= 0; i--) {
      var d = DEB[i];
      d.t += dt;
      if (d.t > DEBT_TTL - 2) {
        var mt = d.m.material;
        if (mt) mt.opacity = Math.max(0, (DEBT_TTL - d.t) / 2);
      }
      if (d.t > DEBT_TTL) { scene.remove(d.m); if (d.m.geometry) d.m.geometry.dispose(); DEB.splice(i, 1); }
    }
  }
  function stepFall(dt) {
    if (!FALL.list.length) return;
    for (var i = FALL.list.length - 1; i >= 0; i--) {
      var f = FALL.list[i];
      f.t += dt;
      if (f.t < 0) continue;
      if (!f.land) {
        f.v += 24 * dt;
        f.m.position.y -= f.v * dt;
        f.m.position.x += f.dx * dt * 0.5;
        f.m.position.z += f.dz * dt * 0.5;
        f.m.rotation.x += f.rx * dt * 0.6;
        f.m.rotation.z += f.rz * dt * 0.6;
        if (f.m.position.y <= f.yLand) {
          // 落地：压扁一点，然后塌成尘
          f.m.position.y = f.yLand - 0.06;
          f.m.scale.y = 0.42;
          f.m.scale.x = 1.18; f.m.scale.z = 1.18;
          burst(f.m.position.clone(), 1, 0.5);
          debrisAt(f.m.position, f.mat);          // #3902：塌完地上留下碎块
          f.land = 0.0001;
        }
      } else {
        f.land += dt;
        if (f.land > 0.16 && f.mat) f.mat.opacity = Math.max(0, 1 - (f.land - 0.16) / 0.4);
        if (f.land > 0.62) { scene.remove(f.m); FALL.list.splice(i, 1); }
      }
    }
    markDirty();
  }
  function collapseRun() {
    if (COL.busy) return;
    if (!unstableList().length) return toast(LANG === 'en' ? 'Nothing will fall' : '没有会塌的块');
    closeSheet();
    COL.busy = true; COL.n = 0;
    var round = 0;
    (function step() {
      var list = unstableList();
      if (!list.length || round >= 8) {
        COL.busy = false;
        recomputeSupport(); refreshCost(); refreshHud();
        toast((LANG === 'en' ? 'Collapsed ' : '塌了 ') + COL.n + (LANG === 'en' ? ' blocks' : ' 块'));
        return;
      }
      round++;
      var chunk = list.slice(0, 5);          // 一轮 5 块，看着一层层塌，不是一下消失
      chunk.forEach(function (p, i) {
        setTimeout(function () {
          if (!p.mesh) return;
          fallPiece(p, 0);
          COL.n++;
          refreshCost();
        }, i * 80);
      });
      setTimeout(function () {
        recomputeSupport(); refreshHud();
        setTimeout(step, 235);
      }, chunk.length * 80 + 110);
    })();
  }

  // ============ 1.47.0（#3817）：蓝图加门窗与楼板 ============
  var BP_T = [['1', '墙', 'Wall'], ['2', '门框', 'Door'], ['3', '窗', 'Window'], ['4', '楼板', 'Floor']];
  function bpBarHtml(E) {
    var h = '<div class="lb2" style="margin:4px 0 5px">';
    for (var i = 0; i < BP_T.length; i++) {
      h += '<button class="' + (BP.tool === (i + 1) ? 'on' : '') + '" onclick="window.__h3d.bpTool(' + (i + 1) + ')">' +
        (E ? BP_T[i][2] : BP_T[i][1]) + '</button>';
    }
    h += '</div>';
    return h;
  }
  function bpTool(t) { BP.tool = t; bpSheet(); }
  function bpUndo() {
    if (!BP.hist.length) return toast(LANG === 'en' ? 'Nothing to undo' : '没有可撤的');
    BP.cells = BP.hist.pop();
    bpSheet();
  }

  // ============ 1.47.0（#3819）：录像与回放 ============
  var REC = { on: false, frames: [], t0: 0, tim: 0, play: 0 };
  var REC_KEY = 'ik_h3d_rec', REC_MAX = 24;
  function recStart() {
    REC.on = true; REC.t0 = Date.now();
    REC.frames = [JSON.parse(snapshot())];
    clearInterval(REC.tim);
    REC.tim = setInterval(function () {
      if (!REC.on) return;
      var cur = snapshot();
      var last = REC.frames.length ? JSON.stringify(REC.frames[REC.frames.length - 1]) : '';
      if (cur !== last && REC.frames.length < REC_MAX) REC.frames.push(JSON.parse(cur));
    }, 700);
    toast(LANG === 'en' ? 'Recording… build or blow things up' : '录像中… 去盖或去炸');
  }
  function recStop(silent) {
    if (!REC.on) { if (!silent) toast(LANG === 'en' ? 'Not recording' : '现在没在录'); return null; }
    REC.on = false; clearInterval(REC.tim);
    var nowSnap = JSON.parse(snapshot());
    if (!REC.frames.length || JSON.stringify(REC.frames[REC.frames.length - 1]) !== JSON.stringify(nowSnap)) {
      REC.frames.push(nowSnap);                  // 结束这一下也算一帧，不然只录到开头
    }
    var pack = { at: Date.now(), n: REC.frames.length, frames: REC.frames };
    try { localStorage.setItem(REC_KEY, JSON.stringify(pack)); } catch (e) {}
    if (!silent) toast((LANG === 'en' ? 'Saved ' : '存下了 ') + pack.n + (LANG === 'en' ? ' frames' : ' 帧'));
    return pack;
  }
  function recLoad() {
    try { return JSON.parse(localStorage.getItem(REC_KEY) || 'null'); } catch (e) { return null; }
  }
  function recPlay() {
    var pack = recLoad();
    if (!pack || !pack.frames || pack.frames.length < 2) return toast(LANG === 'en' ? 'No replay saved' : '还没有录像');
    clearInterval(REC.play);
    var i = 0;
    (function tick() {
      if (i >= pack.frames.length) { toast(LANG === 'en' ? 'Replay done' : '回放完了'); return; }
      restore(JSON.stringify(pack.frames[i]));
      i++;
      REC.play = setTimeout(tick, 420);
    })();
  }
  function recSheet() {
    var E = LANG === 'en', pack = recLoad();
    var h = '<h3>' + (E ? 'Replay' : '录像回放') + '</h3>' +
      '<p style="font-size:11px;color:#9fb0c6;line-height:1.75;margin:0 0 7px">' +
      (E ? 'Records up to ' + REC_MAX + ' keyframes (one every 0.7s while it changes), stored on this phone, then plays them back.'
         : '最多录 ' + REC_MAX + ' 张关键帧（有变化才每 0.7 秒存一张），存本机，回放就是按顺序重放。') + '</p>' +
      '<p style="font-size:11px;color:' + (REC.on ? '#8fe6b8' : '#8fa0b8') + ';margin:0 0 8px">' +
      (REC.on ? (E ? '● recording · ' : '● 录像中 · ') + REC.frames.length + (E ? ' frames' : ' 帧')
              : (pack ? (E ? 'Saved: ' : '已存：') + pack.n + (E ? ' frames · ' : ' 帧 · ') + fmtDate(pack.at)
                      : (E ? 'Nothing recorded yet' : '还没录过'))) + '</p>' +
      '<div class="lb2">' + (REC.on
        ? '<button onclick="window.__h3d.recStopUI()">' + (E ? 'Stop & save' : '停止并保存') + '</button>'
        : '<button onclick="window.__h3d.recStartUI()">' + (E ? 'Start recording' : '开始录像') + '</button>') +
      '<button onclick="window.__h3d.recPlay()">' + (E ? 'Play' : '回放') + '</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">' + (E ? 'Close' : '关闭') + '</button></div>';
    openSheet(h);
  }
  function recStartUI() { recStart(); recSheet(); }
  function recStopUI() { recStop(); recSheet(); }

  // ============ 1.47.0（#3820）：房型评论（本机） ============
  var CMT_KEY = 'ik_h3d_cmt';
  function cmtMap() {
    try { return JSON.parse(localStorage.getItem(CMT_KEY) || '{}'); } catch (e) { return {}; }
  }
  function cmtOf(k) { var m = cmtMap(); return m[k] || []; }
  function cmtAdd(k, txt) {
    var t = String(txt || '').trim();
    if (!t) return toast(LANG === 'en' ? 'Empty' : '写点字再发');
    var m = cmtMap(), a = m[k] || [];
    a.unshift({ t: t.slice(0, 120), at: Date.now() });
    m[k] = a.slice(0, 20);
    try { localStorage.setItem(CMT_KEY, JSON.stringify(m)); } catch (e) {}
    cmtSheet(k);
  }
  function cmtDel(k, i) {
    var m = cmtMap(), a = m[k] || [];
    a.splice(i, 1); m[k] = a;
    try { localStorage.setItem(CMT_KEY, JSON.stringify(m)); } catch (e) {}
    cmtSheet(k);
  }
  function cmtSheet(k) {
    var E = LANG === 'en', t = TPL.filter(function (x) { return x.k === k; })[0];
    var a = cmtOf(k);
    var h = '<h3>' + (t ? tplName(t) : k) + ' · ' + (E ? 'notes' : '笔记') + '</h3>' +
      '<p style="font-size:10.5px;color:#8fa0b8;margin:0 0 6px">' +
      (E ? 'Your own notes about this blueprint, kept on this phone.' : '自己对这个房型的笔记，只存本机。') + '</p>' +
      '<textarea style="height:60px" placeholder="' + (E ? 'e.g. the west wall is weak' : '例如：西墙是弱点') + '"></textarea>' +
      '<div class="row" style="margin:5px 0 8px"><button class="pri" onclick="window.__h3d.cmtAdd(\'' + k + '\', document.querySelector(\'#sheetBox textarea\').value)">' +
      (E ? 'Add' : '记一条') + '</button></div>';
    if (!a.length) h += '<p style="font-size:11.5px;opacity:.8">' + (E ? 'No notes yet.' : '还没有笔记。') + '</p>';
    a.forEach(function (c, i) {
      h += '<div style="display:flex;align-items:flex-start;gap:5px;padding:5px 8px;border-radius:9px;background:rgba(255,255,255,.045);margin:0 0 4px">' +
        '<span style="font-size:11px;color:#dbe8ff;flex:1;line-height:1.5">' + c.t.replace(/</g, '&lt;') +
        '<br><span style="font-size:9px;color:#8fa0b8">' + fmtDate(c.at) + '</span></span>' +
        miniBtn(E ? 'Del' : '删', 'window.__h3d.cmtDel(\'' + k + '\',' + i + ')', 32, '#ffad9f') + '</div>';
    });
    h += '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">' + (E ? 'Close' : '关闭') + '</button></div>';
    openSheet(h);
  }

  // ---------------- 1.45.0（#3801）：房型库（本地评分） ----------------
  function rateMap() {
    try { return JSON.parse(localStorage.getItem('ik_h3d_rate') || '{}'); } catch (e) { return {}; }
  }
  function rateOf(k) { var m = rateMap(); return m[k] || 0; }
  function rateSet(k, v) {
    var m = rateMap();
    if (m[k] === v) delete m[k]; else m[k] = v;
    try { localStorage.setItem('ik_h3d_rate', JSON.stringify(m)); } catch (e) {}
    // 原位刷新星星，别整页重绘（重绘会把滚动位置弹回顶部）
    var el = document.getElementById('st_' + k);
    if (el) el.innerHTML = innerStars(k);
    else libSheet();
  }
  function difOf(d) {
    var m = { 1: ['简单', 'Easy'], 2: ['中等', 'Medium'], 3: ['硬核', 'Hard'] };
    var v = m[d || 2] || m[2];
    return LANG === 'en' ? v[1] : v[0];
  }
  function innerStars(k) {
    var r = rateOf(k), h = '';
    for (var i = 1; i <= 5; i++) {
      h += '<span onclick="window.__h3d.rateSet(\'' + k + '\',' + i + ')" style="cursor:pointer;font-size:16px;' +
        'line-height:19px;padding-right:7px;color:' + (i <= r ? '#ffd479' : '#4d5d73') + '">★</span>';
    }
    return h;
  }
  function starsOf(k) { return '<span id="st_' + k + '">' + innerStars(k) + '</span>'; }
  function libSheet() {
    var h = '<h3>' + (LANG === 'en' ? 'Blueprint library' : '房型库') + '</h3>' +
      '<div style="font-size:11px;color:#8fa0b8;margin:0 0 8px">' +
      (LANG === 'en' ? 'Tap stars to rate. Ratings stay on this phone.' : '点星星打分，评分只存本机。') + '</div>';
    var rows = TPL.map(function (t) {
      var s = rateOf(t.k);
      return '<div style="padding:8px 10px;border-radius:12px;background:rgba(255,255,255,.05);margin:0 0 6px">' +
        '<div style="display:flex;align-items:baseline;gap:6px"><b style="font-size:12.5px;color:#e8f1ff">' + tplName(t) + '</b>' +
        '<span id="fav_' + t.k + '" onclick="window.__h3d.favToggle(\'' + t.k + '\')" style="cursor:pointer;font-size:13px;color:#ffd479">' +
        (favList().indexOf(t.k) >= 0 ? '★' : '☆') + '</span>' +
        '<span style="font-size:9.5px;color:#6f829c;margin-left:auto">≈' + fmtN(t.sul || 0) + ' 硫 · ' + (t.ppl || '') + ' · ' + difOf(t.dif) + '</span></div>' +
        '<div style="margin:3px 0 5px">' + starsOf(t.k) + '</div>' +
        '<div style="display:flex;gap:5px"><button class="sb on" style="flex:1" onclick="window.__h3d.tplDetail(\'' + t.k + '\')">' +
        (LANG === 'en' ? 'Details' : '看详情') + '</button>' +
        '<button class="sb" style="flex:1" onclick="window.__h3d.tplGo(\'' + t.k + '\')">' +
        (LANG === 'en' ? 'Apply' : '套用') + '</button>' +
        '<button class="sb" style="flex:0 0 58px" onclick="window.__h3d.cmtSheet(\'' + t.k + '\')">' +
        (LANG === 'en' ? 'Notes' : '笔记') + (cmtOf(t.k).length ? ' ' + cmtOf(t.k).length : '') + '</button></div></div>';
    }).join('');
    h += rows;
    h += '<div style="font-size:11px;color:#8fa0b8;margin:10px 0 4px">' +
      (LANG === 'en' ? 'My saved ones' : '我存的') + ' · ' + TPL_MY.length + ' / ' + TPL_MY_MAX + '</div>';
    if (!TPL_MY.length) h += '<p style="font-size:11.5px;opacity:.8;margin:0 0 8px">' +
      (LANG === 'en' ? 'Nothing saved yet.' : '还没有，去「模板」页存一套。') + '</p>';
    TPL_MY.forEach(function (t) {
      h += '<div style="padding:8px 10px;border-radius:12px;background:rgba(255,255,255,.05);margin:0 0 6px">' +
        '<div style="display:flex;align-items:baseline;gap:6px"><b style="font-size:12.5px;color:#e8f1ff">' + t.name + '</b>' +
        '<span style="font-size:9.5px;color:#6f829c;margin-left:auto">' + fmtN(t.sul) + ' 硫 · ' + t.blocks + ' 块</span></div>' +
        '<div style="display:flex;gap:5px;margin-top:5px">' +
        '<button class="sb on" style="flex:1" onclick="window.__h3d.myTplUseAsk(' + t.id + ')">' +
        (LANG === 'en' ? 'Apply' : '套用') + '</button>' +
        '<button class="sb" style="flex:0 0 60px" onclick="window.__h3d.myTplShare(' + t.id + ')">' +
        (LANG === 'en' ? 'Share' : '分享') + '</button></div></div>';
    });
    h += '<div class="row"><button onclick="window.__h3d.myTplSheet()">' +
      (LANG === 'en' ? 'Manage mine' : '管理我的') + '</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">' + (LANG === 'en' ? 'Close' : '关闭') + '</button></div>';
    openSheet(h);
  }

  function myTplSheet() {
    var cur = state.pieces.length ? myTplStats(JSON.parse(snapshot())) : null;
    var h = '<h3>我的模板</h3>';
    h += '<div style="font-size:11px;color:#8fa0b8;margin:0 0 8px">存在本机 · 最多 ' + TPL_MY_MAX + ' 套（现在 ' + TPL_MY.length + ' 套）· 套用会替换当前场地，可撤销</div>';
    if (!TPL_MY.length) {
      h += '<p style="font-size:12.5px;opacity:.85;margin:0 0 8px">还没有自己的模板。在「模板」页点「＋ 存为模板」把现在这栋存进来。</p>';
    }
    TPL_MY.forEach(function (t) {
      var when = fmtDate(t.at);
      var diff = cur && cur.sul ? (t.sul - cur.sul) : 0;
      var cmp = '';
      if (!cur) cmp = '<span style="color:#8fa0b8">场上没房子，没法比</span>';
      else if (!cur.sul) cmp = '<span style="color:#8fa0b8">场上这套几乎不费硫</span>';
      else cmp = diff > 0 ? '<span style="color:#ffad9f">比现在多 ≈' + fmtN(diff) + ' 硫</span>'
        : (diff < 0 ? '<span style="color:#8fe6b8">比现在省 ≈' + fmtN(-diff) + ' 硫</span>' : '<span style="color:#8fa0b8">硫和现在一样</span>');
      h += '<div style="padding:8px 10px;border-radius:12px;background:rgba(255,255,255,.05);margin:0 0 6px">' +
        '<span style="font-size:9px;color:#8fe6b8;margin-right:4px">v' + (t.v || 1) + '</span>' +
        '<div style="display:flex;align-items:baseline;gap:6px"><b style="font-size:12.5px;color:#e8f1ff">' + t.name + '</b>' +
        '<span style="font-size:9.5px;color:#6f829c;margin-left:auto">' + when + '</span></div>' +
        '<div style="font-size:10.5px;color:#9fb0c6;margin:3px 0 5px">' + t.blocks + ' 块 · ≈' + fmtN(t.sul) + ' 硫 · 单人 ' +
        mmssOf(t.sec) + ' · ' + cmp + '</div>' +
        '<div style="display:flex;gap:5px">' +
        '<button class="sb on" style="flex:1" onclick="window.__h3d.myTplUseAsk(' + t.id + ')">套用</button>' +
        '<button class="sb" style="flex:0 0 56px" onclick="window.__h3d.myTplRename(' + t.id + ')">改名</button>' +
        '<button class="sb" style="flex:0 0 56px" onclick="window.__h3d.myTplShare(' + t.id + ')">分享</button>' +
        '<button class="sb" style="flex:0 0 50px" onclick="window.__h3d.diffWithTpl(' + t.id + ')">对图</button>' +
        '<button class="sb" style="flex:0 0 46px;color:#ffad9f" onclick="window.__h3d.myTplDelAsk(' + t.id + ')">删</button>' +
        '</div></div>';
    });
    h += '<div style="font-size:10.5px;color:#8fa0b8;margin:9px 0 4px">收到别人的分享码，先存成模板再挑着套：</div>' +
      '<textarea id="tplCode" placeholder="粘贴 IK3D1 分享码" style="width:100%;height:64px;border-radius:11px;border:1px solid rgba(255,255,255,.16);' +
      'background:rgba(255,255,255,.05);color:#dbe6f5;font-size:11px;padding:8px;outline:none;resize:none"></textarea>' +
      '<div class="row"><button onclick="window.__h3d.myTplImport()">存为模板</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
  }
  function myTplUseAsk(id) {
    var t = myTplFind(id);
    if (!t) return;
    openSheet('<h3>套用「' + t.name + '」？</h3>' +
      '<div style="font-size:11.5px;color:#cfe0f5;margin:0 0 6px">' + t.blocks + ' 块 · ≈' + fmtN(t.sul) + ' 硫 · 单人 ' + mmssOf(t.sec) + '</div>' +
      '<p style="font-size:11.5px;color:#ffad9f;margin:0 0 8px">当前场上的房子会被替换（可以撤销回来）。</p>' +
      '<div class="row"><button class="pri" onclick="window.__h3d.myTplUse(' + t.id + ')">替换并套用</button>' +
      '<button class="gray" onclick="window.__h3d.myTplSheet()">再看看</button></div>');
  }
  function myTplUse(id) {
    var t = myTplFind(id);
    if (!t) return;
    pushHistory();
    restore(JSON.stringify(t.pieces));
    refreshHud(); markDirty(); fitCamera(1.18);
    closeSheet();
    toast('已套用「' + t.name + '」· ' + t.blocks + ' 块（可撤销）');
  }
  function myTplRename(id) {
    var t = myTplFind(id);
    if (!t) return;
    openSheet('<h3>改名</h3><input id="tplName2" style="width:100%;height:40px;border-radius:12px;' +
      'border:1px solid rgba(255,255,255,.16);background:rgba(255,255,255,.05);color:#e8f1ff;font-size:13px;' +
      'padding:0 10px;outline:none" value="' + t.name + '">' +
      '<div class="row"><button class="pri" onclick="window.__h3d.myTplRenameDo(' + t.id + ')">保存</button>' +
      '<button class="gray" onclick="window.__h3d.myTplSheet()">返回</button></div>');
    var i = document.getElementById('tplName2');
    if (i) { i.focus(); i.select(); }
  }
  function myTplRenameDo(id) {
    var t = myTplFind(id);
    if (!t) return;
    var i = document.getElementById('tplName2');
    var nm = String((i && i.value) || '').trim();
    if (!nm) return toast('名字不能空着');
    t.name = nm.slice(0, 20);
    if (!saveTplMy()) return;
    buildTpl(); myTplSheet();
    toast('已改名：' + t.name);
  }
  function myTplDelAsk(id) {
    var t = myTplFind(id);
    if (!t) return;
    openSheet('<h3>删掉「' + t.name + '」？</h3>' +
      '<p style="font-size:11.5px;color:#ffad9f;margin:0 0 8px">删了就找不回来，分享码如果发过别人还能再存。</p>' +
      '<div class="row"><button class="pri" style="background:linear-gradient(160deg,#ffb2a8,#e06a5c)" onclick="window.__h3d.myTplDel(' + t.id + ')">确认删除</button>' +
      '<button class="gray" onclick="window.__h3d.myTplSheet()">不了</button></div>');
  }
  function myTplDel(id) {
    for (var i = TPL_MY.length - 1; i >= 0; i--) if (String(TPL_MY[i].id) === String(id)) TPL_MY.splice(i, 1);
    if (!saveTplMy()) return;
    buildTpl(); myTplSheet();
    toast('已删除');
  }
  function myTplShare(id) {
    var t = myTplFind(id);
    if (!t) return;
    var code;
    try { code = shareEncode(JSON.stringify(t.pieces)); } catch (e) { return toast('生成分享码失败'); }
    openSheet('<h3>分享「' + t.name + '」</h3>' +
      '<div style="font-size:11px;color:#8fa0b8;margin:0 0 6px">' + t.blocks + ' 块 · 码长 ' + code.length + ' 字符 · 对方在「我的模板 → 粘贴分享码」存进库</div>' +
      '<textarea readonly style="width:100%;height:96px;border-radius:11px;border:1px solid rgba(255,255,255,.16);' +
      'background:rgba(20,28,40,.7);color:#9fd8ff;font-size:10.5px;padding:8px;outline:none;resize:none">' + code + '</textarea>' +
      '<div class="row"><button class="pri" onclick="window.__h3d.myTplCopy(' + t.id + ')">复制分享码</button>' +
      '<button class="gray" onclick="window.__h3d.myTplSheet()">返回</button></div>');
    window.__tplCode = code;
  }
  function myTplCopy(id) {
    var t = myTplFind(id);
    var code = window.__tplCode || (t ? shareEncode(JSON.stringify(t.pieces)) : '');
    if (!code) return toast('没有可复制的码');
    var done = function () { toast('分享码已复制，发给对方就行'); };
    var fail = function () {
      var ta = document.createElement('textarea');
      ta.value = code; ta.style.position = 'fixed'; ta.style.opacity = '0';
      document.body.appendChild(ta); ta.select();
      try { document.execCommand('copy'); done(); } catch (e) { toast('复制失败，长按码自己抄一下'); }
      document.body.removeChild(ta);
    };
    if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(code).then(done, fail);
    else fail();
  }
  function myTplImport() {
    var ta = document.getElementById('tplCode');
    var r = shareDecode((ta && ta.value) || '');
    if (!r.ok) return toast('读不出来：' + r.why);
    var n = shareCount(r.json);
    if (!n) return toast('码里没有构件');
    if (TPL_MY.length >= TPL_MY_MAX) return toast('模板库满了（' + TPL_MY_MAX + ' 套），先删一套');
    var snap = JSON.parse(r.json);
    var st = myTplStats(snap);
    TPL_MY.unshift({ id: Date.now(), name: '导入 ' + st.blocks + ' 块', at: Date.now(), pieces: snap,
      blocks: st.blocks, sul: st.sul, sec: st.sec });
    if (!saveTplMy()) { TPL_MY.shift(); return; }
    buildTpl(); myTplSheet();
    toast('已存成模板：' + st.blocks + ' 块 · ≈' + fmtN(st.sul) + ' 硫');
  }

  // ---------------- 1.28.0（清单 #3661 – #3668）：方案对图（拿别人的码和自己这栋逐块比） ----------------
  var diffLayer = new THREE.Group();
  diffLayer.name = 'diffLayer';
  scene.add(diffLayer);
  var diffMatMiss = new THREE.LineBasicMaterial({ color: 0x5ad1ff, transparent: true, opacity: 0.95 });
  var diffMatExtra = new THREE.LineBasicMaterial({ color: 0xff6b5a, transparent: true, opacity: 0.9 });
  var diffLast = null;
  function keyOfArr(a) {
    var kind = a[0], x = a[1], z = a[2], l = a[3], d = a[5] || 0, t = a[6] || 0;
    if (isDeploy(kind)) return 'd:' + x + ',' + z + ',' + l + ':' + kind;
    if (kind === 'door') return 'dr:' + x + ',' + z + ',' + l + ',' + d;
    if (kind === 'wall' || kind === 'doorway' || kind === 'window') return 'w:' + x + ',' + z + ',' + l + ',' + d;
    if (kind === 'ladder') return 'ld:' + x + ',' + z + ',' + l + ',' + d;
    if (kind === 'tri') return 'c:' + x + ',' + z + ',' + l + ':tri' + (t | 0);
    return 'c:' + x + ',' + z + ',' + l + ':' + kind;
  }
  function diffOf(mineArr, otherArr) {
    var mine = {}, other = {};
    mineArr.forEach(function (a) { mine[keyOfArr(a)] = a; });
    otherArr.forEach(function (a) { other[keyOfArr(a)] = a; });
    var miss = [], extra = [], same = 0;
    Object.keys(other).forEach(function (k) { if (!mine[k]) miss.push(other[k]); else same++; });
    Object.keys(mine).forEach(function (k) { if (!other[k]) extra.push(mine[k]); });
    function pack(list) {
      var st = { blocks: 0, hp: 0, sul: 0, by: {} };
      list.forEach(function (a) {
        var kind = a[0], g = Math.max(0, Math.min(4, a[4] | 0));
        if (!isDeploy(kind)) {
          var r = RECIPE[kind] || RECIPE.wall, c = { wood: r.wood, stone: 0, metal: 0, hqm: 0 };
          if (g >= 1) c.wood += r.wood;
          if (g >= 2) c.stone += r.stone;
          if (g >= 3) c.metal += r.metal;
          if (g >= 4) c.hqm += r.hqm;
          st.sul += matSul(c);
          st.hp += (GRADES[g] ? GRADES[g].hp : 250);
        }
        st.blocks++;
        var nm = isDeploy(kind) ? nameOf(kind) : planName({ kind: kind, g: g });
        st.by[nm] = (st.by[nm] || 0) + 1;
      });
      return st;
    }
    return { miss: miss, extra: extra, same: same, missSt: pack(miss), extraSt: pack(extra),
      mineSt: pack(mineArr), otherSt: pack(otherArr), other: otherArr, mineArr: mineArr };
  }
  function diffLineOf(a, sign) {
    var kind = a[0], g = Math.max(0, Math.min(4, a[4] | 0));
    return sign + (isDeploy(kind) ? nameOf(kind) : planName({ kind: kind, g: g })) + ' ' + a[1] + ',' + a[2] + ' · 第 ' + ((a[3] | 0) + 1) + ' 层';
  }
  function diffRender(d, label) {
    diffLast = { d: d, label: label };
    var mmss = function (t) { return mmssOf(t); };
    var h = '<h3>和「' + label + '」比</h3>';
    h += '<div style="font-size:11px;color:#8fa0b8;margin:0 0 6px">' +
      '对方 ' + d.otherSt.blocks + ' 块 · ≈' + fmtN(d.otherSt.sul) + ' 硫 ｜ 我方 ' + d.mineSt.blocks + ' 块 · ≈' + fmtN(d.mineSt.sul) + ' 硫</div>';
    h += '<div style="display:flex;gap:6px;margin:0 0 8px">' +
      '<div style="flex:1;padding:7px 9px;border-radius:11px;background:rgba(90,209,255,.12);color:#9fe0ff;font-size:11px">要补 <b>' + d.miss.length + '</b> 块<br><span style="font-size:9.5px;opacity:.8">≈' + fmtN(d.missSt.sul) + ' 硫 · ' + fmtN(d.missSt.hp) + ' 血</span></div>' +
      '<div style="flex:1;padding:7px 9px;border-radius:11px;background:rgba(255,107,90,.12);color:#ffb0a6;font-size:11px">多出 <b>' + d.extra.length + '</b> 块<br><span style="font-size:9.5px;opacity:.8">≈' + fmtN(d.extraSt.sul) + ' 硫</span></div>' +
      '<div style="flex:1;padding:7px 9px;border-radius:11px;background:rgba(255,255,255,.06);color:#cfe0f5;font-size:11px">一样 <b>' + d.same + '</b> 块<br><span style="font-size:9.5px;opacity:.8">两边完全重合</span></div></div>';
    function byLines(st, color) {
      var keys = Object.keys(st.by);
      if (!keys.length) return '';
      keys.sort(function (a, b) { return st.by[b] - st.by[a]; });
      return '<div style="font-size:10.5px;color:' + color + ';line-height:1.6">' +
        keys.slice(0, 8).map(function (k) { return k + ' ×' + st.by[k]; }).join(' · ') +
        (keys.length > 8 ? ' …' : '') + '</div>';
    }
    if (d.miss.length) h += '<div style="margin:0 0 4px;font-size:10px;color:#8fa0b8">对方有、我没有：</div>' + byLines(d.missSt, '#9fe0ff');
    if (d.extra.length) h += '<div style="margin:6px 0 4px;font-size:10px;color:#8fa0b8">我有、对方没有：</div>' + byLines(d.extraSt, '#ffb0a6');
    var lines = [];
    d.miss.slice(0, 20).forEach(function (a) { lines.push(diffLineOf(a, '+ ')); });
    if (d.miss.length > 20) lines.push('… 还有 ' + (d.miss.length - 20) + ' 块要补');
    d.extra.slice(0, 20).forEach(function (a) { lines.push(diffLineOf(a, '- ')); });
    if (d.extra.length > 20) lines.push('… 还有 ' + (d.extra.length - 20) + ' 块多出');
    h += '<div style="margin:6px 0 4px;font-size:10px;color:#8fa0b8">逐块清单（+ 补 / - 拆，最多各 20 条）</div>' +
      '<div style="max-height:26vh;overflow:auto;font-size:10.5px;line-height:1.65;color:#cfe0f5;background:rgba(255,255,255,.04);border-radius:10px;padding:6px 8px">' +
      (lines.length ? lines.join('<br>') : '两边一块都不差，完全一样') + '</div>';
    h += '<div class="row"><button class="pri" onclick="window.__h3d.fixStart()">开始补差</button>' +
      '<button onclick="window.__h3d.diffPaint3D()">在 3D 里看差异</button></div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.fixSheet()">补差清单</button>' +
      '<button class="sb" onclick="window.__h3d.diffCopy()">复制补差清单</button></div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.diffToTpl()">对方方案存模板</button>' +
      '<button class="sb" onclick="window.__h3d.baseSave()">存为基线</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.diffOff()">关掉差异层</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
  }
  function diffPaint3D() {
    if (!diffLast) return;
    closeSheet();
    diffLayer.clear();
    var d = diffLast.d, n = 0, cap = 700;
    function put(a, mat) {
      if (n >= cap) return;
      var p = { kind: a[0], x: a[1], z: a[2], l: a[3], g: a[4], d: a[5] || 0, t: a[6] || 0 };
      var eg = edgeOf(p.kind, p.t);
      if (!eg) return;
      var pos = posOf(p);
      var ln = new THREE.LineSegments(eg, mat);
      ln.position.set(pos.x, pos.y, pos.z);
      ln.rotation.y = pos.rot;
      ln.scale.setScalar(1.03);
      ln.renderOrder = 4;
      diffLayer.add(ln);
      n++;
    }
    d.miss.forEach(function (a) { put(a, diffMatMiss); });
    d.extra.forEach(function (a) { put(a, diffMatExtra); });
    markDirty();
    toast('蓝=要补 ' + d.miss.length + ' 块，红=多出 ' + d.extra.length + ' 块');
  }
  function diffOff() {
    diffLayer.clear(); diffLast = null; markDirty(); closeSheet();
  }
  function diffText() {
    if (!diffLast) return '';
    var d = diffLast.d, L = [];
    L.push('方案对图：' + diffLast.label);
    L.push('对方 ' + d.otherSt.blocks + ' 块 · ≈' + fmtN(d.otherSt.sul) + ' 硫 ｜ 我方 ' + d.mineSt.blocks + ' 块 · ≈' + fmtN(d.mineSt.sul) + ' 硫');
    L.push('要补 ' + d.miss.length + ' 块（≈' + fmtN(d.missSt.sul) + ' 硫）· 多出 ' + d.extra.length + ' 块 · 一样 ' + d.same + ' 块');
    d.miss.slice(0, 40).forEach(function (a) { L.push(diffLineOf(a, '+ ')); });
    if (d.miss.length > 40) L.push('… 还有 ' + (d.miss.length - 40) + ' 块要补');
    d.extra.slice(0, 40).forEach(function (a) { L.push(diffLineOf(a, '- ')); });
    if (d.extra.length > 40) L.push('… 还有 ' + (d.extra.length - 40) + ' 块多出');
    return L.join('\n');
  }
  function diffCopy() {
    var t = diffText();
    if (!t) return toast('先比一次再复制');
    var done = function () { toast('补差清单已复制，直接发群'); };
    var fail = function () {
      var ta = document.createElement('textarea');
      ta.value = t; ta.style.position = 'fixed'; ta.style.opacity = '0';
      document.body.appendChild(ta); ta.select();
      try { document.execCommand('copy'); done(); } catch (e) { toast('复制失败，长按清单自己抄'); }
      document.body.removeChild(ta);
    };
    if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(t).then(done, fail);
    else fail();
  }
  function baseSave() {
    if (!diffLast) return toast('先比一次');
    try {
      localStorage.setItem('ik_h3d_base', JSON.stringify({ name: diffLast.label, at: Date.now(), pieces: diffLast.d.other }));
      toast('已存基线「' + diffLast.label + '」，随时可以再比');
    } catch (e) { toast('基线存不下，清一点浏览器空间'); }
  }
  function baseGet() {
    try {
      var b = JSON.parse(localStorage.getItem('ik_h3d_base') || 'null');
      if (b && Array.isArray(b.pieces) && b.pieces.length) return b;
    } catch (e) { }
    return null;
  }
  function baseClear() {
    try { localStorage.removeItem('ik_h3d_base'); } catch (e) { }
    toast('基线已清掉');
  }
  function diffSheet() {
    var b = baseGet();
    var h = '<h3>方案对图</h3>';
    h += '<div style="font-size:11px;color:#8fa0b8;margin:0 0 8px">拿队友的分享码（或自己存的模板、基线）逐块比：蓝=要补，红=多出</div>';
    if (b) {
      h += '<div style="padding:8px 10px;border-radius:12px;background:rgba(90,209,255,.1);margin:0 0 7px">' +
        '<div style="font-size:11.5px;color:#bfe8ff">基线：' + b.name + ' · ' + b.pieces.length + ' 块</div>' +
        '<div class="row" style="margin:6px 0 0"><button class="sb on" style="flex:1" onclick="window.__h3d.diffWithBase()">和基线比</button>' +
        '<button class="sb" style="flex:0 0 70px" onclick="window.__h3d.baseClear()">清基线</button></div></div>';
    }
    h += '<div style="font-size:10.5px;color:#8fa0b8;margin:6px 0 4px">粘贴对方的 IK3D1 分享码：</div>' +
      '<textarea id="diffCode" placeholder="IK3D1.XXXX.xxxx" style="width:100%;height:66px;border-radius:11px;border:1px solid rgba(255,255,255,.16);' +
      'background:rgba(255,255,255,.05);color:#dbe6f5;font-size:11px;padding:8px;outline:none;resize:none"></textarea>' +
      '<div class="row"><button class="pri" onclick="window.__h3d.diffWithCode()">和这码比</button>' +
      '<button onclick="window.__h3d.diffWithMine()">和我的模板比</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
  }
  function diffWithCode() {
    var ta = document.getElementById('diffCode');
    var r = shareDecode((ta && ta.value) || '');
    if (!r.ok) return toast('读不出来：' + r.why);
    var arr = JSON.parse(r.json);
    if (!arr.length) return toast('码里没有构件');
    diffRender(diffOf(JSON.parse(snapshot()), arr), '对方分享码');
  }
  function diffWithBase() {
    var b = baseGet();
    if (!b) return toast('还没有基线');
    diffRender(diffOf(JSON.parse(snapshot()), b.pieces), b.name + '（基线）');
  }
  function diffWithMine() {
    if (!TPL_MY.length) { toast('模板库是空的，先存一套'); return; }
    var h = '<h3>和我的模板比</h3>';
    TPL_MY.forEach(function (t) {
      h += '<div style="display:flex;gap:6px;align-items:center;padding:6px 8px;border-radius:10px;background:rgba(255,255,255,.05);margin:0 0 5px">' +
        '<span style="flex:1;font-size:11.5px;color:#e8f1ff">' + t.name + '<span style="font-size:9.5px;color:#8fa0b8"> · ' + t.blocks + ' 块</span></span>' +
        '<button class="sb" style="flex:0 0 62px" onclick="window.__h3d.diffWithTpl(' + t.id + ')">对比</button></div>';
    });
    h += '<div class="row"><button class="gray" onclick="window.__h3d.diffSheet()">返回</button></div>';
    openSheet(h);
  }
  function diffWithTpl(id) {
    var t = myTplFind(id);
    if (!t) return;
    diffRender(diffOf(JSON.parse(snapshot()), t.pieces), t.name);
  }

  // ---------------- 1.29.0（清单 #3669 – #3676）：补差执行（把对图结果变成能勾、能定位、能自动核对的活） ----------------
  var FIX = { id: '', on: false, label: '', miss: [], extra: [], done: {}, crew: {}, at: 0, cmeta: {}, log: [], pend: {} };
  var FIXLIST = [];
  var FIX_MAX = 5;
  function fixNewEntry(label, miss, extra) {
    return { id: Date.now() + Math.floor(Math.random() * 1000), on: false, label: label || '补差单', miss: miss || [], extra: extra || [], done: {}, crew: {}, at: Date.now(), cmeta: {}, log: [], pend: {} };
  }
  function fixCurIndex() {
    for (var i = 0; i < FIXLIST.length; i++) if (FIXLIST[i].id === FIX.id) return i;
    return -1;
  }
  var fixLayer = new THREE.Group();
  fixLayer.name = 'fixLayer';
  scene.add(fixLayer);
  var fixMatMiss = new THREE.LineBasicMaterial({ color: 0x5ad1ff, transparent: true, opacity: 0.95 });
  var fixMatExtra = new THREE.LineBasicMaterial({ color: 0xff6b5a, transparent: true, opacity: 0.9 });
  var fixMatDone = new THREE.LineBasicMaterial({ color: 0x63e6a0, transparent: true, opacity: 0.28 });
  var FIX_ORDER = { foundation: 0, tri: 1, wall: 2, doorway: 2, window: 2, door: 3, floor: 4, stairs: 5, ladder: 5, roof: 6 };
  function fixKeyOf(a) { return keyOfArr(a); }
  function fixPriority(a) { var o = FIX_ORDER[a[0]]; return o == null ? 7 : o; }
  function fixSorted(list) {
    return list.slice().sort(function (a, b) {
      var d = fixPriority(a) - fixPriority(b);
      if (d) return d;
      d = (a[3] | 0) - (b[3] | 0);
      if (d) return d;
      d = (a[2] | 0) - (b[2] | 0);
      if (d) return d;
      return (a[1] | 0) - (b[1] | 0);
    });
  }
  function fixSave() {
    try {
      if (!FIX.id) FIX.id = Date.now();
      var i = fixCurIndex();
      if (i < 0) FIXLIST.unshift(FIX); else FIXLIST[i] = FIX;
      FIX.at = Date.now();
      localStorage.setItem('ik_h3d_fix2', JSON.stringify({ v: 2, cur: FIX.id, list: FIXLIST }));
      localStorage.setItem('ik_h3d_fix', JSON.stringify({ label: FIX.label, miss: FIX.miss, extra: FIX.extra, done: FIX.done, crew: FIX.crew, at: FIX.at }));
      FIX.cmeta = FIX.cmeta || {}; FIX.log = FIX.log || []; FIX.pend = FIX.pend || {};
    } catch (e) { }
  }
  function fixLoad() {
    try {
      var pack = JSON.parse(localStorage.getItem('ik_h3d_fix2') || 'null');
      if (pack && pack.list && pack.list.length) {
        FIXLIST = pack.list;
        var hit = null;
        for (var i = 0; i < FIXLIST.length; i++) if (String(FIXLIST[i].id) === String(pack.cur)) hit = FIXLIST[i];
        FIX = hit || FIXLIST[0];
        FIXLIST.forEach(function (t) { t.cmeta = t.cmeta || {}; t.log = t.log || []; t.pend = t.pend || {}; });
      } else {
        var d = JSON.parse(localStorage.getItem('ik_h3d_fix') || 'null');
        if (d && (d.miss || d.extra)) {
          var e0 = fixNewEntry(d.label, d.miss, d.extra);
          e0.done = d.done || {}; e0.crew = d.crew || {}; e0.at = d.at || Date.now();
          FIXLIST = [e0]; FIX = e0;
          localStorage.setItem('ik_h3d_fix2', JSON.stringify({ v: 2, cur: e0.id, list: FIXLIST }));
        }
      }
    } catch (e) { }
  }
  function fixDoneAll(f) {
    f = f || FIX;
    var all = {};
    Object.keys(f.done || {}).forEach(function (k) { all[k] = 1; });
    Object.keys(f.crew || {}).forEach(function (n) {
      var m = f.crew[n] || {};
      Object.keys(m).forEach(function (k) { all[k] = 1; });
    });
    return all;
  }
  function fixStats(f) {
    f = f || FIX;
    var all = fixDoneAll(f);
    var total = f.miss.length + f.extra.length, done = 0, mine = 0, sul = 0;
    f.miss.forEach(function (a) {
      var k = fixKeyOf(a);
      if (all[k]) done++;
      else { var g = Math.max(0, Math.min(4, a[4] | 0)); sul += matSul(recipeOf(g, a[0])); }
      if ((f.done || {})[k]) mine++;
    });
    f.extra.forEach(function (a) { var k = fixKeyOf(a); if (all[k]) done++; if ((f.done || {})[k]) mine++; });
    return { total: total, done: done, mine: mine, crewDone: done - mine, left: total - done,
      sul: sul, pct: total ? Math.round(done / total * 100) : 0 };
  }
  function recipeOf(g, kind) {
    var r = RECIPE[kind] || RECIPE.wall, c = { wood: r.wood, stone: 0, metal: 0, hqm: 0 };
    if (g >= 1) c.wood += r.wood;
    if (g >= 2) c.stone += r.stone;
    if (g >= 3) c.metal += r.metal;
    if (g >= 4) c.hqm += r.hqm;
    return c;
  }
  function fixStart() {
    if (!diffLast) { toast('先比一次，才有补差清单'); return; }
    var d = diffLast.d;
    if (!d.miss.length && !d.extra.length) { toast('两边一块都不差，不用补'); return; }
    var mask = fixMaskOf(d.miss, d.extra), exist = null;
    FIXLIST.forEach(function (t) { if (!exist && fixMaskOf(t.miss, t.extra) === mask) exist = t; });
    if (exist) {
      FIX = exist; FIX.on = true;
      fixSave(); closeSheet(); diffOff2(); fixPaint(); fixHudRefresh(); fixSheet();
      var e0 = fixStats();
      toast('这张单之前建过（#' + mask + '），接着干：' + e0.done + '/' + e0.total);
      return;
    }
    if (FIXLIST.length >= FIX_MAX) { fixTasksSheet(); toast('最多跟 ' + FIX_MAX + ' 张单，先删一张'); return; }
    var e = fixNewEntry(diffLast.label, fixSorted(d.miss), fixSorted(d.extra));
    e.on = true;
    FIXLIST.unshift(e); FIX = e;
    fixSave();
    closeSheet();
    diffOff2();
    fixPaint();
    fixHudRefresh();
    toast('新补差单：' + FIX.miss.length + ' 块要补、' + FIX.extra.length + ' 块要拆（#' + mask + '）');
  }
  function diffOff2() { diffLayer.clear(); }
  function fixPaint() {
    fixLayer.clear();
    if (!FIX.on) { markDirty(); return; }
    var n = 0, cap = 700;
    function put(a, mat) {
      if (n >= cap) return;
      var p = { kind: a[0], x: a[1], z: a[2], l: a[3], g: a[4], d: a[5] || 0, t: a[6] || 0 };
      var eg = edgeOf(p.kind, p.t);
      if (!eg) return;
      var pos = posOf(p);
      var ln = new THREE.LineSegments(eg, mat);
      ln.position.set(pos.x, pos.y, pos.z);
      ln.rotation.y = pos.rot;
      ln.scale.setScalar(1.04);
      ln.renderOrder = 5;
      ln.userData.fixKey = fixKeyOf(a);
      fixLayer.add(ln);
      n++;
    }
    var all = fixDoneAll();
    FIX.miss.forEach(function (a) { put(a, all[fixKeyOf(a)] ? fixMatDone : fixMatMiss); });
    FIX.extra.forEach(function (a) { put(a, all[fixKeyOf(a)] ? fixMatDone : fixMatExtra); });
    markDirty();
    fixHudRefresh();
  }
  function fixHudRefresh() {
    var hud = document.getElementById('fixHud');
    if (!hud) return;
    hud.classList.toggle('on', FIX.on && !!(FIX.miss.length || FIX.extra.length));
    if (!FIX.on) return;
    var st = fixStats();
    var t = document.getElementById('fxTxt'), f = document.getElementById('fxFill'), pc = document.getElementById('fxPct'), dep = document.getElementById('fxDep');
    if (t) t.textContent = (FIXLIST.length > 1 ? '「' + (FIX.label || '单') + '」' : '补差 ') + st.done + '/' + st.total + ' 块' + (st.crewDone ? '（我 ' + st.mine + '）' : '');
    if (pc) pc.textContent = st.pct + '%';
    if (f) f.style.width = st.pct + '%';
    if (dep) {
      if (!st.left) { dep.textContent = '全补完了，和「' + FIX.label + '」对上了'; dep.style.color = '#8fe6b8'; }
      else {
        dep.textContent = '还差 ' + st.left + ' 块 · ≈' + fmtN(st.sul) + ' 硫' +
          (st.crewDone ? ' · 队友已 ' + st.crewDone : '') + ' · 蓝=要补 红=要拆';
        dep.style.color = '#8fa0b8';
      }
    }
  }
  function fixNext(dir) {
    if (!FIX.on || !fixStats().total) return toast('先开始一次补差');
    var list = fixSorted(FIX.miss.concat(FIX.extra));
    var pick = null;
    if (dir < 0) {
      for (var i = list.length - 1; i >= 0; i--) { if (!FIX.done[fixKeyOf(list[i])]) { pick = list[i]; break; } }
    } else {
      for (var j = 0; j < list.length; j++) { if (!FIX.done[fixKeyOf(list[j])]) { pick = list[j]; break; } }
    }
    if (!pick) return toast('全勾完了，这一单补完了');
    var isMiss = FIX.miss.indexOf(pick) >= 0;
    closeSheet();
    focusCell(pick[1], pick[2], pick[3]);
    planBeacon(pick, isMiss ? 0x5ad1ff : 0xff6b5a);
    toast((isMiss ? '该补：' : '该拆：') + diffLineOf(pick, '').replace(/^\+ |^- /, ''));
  }
  function fixTick(key) {
    if (!key) return;
    FIX.done[key] = !FIX.done[key];
    if (FIX.done[key]) fixMarkMine(key); else { delete FIX.pend[key]; }
    fixSave(); fixPaint();
    fixBcast();
    fixSheetRefresh();
  }
  function fixRecheck(quiet) {
    if (!FIX.on) return toast('先开始一次补差');
    var mine = {};
    JSON.parse(snapshot()).forEach(function (a) { mine[fixKeyOf(a)] = 1; });
    var hit = 0;
    FIX.miss.forEach(function (a) { var k = fixKeyOf(a); if (mine[k] && !FIX.done[k]) { FIX.done[k] = 1; fixMarkMine(k); hit++; } });
    FIX.extra.forEach(function (a) { var k = fixKeyOf(a); if (!mine[k] && !FIX.done[k]) { FIX.done[k] = 1; fixMarkMine(k); hit++; } });
    if (hit) fixBcast();
    fixSave(); fixPaint();
    if (!quiet) toast(hit ? '核出 ' + hit + ' 块已经补上/拆掉了，自动勾掉' : '还没有新补上的块');
    return hit;
  }
  function fixSheetRefresh() {
    if (document.getElementById('fxList')) fixSheet(1);
  }
  function fixSheet(keep) {
    if (!FIX.on && !FIX.miss.length && !FIX.extra.length) {
      fixLoad();
      if (FIX.miss.length || FIX.extra.length) FIX.on = true;
    }
    var st = fixStats();
    var h = '<h3>补差执行</h3>';
    if (!st.total) {
      h += '<div style="font-size:11.5px;color:#8fa0b8;margin:0 0 8px">还没有补差单。先「方案对图」比一次，再点「开始补差」，这里就会列成能勾的活。</div>' +
        '<div class="row"><button class="pri" onclick="window.__h3d.diffSheet()">去方案对图</button></div>' +
        '<div class="row"><button class="sb" onclick="window.__h3d.scanSheet()">接手半成品·抄录</button></div>' +
        '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
      openSheet(h);
      return;
    }
    h += '<div style="font-size:11px;color:#8fa0b8;margin:0 0 6px">对照「' + FIX.label + '」· 总共 ' + st.total +
      ' 块，已补 ' + st.done + ' 块</div>' +
      '<div style="height:6px;border-radius:999px;background:rgba(255,255,255,.12);overflow:hidden;margin:0 0 4px">' +
      '<i style="display:block;height:100%;width:' + st.pct + '%;border-radius:999px;background:linear-gradient(90deg,#7ee0a8,#4fb3ff)"></i></div>' +
      '<div style="font-size:10px;color:#8fa0b8;margin:0 0 8px">还差 ' + st.left + ' 块 · ≈' + fmtN(st.sul) + ' 硫；蓝框=要补，红框=要拆</div>';
    h += '<div class="row"><button class="pri" onclick="window.__h3d.fixRecheck()">按现在的房子核对</button>' +
      '<button onclick="window.__h3d.fixNext(1)">下一个</button></div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.fixNext(-1)">上一个</button>' +
      '<button class="sb" onclick="window.__h3d.fixCopy()">复制清单</button></div>';
    var rows = fixSorted(FIX.miss.concat(FIX.extra)).slice(0, 60);
    var doneAll = fixDoneAll(), whoOf = {};
    Object.keys(FIX.crew).forEach(function (n) {
      Object.keys(FIX.crew[n] || {}).forEach(function (k) { if (!FIX.done[k]) whoOf[k] = n; });
    });
    h += '<div id="fxList" style="max-height:22vh;overflow:auto;margin:6px 0 0">';
    rows.forEach(function (a) {
      var k = fixKeyOf(a), done = !!doneAll[k], mine = !!FIX.done[k], isMiss = FIX.miss.indexOf(a) >= 0;
      var tag = done && !mine ? '<span style="font-size:9px;color:#9fe0ff;background:rgba(90,209,255,.18);border-radius:6px;padding:1px 4px;margin-left:4px">' + whoOf[k] + ' ✓</span>' : '';
      h += '<div style="display:flex;align-items:center;gap:6px;padding:5px 7px;border-radius:9px;margin:0 0 4px;background:' +
        (done ? 'rgba(99,230,160,.1)' : (isMiss ? 'rgba(90,209,255,.09)' : 'rgba(255,107,90,.09)')) + '">' +
        '<span style="flex:0 0 16px;text-align:center;font-size:12px;color:' + (done ? '#8fe6b8' : (isMiss ? '#9fe0ff' : '#ffb0a6')) + '">' + (done ? '✓' : (isMiss ? '+' : '−')) + '</span>' +
        '<span style="flex:1;font-size:11px;color:' + (done ? '#8fa0b8' : '#dbe6f5') + ';text-decoration:' + (done ? 'line-through' : 'none') + '">' +
        diffLineOf(a, '').replace(/^\+ |^- /, '') + tag + '</span>' +
        '<button class="sb" style="flex:0 0 34px;min-height:24px;padding:0" onclick="window.__h3d.fixGotoKey(\'' + k.replace(/'/g, "\\'") + '\')">看</button>' +
        '<button class="sb" style="flex:0 0 46px;min-height:24px;padding:0;font-size:10px;white-space:nowrap" onclick="window.__h3d.fixTick(\'' + k.replace(/'/g, "\\'") + '\')">' + (mine ? '撤回' : (done ? '认领' : '勾掉')) + '</button></div>';
    });
    if (st.total > 60) h += '<div style="font-size:10px;color:#8fa0b8;padding:4px 2px">… 还有 ' + (st.total - 60) + ' 块，用「下一个」一块块走</div>';
    h += '</div>';
    h += '<div class="row"><button onclick="window.__h3d.fixCodeSheet()">任务码 · 发队友</button>' +
      '<button onclick="window.__h3d.fixQRSheet()">二维码</button></div>' +
      '<div class="row"><button onclick="window.__h3d.fixCrewSheet()">队伍进度</button>' +
      '<button class="sb" onclick="window.__h3d.fixTasksSheet()">我的单 ' + FIXLIST.length + '</button></div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.buildPlan()">施工清单</button>' +
      '<button class="sb" onclick="window.__h3d.diffSheet()">重新对图</button></div>';
    h += '<div class="row"><button class="sb" onclick="window.__h3d.scanSheet()">接手半成品·抄录</button>' +
      '<button class="gray" onclick="window.__h3d.fixEnd()">结束补差</button></div>' +
    '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
  }
  function scanSheet() {
    var h = '<h3>接手半成品</h3>';
    h += '<div style="font-size:11px;color:#8fa0b8;margin:0 0 7px">别人盖了一半、你想接着算：开着抄录走一圈，房子上真有的就点一下——不花材料、不做支撑校验，抄完既能落地，也能直接和目标方案算差。</div>';
    h += '<div style="font-size:11.5px;color:#dbe6f5;margin:0 0 4px">已抄 <b>' + SCAN.list.length + '</b> 块</div>';
    h += '<div class="row"><button class="pri" onclick="window.__h3d.scanStart()">开始抄录</button>' +
      '<button class="sb" onclick="window.__h3d.scanUndo()">撤销上一块</button></div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.scanLandSheet()">落地建成</button>' +
      '<button class="sb" onclick="window.__h3d.scanDiff()">按抄录算差</button></div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.matSheet()">要带多少料</button>' +
      '<button class="sb" onclick="window.__h3d.scanCopy()">复制抄录清单</button>' +
      '<button class="sb" onclick="window.__h3d.scanClearAsk()">清空抄录</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
  }
  function scanClearAsk() {
    var h = '<h3>清空抄录？</h3><div style="font-size:11.5px;color:#8fa0b8;margin:0 0 9px">' +
      '现在抄了 ' + SCAN.list.length + ' 块，清掉就没了（落地过的建筑不受影响）。</div>' +
      '<div class="row"><button class="pri" onclick="window.__h3d.scanClearDo()">清空</button>' +
      '<button class="sb" onclick="window.__h3d.scanSheet()">返回</button></div>';
    openSheet(h);
  }
  function scanClearDo() {
    SCAN.list = []; SCAN.hist = [];
    scanPaint(); scanSave(); closeSheet(); toast('抄录已清空');
  }
  function fixGotoKey(key) {
    var all = FIX.miss.concat(FIX.extra), hit = null;
    for (var i = 0; i < all.length; i++) { if (fixKeyOf(all[i]) === key) { hit = all[i]; break; } }
    if (!hit) return;
    closeSheet();
    focusCell(hit[1], hit[2], hit[3]);
    planBeacon(hit, FIX.miss.indexOf(hit) >= 0 ? 0x5ad1ff : 0xff6b5a);
  }
  function fixCopy() {
    var st = fixStats();
    if (!st.total) return toast('还没有补差单');
    var L = ['补差执行：' + FIX.label, '总共 ' + st.total + ' 块，已补 ' + st.done + ' 块，还差 ' + st.left + ' 块（≈' + fmtN(st.sul) + ' 硫）'];
    fixSorted(FIX.miss.concat(FIX.extra)).forEach(function (a) {
      L.push((fixDoneAll()[fixKeyOf(a)] ? '[x] ' : '[ ] ') + diffLineOf(a, '').replace(/^\+ |^- /, ''));
    });
    var t = L.join('\n');
    var done = function () { toast('补差清单已复制（[x]=已补）'); };
    var fail = function () {
      var ta = document.createElement('textarea');
      ta.value = t; ta.style.position = 'fixed'; ta.style.opacity = '0';
      document.body.appendChild(ta); ta.select();
      try { document.execCommand('copy'); done(); } catch (e) { toast('复制失败，长按清单自己抄'); }
      document.body.removeChild(ta);
    };
    if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(t).then(done, fail);
    else fail();
  }
  // ————— 1.30.0（#3677–#3684）：补差任务码 / 队伍进度 —————
  var FIX_TAG = 'IKFIX1', FIX_TAG3 = 'IKFIX3';
  function fixWho() { try { return localStorage.getItem('ik_h3d_who') || '我'; } catch (e) { return '我'; } }
  function fixSetWho(n) {
    n = String(n || '').trim().slice(0, 8) || '我';
    try { localStorage.setItem('ik_h3d_who', n); } catch (e) { }
    toast('这段进度记在「' + n + '」名下');
    fixCrewSheet();
  }
  function fixMaskOf(miss, extra) {
    var ks = (miss || []).concat(extra || []).map(fixKeyOf);
    ks.sort();
    return crc16(ks.join('|')).toString(36).toUpperCase();
  }
  function fixMask() { return fixMaskOf(FIX.miss, FIX.extra); }
  // 1.32.0（清单 #3693）：短码 IKFIX3 —— 构件按种类成组 + 30 位/件位打包 + 勾选存序号
  var FIX_KLIST = ['foundation', 'tri', 'wall', 'doorway', 'door', 'window', 'floor', 'stairs', 'roof',
    'ladder', 'ramp', 'platform', 'tc', 'box', 'turret', 'trap'];
  var FIX_KIDX = {};
  FIX_KLIST.forEach(function (k, i) { FIX_KIDX[k] = i; });
  // 30 位/件：x 10 位、z 10 位、层 l+1 4 位、材质 3 位、朝向 2 位、三角位 1 位
  function bitsPut(w, v, n) {
    var t = (Math.max(0, v | 0)).toString(2);
    while (t.length < n) t = '0' + t;
    w.bits += t.slice(t.length - n > 0 ? t.length - n : 0);
  }
  function bitsBytes(bits) {
    while (bits.length % 8) bits += '0';
    var out = '', i;
    for (i = 0; i < bits.length; i += 8) out += String.fromCharCode(parseInt(bits.substr(i, 8), 2));
    return out;
  }
  function fixRunPack(list) {
    var groups = {}, order = [];
    list.forEach(function (a) {
      if (FIX_KIDX[a[0]] == null) return;
      if (!groups[a[0]]) { groups[a[0]] = []; order.push(a[0]); }
      groups[a[0]].push(a);
    });
    order.sort(function (p, q) { return FIX_KIDX[p] - FIX_KIDX[q]; });
    var runs = '', arr = [];
    order.forEach(function (k) {
      var g = groups[k];
      runs += String.fromCharCode(FIX_KIDX[k]) + String.fromCharCode(g.length & 0xff, (g.length >> 8) & 0xff);
      g.forEach(function (a) { arr.push(a); });
    });
    return { runs: runs, arr: arr, n: order.length };
  }
  function fixCodeBuild() {
    var items = FIX.miss.concat(FIX.extra);
    var okShape = items.every(function (a) {
      return FIX_KIDX[a[0]] != null && a[1] >= 0 && a[2] >= 0 && a[1] < 1024 && a[2] < 1024 && (a[3] | 0) >= -1 && (a[3] | 0) < 15 && (a[4] | 0) >= -1 && (a[4] | 0) < 7;
    });
    if (!okShape) return fixCodeBuildLong();
    var pm = fixRunPack(FIX.miss), pe = fixRunPack(FIX.extra);
    var order = pm.arr.concat(pe.arr), idx = {};
    order.forEach(function (a, j) { idx[fixKeyOf(a)] = j; });
    var w = { bits: '' };
    order.forEach(function (a) {
      bitsPut(w, a[1], 10); bitsPut(w, a[2], 10); bitsPut(w, (a[3] | 0) + 1, 4);
      bitsPut(w, (a[4] | 0) + 1, 3); bitsPut(w, a[5] || 0, 2); bitsPut(w, a[6] || 0, 1);
    });
    var doneKeys = Object.keys(FIX.done).filter(function (k) { return idx[k] != null; });
    var head = String.fromCharCode(pm.n, pe.n) + pm.runs + pe.runs +
      String.fromCharCode(doneKeys.length & 0xff) +
      doneKeys.map(function (k) {
        var j = idx[k];
        return String.fromCharCode((j >> 8) & 0xff, j & 0xff);
      }).join('');
    var meta = utf8Of(JSON.stringify({ w: fixWho(), l: FIX.label, h: fixMask() }));
    var body = String.fromCharCode(meta.length >> 8 & 0xff, meta.length & 0xff) + meta + head + bitsBytes(w.bits);
    var b64 = btoa(body).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
    return FIX_TAG3 + '.' + crc16(body).toString(36).toUpperCase() + '.' + b64;
  }
  function fixCodeDecode3(body) {
    if (body.length < 3) return { ok: false, why: '短码太短' };
    var mlen = (body.charCodeAt(0) << 8) | body.charCodeAt(1);
    var meta;
    try { meta = JSON.parse(strOfBytes(body.substr(2, mlen))); } catch (e) { return { ok: false, why: '短码头损坏' }; }
    var p = 2 + mlen;
    function rd() { if (p >= body.length) return -1; return body.charCodeAt(p++); }
    var nM = rd(), nE = rd(), i, k, cnt, missTotal = 0;
    if (nM < 0 || nE < 0 || nM > 16 || nE > 16) return { ok: false, why: '短码分组不对' };
    var kinds = [];
    for (i = 0; i < nM + nE; i++) {
      var ki = rd();
      if (ki < 0 || ki >= FIX_KLIST.length) return { ok: false, why: '短码里有未知构件' };
      cnt = (rd() & 0xff) | ((rd() & 0xff) << 8);
      if (i < nM) missTotal += cnt;
      for (k = 0; k < cnt; k++) kinds.push(FIX_KLIST[ki]);
    }
    var nDone = rd();
    if (nDone < 0) return { ok: false, why: '短码缺勾选段' };
    var doneIdx = [];
    for (i = 0; i < nDone; i++) doneIdx.push(((rd() & 0xff) << 8) | (rd() & 0xff));
    var total = kinds.length, bits = '';
    for (i = p; i < body.length; i++) {
      var b = body.charCodeAt(i).toString(2);
      while (b.length < 8) b = '0' + b;
      bits += b;
    }
    if (bits.length < total * 30) return { ok: false, why: '短码坐标段不完整' };
    var out = [];
    for (i = 0; i < total; i++) {
      var o = i * 30;
      out.push([kinds[i], parseInt(bits.substr(o, 10), 2), parseInt(bits.substr(o + 10, 10), 2),
        parseInt(bits.substr(o + 20, 4), 2) - 1, parseInt(bits.substr(o + 24, 3), 2) - 1,
        parseInt(bits.substr(o + 27, 2), 2), parseInt(bits.substr(o + 29, 1), 2), 0, '']);
    }
    var keys = [];
    doneIdx.forEach(function (j) { if (out[j]) keys.push(fixKeyOf(out[j])); });
    return { ok: true, d: { v: 3, w: meta.w, l: meta.l, h: meta.h, m: out.slice(0, missTotal), e: out.slice(missTotal), k: keys } };
  }
  function fixCodeBuildLong() {
    var payload = {
      v: 1, w: fixWho(), l: FIX.label, h: fixMask(),
      m: FIX.miss.map(function (a) { return [a[0], a[1], a[2], a[3], a[4], a[5] || 0, a[6] || 0]; }),
      e: FIX.extra.map(function (a) { return [a[0], a[1], a[2], a[3], a[4], a[5] || 0, a[6] || 0]; }),
      k: Object.keys(FIX.done)
    };
    var bin = lzwPack(utf8Of(JSON.stringify(payload)));
    var b64 = btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
    return FIX_TAG + '.' + crc16(bin).toString(36).toUpperCase() + '.' + b64;
  }
  function fixDecode(raw) {
    var code = String(raw || '').replace(/[\s\u0000]+/g, '');
    var tag = code.indexOf(FIX_TAG3 + '.') === 0 ? FIX_TAG3 : (code.indexOf(FIX_TAG + '.') === 0 ? FIX_TAG : '');
    if (!tag) return { ok: false, why: '不是 IKFIX 任务码' };
    var m = code.slice(tag.length + 1).match(/^([0-9A-Z]{1,5})\.([A-Za-z0-9\-_]+)$/);
    if (!m) return { ok: false, why: '任务码格式不对' };
    var bin;
    try { bin = atob(m[2].replace(/-/g, '+').replace(/_/g, '/')); } catch (e) { return { ok: false, why: '字符不合法' }; }
    if (crc16(bin).toString(36).toUpperCase() !== m[1]) return { ok: false, why: '校验不过——码被截断或抄错' };
    if (tag === FIX_TAG3) return fixCodeDecode3(bin);
    var json = lzwUnpack(bin);
    if (!json) return { ok: false, why: '解压失败' };
    try {
      var d = JSON.parse(strOfBytes(json));
      if (!d || !Array.isArray(d.m)) return { ok: false, why: '码里没有补差单' };
      return { ok: true, d: d };
    } catch (e) { return { ok: false, why: '内容损坏' }; }
  }
  function fixCodeSheet() {
    if (!FIX.miss.length && !FIX.extra.length) { toast('先开始一次补差'); return; }
    var st = fixStats(), code = fixCodeBuild();
    var h = '<h3>补差任务码</h3>';
    h += '<div style="font-size:11px;color:#8fa0b8;margin:0 0 6px">任务 #' + fixMask() + ' · 「' + FIX.label + '」· ' + st.total +
      ' 块 · 已补 ' + st.done + '<br>把码发给队友，他导入就能看到同一张清单，各勾各的，回头再合并。</div>';
    h += '<div class="row"><input id="fxWho" value="' + fixWho().replace(/"/g, '&quot;') + '" maxlength="8" placeholder="你的名字" ' +
      'style="flex:1;height:34px;border-radius:10px;border:1px solid rgba(255,255,255,.16);background:rgba(255,255,255,.05);color:#e8f1ff;font-size:12px;padding:0 9px;outline:none">' +
      '<button class="sb" style="flex:0 0 54px" onclick="window.__h3d.fixSetWho(document.getElementById(\'fxWho\').value)">记名</button></div>';
    h += '<textarea id="fxCode" readonly style="width:100%;height:60px;border-radius:11px;border:1px solid rgba(255,255,255,.16);' +
      'background:rgba(255,255,255,.05);color:#9fe0ff;font-size:10px;padding:7px;outline:none;resize:none;word-break:break-all">' + code + '</textarea>';
    h += '<div style="font-size:9.5px;color:#8fa0b8;margin:2px 0 0">' + code.length + ' 字符 · 码里带你这份进度（' + Object.keys(FIX.done).length + ' 块）</div>';
    h += '<div class="row"><button class="pri" onclick="window.__h3d.fixCopyCode()">复制任务码</button>' +
      '<button onclick="window.__h3d.fixCopyInvite()">复制邀请话</button></div>' +
      '<div class="row"><button onclick="window.__h3d.fixQRSheet()">出二维码</button>' +
      '<button onclick="window.__h3d.fixImportSheet()">导入队友的码</button></div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.fixCopyCodeLong()">复制长码（旧版 1.31 队友用）</button></div>' +
      '<div style="font-size:9px;color:#8fa0b8;margin:-3px 0 5px;text-align:center">短码只有新版认，队友没升级就发长码</div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.fixCrewSheet()">队伍进度</button>' +
      '<button class="sb" onclick="window.__h3d.fixTasksSheet()">我的单 ' + FIXLIST.length + '</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.fixSheet()">回补差清单</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
    window.__h3d._fixCode = code;
  }
  function fixCopyStr(t, okMsg) {
    var done = function () { toast(okMsg); };
    var fail = function () {
      var ta = document.createElement('textarea');
      ta.value = t; ta.style.position = 'fixed'; ta.style.opacity = '0';
      document.body.appendChild(ta); ta.select();
      try { document.execCommand('copy'); done(); } catch (e) { toast('复制失败，长按自己抄'); }
      document.body.removeChild(ta);
    };
    if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(t).then(done, fail);
    else fail();
  }
  function fixCopyCode() {
    var c = window.__h3d._fixCode || fixCodeBuild();
    fixCopyStr(c, '任务码已复制，发群里让队友导入');
  }
  function fixCopyCodeLong() {
    var c = fixCodeBuildLong();
    fixCopyStr(c, '长码已复制（' + c.length + ' 字符），旧版 1.31 及以前能认');
  }
  function fixCopyInvite() {
    var st = fixStats();
    var t = '【补差任务 #' + fixMask() + '】' + FIX.label + '：共 ' + st.total + ' 块，还差 ' + st.left + ' 块（≈' + fmtN(st.sul) + ' 硫）。\n' +
      '在「建家模拟器 → 设置 → 补差执行 → 任务码 → 导入队友的码」粘下面这串，各补各的，补完把码发回来合并：\n' +
      (window.__h3d._fixCode || fixCodeBuild());
    fixCopyStr(t, '邀请话已复制（带任务码）');
  }
  function fixImportSheet(pre) {
    var h = '<h3>导入队友的码</h3>' +
      '<div style="font-size:11px;color:#8fa0b8;margin:0 0 6px">同一个任务码导入会把他的勾并进来；不是同一个任务，会让你选「换单」还是「只并进度」。</div>' +
      '<textarea id="fxIn" placeholder="IKFIX1.XXXX.xxxx" style="width:100%;height:66px;border-radius:11px;border:1px solid rgba(255,255,255,.16);' +
      'background:rgba(255,255,255,.05);color:#dbe6f5;font-size:11px;padding:8px;outline:none;resize:none">' + (pre || '') + '</textarea>' +
      '<div class="row"><button class="pri" onclick="window.__h3d.fixImportDo()">读这张单</button>' +
      '<button class="sb" onclick="window.__h3d.fixCodeSheet()">返回任务码</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
  }
  function fixImportDo() {
    var ta = document.getElementById('fxIn');
    var r = fixDecode((ta && ta.value) || '');
    if (!r.ok) return toast('读不出来：' + r.why);
    fixTakeCode(r.d, false);
  }
  function fixTakeCode(d, force) {
    var same = fixMask() === (d.h || '') && FIX.miss.length + FIX.extra.length > 0;
    if (!same && !force) {
      var st = fixStats(), n = d.m.length + (d.e || []).length;
      var h = '<h3>不是同一个任务</h3>' +
        '<div style="font-size:11.5px;color:#dbe6f5;margin:0 0 4px">我这边：#' + (FIX.miss.length + FIX.extra.length ? fixMask() : '空') + ' · 「' + (FIX.label || '未开始') + '」· ' + st.total + ' 块</div>' +
        '<div style="font-size:11.5px;color:#dbe6f5;margin:0 0 8px">他发来：#' + (d.h || '?') + ' · 「' + (d.l || '未命名') + '」· ' + n + ' 块</div>' +
        '<div class="row"><button class="pri" onclick="window.__h3d.fixTakeCodeForce(1)">按他的单重开</button>' +
        '<button class="sb" onclick="window.__h3d.fixTakeCodeForce(0)">只并他的进度</button></div>' +
        '<div class="row"><button class="gray" onclick="window.__h3d.fixCodeSheet()">返回</button></div>';
      openSheet(h);
      window.__h3d._pendingFix = d;
      return;
    }
    var name = String(d.w || '队友').slice(0, 8);
    if (!same && force === 1) {
      FIX.label = d.l || '队友任务';
      FIX.miss = d.m.map(function (a) { return [a[0], a[1], a[2], a[3], a[4] | 0, a[5] | 0, a[6] | 0, 0, '']; });
      FIX.extra = (d.e || []).map(function (a) { return [a[0], a[1], a[2], a[3], a[4] | 0, a[5] | 0, a[6] | 0, 0, '']; });
      FIX.done = {}; FIX.crew = {};
    }
    if (name === fixWho()) {
      (d.k || []).forEach(function (k) { FIX.done[k] = 1; });
    } else {
      var box = FIX.crew[name] || {};
      (d.k || []).forEach(function (k) { box[k] = 1; });
      FIX.crew[name] = box;
    }
    FIX.on = true;
    fixSave(); fixPaint(); fixHudRefresh();
    closeSheet(); fixSheet();
    toast(same || force === 1 ? '已并入「' + name + '」的 ' + (d.k || []).length + ' 块进度' : '只并了「' + name + '」的进度，任务没换');
  }
  function fixTakeCodeForce(mode) {
    var d = window.__h3d._pendingFix;
    if (!d) return;
    window.__h3d._pendingFix = null;
    fixTakeCode(d, mode === 1 ? 1 : 0);
  }
  function fixCrewSheet() {
    var st = fixStats();
    var h = '<h3>队伍进度</h3>';
    h += '<div style="font-size:11px;color:#8fa0b8;margin:0 0 6px">任务 #' + fixMask() + ' · 「' + (FIX.label || '未开始') + '」· ' + st.total + ' 块，已补 ' + st.done + '</div>';
    // 分段条
    if (st.total) {
      var segs = '';
      var minePct = Math.round((st.mine / st.total) * 100);
      segs += '<i style="display:block;height:100%;width:' + minePct + '%;background:#7ee0a8"></i>';
      var cols = ['#5ad1ff', '#ffd06a', '#c58bff', '#ff9f7a', '#8af0d0'];
      Object.keys(FIX.crew).forEach(function (n, i) {
        var c = 0, m = FIX.crew[n] || {};
        Object.keys(m).forEach(function (k) { if (!FIX.done[k]) c++; });
        segs += '<i style="display:block;height:100%;width:' + Math.round(c / st.total * 100) + '%;background:' + cols[i % cols.length] + '"></i>';
      });
      h += '<div style="height:7px;border-radius:999px;background:rgba(255,255,255,.12);overflow:hidden;display:flex;margin:0 0 8px">' + segs + '</div>';
    }
    var myMeta = fixCmeta(fixWho());
    h += '<div style="display:flex;align-items:center;gap:6px;padding:8px 10px;border-radius:11px;background:rgba(126,224,168,.12);margin:0 0 5px">' +
      '<span style="flex:1;font-size:11.5px;color:#c8f3dc">' + (fixWho() === '我' ? '我' : '我（' + fixWho() + '）') +
      '<span style="font-size:9.5px;color:#8fa0b8"> · ' + st.mine + ' 块 · ' + fixWhen(myMeta.lastAt) + '</span></span>' +
      '<span style="flex:0 0 auto;font-size:9.5px;color:#9fe0ff;padding:0 4px">待发 ' + Object.keys(FIX.pend || {}).length + '</span></div>';
    Object.keys(FIX.crew).forEach(function (n, i) {
      var m = FIX.crew[n] || {}, c = Object.keys(m).length, meta = fixCmeta(n);
      h += '<div style="display:flex;align-items:center;gap:5px;padding:8px 10px;border-radius:11px;background:rgba(255,255,255,.06);margin:0 0 5px">' +
        '<span style="flex:1;font-size:11.5px;color:#e8f1ff">' + n +
        '<span style="font-size:9.5px;color:#8fa0b8"> · 报 ' + c + ' 块 · ' + fixWhen(meta.lastAt) + '</span></span>' +
        '<button class="sb" style="flex:0 0 46px;min-height:26px;padding:0;font-size:10px" onclick="window.__h3d.fixCrewJump(\'' + String(n).replace(/'/g, "\\'") + '\')">接力</button>' +
        '<button class="sb" style="flex:0 0 40px;min-height:26px;padding:0;font-size:10px" onclick="window.__h3d.fixCrewClear(\'' + String(n).replace(/'/g, "\\'") + '\')">清掉</button></div>';
    });
    if (!Object.keys(FIX.crew).length) h += '<div style="font-size:10.5px;color:#8fa0b8;margin:2px 0 6px">还没有队友的进度；互相发一次增量码就出现了。</div>';
    h += '<div class="row"><button class="pri" onclick="window.__h3d.fixDeltaSheet()">发增量码</button>' +
      '<button onclick="window.__h3d.fixDeltaTake()">收增量码</button></div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.fixLogSheet()">时间线</button>' +
      '<button class="sb" onclick="window.__h3d.fixCodeSheet()">整单任务码</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.fixEnd()">收起补差</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
  }
  function fixCrewClear(name) {
    if (FIX.crew[name]) { delete FIX.crew[name]; fixSave(); fixPaint(); fixHudRefresh(); }
    toast('已清掉「' + name + '」的进度记录');
    fixCrewSheet();
  }

  // ————— 1.33.0（#3701–#3708）：队伍协作 —— 增量码 / 时间线 / 接力点 —————
  function fixCmeta(name) {
    if (!FIX.cmeta) FIX.cmeta = {};
    if (!FIX.cmeta[name]) FIX.cmeta[name] = { last: '', lastAt: 0, n: 0 };
    return FIX.cmeta[name];
  }
  function fixLogPush(who, key, c) {
    if (!FIX.log) FIX.log = [];
    var nm = who || fixWho(), now = Date.now(), top = FIX.log[0];
    // 同一人一分钟内的连续动作合成一条，时间线不再一行一行刷
    if (top && top.who === nm && now - top.t < 60000) {
      top.c = (top.c || 1) + (c || 1);
      top.t = now;
      if (key) top.k = key;
      var mm = fixCmeta(nm); if (key) mm.last = key; mm.lastAt = now; mm.n = (mm.n || 0) + (c || 1);
      return;
    }
    FIX.log.unshift({ t: now, who: nm, k: key || '', c: c || 1 });
    if (FIX.log.length > 40) FIX.log.length = 40;
    var m = fixCmeta(who || fixWho());
    if (key) m.last = key;
    m.lastAt = Date.now();
    m.n = (m.n || 0) + (c || 1);
  }
  function fixMarkMine(key) {
    if (!FIX.pend) FIX.pend = {};
    FIX.pend[key] = 1;
    fixLogPush(fixWho(), key, 1);
  }
  function fixIdxMap() {
    var m = {}, r = {};
    FIX.miss.concat(FIX.extra).forEach(function (a, i) { var k = fixKeyOf(a); m[k] = i; r[i] = k; });
    return { key2i: m, i2key: r };
  }
  // Crockford Base32：去掉了 I/L/O/U，念出来不会认错
  var B32A = '0123456789ABCDEFGHJKMNPQRSTVWXYZ';
  function b32enc(bytes) {
    var bits = '', out = '', i;
    for (i = 0; i < bytes.length; i++) { var b = bytes.charCodeAt(i).toString(2); while (b.length < 8) b = '0' + b; bits += b; }
    while (bits.length % 5) bits += '0';
    for (i = 0; i < bits.length; i += 5) out += B32A.charAt(parseInt(bits.substr(i, 5), 2));
    return out;
  }
  function b32dec(str) {
    var bits = '', i, out = '';
    str = String(str || '').toUpperCase().replace(/[IL]/g, '1').replace(/O/g, '0').replace(/U/g, 'V');
    for (i = 0; i < str.length; i++) {
      var v = B32A.indexOf(str.charAt(i));
      if (v < 0) return null;
      var b = v.toString(2); while (b.length < 5) b = '0' + b; bits += b;
    }
    for (i = 0; i + 8 <= bits.length; i += 8) out += String.fromCharCode(parseInt(bits.substr(i, 8), 2));
    return out;
  }
  function fixDeltaBuild() {
    if (!FIX.on) return '';
    var ix = fixIdxMap(), keys = Object.keys(FIX.pend || {}).filter(function (k) { return ix.key2i[k] != null; });
    if (!keys.length) return '';
    var who = fixWho(), wb = utf8Of(who), mask = utf8Of(fixMask());
    var body = String.fromCharCode(mask.length) + mask + String.fromCharCode(wb.length) + wb +
      String.fromCharCode(keys.length >> 8 & 0xff, keys.length & 0xff);
    keys.forEach(function (k) { var j = ix.key2i[k]; body += String.fromCharCode(j >> 8 & 0xff, j & 0xff); });
    return 'IKD1.' + crc16(body).toString(36).toUpperCase() + '.' + b32enc(body);
  }
  function fixDeltaDecode(raw) {
    var code = String(raw || '').replace(/[^0-9A-Za-z.\-_]/g, '');
    if (code.indexOf('IKD1.') !== 0) return { ok: false, why: '不是增量码（要 IKD1 开头）' };
    var m = code.slice(5).match(/^([0-9A-Z]{1,5})\.([0-9A-Z]+)$/);
    if (!m) return { ok: false, why: '增量码格式不对' };
    var body = b32dec(m[2]);
    if (body === null) return { ok: false, why: '增量码里有不认识的字符' };
    if (crc16(body).toString(36).toUpperCase() !== m[1]) return { ok: false, why: '校验不过——码抄漏了' };
    if (!body.length) return { ok: false, why: '增量码是空的' };
    var ml = body.charCodeAt(0), i = 1;
    if (!ml || body.length < 2 + ml) return { ok: false, why: '增量码不完整' };
    var mask = strOfBytes(body.substr(i, ml)); i += ml;
    var wl = body.charCodeAt(i); i++;
    if (!wl || body.length < i + wl + 2) return { ok: false, why: '增量码不完整' };
    var who = strOfBytes(body.substr(i, wl)); i += wl;
    var n = (body.charCodeAt(i) << 8) | body.charCodeAt(i + 1); i += 2;
    var idx = [];
    while (i + 1 < body.length && idx.length < n) { idx.push((body.charCodeAt(i) << 8) | body.charCodeAt(i + 1)); i += 2; }
    if (!idx.length) return { ok: false, why: '增量码里没有块' };
    return { ok: true, who: who, idx: idx, mask: mask };
  }
  function fixDeltaApply(raw, quiet) {
    var r = fixDeltaDecode(raw);
    if (!r.ok) { if (!quiet) toast('读不了：' + r.why); return r; }
    if (r.mask && r.mask !== fixMask()) {
      if (!quiet) toast('这是另一张单（#' + r.mask + '）的增量码，这边是 #' + fixMask() + '，并不上');
      return { ok: false, why: '不是同一张单', who: r.who };
    }
    var ix = fixIdxMap(), me = fixWho(), hit = 0, miss = 0;
    r.idx.forEach(function (j) {
      var k = ix.i2key[j];
      if (!k) { miss++; return; }
      if (r.who === me) { if (!FIX.done[k]) { FIX.done[k] = 1; hit++; } }
      else {
        if (!FIX.done[k]) {
          var box = FIX.crew[r.who] || {};
          if (!box[k]) { box[k] = 1; hit++; }
          FIX.crew[r.who] = box;
        }
      }
    });
    if (hit) {
      if (r.who !== fixWho()) fixLogPush(r.who, ix.i2key[r.idx[r.idx.length - 1]] || '', hit);
      fixSave(); fixPaint(); fixHudRefresh(); fixBcast();
    }
    if (!quiet) {
      toast(hit ? '并进「' + r.who + '」的 ' + hit + ' 块' + (miss ? '（' + miss + ' 块对不上这张单，跳过了）' : '')
        : '这几块本来就有了，没变化');
      if (document.getElementById('fxCrewBox')) fixCrewSheet();
    }
    return { ok: true, hit: hit, miss: miss, who: r.who };
  }
  function fixDeltaSheet() {
    var code = fixDeltaBuild();
    var pendN = Object.keys(FIX.pend || {}).length;
    var h = '<h3>发增量码</h3>';
    h += '<div style="font-size:11px;color:#8fa0b8;margin:0 0 7px">只发「上次发码之后新勾的块」，几块就十几字符——微信能发，也能念给队友听。</div>';
    if (!code) {
      h += '<div style="font-size:11.5px;color:#dbe6f5;margin:6px 0 10px">现在没有新勾的块。<br>先去补几块，再回来发。</div>' +
        '<div class="row"><button class="pri" onclick="window.__h3d.closeSheet()">去补</button></div>';
      openSheet(h); return;
    }
    var hp = code.split('.'), payload = hp[2] || '', groups = hp[0] + '.' + (hp[1] || '') + ' ' +
      (payload.match(/.{1,4}/g) || []).join(' ');
    h += '<div style="background:rgba(90,209,255,.1);border-radius:12px;padding:9px;margin:0 0 8px;text-align:center">' +
      '<div style="font-size:16px;letter-spacing:2px;color:#9fe0ff;word-break:break-all;font-weight:700">' + groups + '</div>' +
      '<div style="font-size:9.5px;color:#8fa0b8;margin-top:4px">' + code.length + ' 字符 · 带 ' + pendN + ' 块 · 谁念都行</div></div>';
    h += '<div class="row"><button class="pri" onclick="window.__h3d.fixDeltaCopy()">复制增量码</button>' +
      '<button onclick="window.__h3d.fixShout()">喊队友</button></div>' +
      '<div class="row"><button class="sb" onclick="window.__h3d.fixDeltaQR()">出二维码</button>' +
      '<button class="sb" onclick="window.__h3d.fixDeltaTake()">收队友的增量码</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.fixCrewSheet()">回队伍</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
  }
  function fixDeltaCopy() {
    var c = fixDeltaBuild();
    if (!c) return toast('现在没有新勾的块');
    var n = Object.keys(FIX.pend || {}).length;
    fixCopyStr(c, '增量码已复制（' + c.length + ' 字符，' + n + ' 块）。已经算发出去了');
    FIX.pend = {}; fixSave();
  }
  function fixShout() {
    var st = fixStats(), c = fixDeltaBuild();
    if (!c) return toast('先补几块再喊');
    var t = '【' + FIX.label + ' #' + fixMask() + '】我这单已补 ' + st.done + '/' + st.total + '。' +
      '刚才补的 ' + Object.keys(FIX.pend || {}).length + ' 块在这：\n' + c + '\n' +
      '（建家模拟器 → 补差 → 队伍 → 收队友的增量码，粘进去就并上）';
    fixCopyStr(t, '喊队友的话已复制，直接发群里');
    FIX.pend = {}; fixSave();
  }
  function fixDeltaQR() {
    var code = fixDeltaBuild();
    if (!code) return toast('现在没有新勾的块');
    var h = '<h3>增量码二维码</h3>';
    h += '<div style="font-size:11px;color:#8fa0b8;margin:0 0 7px">只有几块的时候码很短，这张二维码好扫得多，扫码页直接认。</div>';
    h += '<div style="text-align:center;background:#fff;border-radius:14px;padding:8px"><canvas id="fxQR"></canvas></div>';
    h += '<div id="fxQRMsg" style="font-size:9.5px;color:#8fa0b8;margin:5px 0 0;text-align:center">生成中…</div>' +
      '<div id="fxQRWarn" style="font-size:10px;color:#ffb98f;margin:4px 0 0;text-align:center"></div>';
    h += '<div class="row"><button class="pri" onclick="window.__h3d.fixSaveQR()">存二维码图</button>' +
      '<button onclick="window.__h3d.fixCopyCode2()">复制增量码</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.fixDeltaSheet()">回增量码</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
    window.__h3d._fixCode = code;
    setTimeout(function () { fixQRDraw(code); }, 40);
  }
  function fixCopyCode2() {
    var c = window.__h3d._fixCode || fixDeltaBuild();
    if (!c) return toast('没有可发的增量码');
    fixCopyStr(c, '增量码已复制');
    FIX.pend = {}; fixSave();
  }
  function fixDeltaTake() {
    var h = '<h3>收队友的增量码</h3>';
    h += '<div style="font-size:11px;color:#8fa0b8;margin:0 0 7px">把队友发来的 IKD1 那串粘进来，只并他新补的块，不动你自己的勾。</div>';
    h += '<textarea id="fxDelta" placeholder="IKD1.XXXX.XXXX…" style="width:100%;height:66px;border-radius:11px;border:1px solid rgba(255,255,255,.16);' +
      'background:rgba(255,255,255,.05);color:#9fe0ff;font-size:11px;padding:7px;outline:none;resize:none;word-break:break-all"></textarea>';
    h += '<div class="row"><button class="pri" onclick="window.__h3d.fixDeltaTakeDo()">并进来</button>' +
      '<button class="sb" onclick="window.__h3d.fixScanSheet()">扫二维码认</button></div>' +
    '<div class="row"><button class="gray" onclick="window.__h3d.fixCrewSheet()">回队伍</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
  }
  function fixDeltaTakeDo() {
    var el = document.getElementById('fxDelta');
    if (!el || !el.value.trim()) return toast('先把队友那串粘进来');
    var r = fixDeltaApply(el.value.trim(), false);
    if (!r.ok) return;
    el.value = '';
    fixCrewSheet();
  }
  function fixCrewJump(name) {
    var m = fixCmeta(name);
    if (!m.last) return toast('「' + name + '」还没报过进度');
    var p = null;
    FIX.miss.concat(FIX.extra).forEach(function (a) { if (fixKeyOf(a) === m.last) p = a; });
    if (!p) return toast('他那块不在这张单上了');
    closeSheet();
    focusCell(p[1], p[2], p[3]);
    planBeacon(p, 0xffd06a);
    toast('「' + name + '」最后补的是这块：' + diffLineOf(p, '').replace(/^\+ |^- /, ''));
  }
  function fixWhen(ts) {
    if (!ts) return '还没动静';
    var s = Math.max(0, Math.round((Date.now() - ts) / 1000));
    if (s < 60) return s + ' 秒前';
    if (s < 3600) return Math.round(s / 60) + ' 分钟前';
    if (s < 86400) return Math.round(s / 3600) + ' 小时前';
    return Math.round(s / 86400) + ' 天前';
  }
  function fixLogSheet() {
    var h = '<h3>队伍时间线</h3>';
    h += '<div style="font-size:11px;color:#8fa0b8;margin:0 0 7px">谁、什么时候、补了几块；最近 40 条。</div>';
    if (!FIX.log || !FIX.log.length) {
      h += '<div style="font-size:11.5px;color:#8fa0b8">还没有记录。勾几块，或者收一次队友的增量码就会记上。</div>';
    } else {
      h += '<div style="max-height:44vh;overflow:auto">';
      FIX.log.forEach(function (e) {
        var mine = e.who === fixWho();
        h += '<div style="display:flex;gap:7px;align-items:center;padding:6px 8px;border-radius:9px;background:' +
          (mine ? 'rgba(126,224,168,.1)' : 'rgba(255,255,255,.05)') + ';margin:0 0 4px">' +
          '<span style="flex:0 0 62px;font-size:10px;color:#8fa0b8">' + fixWhen(e.t) + '</span>' +
          '<span style="flex:1;font-size:11.5px;color:#e8f1ff">' + (e.who || '队友') + '</span>' +
          '<span style="flex:0 0 52px;text-align:right;font-size:10.5px;color:#9fe0ff">+' + (e.c || 1) + ' 块</span></div>';
      });
      h += '</div>';
    }
    h += '<div class="row"><button class="gray" onclick="window.__h3d.fixCrewSheet()">回队伍</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
  }
  // 同一浏览器里的多个标签页即时互看（跨手机做不到，别拿它当真同步）
  var FIX_BC = null;
  function fixBcastInit() {
    if (FIX_BC || typeof BroadcastChannel === 'undefined') return;
    try {
      FIX_BC = new BroadcastChannel('ik_h3d_fix_sync');
      FIX_BC.onmessage = function (ev) {
        var d = ev.data || {};
        if (!d || d.id !== FIX.id || !FIX.on) return;
        var ch = 0;
        (d.k || []).forEach(function (k) {
          if (!fixDoneAll()[k]) { FIX.done[k] = 1; ch++; }
        });
        if (ch) { fixSave(); fixPaint(); fixHudRefresh(); fixSheetRefresh(); toast('这个设备刚勾了 ' + ch + ' 块，已同步过来'); }
      };
    } catch (e) { FIX_BC = null; }
  }
  function fixBcast() {
    fixBcastInit();
    if (!FIX_BC) return;
    try {
      FIX_BC.postMessage({ id: FIX.id, k: Object.keys(FIX.done || {}), at: Date.now() });
    } catch (e) { }
  }

  // ————— 1.34.0（#3709–#3716）：接手半成品 —— 抄录模式 —————
  var SCAN = { on: false, list: [], hist: [] };
  var scanLayer = new THREE.Group();
  scanLayer.name = 'scanLayer';
  scene.add(scanLayer);
  var scanMatA = new THREE.MeshBasicMaterial({ color: 0x63e6a0, transparent: true, opacity: 0.36, depthWrite: false });
  var scanGeo = new THREE.BoxGeometry(1.35, 0.95, 1.35);
  var scanEdgeGeo = new THREE.EdgesGeometry(new THREE.BoxGeometry(2.0, 1.9, 2.0));
  var scanEdgeMat = new THREE.LineBasicMaterial({ color: 0x63e6a0, transparent: true, opacity: 0.85 });
  function scanKeyOf(p) {
    return keyOfArr([p.kind, p.x, p.z, p.l, p.g, p.d || 0, p.t || 0]);
  }
  function scanResolve(kind, hit) {
    var p = resolvePlace(kind, hit);
    if (kind !== 'wall' && kind !== 'doorway' && kind !== 'window' && kind !== 'door' && kind !== 'ladder') return p;
    // 抄录时不看「真房子」，只看已经抄过的边，所以最近那条已抄就顺着挪到下一条空边
    var gx = Math.floor(hit.point.x / CELL), gz = Math.floor(hit.point.z / CELL);
    var lx = hit.point.x - gx * CELL, lz = hit.point.z - gz * CELL;
    var lvl = Math.max(0, Math.floor(hit.point.y / H));
    var all = [{ d: 0, v: lz }, { d: 1, v: CELL - lx }, { d: 2, v: CELL - lz }, { d: 3, v: lx }]
      .sort(function (a, b) { return a.v - b.v; });
    for (var i = 0; i < all.length; i++) {
      var k = keyOfArr([kind, gx, gz, lvl, 0, all[i].d, 0]);
      var has = false;
      for (var j = 0; j < SCAN.list.length; j++) { if (scanKeyOf(SCAN.list[j]) === k) { has = true; break; } }
      if (!has) return { x: gx, z: gz, l: lvl, g: curGrade, kind: kind, t: 0, d: all[i].d };
    }
    return { x: gx, z: gz, l: lvl, g: curGrade, kind: kind, t: 0, d: all[0].d };
  }
  function scanMark(p) {
    if (!p) return;
    var k = scanKeyOf(p), found = -1;
    for (var i = 0; i < SCAN.list.length; i++) { if (scanKeyOf(SCAN.list[i]) === k) { found = i; break; } }
    if (found >= 0) {
      SCAN.hist.push({ add: false, p: SCAN.list[found] });
      SCAN.list.splice(found, 1);
      scanPaint(); scanHudRefresh();
      toast('撤回：' + nameOf(p.kind));
      return;
    }
    SCAN.list.push({ kind: p.kind, x: p.x, z: p.z, l: p.l, g: p.g, d: p.d || 0, t: p.t || 0 });
    SCAN.hist.push({ add: true, p: SCAN.list[SCAN.list.length - 1] });
    if (SCAN.hist.length > 400) SCAN.hist.shift();
    scanPaint(); scanHudRefresh();
    scanSave();
  }
  function scanArr() {
    return SCAN.list.map(function (p) { return [p.kind, p.x, p.z, p.l, p.g | 0, p.d || 0, p.t || 0, 0, '']; });
  }
  function scanPaint() {
    while (scanLayer.children.length) {
      var o = scanLayer.children.pop();
      scanLayer.remove(o);
      if (o.geometry && o.geometry !== scanGeo) o.geometry.dispose();
    }
    var cap = 600;
    SCAN.list.slice(0, cap).forEach(function (p) {
      var m = new THREE.Mesh(scanGeo, scanMatA);
      var pos = posOf(p);
      m.position.set(pos.x, pos.y + 0.5, pos.z);
      m.rotation.y = pos.rot || 0;
      scanLayer.add(m);
      var e = new THREE.LineSegments(scanEdgeGeo, scanEdgeMat);
      e.position.set(pos.x, pos.y + 0.95, pos.z);
      e.rotation.y = pos.rot || 0;
      scanLayer.add(e);
    });
    markDirty();
  }
  function scanHud() {
    var el = document.getElementById('scanHud');
    if (el) return el;
    el = document.createElement('div');
    el.id = 'scanHud';
    el.style.cssText = 'position:fixed;left:50%;transform:translateX(-50%);bottom:calc(env(safe-area-inset-bottom) + 196px);' +
      'width:calc(100% - 28px);max-width:384px;height:38px;display:none;align-items:center;gap:6px;padding:0 8px;' +
      'border-radius:13px;background:rgba(14,22,32,.9);backdrop-filter:blur(14px);-webkit-backdrop-filter:blur(14px);' +
      'border:1px solid rgba(99,230,160,.34);box-shadow:0 6px 18px rgba(0,0,0,.4);z-index:31;font-family:inherit';
    el.innerHTML = '<span style="flex:0 0 6px;height:6px;border-radius:99px;background:#63e6a0;box-shadow:0 0 8px #63e6a0"></span>' +
      '<span id="scTxt" style="flex:1;font-size:10.5px;color:#cfe8da;white-space:nowrap;overflow:hidden;text-overflow:ellipsis">抄录 0 块</span>' +
      '<button id="scUndo" style="flex:0 0 40px;height:26px;border-radius:9px;border:1px solid rgba(255,255,255,.16);background:rgba(255,255,255,.07);color:#dbe6f5;font-size:10px;padding:0">撤销</button>' +
      '<button id="scLand" style="flex:0 0 40px;height:26px;border-radius:9px;border:1px solid rgba(99,230,160,.42);background:rgba(99,230,160,.16);color:#9fe6c0;font-size:10px;padding:0">落地</button>' +
      '<button id="scDiff" style="flex:0 0 40px;height:26px;border-radius:9px;border:1px solid rgba(90,209,255,.42);background:rgba(90,209,255,.14);color:#9fe0ff;font-size:10px;padding:0">算差</button>' +
      '<button id="scClose" style="flex:0 0 22px;height:26px;border:none;background:none;color:#8fa0b8;font-size:15px;padding:0">×</button>';
    document.body.appendChild(el);
    el.querySelector('#scClose').onclick = function () { scanEnd(); };
    el.querySelector('#scUndo').onclick = function () { scanUndo(); };
    el.querySelector('#scLand').onclick = function () { scanLandSheet(); };
    el.querySelector('#scDiff').onclick = function () { scanDiff(); };
    return el;
  }
  function scanHudRefresh() {
    if (!SCAN.on) return;
    var el = scanHud();
    el.style.display = 'flex';
    var t = document.getElementById('scTxt');
    if (t) {
      var st = null;
      if (diffLast && diffLast.d) st = diffLast.d;
      var extra = st ? ' / 目标 ' + st.otherSt.blocks : '';
      t.textContent = '抄录 ' + SCAN.list.length + ' 块' + extra + (st ? ' · 差 ' + Math.max(0, st.otherSt.blocks - SCAN.list.length) : '');
    }
  }
  function scanStart() {
    if (SCAN.on) { closeSheet(); scanHudRefresh(); toast('抄录模式已经开着，点房子上有的构件就行'); return; }
    SCAN.on = true;
    window.__h3d.setMode && window.__h3d.setMode('build');
    scanHudRefresh();
    closeSheet();
    toast('抄录模式：点哪抄哪，不花材料、不做支撑校验');
  }
  function scanEnd() {
    SCAN.on = false;
    var el = document.getElementById('scanHud');
    if (el) el.style.display = 'none';
    scanSave();
  }
  function scanUndo() {
    var h = SCAN.hist.pop();
    if (!h) return toast('没有可撤的了');
    var k = scanKeyOf(h.p);
    if (h.add) {
      for (var i = 0; i < SCAN.list.length; i++) { if (scanKeyOf(SCAN.list[i]) === k) { SCAN.list.splice(i, 1); break; } }
    } else {
      SCAN.list.push(h.p);
    }
    scanPaint(); scanHudRefresh(); scanSave();
  }
  function scanSave() {
    try {
      localStorage.setItem('ik_h3d_scan', JSON.stringify({ on: SCAN.on, list: SCAN.list.slice(0, 600) }));
    } catch (e) { }
  }
  function scanLoad() {
    try {
      var d = JSON.parse(localStorage.getItem('ik_h3d_scan') || 'null');
      if (d && d.list && d.list.length) { SCAN.list = d.list; scanPaint(); }
    } catch (e) { }
  }
  function scanLandSheet() {
    if (!SCAN.list.length) return toast('还没抄东西');
    var h = '<h3>把抄录落地</h3>';
    h += '<div style="font-size:11px;color:#8fa0b8;margin:0 0 7px">抄录只是「记在这儿」，落地才会真建出来、算材料、走支撑。</div>';
    var sul = 0, mats = { wood: 0, stone: 0, metal: 0, hqm: 0 };
    SCAN.list.forEach(function (p) {
      var c = recipeOf(curGrade, p.kind);
      mats.wood += c.wood; mats.stone += c.stone; mats.metal += c.metal; mats.hqm += c.hqm;
      sul += matSul(c);
    });
    h += '<div style="font-size:11.5px;color:#dbe6f5;margin:0 0 6px">将建出 <b>' + SCAN.list.length + '</b> 块，材质按当前档（' + (GRADES[curGrade] ? GRADES[curGrade].name : '木') + '）。</div>';
    h += '<div style="font-size:10.5px;color:#9fe0ff;margin:0 0 8px">这次要花 ≈' + fmtN(sul) + ' 硫：木 ' + fmtN(mats.wood) +
      ' · 石 ' + fmtN(mats.stone) + (mats.metal ? ' · 金属 ' + fmtN(mats.metal) : '') + (mats.hqm ? ' · 高金 ' + fmtN(mats.hqm) : '') + '</div>';
    h += '<div class="row"><button class="pri" onclick="window.__h3d.scanLandDo(0)">落地，不清抄录</button>' +
      '<button class="sb" onclick="window.__h3d.scanLandDo(1)">落地并清空</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">先不落地</button></div>';
    openSheet(h);
  }
  function scanLandDo(clear) {
    if (!SCAN.list.length) return;
    pushHistory();
    var n = 0, fail = 0;
    SCAN.list.forEach(function (p) {
      var r = addPiece({ kind: p.kind, x: p.x, z: p.z, l: p.l, g: curGrade, d: p.d || 0, t: p.t || 0 });
      if (r) n++; else fail++;
    });
    recomputeSupport(); refreshCost();
    if (clear) { SCAN.list = []; SCAN.hist = []; scanPaint(); scanSave(); }
    scanHudRefresh();
    closeSheet();
    toast('落地 ' + n + ' 块' + (fail ? '，' + fail + ' 块位置冲突没建' : '') + '，材料已计入');
  }
  function scanNoGKey(p) { return keyOfArr([p[0], p[1], p[2], p[3], 0, p[5] || 0, p[6] || 0]); }
  function scanDiff() {
    if (!SCAN.list.length) return toast('还没抄东西，算不了差');
    if (!diffLast || !diffLast.d || !diffLast.d.other) return toast('先做一次「方案对图」，才知道要跟哪个方案比');
    var other = diffLast.d.other, mine = scanArr();
    // 抄录不记材质（现场看不出木/石），所以比的时候材质通配：位置、层、朝向对上就算「一样」
    var noG = {}, used = {};
    other.forEach(function (a) { noG[scanNoGKey(a)] = a; });
    mine = mine.map(function (p) {
      var k = scanNoGKey(p), o = noG[k];
      if (o && !used[k]) { used[k] = 1; return o; }
      return [p[0], p[1], p[2], p[3], 0, p[5] || 0, p[6] || 0, 0, ''];
    });
    var d = diffOf(mine, other);
    closeSheet();
    diffRender(d, diffLast.label + '（按抄录算）');
    toast('按抄录结果算：还差 ' + d.miss.length + ' 块，多了 ' + d.extra.length + ' 块');
  }
  function scanText() {
    if (!SCAN.list.length) return '';
    var L = ['# 抄录清单（' + SCAN.list.length + ' 块）', '', '| 构件 | 数量 |', '|---|---|'];
    var by = {}, order = [];
    SCAN.list.forEach(function (p) {
      if (!by[p.kind]) { by[p.kind] = 0; order.push(p.kind); }
      by[p.kind]++;
    });
    order.forEach(function (k) { L.push('| ' + nameOf(k) + ' | ' + by[k] + ' |'); });
    L.push('', '明细：');
    SCAN.list.forEach(function (p) {
      L.push('- ' + nameOf(p.kind) + ' ' + p.x + ',' + p.z + ' · 第 ' + ((p.l | 0) + 1) + ' 层');
    });
    return L.join('\n');
  }
  function scanCopy() {
    var t = scanText();
    if (!t) return toast('还没抄东西');
    fixCopyStr(t, '抄录清单已复制');
  }

  // ————— 1.31.0（#3685–#3692）：补差二维码 / 多单并行 —————

  // ————— 1.35.0（#3717–#3724）：照图复刻 —— 把截图贴到地上当图纸 —————
  var TRACE = { on: false, rot: 0, op: 0.34, cells: 8, ox: 0, oz: 0, mesh: null, tex: null, img: null, data: '', ratio: 1 };
  var traceGroup = new THREE.Group();
  traceGroup.name = 'traceGroup';
  scene.add(traceGroup);
  function traceApply() {
    if (!TRACE.mesh) return;
    var w = TRACE.cells * CELL, h = w * (TRACE.ratio || 1);
    TRACE.mesh.scale.set(w, h, 1);
    TRACE.mesh.position.set(TRACE.ox, 0.035, TRACE.oz);
    TRACE.mesh.rotation.set(-Math.PI / 2, 0, TRACE.rot * Math.PI / 180);
    TRACE.mesh.material.opacity = TRACE.op;
    var btn = document.getElementById('trBtn');
    if (btn) btn.className = 'trbtn' + (TRACE.on ? ' on' : '');
  }
  function traceOn(b) {
    TRACE.on = !!b;
    if (TRACE.mesh) TRACE.mesh.visible = TRACE.on;
    if (propGroup) propGroup.visible = !TRACE.on;              // #3721：图纸模式把树石收起来，别挡视线
    traceSyncDiff();
    traceApply();
    traceSave();
    toast(TRACE.on ? '图纸已显示（树石已隐藏）' : '图纸已隐藏');
  }
  function traceSyncDiff() {                                    // #3723：图纸亮着时把差异线调淡
    if (diffMatMiss) diffMatMiss.opacity = TRACE.on ? 0.5 : 0.95;
    if (diffMatExtra) diffMatExtra.opacity = TRACE.on ? 0.45 : 0.9;
  }
  function traceSetImage(dataURL, done) {
    var img = new Image();
    img.onload = function () {
      if (TRACE.tex) TRACE.tex.dispose();
      var tex = new THREE.Texture(img);
      tex.needsUpdate = true;
      tex.minFilter = THREE.LinearFilter;
      tex.magFilter = THREE.LinearFilter;
      tex.wrapS = tex.wrapT = THREE.ClampToEdgeWrapping;
      if (THREE.SRGBColorSpace) tex.colorSpace = THREE.SRGBColorSpace;
      TRACE.img = img;
      TRACE.tex = tex;
      TRACE.data = dataURL;
      TRACE.ratio = Math.max(0.2, Math.min(3, img.height / Math.max(1, img.width)));
      if (TRACE.mesh) {
        traceGroup.remove(TRACE.mesh);
        TRACE.mesh.geometry.dispose();
        TRACE.mesh.material.dispose();
      }
      var mat = new THREE.MeshBasicMaterial({
        map: tex, transparent: true, opacity: TRACE.op, depthWrite: false, side: THREE.DoubleSide,
        polygonOffset: true, polygonOffsetFactor: -2, polygonOffsetUnits: -2
      });
      TRACE.mesh = new THREE.Mesh(new THREE.PlaneGeometry(1, 1), mat);
      TRACE.mesh.renderOrder = 2;
      TRACE.mesh.visible = TRACE.on;
      traceGroup.add(TRACE.mesh);
      traceApply();
      traceSave();
      if (done) done();
    };
    img.onerror = function () { toast('这张图读不出来，换一张试试'); };
    img.src = dataURL;
  }
  function traceSave() {
    if (!TRACE.data) return;
    idbSet('trace', {
      data: TRACE.data, rot: TRACE.rot, op: TRACE.op, cells: TRACE.cells,
      ox: TRACE.ox, oz: TRACE.oz, on: TRACE.on
    }).catch(function () { });
  }
  function traceLoad() {
    idbGet('trace').then(function (v) {
      if (!v || !v.data) return;
      TRACE.rot = v.rot || 0; TRACE.op = v.op || 0.34; TRACE.cells = v.cells || 8;
      TRACE.ox = v.ox || 0; TRACE.oz = v.oz || 0;
      traceSetImage(v.data, function () {
        if (v.on) traceOn(true);
      });
    }).catch(function () { });
  }
  function tracePick() {
    var el = document.getElementById('trFile');
    if (!el) return;
    el.value = '';
    el.click();
  }
  function traceFile(inp) {
    var f = inp.files && inp.files[0];
    if (!f) return;
    if (f.size > 8 * 1024 * 1024) return toast('图太大了，8MB 以内');
    var rd = new FileReader();
    rd.onload = function () {
      traceSetImage(rd.result, function () {
        TRACE.on = true;
        if (TRACE.mesh) TRACE.mesh.visible = true;
        if (propGroup) propGroup.visible = false;
        traceSyncDiff(); traceApply(); traceSave();
        traceSheet();
        toast('图纸已贴到地上，用缩放/旋转对到房子上');
      });
    };
    rd.readAsDataURL(f);
  }
  function traceStep(kind) {
    if (!TRACE.mesh) return tracePick();
    if (kind === 'cells+' && TRACE.cells < 16) TRACE.cells += 2;
    if (kind === 'cells-' && TRACE.cells > 4) TRACE.cells -= 2;
    if (kind === 'rot') TRACE.rot = (TRACE.rot + 90) % 360;
    if (kind === 'op+' && TRACE.op < 0.7) TRACE.op = Math.round((TRACE.op + 0.08) * 100) / 100;
    if (kind === 'op-' && TRACE.op > 0.1) TRACE.op = Math.round((TRACE.op - 0.08) * 100) / 100;
    if (kind === 'x+') TRACE.ox += CELL;
    if (kind === 'x-') TRACE.ox -= CELL;
    if (kind === 'z+') TRACE.oz += CELL;
    if (kind === 'z-') TRACE.oz -= CELL;
    if (kind === 'center') { TRACE.ox = 0; TRACE.oz = 0; }
    traceApply(); traceSave();
    var sh = document.getElementById('sheet');
    if (sh && sh.className.indexOf('on') >= 0) traceSheet();
  }
  function traceClearAsk() {
    var h = '<h3>清掉图纸？</h3><div style="font-size:11.5px;color:#8fa0b8;margin:0 0 9px">' +
      '贴的参考图会一起删掉，房子和抄录不受影响。</div>' +
      '<div class="row"><button class="pri" onclick="window.__h3d.traceClear()">清掉</button>' +
      '<button class="sb" onclick="window.__h3d.traceSheet()">返回</button></div>';
    openSheet(h);
  }
  function traceClear() {
    if (TRACE.mesh) {
      traceGroup.remove(TRACE.mesh);
      TRACE.mesh.geometry.dispose();
      TRACE.mesh.material.dispose();
      TRACE.mesh = null;
    }
    if (TRACE.tex) { TRACE.tex.dispose(); TRACE.tex = null; }
    TRACE.on = false; TRACE.data = '';
    if (propGroup) propGroup.visible = true;
    traceSyncDiff(); traceApply(); closeSheet();
    idbSet('trace', null).catch(function () { });
    toast('图纸已清掉');
  }
  function traceSheet() {
    var h = '<h3>照图复刻</h3>';
    if (!TRACE.mesh) {
      h += '<div style="font-size:11px;color:#8fa0b8;margin:0 0 8px">把游戏里截图得到的俯拍图、平面图、别人房子的照片贴到地上当图纸，对着它一块块摆。图只给你看，不影响造价、不参与点击。</div>' +
        '<div class="row"><button class="pri" onclick="window.__h3d.tracePick()">选一张图</button>' +
        '<button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>' +
        '<input id="trFile" type="file" accept="image/*" style="display:none" onchange="window.__h3d.traceFile(this)">';
      openSheet(h);
      return;
    }
    h += '<div style="font-size:11px;color:#8fa0b8;margin:0 0 6px">覆盖 ' + TRACE.cells + ' × ' +
      Math.max(1, Math.round(TRACE.cells * TRACE.ratio)) + ' 格 · 旋转 ' + TRACE.rot + '° · 透明度 ' +
      Math.round(TRACE.op * 100) / 100 + '</div>';
    h += '<div class="row"><button class="pri" onclick="window.__h3d.traceOn(' + (TRACE.on ? 'false' : 'true') + ')">' +
      (TRACE.on ? '隐藏图纸' : '显示图纸') + '</button>' +
      '<button onclick="window.__h3d.tracePick()">换一张</button></div>';
    h += '<input id="trFile" type="file" accept="image/*" style="display:none" onchange="window.__h3d.traceFile(this)">';
    h += '<div class="row"><button class="sb" onclick="window.__h3d.traceStep(\'cells-\')">缩小</button>' +
      '<button class="sb" onclick="window.__h3d.traceStep(\'cells+\')">放大</button>' +
      '<button class="sb" onclick="window.__h3d.traceStep(\'rot\')">转 90°</button></div>';
    h += '<div class="row"><button class="sb" onclick="window.__h3d.traceStep(\'op-\')">更淡</button>' +
      '<button class="sb" onclick="window.__h3d.traceStep(\'op+\')">更实</button>' +
      '<button class="sb" onclick="window.__h3d.traceStep(\'center\')">回正中</button></div>';
    h += '<div class="row"><button class="sb" onclick="window.__h3d.traceStep(\'x-\')">左移一格</button>' +
      '<button class="sb" onclick="window.__h3d.traceStep(\'x+\')">右移一格</button></div>';
    h += '<div class="row"><button class="sb" onclick="window.__h3d.traceStep(\'z-\')">上移一格</button>' +
      '<button class="sb" onclick="window.__h3d.traceStep(\'z+\')">下移一格</button></div>';
    h += '<div class="row"><button class="sb" onclick="window.__h3d.scanSheet()">去抄录</button>' +
      '<button class="sb" onclick="window.__h3d.scanCsv()">抄录导出 CSV</button></div>';
    h += '<div class="row"><button class="gray" onclick="window.__h3d.traceClearAsk()">清掉图纸</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
  }
  function scanCsv() {
    if (!SCAN.list.length) return toast('还没抄东西，导不了');
    var L = ['构件,格x,格z,层,朝向,三角'];
    SCAN.list.forEach(function (p) {
      L.push([nameOf(p.kind), p.x, p.z, (p.l | 0) + 1, p.d || 0, p.t || 0].join(','));
    });
    fixCopyStr(L.join('\n'), '抄录 CSV 已复制（' + SCAN.list.length + ' 行）');
  }


  // ————— 1.36.0（#3725–#3732）：要带多少料 · 分几趟搬 —————
  var MAT = { inv: { wood: 0, stone: 0, metal: 0, hqm: 0 }, trip: 2000, src: 'fix' };
  function matLoad() {
    try {
      var d = JSON.parse(localStorage.getItem('ik_h3d_inv') || 'null');
      if (d) {
        MAT.inv.wood = Math.max(0, d.wood | 0); MAT.inv.stone = Math.max(0, d.stone | 0);
        MAT.inv.metal = Math.max(0, d.metal | 0); MAT.inv.hqm = Math.max(0, d.hqm | 0);
        MAT.trip = Math.max(200, (d.trip | 0) || 2000);
      }
    } catch (e) { }
  }
  function matSave() {
    try {
      localStorage.setItem('ik_h3d_inv', JSON.stringify({
        wood: MAT.inv.wood, stone: MAT.inv.stone, metal: MAT.inv.metal, hqm: MAT.inv.hqm, trip: MAT.trip
      }));
    } catch (e) { }
  }
  function matArrToP(a) { return { kind: a[0], x: a[1], z: a[2], l: a[3], g: a[4], d: a[5] || 0, t: a[6] || 0 }; }
  function matPieces() {
    if (MAT.src === 'fix' && FIX && FIX.miss && FIX.miss.length) return FIX.miss.map(matArrToP);
    if (MAT.src === 'scan' && SCAN.list.length) return SCAN.list.map(function (p) { return { kind: p.kind, x: p.x, z: p.z, l: p.l, g: p.g }; });
    return state.pieces.slice();
  }
  function matSum(list) {
    var t = { blocks: 0, wood: 0, stone: 0, metal: 0, hqm: 0, sul: 0, hp: 0, by: {} };
    list.forEach(function (p) {
      var c = costOf(p), g = Math.max(0, Math.min(4, p.g | 0));
      t.blocks++;
      t.wood += c.wood; t.stone += c.stone; t.metal += c.metal; t.hqm += c.hqm;
      t.sul += matSul(c);
      if (!isDeploy(p.kind)) {
        t.hp += (p.hpMax || (GRADES[g] ? GRADES[g].hp : 250));
        var nm = planName({ kind: p.kind, g: g });
        t.by[nm] = (t.by[nm] || 0) + 1;
      }
    });
    return t;
  }
  function matTrips(list, trip) {
    var out = [], cur = { list: [], sul: 0, mats: { wood: 0, stone: 0, metal: 0, hqm: 0 } };
    list.forEach(function (p) {
      var c = costOf(p), s = matSul(c);
      if (cur.sul > 0 && cur.sul + s > trip) { out.push(cur); cur = { list: [], sul: 0, mats: { wood: 0, stone: 0, metal: 0, hqm: 0 } }; }
      cur.list.push(p); cur.sul += s;
      cur.mats.wood += c.wood; cur.mats.stone += c.stone; cur.mats.metal += c.metal; cur.mats.hqm += c.hqm;
    });
    if (cur.list.length) out.push(cur);
    return out;
  }
  function matGap(t) {
    var g = { wood: 0, stone: 0, metal: 0, hqm: 0 }, extra = { wood: 0, stone: 0, metal: 0, hqm: 0 };
    ['wood', 'stone', 'metal', 'hqm'].forEach(function (k) {
      var d = t[k] - MAT.inv[k];
      if (d > 0) g[k] = d; else extra[k] = -d;
    });
    return { gap: g, extra: extra };
  }
  function matCanBuild(list) {
    // 按现有库存顺序消耗，算出能盖到第几块（#3728）
    var inv = { wood: MAT.inv.wood, stone: MAT.inv.stone, metal: MAT.inv.metal, hqm: MAT.inv.hqm }, n = 0;
    for (var i = 0; i < list.length; i++) {
      var c = costOf(list[i]);
      if (c.wood > inv.wood || c.stone > inv.stone || c.metal > inv.metal || c.hqm > inv.hqm) break;
      inv.wood -= c.wood; inv.stone -= c.stone; inv.metal -= c.metal; inv.hqm -= c.hqm; n++;
    }
    return { can: n, left: inv };
  }
  function matSetInv(inp, k) {
    var v = Math.max(0, parseInt(inp.value, 10) || 0);
    MAT.inv[k] = v; matSave();
    matSheet();
  }
  function matSetTrip(n) { MAT.trip = Math.max(200, n | 0); matSave(); matSheet(); }
  function matSrc(kind) { MAT.src = kind; matSheet(); }
  function matSheet() {
    var list = matPieces();
    var h = '<h3>要带多少料</h3>';
    if (!list.length) {
      h += '<div style="font-size:11.5px;color:#8fa0b8;margin:0 0 9px">现在没有可算的东西：先盖几块房子，或者先做一次「方案对图」拿到补差单。</div>' +
        '<div class="row"><button class="pri" onclick="window.__h3d.diffSheet()">去方案对图</button>' +
        '<button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
      openSheet(h);
      return;
    }
    var t = matSum(list), gap = matGap(t), can = matCanBuild(list), trips = matTrips(list, MAT.trip);
    h += '<div class="row" style="margin-bottom:6px">' +
      '<button class="sb' + (MAT.src === 'fix' ? ' on' : '') + '" onclick="window.__h3d.matSrc(\'fix\')">补差单' + (FIX.miss.length ? ' ' + FIX.miss.length + ' 块' : '') + '</button>' +
      '<button class="sb' + (MAT.src === 'scan' ? ' on' : '') + '" onclick="window.__h3d.matSrc(\'scan\')">抄录 ' + SCAN.list.length + ' 块</button>' +
      '<button class="sb' + (MAT.src === 'house' ? ' on' : '') + '" onclick="window.__h3d.matSrc(\'house\')">整栋 ' + state.pieces.length + ' 块</button></div>';
    h += '<div style="display:flex;gap:6px;margin:0 0 7px">' +
      '<div style="flex:1;padding:7px 9px;border-radius:12px;background:rgba(90,209,255,.1);color:#9fe0ff;font-size:11px">' +
      '要带 <b>' + fmtN(t.sul) + '</b> 硫<br><span style="font-size:9.5px;opacity:.85">' + t.blocks + ' 块 · ' + fmtN(t.hp) + ' 血</span></div>' +
      '<div style="flex:1;padding:7px 9px;border-radius:12px;background:rgba(126,224,168,.1);color:#9fe6c0;font-size:11px">' +
      '分 <b>' + trips.length + '</b> 趟<br><span style="font-size:9.5px;opacity:.85">每趟 ≤ ' + fmtN(MAT.trip) + ' 硫</span></div></div>';
    h += '<div style="font-size:11px;color:#dbe6f5;line-height:1.7;margin:0 0 8px">木 ' + fmtN(t.wood) +
      ' · 石 ' + fmtN(t.stone) + ' · 金属 ' + fmtN(t.metal) + ' · 高金 ' + fmtN(t.hqm) + '</div>';
    // 库存
    h += '<div style="font-size:10.5px;color:#8fa0b8;margin:6px 0 4px">手里已经有（填了才能算缺口）</div>';
    h += '<div style="display:flex;gap:5px;margin:0 0 6px">' +
      ['wood', 'stone', 'metal', 'hqm'].map(function (k) {
        var nm = { wood: '木', stone: '石', metal: '金属', hqm: '高金' }[k];
        return '<div style="flex:1"><div style="font-size:9px;color:#8fa0b8;margin-bottom:2px">' + nm + '</div>' +
          '<input type="number" min="0" step="100" value="' + (MAT.inv[k] || '') + '" ' +
          'onchange="window.__h3d.matSetInv(this,\'' + k + '\')" style="width:100%;height:34px;border-radius:10px;' +
          'border:1px solid rgba(255,255,255,.16);background:rgba(255,255,255,.05);color:#e8f1ff;font-size:12px;padding:0 6px;outline:none"></div>';
      }).join('') + '</div>';
    var anyGap = gap.gap.wood + gap.gap.stone + gap.gap.metal + gap.gap.hqm > 0;
    if (anyGap) {
      h += '<div style="font-size:11px;color:#ffb0a6;line-height:1.7;margin:0 0 4px">还缺：' +
        ['wood', 'stone', 'metal', 'hqm'].filter(function (k) { return gap.gap[k] > 0; })
          .map(function (k) { return ({ wood: '木 ', stone: '石 ', metal: '金属 ', hqm: '高金 ' })[k] + fmtN(gap.gap[k]); }).join(' · ') + '</div>';
      h += '<div style="font-size:11px;color:#9fe6c0;margin:0 0 6px">按现有库存能先盖 ' + can.can + ' / ' + t.blocks + ' 块</div>';
    } else if (MAT.inv.wood + MAT.inv.stone + MAT.inv.metal + MAT.inv.hqm > 0) {
      h += '<div style="font-size:11px;color:#9fe6c0;margin:0 0 6px">库存够了，直接开工 · 盖完还能剩木 ' + fmtN(gap.extra.wood) + ' · 石 ' + fmtN(gap.extra.stone) + '</div>';
    }
    // 每趟硫上限
    h += '<div class="row" style="margin-bottom:6px">' +
      [1000, 2000, 5000, 10000].map(function (n) {
        return '<button class="sb' + (MAT.trip === n ? ' on' : '') + '" onclick="window.__h3d.matSetTrip(' + n + ')">' + (n / 1000) + 'k</button>';
      }).join('') + '</div>';
    h += '<div class="row"><button class="pri" onclick="window.__h3d.matTripsSheet()">看每趟带什么</button>' +
      '<button onclick="window.__h3d.matCopy()">复制采购单</button></div>';
    h += '<div class="row"><button class="sb" onclick="window.__h3d.matConvSheet()">换算器</button>' +
      '<button class="sb" onclick="window.__h3d.buildPlan()">施工清单</button></div>';
    h += '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
  }
  function matTripsSheet() {
    var list = matPieces(), trips = matTrips(list, MAT.trip);
    var h = '<h3>分 ' + trips.length + ' 趟搬</h3>';
    h += '<div style="font-size:11px;color:#8fa0b8;margin:0 0 7px">每趟上限 ' + fmtN(MAT.trip) + ' 硫；按构件顺序切，够一趟就开下一趟。</div>';
    h += '<div style="overflow:auto;max-height:62vh">';
    trips.slice(0, 12).forEach(function (tp, i) {
      h += '<div style="padding:7px 9px;border-radius:12px;background:rgba(255,255,255,.05);margin:0 0 5px">' +
        '<div style="font-size:11.5px;color:#cfe0f5;margin:0 0 3px">第 ' + (i + 1) + ' 趟 · ' + tp.list.length + ' 块 · ≈' + fmtN(tp.sul) + ' 硫</div>' +
        '<div style="font-size:10px;color:#8fa0b8">木 ' + fmtN(tp.mats.wood) + ' · 石 ' + fmtN(tp.mats.stone) +
        (tp.mats.metal ? ' · 金属 ' + fmtN(tp.mats.metal) : '') + (tp.mats.hqm ? ' · 高金 ' + fmtN(tp.mats.hqm) : '') + '</div>' +
        '<div style="font-size:10px;color:#9fe0ff;margin-top:3px">' + tp.list.slice(0, 6).map(function (p) {
          return nameOf(p.kind) + (p.l ? ' L' + ((p.l | 0) + 1) : '');
        }).join(' · ') + (tp.list.length > 6 ? ' …' : '') + '</div></div>';
    });
    if (trips.length > 12) h += '<div style="font-size:10px;color:#8fa0b8;padding:4px 2px">… 还有 ' + (trips.length - 12) + ' 趟</div>';
    h += '</div><div class="row"><button class="sb" onclick="window.__h3d.matSheet()">返回</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
  }
  function matConvSheet() {
    var h = '<h3>材料换算</h3>';
    h += '<div style="font-size:11px;color:#8fa0b8;margin:0 0 8px">按熔炉近似：木 1 硫 / 石 2 硫 / 金属 4 硫 / 高金 8 硫（1 硫 = 2 石 = 4 木）。</div>';
    h += '<div style="display:flex;gap:5px;margin:0 0 6px">' +
      ['wood', 'stone', 'metal', 'hqm'].map(function (k) {
        var nm = { wood: '木', stone: '石', metal: '金属', hqm: '高金' }[k];
        return '<div style="flex:1"><div style="font-size:9px;color:#8fa0b8;margin-bottom:2px">' + nm + '</div>' +
          '<input id="cv_' + k + '" type="number" min="0" step="100" oninput="window.__h3d.matConvDo()" ' +
          'style="width:100%;height:34px;border-radius:10px;border:1px solid rgba(255,255,255,.16);' +
          'background:rgba(255,255,255,.05);color:#e8f1ff;font-size:12px;padding:0 6px;outline:none"></div>';
      }).join('') + '</div>';
    h += '<div id="cvOut" style="font-size:12px;color:#9fe0ff;line-height:1.8;min-height:40px"></div>';
    h += '<div class="row"><button class="gray" onclick="window.__h3d.matSheet()">返回</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
  }
  function matConvDo() {
    var out = 0, parts = [];
    [['wood', 1], ['stone', 2], ['metal', 4], ['hqm', 8]].forEach(function (kv) {
      var el = document.getElementById('cv_' + kv[0]);
      var v = el ? (parseInt(el.value, 10) || 0) : 0;
      if (v > 0) { out += v * kv[1]; parts.push(({ wood: '木', stone: '石', metal: '金属', hqm: '高金' })[kv[0]] + ' ' + v); }
    });
    var box = document.getElementById('cvOut');
    if (!box) return;
    box.innerHTML = out ? ('≈ <b>' + fmtN(out) + '</b> 硫（' + parts.join(' + ') + '）<br>' +
      '折成石头 ≈ ' + fmtN(Math.round(out / 2)) + ' · 折成木头 ≈ ' + fmtN(out * 4)) : '填一项就有结果';
  }
  function matCopyText() {
    var list = matPieces(), t = matSum(list), gap = matGap(t), trips = matTrips(list, MAT.trip);
    var L = ['# 备料清单 · house3d', ''];
    L.push('- 目标：' + (MAT.src === 'fix' ? '补差单还差 ' : (MAT.src === 'scan' ? '抄录 ' : '整栋房子 ')) + t.blocks + ' 块');
    L.push('- 需要：木 ' + t.wood + ' · 石 ' + t.stone + ' · 金属 ' + t.metal + ' · 高金 ' + t.hqm);
    L.push('- 硫当量：≈' + Math.round(t.sul) + ' · 血量 ' + Math.round(t.hp));
    if (gap.gap.wood + gap.gap.stone + gap.gap.metal + gap.gap.hqm > 0) {
      L.push('- 还缺：' + ['wood', 'stone', 'metal', 'hqm'].filter(function (k) { return gap.gap[k] > 0; })
        .map(function (k) { return ({ wood: '木', stone: '石', metal: '金属', hqm: '高金' })[k] + ' ' + gap.gap[k]; }).join(' · '));
    }
    L.push('- 分 ' + trips.length + ' 趟（每趟 ≤ ' + MAT.trip + ' 硫）');
    trips.forEach(function (tp, i) {
      L.push('  ' + (i + 1) + '. ' + tp.list.length + ' 块 · ≈' + Math.round(tp.sul) + ' 硫 · 木' + tp.mats.wood + '/石' + tp.mats.stone +
        (tp.mats.metal ? '/金属' + tp.mats.metal : '') + (tp.mats.hqm ? '/高金' + tp.mats.hqm : ''));
    });
    return L.join('\n');
  }
  function matCopy() {
    var t = matCopyText();
    fixCopyStr(t, '备料清单已复制');
  }

  function fixTasksSheet() {
    var h = '<h3>我的补差单</h3>';
    h += '<div style="font-size:11px;color:#8fa0b8;margin:0 0 7px">最多跟 ' + FIX_MAX + ' 张单，同时改几栋房也不丢进度；点一张切过去。</div>';
    if (!FIXLIST.length) {
      h += '<div style="font-size:11.5px;color:#8fa0b8;margin:0 0 8px">还没有补差单。先「方案对图」比一次，再点「开始补差」。</div>' +
        '<div class="row"><button class="pri" onclick="window.__h3d.diffSheet()">去方案对图</button></div>';
    }
    FIXLIST.forEach(function (t, i) {
      var st = fixStats(t), cur = t.id === FIX.id, mask = fixMaskOf(t.miss, t.extra);
      h += '<div style="padding:8px 9px;border-radius:12px;margin:0 0 6px;background:' +
        (cur ? 'rgba(90,209,255,.13)' : 'rgba(255,255,255,.06)') + ';border:1px solid ' +
        (cur ? 'rgba(90,209,255,.4)' : 'rgba(255,255,255,.08)') + '">' +
        '<div style="display:flex;align-items:center;gap:6px"><b style="flex:1;font-size:12px;color:#e8f1ff">' + (t.label || '补差单') +
        '<span style="font-size:9.5px;color:#8fa0b8"> #' + mask + '</span></b>' +
        '<span style="font-size:10px;color:' + (cur ? '#9fe0ff' : '#8fa0b8') + '">' + (cur ? '当前' : '切换') + '</span></div>' +
        '<div style="height:4px;border-radius:999px;background:rgba(255,255,255,.12);overflow:hidden;margin:5px 0 3px">' +
        '<i style="display:block;height:100%;width:' + st.pct + '%;background:linear-gradient(90deg,#7ee0a8,#5ad1ff)"></i></div>' +
        '<div style="display:flex;align-items:center;gap:6px"><span style="flex:1;font-size:10px;color:#8fa0b8">' +
        st.done + '/' + st.total + ' 块 · 还差 ' + st.left + ' 块 · ≈' + fmtN(st.sul) + ' 硫</span>' +
        (cur ? '' : '<button class="sb" style="flex:0 0 44px;min-height:24px;padding:0;font-size:10px" onclick="window.__h3d.fixSwitch(' + t.id + ')">切</button>') +
        '<button class="sb" style="flex:0 0 44px;min-height:24px;padding:0;font-size:10px" onclick="window.__h3d.fixDelTask(' + t.id + ')">删</button></div></div>';
    });
    h += '<div class="row"><button onclick="window.__h3d.fixSheet()">当前单清单</button>' +
      '<button class="sb" onclick="window.__h3d.fixSummaryCopy()">导出全部摘要</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
  }
  function fixSwitch(id) {
    if (String(FIX.id) === String(id)) return fixSheet();
    fixSave();
    var hit = null;
    FIXLIST.forEach(function (t) { if (String(t.id) === String(id)) hit = t; });
    if (!hit) return;
    FIX = hit; FIX.on = true;
    fixSave(); fixPaint(); fixHudRefresh(); fixSheet();
    toast('切到「' + (FIX.label || '补差单') + '」· ' + fixStats().done + '/' + fixStats().total);
  }
  function fixDelTask(id) {
    var i = -1;
    FIXLIST.forEach(function (t, j) { if (String(t.id) === String(id)) i = j; });
    if (i < 0) return;
    var wasCur = String(FIXLIST[i].id) === String(FIX.id);
    FIXLIST.splice(i, 1);
    if (wasCur) {
      if (FIXLIST.length) { FIX = FIXLIST[0]; FIX.on = true; }
      else FIX = { id: '', on: false, label: '', miss: [], extra: [], done: {}, crew: {}, at: 0 };
    }
    try { localStorage.setItem('ik_h3d_fix2', JSON.stringify({ v: 2, cur: FIX.id, list: FIXLIST })); } catch (e) { }
    fixLayer.clear(); fixPaint(); fixHudRefresh(); markDirty();
    fixTasksSheet();
    toast('这张单删了' + (wasCur ? '（已切到另一张）' : ''));
  }
  function fixSummaryCopy() {
    if (!FIXLIST.length) return toast('还没有补差单');
    var L = ['补差单总览（' + FIXLIST.length + ' 张）'];
    FIXLIST.forEach(function (t) {
      var st = fixStats(t);
      L.push('· #' + fixMaskOf(t.miss, t.extra) + ' ' + (t.label || '补差单') + '：' + st.done + '/' + st.total +
        ' 块，还差 ' + st.left + '（≈' + fmtN(st.sul) + ' 硫），队友 ' + Object.keys(t.crew || {}).length + ' 人');
    });
    fixCopyStr(L.join('\n'), '四张单的摘要都复制了');
  }
  function fixQRDraw(code) {
    var cv = document.getElementById('fxQR');
    if (!cv) return;
    var qr;
    try {
      qr = qrcode(0, 'L');
      qr.addData(code);
      qr.make();
    } catch (e) {
      var msg = document.getElementById('fxQRMsg');
      if (msg) msg.textContent = '这段码太长，二维码塞不下，用「复制任务码」发文字';
      return;
    }
    var n = qr.getModuleCount(), sc = Math.max(4, Math.floor(430 / (n + 8))), px = (n + 8) * sc;
    cv.width = px; cv.height = px;
    cv.style.width = Math.min(292, px) + 'px';
    cv.style.height = cv.style.width;
    var ctx = cv.getContext('2d');
    ctx.fillStyle = '#fff'; ctx.fillRect(0, 0, px, px);
    ctx.fillStyle = '#0b1522';
    for (var r = 0; r < n; r++) for (var c = 0; c < n; c++) {
      if (qr.isDark(r, c)) ctx.fillRect((c + 4) * sc, (r + 4) * sc, sc, sc);
    }
    var info = document.getElementById('fxQRMsg');
    var ver = (n - 17) / 4;
    var cname = code.indexOf('IKD1.') === 0 ? '增量码' : (code.indexOf(FIX_TAG3 + '.') === 0 ? '短码' : '长码');
    if (info) info.textContent = cname + ' · 版本 ' + ver + ' · ' + n + '×' + n +
      ' 模块 · ' + code.length + ' 字符（扫不出来就让对方复制文本）';
    var warn = document.getElementById('fxQRWarn');
    if (warn) warn.textContent = ver > 22 ? '码很密，要贴脸扫、屏幕调最亮；实在扫不动就发文字码' : '';
  }
  function fixQRSheet() {
    if (!FIX.miss.length && !FIX.extra.length) { toast('先开始一次补差'); return; }
    var code = fixCodeBuild(), st = fixStats();
    window.__h3d._fixCode = code;
    var h = '<h3>扫一扫加任务</h3>';
    h += '<div style="font-size:11px;color:#8fa0b8;margin:0 0 7px">让对方用相机/微信扫这张，或反过来扫他的。任务 #' + fixMask() +
      ' · ' + st.total + ' 块 · 已补 ' + st.done + '</div>';
    h += '<div style="text-align:center;background:#fff;border-radius:14px;padding:8px"><canvas id="fxQR"></canvas></div>' +
      '<div id="fxQRMsg" style="font-size:9.5px;color:#8fa0b8;margin:5px 0 0;text-align:center">生成中…</div>' +
      '<div id="fxQRWarn" style="font-size:10px;color:#ffb98f;margin:4px 0 0;text-align:center"></div>';
    h += '<div class="row"><button class="pri" onclick="window.__h3d.fixSaveQR()">存二维码图</button>' +
      '<button onclick="window.__h3d.fixCopyCode()">复制任务码</button></div>' +
      '<div class="row"><button onclick="window.__h3d.fixScanSheet()">扫队友的码</button>' +
      '<button class="sb" onclick="window.__h3d.fixCodeSheet()">任务码页</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
    setTimeout(function () { fixQRDraw(code); }, 40);
  }
  function fixSaveQR() {
    var cv = document.getElementById('fxQR');
    if (!cv || !cv.width) return toast('二维码还没出来');
    try {
      var a = document.createElement('a');
      a.download = 'IK补差-' + fixMask() + '.png';
      a.href = cv.toDataURL('image/png');
      a.click();
      toast('二维码图已存到下载目录');
    } catch (e) { toast('存图失败，长按二维码截图也行'); }
  }
  var fixScanStream = null, fixScanRAF = 0, fixScanDet = null;
  function fixScanStop() {
    if (fixScanRAF) { cancelAnimationFrame(fixScanRAF); fixScanRAF = 0; }
    if (fixScanStream) {
      try { fixScanStream.getTracks().forEach(function (t) { t.stop(); }); } catch (e) { }
      fixScanStream = null;
    }
    fixScanDet = null;
  }
  function fixScanSheet() {
    var h = '<h3>扫队友的码</h3>';
    h += '<div id="fxScanMsg" style="font-size:11px;color:#8fa0b8;margin:0 0 7px">任务码和增量码都认：把队友手机上的二维码放进取景框，也能从相册/截图里认。</div>';
    h += '<video id="fxVid" playsinline muted style="width:100%;height:220px;object-fit:cover;border-radius:14px;background:#000"></video>';
    h += '<div class="row"><button class="pri" onclick="window.__h3d.fixScanStart()">开摄像头扫</button>' +
      '<button class="sb" onclick="window.__h3d.fixScanStop()">停</button></div>' +
      '<div class="row"><button onclick="window.__h3d.fixPhotoPick()">从相册 / 截图认</button>' +
      '<button onclick="window.__h3d.fixImportSheet()">手粘文字码</button></div>' +
      '<input id="fxPhoto" type="file" accept="image/*" style="display:none" onchange="window.__h3d.fixPhotoFile(this)">' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
  }
  function fixScanText(txt) {
    var t = String(txt || '').trim();
    if (t.indexOf('IKD1.') === 0) {
      var r = fixDeltaApply(t, false);
      if (r.ok) { closeSheet(); fixCrewSheet(); }
      return r.ok;
    }
    var d = fixDecode(t);
    if (!d.ok) { toast('扫到了但读不出来：' + d.why); return false; }
    fixTakeCode(d.d, false);
    return true;
  }
  function fixScanFrame(src, w, h, maxW) {
    var sc = Math.min(1, maxW / Math.max(w, h));
    var cw = Math.max(80, Math.round(w * sc)), ch = Math.max(80, Math.round(h * sc));
    var cv = document.createElement('canvas');
    cv.width = cw; cv.height = ch;
    var ctx = cv.getContext('2d');
    ctx.drawImage(src, 0, 0, cw, ch);
    var img = ctx.getImageData(0, 0, cw, ch);
    if (typeof jsQR !== 'function') return null;
    return jsQR(img.data, cw, ch, { inversionAttempts: 'attemptBoth' });
  }
  function fixScanStart() {
    var msg = document.getElementById('fxScanMsg');
    if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
      if (msg) msg.textContent = '这台设备不给网页用摄像头，用「从相册 / 截图认」或让队友发文字码';
      return;
    }
    if (typeof jsQR !== 'function') {
      if (msg) msg.textContent = '识别组件没加载出来，刷新一下插件再试；也可以手粘文字码';
      return;
    }
    navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment', width: { ideal: 1280 } } }).then(function (st) {
      fixScanStream = st;
      var v = document.getElementById('fxVid');
      if (!v) { fixScanStop(); return; }
      v.srcObject = st;
      v.play().catch(function () { });
      if (msg) msg.textContent = '对着二维码，尽量占满取景框…';
      var last = 0;
      var tick = function (now) {
        if (!fixScanStream) return;
        if (!last || now - last > 180) {
          last = now;
          var hit = null;
          try { hit = fixScanFrame(v, v.videoWidth || 640, v.videoHeight || 480, 640); } catch (e) { hit = null; }
          if (hit && hit.data) {
            fixScanStop();
            fixScanText(hit.data);
            return;
          }
        }
        fixScanRAF = requestAnimationFrame(tick);
      };
      fixScanRAF = requestAnimationFrame(tick);
    }).catch(function () {
      if (msg) msg.textContent = '摄像头没开成（权限或占用），改用「从相册 / 截图认」';
    });
  }
  function fixPhotoPick() {
    var el = document.getElementById('fxPhoto');
    if (el) el.click();
  }
  function fixPhotoFile(inp) {
    var f = inp && inp.files && inp.files[0];
    if (!f) return;
    var msg = document.getElementById('fxScanMsg');
    if (msg) msg.textContent = '正在认图…';
    var url = URL.createObjectURL(f);
    var img = new Image();
    img.onload = function () {
      var hit = null;
      try { hit = fixScanFrame(img, img.naturalWidth, img.naturalHeight, 1200); } catch (e) { hit = null; }
      URL.revokeObjectURL(url);
      if (!hit || !hit.data) {
        if (msg) msg.textContent = '这张图里没认到二维码——换一张更清楚、或裁到只剩二维码再试';
        toast('没认到二维码');
        return;
      }
      var t = String(hit.data || '').trim();
      if (t.indexOf('IKD1.') !== 0) {
        var r0 = fixDecode(t);
        if (!r0.ok) {
          if (msg) msg.textContent = '认到码但读不出来：' + r0.why;
          toast('读不出来：' + r0.why);
          return;
        }
        fixTakeCode(r0.d, false);
        return;
      }
      if (fixScanText(t)) { closeSheet(); fixCrewSheet(); }
    };
    img.onerror = function () {
      URL.revokeObjectURL(url);
      if (msg) msg.textContent = '图片读不进来，换一张试试';
    };
    img.src = url;
  }

  function fixEnd() {
    FIX.on = false;
    fixLayer.clear(); fixSave(); fixHudRefresh(); markDirty(); closeSheet();
    toast('补差先收起，清单和勾选都留着（下次点「补差执行」接着干）');
  }
  function fixTap(cx, cy) {
    if (!FIX.on || !fixLayer.children.length) return false;
    var r = renderer.domElement.getBoundingClientRect();
    var nx = ((cx - r.left) / r.width) * 2 - 1, ny = -((cy - r.top) / r.height) * 2 + 1;
    raycaster.params.Line = raycaster.params.Line || {};
    raycaster.params.Line.threshold = 0.35;
    raycaster.setFromCamera(new THREE.Vector2(nx, ny), camera);
    var hits = raycaster.intersectObjects(fixLayer.children, false);
    if (!hits.length) return false;
    var key = hits[0].object.userData.fixKey;
    var all = FIX.miss.concat(FIX.extra), hit = null;
    for (var i = 0; i < all.length; i++) { if (fixKeyOf(all[i]) === key) { hit = all[i]; break; } }
    if (!hit) return false;
    var isMiss = FIX.miss.indexOf(hit) >= 0, done = !!fixDoneAll()[key], mine = !!FIX.done[key];
    var h = '<h3>' + (isMiss ? '要补这一块' : '要拆这一块') + '</h3>' +
      '<div style="font-size:12px;color:#dbe6f5;margin:0 0 4px">' + diffLineOf(hit, '').replace(/^\+ |^- /, '') + '</div>' +
      '<div style="font-size:10.5px;color:#8fa0b8;margin:0 0 8px">' +
      (isMiss ? '对方在这儿有这一块，你这栋没有——照着这个坐标和朝向补上。' : '你比对方多出这一块，想对齐就拆掉它。') +
      (done ? '（已标成完成）' : '') + '</div>' +
      '<div class="row"><button class="pri" onclick="window.__h3d.fixTick(\'' + key.replace(/'/g, "\\'") + '\')">' + (mine ? '撤销勾选' : (done ? '我也勾上' : (isMiss ? '已补上' : '已拆掉'))) + '</button>' +
      '<button class="sb" onclick="window.__h3d.fixGotoKey(\'' + key.replace(/'/g, "\\'") + '\')">定位</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.fixSheet()">补差清单</button>' +
      '<button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
    return true;
  }
  function diffToTpl() {
    if (!diffLast) return toast('先比一次');
    var d = diffLast.d;
    if (!d.other || !d.other.length) return toast('对方方案是空的');
    if (TPL_MY.length >= TPL_MY_MAX) return toast('模板库满了（' + TPL_MY_MAX + ' 套），先删一套');
    var snap = d.other.map(function (a) { return [a[0], a[1], a[2], a[3], a[4], a[5] || 0, a[6] || 0, 0, '']; });
    var st = myTplStats(snap);
    TPL_MY.unshift({ id: Date.now(), name: '对图 ' + diffLast.label, at: Date.now(), pieces: snap,
      blocks: st.blocks, sul: st.sul, sec: st.sec });
    if (!saveTplMy()) { TPL_MY.shift(); return toast('模板存不下，清一点空间'); }
    buildTpl();
    toast('已把「' + diffLast.label + '」存成模板 · ' + st.blocks + ' 块 ≈' + fmtN(st.sul) + ' 硫，模板库可套用');
  }

  function buildTpl() {
    var box = document.getElementById('tplPanel');
    if (!box) return;
    tplBars();
    box.innerHTML = '';
    var vis = tplVisible();
    if (!vis.length) {
      var em = document.createElement('button');
      em.className = 'part slim';
      em.innerHTML = '<span class="t1">空</span><small>换个筛选</small>';
      em.onclick = function () { TPLQ.q = ''; TPLQ.tag = 'all'; var i2 = document.getElementById('tplQ'); if (i2) i2.value = ''; buildTpl(); };
      box.appendChild(em);
    }
    vis.forEach(function (t) {
      var b = document.createElement('button');
      b.className = 'part';
      b.dataset.k = t.k;
      var hot = tplHotN(t.k);
      b.innerHTML = '<span class="pp">' + (t.ppl || '').replace(' 人', '') + '</span>' +
        (hot > 0 ? '<span class="tplhot">热' + hot + '</span>' : '') +
        '<span class="t1">' + tplName(t) + '</span><small>' + tplField(t, 'd') + '</small>' +
        '<span class="tb" data-bud="' + t.k + '"></span>' +
        '<span class="tplx" data-dt="' + t.k + '">⋯</span>';
      b.title = tplName(t) + ' v' + (t.v || '1.0') + (LANG === 'en' ? ' · ' : '（') + tplField(t, 'ppl') + (LANG === 'en' ? '' : '）') + '\n' + tplField(t, 'd') +
        '\n优点：' + (t.pros || '—') + '\n缺点：' + (t.cons || '—') + '\n点 ⋯ 看拆解图';
      b.onclick = function (ev) {
        var dt = ev.target && ev.target.dataset && ev.target.dataset.dt;
        if (dt) { tplDetail(dt); return; }
        tplHit(t.k);
        tplBuild(t.k);
      };
      box.appendChild(b);
    });
    var addB = document.createElement('button');
    addB.className = 'part slim';
    addB.innerHTML = '<span class="t1">＋</span><small>存模板 / 我的 ' + TPL_MY.length + '</small>';
    addB.onclick = function () { tplMoreSheet(); };
    box.appendChild(addB);
    setTimeout(function () {
      vis.forEach(function (t) {
        var bd = tplBudget(t.k);
        var el = box.querySelector('[data-bud="' + t.k + '"]');
        if (!el) return;
        el.textContent = '≈' + fmtN(bd.sul) + ' 硫 · 单人 ' + mmssOf(bd.sec);
        el.title = '木 ' + fmtN(bd.mats.wood) + ' · 石 ' + fmtN(bd.mats.stone) +
          (bd.mats.metal ? ' · 金属 ' + fmtN(bd.mats.metal) : '') + ' · ' + bd.blocks + ' 块';
      });
    }, 60);
    if (LANG === 'en') { try { walkI18n(document.body); } catch (e) {} }
  }
  function buildGrades() {
    var box = $('#grades');
    box.innerHTML = '';
    GRADES.forEach(function (g, i) {
      var b = document.createElement('button');
      b.className = 'grade' + (i === curGrade ? ' on' : '');
      b.innerHTML = '<i class="sw" style="background:' + g.sw + '"></i><span>' + g.name + '</span><small class="inv">—</small>';
      b.onclick = function () { setGrade(i); };
      box.appendChild(b);
    });
  }
  function buildRaidbar() {
    var box = $('#raidbar');
    box.innerHTML = '';
    Object.keys(EXPL).forEach(function (k) {
      var w = EXPL[k];
      var b = document.createElement('button');
      b.className = 'wpn' + (k === wpn ? ' on' : '');
      b.innerHTML = w.short + '<small>' + (w.sulfur ? w.sulfur + ' 硫' : '近战') + '</small>';
      b.onclick = function () {
        wpn = k;
        document.querySelectorAll('.wpn').forEach(function (x) { x.classList.remove('on'); });
        b.classList.add('on');
      };
      box.appendChild(b);
    });
  }
  // 1.22.0（清单 #3204）：拆家模式顶上一行账——总血量 / 造价 / 优先目标
  function refreshRaidSum() {
    var box = document.getElementById('raidSum');
    if (!box) return;
    if (mode !== 'raid') { box.classList.add('hide'); return; }
    box.classList.remove('hide');
    var hp = 0, n = 0, dep = 0, depHp = 0;
    state.pieces.forEach(function (p) {
      if (isDeploy(p.kind)) { dep++; depHp += (p.hp || 0); return; }
      n++; hp += (p.hp != null ? p.hp : (p.hpMax || 0));
    });
    var tc = tcPiece(), tN = turrets().length, boxN = 0;
    state.pieces.forEach(function (p) { if (p.kind === 'box') boxN++; });
    var c = totalCost(), loot = totalLoot();
    var mat = (c.wood + c.stone + c.metal + c.hqm);
    box.innerHTML =
      '<i>本体 <b>' + n + '</b> 块 · <b>' + hp.toLocaleString() + '</b> 血</i>' +
      '<i>部署 <b>' + dep + '</b> 个 · <b>' + depHp.toLocaleString() + '</b> 血</i>' +
      (tN ? '<i class="hot">炮塔 <b>' + tN + '</b> 座 · 先清</i>' : '') +
      (tc ? '<i>柜 <b>' + tc.x + ',' + tc.z + '</b></i>' : '<i class="hot">没柜 · 随便炸</i>') +
      '<i>箱子 <b>' + boxN + '</b> · 约 <b>' + loot.toLocaleString() + '</b> 硫</i>' +
      '<i>造价 <b>' + mat.toLocaleString() + '</b> 料</i>';
  }
  function refreshHud() {
    markDirty();
    refreshRaidSum();
    var unstable = state.pieces.filter(function (p) { return !isDeploy(p.kind) && p.support <= 0; }).length;
    var dep = state.pieces.filter(function (p) { return isDeploy(p.kind); }).length;
    var minStab = 100; state.pieces.forEach(function (p) { if (!isDeploy(p.kind) && p.stab != null && p.stab < minStab) minStab = p.stab; });
    var outN = updateTcRing();
    var qTarget = perfLow ? 'low' : (state.pieces.length > 150 ? 'low' : (state.pieces.length > 60 ? 'mid' : 'high'));
    if (qLock) qTarget = qLock;
    else if (autoQ === 'low') qTarget = 'low';
    else if (autoQ === 'mid' && qTarget === 'high') qTarget = 'mid';
    setQuality(qTarget);
    refreshCost();
    window.__h3dMinStab = minStab; window.__h3dOut = outN;
    $('#cBlocks').innerHTML = '<i class="dot"></i><b>' + state.pieces.length + '</b>' +
      (dep ? '<span style="color:#7f93ab;font-size:9px">+' + dep + '</span>' : '');
    var st = $('#cStab');
    st.className = 'stat' + (unstable ? ' bad' : '');
    st.innerHTML = unstable
      ? '<i class="dot bad"></i><b>' + unstable + '</b><span style="font-size:9px;color:#8ba0ba">不稳</span>'
      : '<i class="dot"></i><b>' + (minStab >= 100 ? '稳' : '<span style="font-size:11px">' + minStab + '%</span>') + '</b>';
    updateGroundShadow();
    planVisSync();
  }
  function fmtN(n) {
    // 1.42.0（#3779）：数字与单位本地化——英文用 K/M，中文用 k/万量级保持
    var K = LANG === 'en' ? 'K' : 'k';
    if (n < 10000) return n.toLocaleString(LANG === 'en' ? 'en-US' : 'zh-CN');
    if (n < 1000000) return (n / 1000).toFixed(n < 100000 ? 1 : 0) + K;
    return (n / 1000000).toFixed(1) + 'M';
  }
  var _lastCostSul = null, _cdTimer = 0;
  function refreshCost() {
    markDirty();
    var t = totalCost();
    $('#kWood').textContent = fmtN(t.wood);
    $('#kStone').textContent = fmtN(t.stone);
    $('#kMetal').textContent = fmtN(t.metal);
    $('#kHqm').textContent = fmtN(t.hqm);
    // 1.24.0（清单 #3638）：每次改动后给一句造价变化，2.6 秒后淡出
    var sul = t.wood * SUL_RATE.wood + t.stone * SUL_RATE.stone + t.metal * SUL_RATE.metal + t.hqm * SUL_RATE.hqm;
    var el = document.getElementById('costDelta');
    if (el) {
      if (_lastCostSul != null && sul !== _lastCostSul) {
        var d = sul - _lastCostSul;
        el.textContent = (d > 0 ? '+' : '') + fmtN(Math.abs(d));
        el.style.color = d > 0 ? '#ffad9f' : '#8fe6b8';
        el.classList.add('on');
        clearTimeout(_cdTimer);
        _cdTimer = setTimeout(function () { el.classList.remove('on'); }, 2600);
      }
      _lastCostSul = sul;
    }
    refreshInv();                     // #3851：材质按钮上的模拟持有量跟着造价走
  }
  function refreshRaid() {
    refreshHud();
    var parts = [];
    Object.keys(raidStats.by).forEach(function (k) { parts.push(EXPL[k].short + ' ×' + raidStats.by[k]); });
    var g = raidStats.lastGain, tail = '';
    if (g) tail = ' · 刚破的' + g.name + '：箱里 ' + g.loot.toLocaleString() + ' 硫，花了 ' + g.cost.toLocaleString() +
      (g.loot >= g.cost ? '，赚了' : '，亏了');
    toast('已打 ' + raidStats.swings + ' 次 · 破 ' + raidStats.broke + ' 块 · 硫磺 ' + raidStats.sulfur.toLocaleString() + tail);
  }

  function setMode(m) {
    if (walk.on && m !== 'walk') exitWalk();
    mode = m;
    document.querySelectorAll('#modeSeg button').forEach(function (x) {
      x.classList.toggle('on', x.dataset.mode === m);
    });
    var raid = m === 'raid';
    $('#raidbar').classList.toggle('hide', !raid);
    $('#tabs').style.display = raid ? 'none' : 'flex';
    if (!raid) syncTab();
    else { $('#parts').classList.add('hide'); $('#deploys').classList.add('hide');
      document.getElementById('tplPanel').classList.add('hide');
      var tb2 = document.getElementById('tplBar'); if (tb2) tb2.classList.add('hide'); }
    hideGhost(); clearRouteVisual();
    refreshRaidSum();
    if (raid) { toast('抄家模式：选炸药，点建筑'); setHeld('bomb'); } else setHeld('hammer');
  }
  $('#modeSeg').addEventListener('click', function (e) {
    var b = e.target.closest('button'); if (!b) return;
    setMode(b.dataset.mode);
  });

  var tab = 'build';
  function syncTab() {
    document.querySelectorAll('#tabs button').forEach(function (x) {
      x.classList.toggle('on', x.dataset.tab === tab);
    });
    $('#parts').classList.toggle('hide', mode === 'raid' || tab !== 'build');
    $('#deploys').classList.toggle('hide', mode === 'raid' || tab !== 'deploy');
    var tp = document.getElementById('tplPanel');
    if (tp) tp.classList.toggle('hide', mode === 'raid' || tab !== 'tpl');
    var tb = document.getElementById('tplBar');
    if (tb) tb.classList.toggle('hide', mode === 'raid' || tab !== 'tpl');
  }
  document.getElementById('tabs').addEventListener('click', function (e) {
    var b = e.target.closest('button'); if (!b) return;
    tab = b.dataset.tab;
    if (mode === 'raid') setMode('build');
    if (tab === 'tpl') { syncTab(); tplBars(); return; }
    curPart = tab === 'build' ? 'foundation' : 'tc';
    tool = 'place';
    document.querySelectorAll('.part').forEach(function (x) { x.classList.remove('on'); });
    var sel = document.querySelector('#parts .part[data-k="' + curPart + '"]') ||
      document.querySelector('#deploys .part[data-k="' + curPart + '"]');
    if (sel) sel.classList.add('on');
    syncTab();
  });

  $('#btnUp').onclick = function () { tool = tool === 'upgrade' ? 'place' : 'upgrade'; this.classList.toggle('on', tool === 'upgrade'); };
  $('#btnDel').onclick = function () { tool = tool === 'del' ? 'place' : 'del'; this.classList.toggle('on', tool === 'del'); };
  $('#btnUndo').onclick = undo;
  // 1.16.0：拖动建造开关（记住上次选择，进游戏默认开着）
  (function () {
    var b = document.getElementById('btnDrag');
    if (!b) return;
    try { var v = localStorage.getItem('ik_h3d_drag'); if (v === '0') dragBuild = false; } catch (e) {}
    b.classList.toggle('on', dragBuild);
    try {
      if (!localStorage.getItem('ik_h3d_tip_drag') && dragBuild) {
        localStorage.setItem('ik_h3d_tip_drag', '1');
        setTimeout(function () { toast('单指滑动直接铺构件，双指转视角/缩放（右侧「拖动」可关）'); }, 1200);
      }
    } catch (e) {}
    b.onclick = function () {
      dragBuild = !dragBuild;
      b.classList.toggle('on', dragBuild);
      try { localStorage.setItem('ik_h3d_drag', dragBuild ? '1' : '0'); } catch (e) {}
      toast(dragBuild ? '拖动建造已开：单指滑动直接铺，双指转视角' : '拖动建造已关：单指转视角，点一下放一块');
    };
  })();
  var btnLayerEl = document.getElementById('btnLayer');
  if (btnLayerEl) btnLayerEl.onclick = layerSheet;
  var btnTraceEl = document.getElementById('trBtn');
  if (btnTraceEl) btnTraceEl.onclick = traceSheet;
  $('#btnWalk').onclick = function () { if (walk.on) exitWalk(); else enterWalk(); };
  $('#btnRoute').onclick = function () {
    var card = document.getElementById('routeCard');
    if (card.classList.contains('on')) { clearRouteVisual(); this.classList.remove('on'); return; }
    routeOn();
    this.classList.add('on');
  };
  $('#btnReplay').onclick = replayOn;
  $('#btnFire').onclick = function () {
    if (fireGroup) { fireOff(); return; }
    fireOn();
  };
  $('#btnFile').onclick = function () {
    openSheet('<h3>存档与编辑</h3>' +
      '<p>存档存在本机浏览器里，三个槽各放一套房子。</p>' +
      '<p style="font-size:10.5px;color:#8fa0b8;margin:0 0 8px">house3d ' + VER + ' · PWA 离线可用</p>' +
      '<div class="row"><button class="pri" onclick="window.__h3d.openSlots()">管理存档（3 槽）</button></div>' +
      '<div class="row"><button onclick="window.__h3d.langSheet()">语言 / Language: ' + (LANG === 'en' ? 'English' : '中文') + '</button></div>' +
      '<div class="row"><button onclick="window.__h3d.share()">分享码</button>' +
      '<button onclick="window.__h3d.importSheet()">导入码</button></div>' +
      '<div class="row"><button onclick="window.__h3d.mirrorX()">镜像左右</button>' +
      '<button onclick="window.__h3d.duplicate()">复制一份</button></div>' +
      '<div class="row"><button onclick="window.__h3d.buildPlan()">施工清单</button>' +
      '<button onclick="window.__h3d.checkSheet()">房屋体检</button></div>' +
      '<div class="row"><button onclick="window.__h3d.matSheet()">材料换算</button>' +
      '<button onclick="window.__h3d.openSlots()">存档槽</button></div>' +
      '<div class="row"><button onclick="window.__h3d.diffSheet()">方案对图</button>' +
      '<button onclick="window.__h3d.fixSheet()">补差执行</button></div>' +
      '<div class="row"><button onclick="window.__h3d.tplMoreSheet()">模板库</button>' +
      '<button onclick="window.__h3d.buildPlan()">施工清单</button></div>' +
      '<div class="row"><button onclick="window.__h3d.unifySheet()">统一材质</button>' +
      '<button onclick="window.__h3d.handToggle()">左手 / 右手</button></div>' +
      '<div class="row"><button onclick="window.__h3d.deploySheet()">部署物一览</button>' +
      '<button onclick="window.__h3d.layerSheet()">楼层与批量</button></div>' +
      '<div class="row"><button onclick="window.__h3d.terrainSheet()">地形</button>' +
      '<button onclick="window.__h3d.damageTable()">拆家对照表</button></div>' +
      '<div class="row"><button onclick="window.__h3d.poster()">生成海报</button>' +
      '<button onclick="window.__h3d.toggleSound()">音效开 / 关</button></div>' +
      '<div class="row"><button onclick="window.__h3d.perfToggle()">' + (perfLow ? '退出极速' : '极速模式') + '</button>' +
      '<button onclick="window.__h3d.adaptSheet()">设备适配</button></div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>');
  };

  $('#simPause').onclick = function () { if (SIM.on) { SIM.paused = !SIM.paused; simHud(); } };
  $('#simSpeed').onclick = function () { if (SIM.on) { SIM.speed = SIM.speed === 1 ? 2 : (SIM.speed === 2 ? 4 : 1); simHud(); } };
  $('#simFollow').onclick = function () { SIM.follow = !SIM.follow; simHud(); };
  $('#simExit').onclick = simStop;

  $('#rpPause').onclick = function () {
    if (!replay) return;
    replay.paused = !replay.paused;
    this.textContent = replay.paused ? '继续' : '暂停';
  };
  $('#rpExit').onclick = replayOff;

  var vpTimer = 0;
  function onViewport() {
    applySize();
    if (!walk.on) keepCamSoon();
    clearTimeout(vpTimer);
    vpTimer = setTimeout(function () { applySize(); sheetRedraw(); if (!walk.on) keepCamSoon(); }, 170);
  }
  // 1.38.0（#3747）：折叠屏展开/收起、横竖屏切换时不再重取景——角度和距离原样保留，
  // 只在房子整个跑出画面时把中心拉回来（不动 yaw/pitch/dist）
  var keepT = 0;
  function keepCamSoon() { clearTimeout(keepT); keepT = setTimeout(keepCam, 180); }
  function keepCam() {
    if (!state.pieces.length) { focusBase(); return; }
    var box = new THREE.Box3();
    for (var i = 0; i < state.pieces.length; i++) if (state.pieces[i].mesh) box.expandByObject(state.pieces[i].mesh);
    if (box.isEmpty()) return;
    var c = box.getCenter(new THREE.Vector3());
    camera.updateMatrixWorld();
    var v = c.clone().project(camera);
    if (Math.abs(v.x) > 0.5 || Math.abs(v.y) > 0.55) { cam.tx = c.x; cam.tz = c.z; cam.ty = Math.max(1.1, c.y * 0.5); }
    updateCamera();
  }
  window.addEventListener('resize', onViewport);
  window.addEventListener('orientationchange', onViewport);
  try { if (window.visualViewport) window.visualViewport.addEventListener('resize', onViewport); } catch (e) {}
  var refitT = 0;
  function focusBaseSoon() { clearTimeout(refitT); refitT = setTimeout(function () { focusBase(); }, 160); }
  function applySize() {
    var w = window.innerWidth, h = window.innerHeight;
    // 1.38.0（#3748）：高 DPI 屏渲染倍率上限 2，屏换了（外接屏/投屏）也不会把 dpr 抬上去
    var pr = renderer.getPixelRatio ? renderer.getPixelRatio() : 1;
    var wantPr = quality === 'low' ? 1 : Math.min(window.devicePixelRatio || 1, quality === 'mid' ? 1.35 : 2);
    if (Math.abs(pr - wantPr) > 0.01) renderer.setPixelRatio(wantPr);
    renderer.setSize(w, h, false);
    camera.aspect = w / h; camera.updateProjectionMatrix();
    cam.ox = null; cam.oy = null;
  }
  // 左右面板 / 底栏占掉多少像素，取景要让开
  function uiInsets() {
    var W = innerWidth, walk = document.body.classList.contains('walking'), rw = 0, lw = 0, dh = 0;
    if (!walk) {
      var r = document.querySelector('.right'), l = document.querySelector('.leftcol'), d = document.querySelector('.dock');
      var vis = function (el) { return el && getComputedStyle(el).display !== 'none' && el.getBoundingClientRect().width > 0; };
      if (vis(r)) rw = r.getBoundingClientRect().width + 14;
      if (vis(l)) lw = l.getBoundingClientRect().width + 10;
      if (vis(d)) dh = d.getBoundingClientRect().height + 12;
      if (W > 760) { lw = Math.min(lw, W * 0.15); rw = Math.min(rw, W * 0.1); }
      // 玻璃面板是半透明，允许建筑压到一点边，否则竖屏被挤成一条
      lw *= 0.25; rw *= 0.35;
    }
    return { lw: lw, rw: rw, dh: dh };
  }
  function placeCamera(noOffset) {
    var x = cam.tx + cam.dist * Math.cos(cam.pitch) * Math.sin(cam.yaw);
    var z = cam.tz + cam.dist * Math.cos(cam.pitch) * Math.cos(cam.yaw);
    var y = cam.ty + cam.dist * Math.sin(cam.pitch);
    camera.position.set(x, Math.max(1.2, y), z);
    camera.lookAt(cam.tx, cam.ty, cam.tz);
    // 手机两侧有玻璃面板、底部有 dock，把画面往空处推一点，别让建筑压在面板下
    if (!noOffset && !document.body.classList.contains('walking')) {
      var W = innerWidth, H = innerHeight;
      if (cam.ox === null || cam.oy === null) {
        var ui0 = uiInsets();
        cam.ox = (ui0.lw + (W - ui0.rw)) / 2 - W / 2;
        cam.oy = (H - ui0.dh) / 2 - H / 2;
      }
      // 用视窗偏移平移画面（不改机位，避免近大远小的视差把构图搞歪）
      camera.setViewOffset(W, H, -cam.ox, -cam.oy, W, H);
    } else {
      camera.clearViewOffset();
    }
  }
  function updateCamera() {
    markDirty();
    if (walk.on) return;
    placeCamera(false);
    // 太阳阴影跟着看的中心走，近处才有细节
    sun.position.set(cam.tx - 20, 28, cam.tz + 26);
    sun.target.position.set(cam.tx, 0, cam.tz);
    sun.target.updateMatrixWorld();
  }
  // 按建筑包围盒自动取景：遍历相机距离二分，保证竖屏/横屏都不裁切
  function fitCamera(pad) {
    var box = new THREE.Box3();
    for (var i = 0; i < state.pieces.length; i++) if (state.pieces[i].mesh) box.expandByObject(state.pieces[i].mesh);
    if (box.isEmpty()) { cam.tx = 0; cam.tz = 0; cam.ty = 1.4; cam.dist = 24; updateCamera(); return; }
    var c = box.getCenter(new THREE.Vector3()), sz = box.getSize(new THREE.Vector3());
    cam.tx = c.x; cam.tz = c.z; cam.ty = Math.max(1.1, c.y * 0.5);
    fitShadow(Math.max(sz.x, sz.z) / 2);
    var corners = [], k;
    for (k = 0; k < 8; k++) corners.push(new THREE.Vector3(
      (k & 1) ? box.max.x : box.min.x,
      (k & 2) ? box.max.y : box.min.y,
      (k & 4) ? box.max.z : box.min.z));
    var W = innerWidth, H = innerHeight, aspect = W / Math.max(1, H), ui = uiInsets();
    var portrait = aspect < 0.72;
    // 竖屏离得近且压低视角：楼看起来更高，前方空草地少一截
    if (portrait && pad > 0.9) cam.pitch = 0.33;
    // 竖屏两侧面板只在上半段，允许画面压到面板下半截下面去，别把房子缩成一小团
    var ax0 = portrait ? (ui.lw * 0.45 + 8) : (ui.lw + 12);
    var ax1 = W - (portrait ? (ui.rw * 0.5 + 10) : (ui.rw + 12));
    var ay0 = 16, ay1 = H - ui.dh - 16;
    var cx = (ax0 + ax1) / 2;
    var cy = portrait ? (ay0 + (ay1 - ay0) * 0.64) : (ay0 + ay1) / 2;
    var hx = Math.max(40, (ax1 - ax0) / 2), hy = Math.max(40, (ay1 - ay0) / 2);
    var fill = Math.min(0.94, Math.max(0.5, pad || 0.88));
    cam.ox = cx - W / 2; cam.oy = cy - H / 2;
    function overflow(dist) {
      cam.dist = dist;
      placeCamera(false);
      var m = 0;
      for (var j = 0; j < 8; j++) {
        var q = corners[j].clone().project(camera);
        var px = (q.x + 1) / 2 * W, py = (1 - q.y) / 2 * H;
        m = Math.max(m, Math.abs(px - cx) / (hx * fill), Math.abs(py - cy) / (hy * fill));
      }
      return m;
    }
    var lo = 6, hi = 160;
    for (var it = 0; it < 26; it++) {
      var mid = (lo + hi) / 2;
      if (overflow(mid) > 1) lo = mid; else hi = mid;
    }
    // 二分给的是"绝对不裁"的保守解，实际会缩得过远；按 UI 安全区再收紧一档
    // 竖屏两张侧栏吃宽，收得少一点；横屏收得狠一点
    cam.dist = Math.max(9, hi * (portrait ? 0.80 : 0.80));
    updateCamera();
  }

  document.addEventListener('keydown', function (e) {
    if (e.key === 'r' || e.key === 'R') {
      if (curPart === 'tri') { curTri = (curTri + 1) % 4; toast('三角朝向 ' + (curTri + 1)); }
      else { curDir = (curDir + 1) % 4; toast('朝向 ' + DIRN[curDir]); }
    }
    if (e.key >= '1' && e.key <= '4') {
      var ae = document.activeElement;
      if (!(ae && (ae.tagName === 'INPUT' || ae.tagName === 'TEXTAREA'))) gradeByKey(+e.key);
    }
    if (e.key === 'Escape') { closeSheet(); if (walk.on) exitWalk(); }
  });

  // 对外
  window.__h3d = {
    closeSheet: closeSheet,
    importCode: importCode,
    budget: budget, score: score, scoreCopy: scoreCopy, lookAtFacade: lookAtFacade, facadeInfo: facadeInfo, weakUpgrade: weakUpgrade, scoreBase: scoreBase, scoreText: scoreText, defense: defense, defenseOff: defenseOff,
    damageTable: damageTable, poster: poster, toggleSound: toggleSound,
    powerCut: powerCut, powerFull: powerFull,
    activeTurrets: function () {
      return activeTurrets().map(function (t) { return { x: t.x, z: t.z, l: t.l, power: t.power, shots: t.shots }; });
    },
    quality: function () { return quality; },
    simStart: simStart, simStop: simStop, simRestart: simRestart,
    simInfo: function () { return { on: SIM.on, done: SIM.done, t: Math.round(SIM.t), phase: SIM.phase, speed: SIM.speed, paused: SIM.paused, follow: SIM.follow, deaths: SIM.actors.filter(function (a) { return a.dead; }).length, hp: SIM.actors.map(function (a) { return Math.round(a.hp); }), holes: SIM.holes.length, loot: SIM.loot }; },
    simSpeed: function () { SIM.speed = SIM.speed === 1 ? 2 : (SIM.speed === 2 ? 4 : 1); simHud(); },
    simPause: function () { SIM.paused = !SIM.paused; simHud(); },
    simFollow: function () { SIM.follow = !SIM.follow; simHud(); },
    buildPlan: buildPlan, planSort: planSort, planTick: planTick, planBudget: planBudget, planCopyText: planCopyText, planCsv: planCsv, planToRoute: planToRoute, planText: planText, planRows: planRows, planUI: planUI, planVisOn: planVisOn, planVisOff: planVisOff, planVisToggle: planVisToggle, planFocus: planFocus, planNext: planNext, planGoto: planGoto, planClear: planClear, tplMoreSheet: tplMoreSheet, diffSheet: diffSheet, diffWithCode: diffWithCode, diffWithBase: diffWithBase, diffWithMine: diffWithMine, diffWithTpl: diffWithTpl, diffPaint3D: diffPaint3D, diffCopy: diffCopy, diffOff: diffOff, diffText: diffText, diffOf: diffOf, baseSave: baseSave, baseGet: baseGet, baseClear: baseClear, diffLast: function () { return diffLast; }, myTplSheet: myTplSheet, myTplSaveSheet: myTplSaveSheet, myTplSave: myTplSave, myTplUseAsk: myTplUseAsk, myTplUse: myTplUse, myTplRename: myTplRename, myTplRenameDo: myTplRenameDo, myTplDelAsk: myTplDelAsk, myTplDel: myTplDel, myTplShare: myTplShare, myTplCopy: myTplCopy, myTplImport: myTplImport, TPL_MY: TPL_MY, myTplStats: myTplStats, fixSheet: fixSheet, diffRender: diffRender, fixStart: fixStart, fixNext: fixNext, fixTick: fixTick, fixRecheck: fixRecheck, fixCopy: fixCopy, fixGotoKey: fixGotoKey, fixEnd: fixEnd, fixHudOff: fixEnd, fixPaint: fixPaint, fixHudRefresh: fixHudRefresh, fixStats: fixStats, FIX: function () { return FIX; }, diffToTpl: diffToTpl, fixTap: fixTap, fixCodeSheet: fixCodeSheet, fixCodeBuild: fixCodeBuild, fixDecode: fixDecode, fixImportSheet: fixImportSheet, fixImportDo: fixImportDo, fixTakeCode: fixTakeCode, fixTakeCodeForce: fixTakeCodeForce, fixCrewSheet: fixCrewSheet, fixCrewClear: fixCrewClear, fixDeltaBuild: fixDeltaBuild, fixDeltaDecode: fixDeltaDecode, fixDeltaApply: fixDeltaApply, fixDeltaSheet: fixDeltaSheet, fixDeltaQR: fixDeltaQR, fixCopyCode2: fixCopyCode2, fixDeltaCopy: fixDeltaCopy, fixDeltaTake: fixDeltaTake, fixDeltaTakeDo: fixDeltaTakeDo, fixDeltaSheetClose: fixCrewSheet, fixShout: fixShout, fixCrewJump: fixCrewJump, fixLogSheet: fixLogSheet, fixLogPush: fixLogPush, fixCmeta: fixCmeta, fixWhen: fixWhen, fixIdxMap: fixIdxMap, b32enc: b32enc, b32dec: b32dec, fixBcast: fixBcast, SCAN: function () { return SCAN; }, scanSheet: scanSheet, scanStart: scanStart, scanEnd: scanEnd, scanUndo: scanUndo, scanMark: scanMark, scanPaint: scanPaint, scanResolve: scanResolve, scanArr: scanArr, scanDiff: scanDiff, scanLandSheet: scanLandSheet, scanLandDo: scanLandDo, scanText: scanText, scanCopy: scanCopy, TRACE: function () { return TRACE; }, traceSheet: traceSheet, traceOn: traceOn, tracePick: tracePick, traceFile: traceFile, traceStep: traceStep, traceClearAsk: traceClearAsk, traceClear: traceClear, traceSetImage: traceSetImage, traceSyncDiff: traceSyncDiff, traceApply: traceApply, scanCsv: scanCsv, MAT: function () { return MAT; }, matSheet: matSheet, matTripsSheet: matTripsSheet, matConvSheet: matConvSheet, matConvDo: matConvDo, matSetInv: matSetInv, matSetTrip: matSetTrip, matSrc: matSrc, matCopy: matCopy, matCopyText: matCopyText, matSum: matSum, matTrips: matTrips, matPieces: matPieces, matGap: matGap, matCanBuild: matCanBuild, traceDebug: function () { return idbGet('trace').then(function (v) { return v ? { keys: Object.keys(v), len: (v.data || '').length, on: v.on, rot: v.rot, cells: v.cells } : null; }); }, scanClearAsk: scanClearAsk, scanClearDo: scanClearDo, scanHudRefresh: scanHudRefresh, scanKeyOf: scanKeyOf, scanSave: scanSave, fixBcastInit: fixBcastInit, fixSetWho: fixSetWho, fixWho: fixWho, fixCopyCode: fixCopyCode, fixCopyCodeLong: fixCopyCodeLong, fixCopyInvite: fixCopyInvite, fixMask: fixMask, fixMaskOf: fixMaskOf, fixTasksSheet: fixTasksSheet, fixSwitch: fixSwitch, fixDelTask: fixDelTask, fixSummaryCopy: fixSummaryCopy, fixQRSheet: fixQRSheet, fixQRDraw: fixQRDraw, fixSaveQR: fixSaveQR, fixScanSheet: fixScanSheet, fixScanStart: fixScanStart, fixScanStop: fixScanStop, fixPhotoPick: fixPhotoPick, fixPhotoFile: fixPhotoFile, fixScanFrame: fixScanFrame, fixScanText: fixScanText, fixCodeBuildLong: fixCodeBuildLong, fixCodeDecode3: fixCodeDecode3, FIXLIST: function () { return FIXLIST; }, fixNewEntry: fixNewEntry, planVis: planVis, planHudRefresh: planHudRefresh, matSheet: matSheet, matCalc: matCalc, tplBudget: tplBudget, TPL_BUD: TPL_BUD, VER: VER, terrainSheet: terrainSheet, setTerrain: setTerrain, setPerf: setPerf, adaptSheet: adaptSheet, adaptReflow: adaptReflow, frSet: frSet, uiSet: uiSet, FR: function () { return FR; }, UIK: function () { return UIK; }, keepCam: keepCam, penToggle: penToggle, perfToggle: perfToggle, diagCopy: diagCopy, diagnoseText: diagnoseText, hash32: hash32, saveHash: saveHash, ADAPT: function () { return ADAPT; }, PAD: function () { return PAD; }, LITE: function () { return LITE; }, fxToggle: fxToggle, liteAsk: liteAsk, liteSheet: liteSheet, TPL: function () { return TPL; }, TPLQ: function () { return TPLQ; }, tplDetail: tplDetail, tplLv: tplLv, tplGo: tplGo, tplSaveAs: tplSaveAs, tplFix: tplFix, tplVisible: tplVisible, tplSnap: tplSnap, tplHotN: tplHotN, tplHit: tplHit, tplBars: tplBars, err: err, U: U, UNIT: function () { return UNIT; }, ERR: function () { return ERR; }, langSheet: langSheet, setLang: setLang,
    setHeld: setHeld, heldDebug: function () { return { kind: heldKind, mode: mode, on: walk.on, shown: heldShown }; },
    delFlash: delFlash, eraseAt: eraseAt, dragErase: dragErase,
    autoAlign: autoAlign, mirrorPut: mirrorPut, fillBase: fillBase,
    actionSheet: actionSheet, actUp: actUp, actDel: actDel, actCopy: actCopy,
    upgradeAt: upgradeAt, dragUpgrade: dragUpgrade, applyPreset: applyPreset, presetBtnGo: presetBtnGo,
    PRESETON: function () { return PRESET.on; }, PRESETDBG: function () { return PRESET.dbg || null; },
    bldSheet: bldSheet, bldPlay: bldPlay, bldStop: bldStop, bldClear: bldClear,
    hpOf: hpOf, c4Shots: c4Shots, toggleC4: toggleC4, C4ON: function () { return C4TAG.on; },
    toggleHpBar: toggleHpBar, HPON: function () { return HPBAR.on; }, hpBarOf: hpBarOf,
    dmgTier: dmgTier, applyLook: applyLook, relook: relook, hpAudit: hpAudit,
    costSheet: costSheet, switchesSheet: switchesSheet, probe: probe,
    relookAt: function (x, z, l) { piecesInCell(x, z, l).forEach(relook); return true; },
    upBudget: upBudget, bulkUpgradeTo: bulkUpgradeTo, bulkSheet: bulkSheet,
    unifyKind: unifyKind, ceilingSheet: ceilingSheet, matStats: matStats, statsSheet: statsSheet,
    mixScan: mixScan, mixSheet: mixSheet, upPreview: upPreview,
    actDown: actDown, toggleMatLock: toggleMatLock, setGrade: setGrade, gradeByKey: gradeByKey,
    setFilter: setFilter, filterSheet: filterSheet, costCompareSheet: costCompareSheet, cmpHtml: cmpHtml,
    numSheet: numSheet, numApply: numApply, resetNum: resetNum, numTag: numTag, ammoSheet: ammoSheet, ammoRank: ammoRank, weakest: weakest, weakFocus: weakFocus, weakChain: weakChain, chainOf: chainOf, chainShow: chainShow, chainByCell: function (x, z, l) { var best = null; state.pieces.forEach(function (p) { if (p.x === x && p.z === z && p.l === l && !best) best = p; }); return best ? chainShow(best) : null; }, clearChain: clearChain, reinforceScan: reinforceScan, reinforceSheet: reinforceSheet, reinforceGo: reinforceGo, setDecay: setDecay, setSpan: setSpan, setSolo: setSolo, refreshSolo: refreshSolo, toggleHeat: toggleHeat, stabRun: stabRun, stabAsync: stabAsync, supportPure: supportPure, spanDist: spanDist, canPlace: canPlace, weakTop: weakTop, rankSheet: rankSheet, rankGo: rankGo, reinforceCompare: reinforceCompare, reinforceCompareSheet: reinforceCompareSheet, runStabTests: runStabTests, stabTestSheet: stabTestSheet, structuralExport: structuralExport, exportSheet: exportSheet, exportCopy: exportCopy, copyText: copyText, debrisAt: debrisAt, debrisCount: debrisCount, clearDebris: clearDebris, toggleFree: toggleFree, toggleFast: toggleFast, stabMode: function () { return STAB.mode; }, stabStat: function () { return { cache: STAB_STAT.cache, full: STAB_STAT.full, local: STAB_STAT.local }; }, supMapCopy: function () { var o = {}; if (SUPC.map) Object.keys(SUPC.map).forEach(function (k) { o[k] = SUPC.map[k]; }); return o; }, supCacheSize: function () { return SUPC.map ? Object.keys(SUPC.map).length : 0; }, STAB_CASES: function () { return STAB_CASES.map(function (c) { return c.name; }); }, pieceAt: function (x, z, l, kind) { return at(cellKey(x, z, l, kind || 'floor')); }, removeImpact: removeImpact, fallWarnSheet: fallWarnSheet, delConfirm: delConfirm, delCancel: delCancel, toggleWarn: toggleWarn, doDelPiece: doDelPiece, autoPillarFill: autoPillarFill, maxHeight: maxHeight, floorRows: floorRows, floorSheet: floorSheet, floorPick: floorPick, quakeRun: quakeRun, shakeCam: shakeCam, factorStats: factorStats, factorSheet: factorSheet, snapSave: snapSave, snapSheet: snapSheet, snapDelAll: snapDelAll, snapCount: snapCount, stabScore: stabScore, fitView: function (pad) { fitCamera(pad == null ? 0.96 : pad); return true; }, STAB: function () { return STAB; }, HEAT: function () { return HEAT; },
    RUSTNUM: function () { return RUST_NUM; }, FILT: function () { return FILT.g; }, REFUND: function () { return REFUND; },
    BLDN: function () { return { n: BLD.length, cap: bldMax, rec: bldRec, playing: !!bldTim }; },
    toggleRand: toggleRand, RANDON: function () { return RAND.on; },
    toggleEdge: toggleEdge, EDGEON: function () { return EDGE2.on; },
    roofSlope: roofSlope, roofSlopeInto: roofSlopeInto, refreshInv: refreshInv, matAdvice: matAdvice,
    foldL: foldL, foldR: foldR, UPC: function () { return { n: upCnt, hist: upHist }; },
    CAPW: function () { return capWarned; },
    toggleVib: function () { VIB.on = !VIB.on; toast(VIB.on ? '振动已开' : '振动已关'); },
    toggleAuto: function () { AUTO.on = !AUTO.on; layerSheet(); toast(AUTO.on ? '吸附已开：贴墙自动共线' : '吸附已关：按当前朝向放'); },
    toggleMirror: function () { MIR.on = !MIR.on; layerSheet(); toast(MIR.on ? '镜像已开：对称位置同时放' : '镜像已关'); },
    MIRROR: function () { return { on: MIR.on, axis: MIR.axis, n: mirrorCnt }; },
    AUTOON: function () { return AUTO.on; },
    ERASE: function () { return { cnt: eraCnt, hist: eraHist, cell: lastEraCell }; },
    pick: pick,
    projectOf: function (x, y, z) {
      var v = new THREE.Vector3(x, y, z).project(camera);
      return { x: (v.x + 1) / 2 * canvas.clientWidth, y: (1 - v.y) / 2 * canvas.clientHeight };
    },
    genSheet: genSheet, genSet: genSet, genBuild: genBuild, GEN: function () { return GEN; },
    collapseRun: collapseRun, COL: function () { return COL; }, fallPiece: fallPiece, stepFall: stepFall, FALL: function () { return FALL; },
    bpTool: bpTool, bpUndo: bpUndo,
    recStart: recStart, recStop: recStop, recSheet: recSheet, recPlay: recPlay, recLoad: recLoad, recStartUI: recStartUI, recStopUI: recStopUI,
    cmtSheet: cmtSheet, cmtAdd: cmtAdd, cmtDel: cmtDel, cmtOf: cmtOf,
    drillSheet: drillSheet, drillStart: drillStart, drillCheck: drillCheck,
    cmdSheet: cmdSheet, cmdRun: cmdRun,
    bpSheet: bpSheet, bpToggle: bpToggle, bpSize: bpSize, bpClear: bpClear, bpGen: bpGen,
    seasonSheet: seasonSheet, seasonStart: seasonStart, weekNo: weekNo, seasonPick: seasonPick,
    slotSheet: slotSheet, slotSave: slotSave, slotLoad: slotLoad, slotDel: slotDel, slotExport: slotExport, slotImport: slotImport,
    favSheet: favSheet, favToggle: favToggle, favList: favList,
    topView: topView, arSheet: arSheet, liveSheet: liveSheet, DRILL: function () { return DRILL; },
    selfCodeTest: selfCodeTest, collabMark: collabMark, collabExport: collabExport,
    collabCode: function () { return COLLAB.code; }, collabApplySheet: collabApplySheet, collabApply: collabApply,
    libSheet: libSheet, rateSet: rateSet, rateOf: rateOf, starsOf: starsOf,
    unstableList: function () { return unstableList(); }, unsSheet: unsSheet, unsFocus: unsFocus,
    RISE: function () { return RISE; }, heldTool: function () { return heldTool; }, LANG: function () { return LANG; }, tr: tr, fmtDate: fmtDate, tplPlaceStart: tplPlaceStart, tplPlaceEnd: tplpEnd, tplScope: tplScope, tplScopeSet: tplScopeSet, tplScopeWall: tplScopeWall, tplSavePng: tplSavePng, tplpDrop: tplpDrop, TPLP: function () { return TPLP; }, sheetRedraw: sheetRedraw,
    fadeInfo: function () { return { n: fadeSet.length, keys: fadeSet.map(function (p) { return p.key; }) }; },
    calls: function () { return renderer.info.render.calls; },
    routeDbg: function () {
      if (!routeGroup) return null;
      return routeGroup.children.map(function (o) {
        return { t: o.type, y: +(o.position ? o.position.y : 0).toFixed(2), vis: o.visible, geo: o.geometry && o.geometry.attributes.position ? o.geometry.attributes.position.count : 0 };
      });
    },
    loot: totalLoot,
    tcOut: function () { return window.__h3dOut || 0; },
    clearAll: clearAll, snapshot: snapshot, restore: restore, save: save, load: load,
    addAt2: function (kind, x, z, l, g, d) { return addPiece({ kind: kind, x: x, z: z, l: l, g: g == null ? 1 : g, d: d || 0 }); },
    importSheet: function () {
      openSheet('<h3>导入分享码</h3><textarea placeholder="粘贴分享码"></textarea>' +
        '<div class="row"><button class="pri" onclick="window.__h3d.importCode()">导入</button>' +
        '<button onclick="window.__h3d.closeSheet()">关闭</button></div>');
    },
    fillRoofSheet: fillRoofSheet, fillRoof: fillRoof, fillRoofInto: fillRoofInto, floorPatch: floorPatch, patchInto: patchInto, roofPlan: roofPlan,
    // 1.20.0 新增：楼层与批量
    layerSheet: layerSheet, copyLayerTo: copyLayerTo, shiftAll: shiftAll, clearLayer: clearLayer,
    clearLayerAsk: clearLayerAsk, clearLayerDo: clearLayerDo, unifyLayer: unifyLayer, gotoLayer: gotoLayer,
    toggleLock: toggleLock, setChain: setChain, layerLocked: function (l) { return lockedAt(l); }, layerState: function () { return { chainN: chainN, lock: layerLock, memo: gradeMemo, layer: curLayer(), counts: layerList().map(function (l) { return { l: l, n: layerCount(l) }; }) }; },
    alignDir: alignDir, resolveAt: function (kind, hit) { return resolvePlace(kind, hit); },
    // 1.21.0 新增：箱子改名 / 部署物一览 / 整栋镜像与旋转
    boxRenameSheet: boxRenameSheet, boxRenameDo: boxRenameDo, boxRenameById: boxRenameById,
    routeCopy: routeCopy, routeText: function () { return routeText(lastRoute); },
    ammoAlt: function (k) { return ammoAlt(lastRoute || { seq: [] }, k); }, refreshRaidSum: refreshRaidSum, deploySheet: deploySheet, lookAtDeploy: lookAtDeploy,
    mirrorBase: mirrorBase, rotateBase: rotateBase, rebuildPieces: rebuildPieces,
    deployPreviewState: function () { return { ring: !!(dvRing && dvRing.visible), fan: !!(dvFanG && dvFanG.visible), ringR: dvRing ? +(dvRing.scale.x).toFixed(2) : 0 }; },
    names: function () { return state.pieces.filter(function (p) { return p.name; }).map(function (p) { return { kind: p.kind, x: p.x, z: p.z, l: p.l, name: p.name, lbl: !!p._lbl }; }); },
    pickAt: function (cx, cy) { var h = pick(cx, cy); if (!h) return null; return { piece: h.piece ? { kind: h.piece.kind, x: h.piece.x, z: h.piece.z, l: h.piece.l, name: h.piece.name || '' } : null, ground: !!h.ground, point: { x: +h.point.x.toFixed(2), y: +h.point.y.toFixed(2), z: +h.point.z.toFixed(2) } }; },
    pieceList: function () { return state.pieces.map(function (p) { return { id: p.id, kind: p.kind, x: p.x, z: p.z, l: p.l, g: p.g, d: p.d || 0, hp: Math.round(p.hp), name: p.name || '' }; }); },
    screenOf: function (x, z, l) { var v = new THREE.Vector3((x + 0.5) * CELL, (l || 0) * H + 0.6, (z + 0.5) * CELL).project(camera); var r = canvas.getBoundingClientRect(); return { x: r.left + (v.x + 1) / 2 * r.width, y: r.top + (1 - v.y) / 2 * r.height, inFront: v.z < 1 }; },
    setDeployFacing: function (k) { curDir = k % 4; return curDir; },
    zoom: function (d, yaw, pitch) { if (d) cam.dist = d; if (yaw != null) cam.yaw = yaw; if (pitch != null) cam.pitch = pitch; updateCamera(); return { d: cam.dist, yaw: cam.yaw, pitch: cam.pitch }; }, ghostTipText: function () { var t = document.getElementById('ghostTip'); return t ? (t.classList.contains('on') ? t.textContent : '') : ''; },
    ghostVisible: function () { return !!(ghost && ghost.mesh); },
    canPlaceAt: function (p) { return canPlace(p); },
    save: save, load: load, share: share, openSlots: openSlots, slotSave: slotSave, slotLoad: slotLoad, slotClear: slotClear, slotMeta: slotMeta, shareDecode: shareDecode, shareEncode: shareEncode, checkHouse: checkHouse, checkSheet: checkSheet, lookAtPiece: lookAtPiece, unifySheet: unifySheet, unifyGrade: unifyGrade, handToggle: handToggle, focusCell: focusCell,
    copyShare: function () {
      var ta = document.querySelector('#sheetBox textarea');
      if (!ta) return;
      ta.select();
      try { document.execCommand('copy'); toast('已复制'); } catch (e) {}
    },
    routeOn: routeOn, routeOff: routeOff,
    seqPlay: seqPlay, focusBreach: focusBreach,
    squadOn: squadOn, squadOff: squadOff, opt: optToggle, drag: function (v) { dragBuild = v == null ? !dragBuild : !!v; return dragBuild; },
    squadInfo: function () {
      if (!lastRoute) return null;
      var seq = lastRoute.seq || [], spots = seq.map(breachSpot);
      return {
        view: routeView,
        roles: seq.length ? ['爆', '掩', '收', '守'] : ['掩', '收', '守'],
        breach: spots.map(function (s) { return { x: +s.x.toFixed(2), z: +s.z.toFixed(2), y: +s.y.toFixed(2) }; }),
        marks: squadGroup ? squadGroup.children.length : 0,
        seqN: seq.length
      };
    },
    replayOn: replayOn, replayOff: replayOff,
    walkOn: enterWalk, walkOff: exitWalk, walkPlace: walkPlace, walkBreak: walkBreak, walkBlast: walkBlast, walkTpl: walkTemplate, walkAuto: function (v) { wbAuto = !!v; }, wbLast: function () { return wbLast; }, ghostDbg: function () { return ghost && ghost.mesh ? { key: ghost.key, pos: ghost.mesh.position.toArray(), vis: ghost.mesh.visible, color: ghostMat.color.getHexString(), op: ghostMat.opacity, dw: ghostMat.depthWrite, dt: ghostMat.depthTest } : null; }, walkDbg: function () { return { on: walk.on, drag: !!walk._drag, x: walk.x, z: walk.z, l: walk.l, yaw: walk.yaw, pitch: walk.pitch }; }, walkAim: walkTargetPiece, walkLook: function (pitch, yaw) { if (typeof pitch === 'number') walk.pitch = pitch; if (typeof yaw === 'number') walk.yaw = yaw; updateCamera(); }, walkGoto: function (x, z, l) { walk.x = x; walk.z = z; walk.l = l || 0; walk.hInit = false; updateWalkLevel(); updateCamera(); }, camDbg: function () { return { pos: camera.position.toArray(), rot: [camera.rotation.x, camera.rotation.y, camera.rotation.z], up: camera.up.toArray(), zoom: camera.zoom, fov: camera.fov, near: camera.near, far: camera.far, walk: { x: walk.x, z: walk.z, h: walk.h, l: walk.l, yaw: walk.yaw, pitch: walk.pitch, eye: walk.eye } }; },
    /* ---- 调试 / 自检钩子 ---- */
    reset: function () { clearAll(); },
    dragLog: function () { return dragLog.slice(-20); },
    dbg: function () { return { drag: dragBuild, mode: mode, tool: tool, part: curPart, grade: curGrade, pieces: state.pieces.length }; },
    addAt: function (kind, x, z, l, g, d, t) {
      var made = addPiece({ kind: kind, x: x, z: z, l: l, g: g == null ? 1 : g, d: d || 0, t: t || 0 });
      recomputeSupport(); refreshCost();          // 1.50.0：脚本化放块也把支撑算对，HUD 别报假悬空
      return made;
    },
    addDeploy: function (kind, x, z, l) {
      return addPiece({ kind: kind, x: x, z: z, l: l, g: -1, d: 0, t: 0 });
    },
    stats: function () {
      return {
        pieces: state.pieces.length,
        deployed: state.pieces.filter(function (p) { return isDeploy(p.kind); }).length,
        unstable: state.pieces.filter(function (p) { return !isDeploy(p.kind) && p.support <= 0; }).length,
        cost: totalCost(),
        supports: state.pieces.map(function (p) { return p.kind + '@' + p.x + ',' + p.z + ',' + p.l + '=' + p.support; })
      };
    },
    hitFirst: function (w, kind) {
      var list = state.pieces.filter(function (q) {
        if (q.kind === 'foundation') return false;
        if (kind) return q.kind === kind;
        return true;
      });
      var p = list[0];
      if (p) doExplode(p, w || 'c4');
      return p ? p.kind : null;
    },
    blow: function (key, w) {
      var p = at(key);
      if (p) doExplode(p, w || 'c4');
      return !!p;
    },
    raid: function () { return { stats: raidStats, log: raidLog.length, base: !!raidBase }; },
    route: function () {
      var rt = computeRoute();
      if (!rt) return null;
      return {
        ok: rt.ok, total: rt.total, cells: rt.cells ? rt.cells.length : 0,
        breaks: rt.breaks ? rt.breaks.map(function (b) { return b.key + '|' + b.w + 'x' + b.shots + '|' + b.sulfur; }) : [],
        seq: rt.seq ? rt.seq.map(function (b) { return b.order + ':' + b.key; }) : [],
        sulfur: rt.ok ? rt.sulfur : 0, sec: rt.ok ? Math.round(rt.sec) : 0,
        goal: rt.goal
      };
    },
    walkState: function () { return { on: walk.on, x: walk.x, z: walk.z, l: walk.l, eye: camera.position.y }; },
    keyOfAt: function (x, z, l, d) { return wallKey(x, z, l, d); },
    fireOn: fireOn, fireOff: fireOff,
    fireInfo: function () {
      var tc = state.pieces.filter(function (p) { return p.kind === 'tc'; })[0];
      return {
        turrets: turrets().length,
        covered: tc ? coverAt(tc.x * CELL + CELL / 2, tc.z * CELL + CELL / 2, tc.l).length : -1
      };
    },
    tpl: function (k) { tplBuild(k); return state.pieces.length; },
    raidMode: setRaidMode,
    routeInfo: function () {
      var rt = computeRoute();
      if (!rt || !rt.ok) return null;
      return { sulfur: rt.sulfur, sec: Math.round(rt.sec), breaks: rt.breaks.length, cells: rt.cells.length,
        mode: raidMode, detail: rt.breaks.map(function (b) { return b.w + 'x' + b.shots; }) };
    },
    tplList: function () { return TPL.map(function (t) { return t.k; }); },
    mirrorX: mirrorX, duplicate: duplicate,
    camInfo: function () { return { dist: cam.dist, yaw: cam.yaw, pitch: cam.pitch, tx: cam.tx, ty: cam.ty, tz: cam.tz, aspect: camera.aspect, fov: camera.fov, pos: [camera.position.x, camera.position.y, camera.position.z] }; },
    exposure: function () { var rt = computeRoute(); return rt && rt.ok ? routeExposure(rt.cells) : -1; },
    clear: clearAll
  };

  // ---------------- 启动 ----------------
  buildScatter();
  loadTplMy();
  fixLoad();
  scanLoad();
  traceLoad();
  matLoad();
  if (FIX.miss.length || FIX.extra.length) { FIX.on = true; fixPaint(); }
  tphLoad(); buildParts(); buildDeploys(); buildTpl(); buildGrades(); buildRaidbar();
  buildFold(); refreshInv();     // 1.51.0：两侧收起把手 + 材质按钮持有量
  applySize(); fitCamera((innerWidth / Math.max(1, innerHeight)) < 0.72 ? 0.96 : 0.86); refreshCost(); refreshHud();
  // 默认演示房：3x3 石屋，双门 + 两窗 + 内隔间 + 半层楼板（开顶方便看内部）
  (function demo() {
    var i, x, z, G = 2;
    for (x = 0; x < 3; x++) for (z = 0; z < 3; z++) addPiece({ kind: 'foundation', x: x, z: z, l: 0, g: G }, true);
    for (x = 0; x < 3; x++) {
      if (x !== 1) addPiece({ kind: 'wall', x: x, z: 0, l: 0, g: G, d: 0 }, true);
      if (x !== 1) addPiece({ kind: 'wall', x: x, z: 2, l: 0, g: G, d: 2 }, true);
    }
    addPiece({ kind: 'doorway', x: 1, z: 2, l: 0, g: G, d: 2 }, true);
    addPiece({ kind: 'door', x: 1, z: 2, l: 0, g: 0, d: 2 }, true);
    for (z = 0; z < 3; z++) {
      if (z !== 1) { addPiece({ kind: 'wall', x: 0, z: z, l: 0, g: G, d: 3 }, true);
        addPiece({ kind: 'wall', x: 2, z: z, l: 0, g: G, d: 1 }, true); }
    }
    addPiece({ kind: 'window', x: 0, z: 1, l: 0, g: G, d: 3 }, true);
    addPiece({ kind: 'window', x: 2, z: 1, l: 0, g: G, d: 1 }, true);
    // 内隔间：x=0 一列独立小屋，中间开门
    addPiece({ kind: 'wall', x: 0, z: 0, l: 0, g: G, d: 1 }, true);
    addPiece({ kind: 'doorway', x: 0, z: 1, l: 0, g: G, d: 1 }, true);
    addPiece({ kind: 'door', x: 0, z: 1, l: 0, g: 0, d: 1 }, true);
    addPiece({ kind: 'wall', x: 0, z: 2, l: 0, g: G, d: 1 }, true);
    // 二层只铺一列，留出天井看内部
    for (z = 0; z < 3; z++) addPiece({ kind: 'floor', x: 2, z: z, l: 1, g: G }, true);
    addPiece({ kind: 'tc', x: 0, z: 1, l: 0, g: -1, d: 0 }, true);
    addPiece({ kind: 'box', x: 1, z: 0, l: 0, g: -1, d: 0 }, true);
    addPiece({ kind: 'box', x: 1, z: 1, l: 0, g: -1, d: 0 }, true);
    // 东南角蜂窝：外面再包一层地基和墙，抄家得先破两道
    var hc = [[3, 0], [3, 1], [3, 2], [3, 3], [2, 3], [1, 3], [0, 3]];
    hc.forEach(function (c2) { addPiece({ kind: 'foundation', x: c2[0], z: c2[1], l: 0, g: G }, true); });
    for (z = 0; z <= 3; z++) addPiece({ kind: 'wall', x: 3, z: z, l: 0, g: G, d: 1 }, true);
    for (x = 0; x <= 3; x++) { if (x === 2) continue; addPiece({ kind: 'wall', x: x, z: 3, l: 0, g: G, d: 2 }, true); }
    addPiece({ kind: 'wall', x: 3, z: 0, l: 0, g: G, d: 0 }, true);
    addPiece({ kind: 'wall', x: 0, z: 3, l: 0, g: G, d: 3 }, true);
    addPiece({ kind: 'turret', x: 2, z: 2, l: 1, g: -1, d: 0 }, true);
    addPiece({ kind: 'turret', x: 2, z: 0, l: 1, g: -1, d: 0 }, true);
    recomputeSupport();
  })();
  // ---------------- 院子杂物：木箱 / 油桶 / 木板，让基地像有人在住 ----------------
  function buildYard() {
    var box3 = new THREE.Box3();
    state.pieces.forEach(function (q) { if (q.mesh) box3.expandByObject(q.mesh); });
    var cx = 0, cz = 0;
    if (!box3.isEmpty()) { var c = box3.getCenter(new THREE.Vector3()); cx = c.x; cz = c.z; }
    var g = new THREE.Group();
    var woodMat = new THREE.MeshStandardMaterial({ map: TEX.wood, color: 0xb99a74, roughness: .88, metalness: .02, envMapIntensity: .28 });
    var woodMat2 = new THREE.MeshStandardMaterial({ map: TEX.wood2 || TEX.wood, color: 0xa8896a, roughness: .9, metalness: .02, envMapIntensity: .28 });
    var metalMat = new THREE.MeshStandardMaterial({ map: TEX.metal, color: 0x9b8f80, roughness: .62, metalness: .5, envMapIntensity: .4 });
    var edgeMat = new THREE.LineBasicMaterial({ color: 0x1a1712, transparent: true, opacity: .35 });
    function crate(x, y, z, s2, rot, mat) {
      var m = new THREE.Mesh(new THREE.BoxGeometry(1.02 * s2, 0.92 * s2, 1.02 * s2), mat || woodMat);
      m.position.set(x, y + 0.46 * s2, z); m.rotation.y = rot; m.castShadow = m.receiveShadow = true;
      var e = new THREE.LineSegments(new THREE.EdgesGeometry(m.geometry), edgeMat);
      e.position.copy(m.position); e.rotation.copy(m.rotation);
      g.add(m); g.add(e);
      return m;
    }
    function barrel(x, z, s2) {
      var geo = new THREE.CylinderGeometry(.42 * s2, .42 * s2, 1.1 * s2, 14);
      var m = new THREE.Mesh(geo, metalMat);
      m.position.set(x, 0.55 * s2, z); m.castShadow = m.receiveShadow = true;
      var hoop = new THREE.Mesh(new THREE.TorusGeometry(.435 * s2, .026 * s2, 6, 18), metalMat);
      hoop.rotation.x = Math.PI / 2; hoop.position.set(x, 0.95 * s2, z);
      var hoop2 = hoop.clone(); hoop2.position.y = 0.18 * s2;
      g.add(m); g.add(hoop); g.add(hoop2);
    }
    // 院子右侧一堆箱子（靠墙，不挡近景）
    crate(cx + 7.0, 0, cz - 0.4, 1.0, .18);
    crate(cx + 7.2, 0, cz - 1.7, .86, -.32, woodMat2);
    crate(cx + 7.05, 0.62, cz - 0.5, .78, .5);
    // 左侧两只油桶 + 木板垛
    barrel(cx - 7.2, cz + 0.6, 1.0);
    barrel(cx - 6.5, cz - 0.5, .92);
    var plankMat = woodMat2;
    for (var i = 0; i < 4; i++) {
      var pl = new THREE.Mesh(new THREE.BoxGeometry(2.4, 0.09, 0.42), plankMat);
      pl.position.set(cx - 5.1, 0.08 + i * 0.1, cz - 3.6 + (i - 1.5) * 0.06);
      pl.rotation.y = 0.22 + i * 0.03;
      pl.castShadow = pl.receiveShadow = true;
      g.add(pl);
    }
    // 机位正前方的近景杂物：手机竖屏下半屏不再是空地
    crate(cx - 6.4, 0, cz + 7.0, .95, .42);
    crate(cx - 7.5, 0, cz + 7.9, .8, -.24, woodMat2);
    barrel(cx + 9.4, cz + 2.6, .95);
    var frontPl = new THREE.Mesh(new THREE.BoxGeometry(2.1, 0.08, 0.36), woodMat2);
    frontPl.position.set(cx - 8.2, 0.06, cz + 6.1); frontPl.rotation.y = -0.5 + 0.3;
    frontPl.castShadow = frontPl.receiveShadow = true;
    g.add(frontPl);
    // 近景草丛
    var fgTex = tuftTexture();
    var fgMat = new THREE.MeshStandardMaterial({
      map: fgTex, transparent: true, alphaTest: .42, side: THREE.DoubleSide,
      roughness: 1, metalness: 0, envMapIntensity: .15
    });
    var fgGeo = tuftGeoPieces();
    var fg = new THREE.InstancedMesh(fgGeo, fgMat, 26);
    var m4b = new THREE.Matrix4(), qb = new THREE.Quaternion(), vb = new THREE.Vector3(), sb = new THREE.Vector3();
    for (var t2 = 0; t2 < 26; t2++) {
      var ang2 = 0.55 + Math.random() * 0.9, rr2 = 7.5 + Math.random() * 7;
      vb.set(cx + Math.cos(ang2) * rr2, terrainY(cx + Math.cos(ang2) * rr2, cz + Math.sin(ang2) * rr2) + 0.01, cz + Math.sin(ang2) * rr2);
      qb.setFromEuler(new THREE.Euler(0, Math.random() * 6.3, 0));
      var s4 = .7 + Math.random() * .8; sb.set(s4, s4, s4);
      m4b.compose(vb, qb, sb); fg.setMatrixAt(t2, m4b);
    }
    fg.receiveShadow = true;
    g.add(fg);

    // 散落碎石
    var rubble = new THREE.InstancedMesh(new THREE.DodecahedronGeometry(1, 0),
      new THREE.MeshStandardMaterial({ color: 0x6b675e, roughness: .98, flatShading: true }), 10);
    var m4 = new THREE.Matrix4(), qq = new THREE.Quaternion(), vv = new THREE.Vector3(), ss = new THREE.Vector3();
    for (var j = 0; j < 10; j++) {
      var ang = Math.random() * 6.283, rr = 5.6 + Math.random() * 2.2, s3 = .05 + Math.random() * .1;
      vv.set(cx + Math.cos(ang) * rr, s3 * .5, cz + Math.sin(ang) * rr);
      qq.setFromEuler(new THREE.Euler(Math.random() * 3, Math.random() * 6, Math.random() * 3));
      ss.set(s3 * (1 + Math.random()), s3 * .7, s3 * (1 + Math.random()));
      m4.compose(vv, qq, ss); rubble.setMatrixAt(j, m4);
    }
    rubble.castShadow = rubble.receiveShadow = true;
    g.add(rubble);
    scene.add(g);
    return g;
  }
  try { buildYard(); } catch (e) { /* 贴图未就绪就跳过 */ }

  focusBase();
  refreshCost(); pushHistory(); rebuildAO(); rebuildGroundShadow();


  // ---------------- 画质分级（大基地自动降载） ----------------
  var quality = 'high';
  function applyEdges() {
    var show = quality === 'high';
    state.pieces.forEach(function (p) {
      if (!p.mesh || !p.mesh.children) return;
      p.mesh.children.forEach(function (ch) { if (ch.isLineSegments) ch.visible = show; });
    });
  }
  var autoQ = 'high';
  var qLock = (function () {
    try { var m = /[?&]q=(low|mid|high)/.exec(location.search); return m ? m[1] : null; } catch (e) { return null; }
  })();
  function setQuality(q) {
    markDirty();
    if (q !== quality) {
      quality = q;
      renderer.setPixelRatio(q === 'low' ? 1 : Math.min(window.devicePixelRatio || 1, q === 'mid' ? 1.35 : 2));
      var wantShadow = q !== 'low';
      renderer.shadowMap.enabled = wantShadow;
      sun.castShadow = wantShadow;
      var size = q === 'high' ? 2048 : 1024;
      if (sun.shadow.mapSize.x !== size) {
        sun.shadow.mapSize.set(size, size);
        if (sun.shadow.map) { sun.shadow.map.dispose(); sun.shadow.map = null; }
      }
      applySize();
      window.__h3dQuality = quality;
    }
    applyEdges();
  }

  // ---------------- 音效（WebAudio 合成，无外部文件） ----------------
  var AC = null, sndOn = true, noiseBuf = null;
  function ac() {
    if (!AC) {
      var C = window.AudioContext || window.webkitAudioContext;
      if (!C) return null;
      AC = new C();
    }
    if (AC.state === 'suspended' && AC.resume) AC.resume();
    return AC;
  }
  function noise() {
    var a = ac(); if (!a) return null;
    if (!noiseBuf) {
      noiseBuf = a.createBuffer(1, a.sampleRate * 0.5, a.sampleRate);
      var d = noiseBuf.getChannelData(0);
      for (var i = 0; i < d.length; i++) d[i] = (Math.random() * 2 - 1) * (1 - i / d.length);
    }
    return noiseBuf;
  }
  function vib(ms) {
    try { if (VIB.on && navigator.vibrate) navigator.vibrate(ms || 10); } catch (e) {}
  }
  function snd(kind, g) {
    if (!sndOn) return;
    var a = ac(); if (!a) return;
    try {
      if (kind === 'boom' || kind === 'break') {
        var src = a.createBufferSource(); src.buffer = noise();
        var f = a.createBiquadFilter(); f.type = 'lowpass'; f.frequency.value = kind === 'boom' ? 420 : 900;
        var g = a.createGain(); g.gain.setValueAtTime(kind === 'boom' ? 0.5 : 0.28, a.currentTime);
        g.gain.exponentialRampToValueAtTime(0.001, a.currentTime + (kind === 'boom' ? 0.5 : 0.22));
        src.connect(f); f.connect(g); g.connect(a.destination); src.start();
      } else {
        var o = a.createOscillator(), gg = a.createGain();
        // #3840：木闷、石沉、金属脆
        var mt = (g == null ? 1 : g);
        var base = kind === 'place' ? (mt <= 1 ? 360 : mt === 2 ? 520 : mt === 3 ? 780 : 940)
                 : kind === 'up' ? 300 : 760;
        o.type = kind === 'place' ? (mt <= 1 ? 'sine' : mt === 2 ? 'triangle' : 'square') : 'triangle';
        o.frequency.setValueAtTime(base, a.currentTime);
        o.frequency.exponentialRampToValueAtTime(kind === 'place' ? base * 1.6 : base * 0.7, a.currentTime + 0.09);
        gg.gain.setValueAtTime(0.10, a.currentTime);
        gg.gain.exponentialRampToValueAtTime(0.001, a.currentTime + 0.12);
        o.connect(gg); gg.connect(a.destination); o.start(); o.stop(a.currentTime + 0.13);
      }
    } catch (e) {}
  }
  function toggleSound() {
    sndOn = !sndOn;
    var b = document.getElementById('btnSnd');
    if (b) b.classList.toggle('off', !sndOn);
    toast(sndOn ? '音效已开' : '音效已静音');
  }

  // ---------------- 视线剖切（挡住镜头的墙自动淡出） ----------------
  var fadeCache = {}, fadeSet = [], fadeT = 0;
  function fadeMatOf(grade, unstable) {
    var k = grade + (unstable ? ':u' : '');
    if (!fadeCache[k]) {
      var m = matOf(grade, unstable).clone();
      m.transparent = true; m.opacity = 0.13; m.depthWrite = false;
      fadeCache[k] = m;
    }
    return fadeCache[k];
  }
  function restoreFade() {
    fadeSet.forEach(function (p) {
      if (!p._fade || !p.mesh) return;
      p._fade = false;
      p.mesh.material = matOf(p.kind === 'door' ? 1 : p.g, p.support <= 0);
    });
    fadeSet = [];
  }
  function updateFade(dt) {
    // 只在进屋漫游时处理遮挡；建造视角不做半透明剖切，避免墙面发黑/重影
    if (!walk.on) { if (fadeSet.length) restoreFade(); return; }
    fadeT -= dt;
    if (fadeT > 0) return;
    fadeT = 0.13;
    var tc = tcPiece();
    var tx, ty, tz;
    if (tc) { tx = tc.x * CELL + CELL / 2; ty = tc.l * H + 1.1; tz = tc.z * CELL + CELL / 2; }
    else {
      var minX = 1e9, maxX = -1e9, minZ = 1e9, maxZ = -1e9;
      state.pieces.forEach(function (p) {
        minX = Math.min(minX, p.x); maxX = Math.max(maxX, p.x + 1);
        minZ = Math.min(minZ, p.z); maxZ = Math.max(maxZ, p.z + 1);
      });
      if (minX > maxX) { if (fadeSet.length) restoreFade(); return; }
      tx = (minX + maxX) / 2 * CELL; tz = (minZ + maxZ) / 2 * CELL; ty = 1.1;
    }
    var dir = new THREE.Vector3(tx - camera.position.x, ty - camera.position.y, tz - camera.position.z);
    var distToTarget = dir.length();
    if (distToTarget > 30) { if (fadeSet.length) restoreFade(); return; }
    raycaster.set(camera.position, dir.normalize());
    var meshes = [];
    state.pieces.forEach(function (p) {
      if (!p.mesh || isDeploy(p.kind) || p.kind === 'door') return;
      if (p.kind === 'foundation' || p.kind === 'floor' || p.kind === 'ramp' || p.kind === 'platform') return;
      meshes.push(p.mesh);
    });
    var hits = raycaster.intersectObjects(meshes, false);
    var want = [], seen = {};
    for (var i = 0; i < hits.length && want.length < 5; i++) {
      if (hits[i].distance > distToTarget - 0.6) break;
      var pc = hits[i].object.userData.piece;
      if (!pc || seen[pc.key]) continue;
      seen[pc.key] = 1;
      want.push(pc);
    }
    var wantSet = {};
    want.forEach(function (p) { wantSet[p.key] = 1; });
    fadeSet.forEach(function (p) {
      if (!wantSet[p.key]) {
        p._fade = false;
        if (p.mesh) p.mesh.material = matOf(p.kind === 'door' ? 1 : p.g, p.support <= 0);
      }
    });
    fadeSet = want;
    want.forEach(function (p) {
      p._fade = true;
      if (p.mesh) p.mesh.material = fadeMatOf(p.kind === 'door' ? 1 : p.g, p.support <= 0);
    });
  }

  // ---------------- 验防：从柜子能不能看到每个出入口 ----------------
  var defGroup = null;
  function clearDefense() {
    if (!defGroup) return;
    scene.remove(defGroup);
    defGroup.traverse(function (o) { if (o.geometry) o.geometry.dispose(); });
    defGroup = null;
  }
  function defense() {
    var tc = tcPiece();
    if (!tc) return toast('先放一个领地柜，防守方以柜子为站位基准');
    clearDefense(); clearRouteVisual();
    defGroup = new THREE.Group();
    var fx = tc.x * CELL + CELL / 2, fz = tc.z * CELL + CELL / 2, fy = tc.l * H + 1.55;
    var targets = state.pieces.filter(function (p) {
      return p.kind === 'door' || p.kind === 'window' || p.kind === 'ladder' ||
        (p.kind === 'doorway' && !at(doorKey(p.x, p.z, p.l, p.d)));
    });
    var seenN = 0, list = [];
    targets.forEach(function (p) {
      var po = posOf(p);
      var dx = po.x - fx, dz = po.z - fz, dy = po.y - fy;
      var L = Math.hypot(dx, dy, dz);
      if (L < 0.5) return;
      var t = Math.max(0, (L - 0.75) / L);
      var blocked = blockedSeg3(fx, fy, fz, fx + dx * t, fy + dy * t, fz + dz * t);
      var col = blocked ? 0xff6a55 : 0x6ef0a8;
      if (!blocked) seenN++;
      var g = new THREE.BufferGeometry().setFromPoints([
        new THREE.Vector3(fx, fy, fz), new THREE.Vector3(po.x, po.y, po.z)
      ]);
      defGroup.add(new THREE.Line(g, new THREE.LineBasicMaterial({ color: col, transparent: true, opacity: 0.85 })));
      list.push({ n: breachName({ piece: p }), ok: !blocked });
    });
    scene.add(defGroup);
    var card = document.getElementById('routeCard');
    var h = '<span class="x" onclick="window.__h3d.defenseOff()">✕</span><h4>守家视线检查</h4>';
    h += '<div class="sum">从柜子能直看到 <b>' + seenN + ' / ' + targets.length + '</b> 处出入口</div>';
    h += '<div class="sum dim">绿线 = 站在柜子能看到，红线 = 被墙挡住（死角）</div>';
    h += '<ol>';
    list.forEach(function (o, i) {
      h += '<li style="color:' + (o.ok ? '#9fe8c0' : '#ffa89e') + '">' + o.n + ' · ' + (o.ok ? '看得到' : '看不到') + '</li>';
    });
    h += '</ol>';
    card.innerHTML = h; card.classList.add('on');
    window.__h3dDefense = { seen: seenN, total: targets.length, dead: targets.length - seenN };
    toast(seenN + '/' + targets.length + ' 处出入口在视野内');
  }
  function defenseOff() { clearDefense(); var c = document.getElementById('routeCard'); if (c) c.classList.remove('on'); }

  // ---------------- 基地评分 ----------------
  // ================================================================
  //  基地体检（1.24.0）：最脆一面 / 四面造价 / 升级能涨几分 / 历史趋势
  // ================================================================
  var FACE_DEF = [
    { k: 'N', n: '北', axis: 'z', dir: -1 },
    { k: 'S', n: '南', axis: 'z', dir: 1 },
    { k: 'W', n: '西', axis: 'x', dir: -1 },
    { k: 'E', n: '东', axis: 'x', dir: 1 }
  ];
  function wallPieces() {
    return state.pieces.filter(function (p) {
      return !isDeploy(p) && ['wall', 'window', 'doorway', 'door'].indexOf(p.kind) >= 0;
    });
  }
  function c4OfPiece(p) {
    var gi = Math.max(0, Math.min(4, p.g | 0));
    var dmg = (EXPL.c4.dmg && EXPL.c4.dmg[gi]) || 550;
    var hp = p.hpMax || (GRADES[gi] ? GRADES[gi].hp : 250);
    return Math.max(1, Math.ceil(hp / dmg));
  }
  function facadeInfo() {
    var ws = wallPieces();
    if (!ws.length) return null;
    var ext = { x0: 1e9, x1: -1e9, z0: 1e9, z1: -1e9 };
    ws.forEach(function (p) {
      ext.x0 = Math.min(ext.x0, p.x); ext.x1 = Math.max(ext.x1, p.x);
      ext.z0 = Math.min(ext.z0, p.z); ext.z1 = Math.max(ext.z1, p.z);
    });
    var faces = FACE_DEF.map(function (f) {
      var v = f.dir < 0 ? (f.axis === 'x' ? ext.x0 : ext.z0) : (f.axis === 'x' ? ext.x1 : ext.z1);
      var arr = ws.filter(function (p) { return p[f.axis] === v; });
      var shots = 0, sul = 0, top = 0, lay = {};
      arr.forEach(function (p) {
        var sh = c4OfPiece(p);
        shots += sh; sul += sh * EXPL.c4.sulfur; top = Math.max(top, sh); lay[p.l | 0] = 1;
      });
      return { k: f.k, n: f.n, cells: arr.length, shots: shots, sulfur: sul, top: top,
        layers: Object.keys(lay).length, pieces: arr };
    });
    var weak = null;
    faces.forEach(function (f) { if (f.cells && (!weak || f.sulfur < weak.sulfur)) weak = f; });
    return { faces: faces, weak: weak, ext: ext };
  }
  function lookAtFacade(k) {
    var fi = facadeInfo(); if (!fi) return;
    var f = fi.faces.filter(function (x) { return x.k === k; })[0] || fi.weak;
    if (!f || !f.pieces.length) return toast('这面没有外墙');
    var sx = 0, sz = 0, sl = 0;
    f.pieces.forEach(function (p) { sx += p.x; sz += p.z; sl += (p.l | 0); });
    var n = f.pieces.length;
    cam.tx = (sx / n + 0.5) * CELL; cam.tz = (sz / n + 0.5) * CELL;
    cam.ty = ((sl / n) | 0) * H + 1.7;
    cam.dist = Math.max(20, Math.min(30, cam.dist * 0.9));
    // 站到这面墙的外面去看它：北 z-、南 z+、东 x+、西 x-
    cam.yaw = { N: Math.PI, S: 0, E: Math.PI / 2, W: -Math.PI / 2 }[f.k] || cam.yaw;
    cam.pitch = 0.34;
    updateCamera();
    toast(f.n + '面 · ' + f.cells + ' 块 · C4 要 ' + f.shots + ' 发 · ' + f.sulfur.toLocaleString() + ' 硫');
  }
  function costAt(kind, g) {
    var r = RECIPE[kind] || RECIPE.wall, o = { wood: 0, stone: 0, metal: 0, hqm: 0 };
    o.wood += r.wood;
    if (g >= 1) o.wood += r.wood;
    if (g >= 2) o.stone += r.stone;
    if (g >= 3) o.metal += r.metal;
    if (g >= 4) o.hqm += r.hqm;
    return o;
  }
  function scoreOf(cost, coverPct, loot) {
    var costScore = Math.max(0, Math.min(100, 50 + (cost - 960) * 50 / 2400));
    var payback = cost ? loot / cost : (loot ? 9 : 0);
    var total = Math.round(costScore * 0.5 + coverPct * 100 * 0.3 + (1 - Math.min(1, payback)) * 100 * 0.2);
    var grade = total >= 85 ? 'S' : total >= 70 ? 'A' : total >= 52 ? 'B' : 'C';
    return { total: total, grade: grade, costScore: Math.round(costScore), payback: payback, cost: cost };
  }
  function scoreBase() {
    var rt = lastRoute && lastRoute.ok ? lastRoute : computeRoute();
    if (!rt || !rt.ok) return null;
    var cost = rt.sulfur || 0;
    var cells = rt.cells || [], ts = activeTurrets(), cover = 0;
    cells.forEach(function (c) {
      var cx = c.x * CELL + CELL / 2, cz = c.z * CELL + CELL / 2;
      for (var i = 0; i < ts.length; i++) if (turretSees(ts[i], cx, cz, c.l)) { cover++; break; }
    });
    var coverPct = cells.length ? cover / cells.length : 0;
    var loot = totalLoot();
    var st = scoreOf(cost, coverPct, loot);
    return {
      ok: true, total: st.total, grade: st.grade, cost: cost, costScore: st.costScore,
      coverPct: Math.round(coverPct * 100), payback: Math.round(st.payback * 100), loot: loot,
      cells: cells.length, turrets: ts.length, cover: coverPct
    };
  }
  // 最脆一面整面升一级：料差多少、硫要涨多少、分数能涨几分（按当前路线估算）
  function weakUpgrade(sc) {
    var fi = facadeInfo();
    if (!fi || !fi.weak) return null;
    var w = fi.weak, gs = {}, mats = { wood: 0, stone: 0, metal: 0, hqm: 0 }, okN = 0, blocked = 0;
    var newSul = 0, oldSul = 0;
    w.pieces.forEach(function (p) {
      var g = Math.max(0, Math.min(4, p.g | 0));
      if (g >= 4) { blocked++; return; }
      okN++;
      var a = costAt(p.kind, g), b = costAt(p.kind, g + 1);
      mats.wood += b.wood - a.wood; mats.stone += b.stone - a.stone;
      mats.metal += b.metal - a.metal; mats.hqm += b.hqm - a.hqm;
      gs[g + 1] = 1;
      var dmgNew = (EXPL.c4.dmg && EXPL.c4.dmg[g + 1]) || 550;
      var hpNew = GRADES[g + 1] ? GRADES[g + 1].hp : 250;
      newSul += Math.max(1, Math.ceil(hpNew / dmgNew)) * EXPL.c4.sulfur;
      oldSul += c4OfPiece(p) * EXPL.c4.sulfur;
    });
    if (!okN) return { blocked: blocked, none: true };
    var newCost = Math.max(0, sc.cost - oldSul + newSul);
    var st = scoreOf(newCost, sc.cover, sc.loot);
    var matSul = mats.wood * SUL_RATE.wood + mats.stone * SUL_RATE.stone + mats.metal * SUL_RATE.metal + mats.hqm * SUL_RATE.hqm;
    return { face: w, n: okN, blocked: blocked, mats: mats, newCost: newCost, newTotal: st.total,
      delta: st.total - sc.total, matSul: matSul, newGrade: st.grade,
      toName: Object.keys(gs).map(function (g) { return GRADES[g] ? GRADES[g].name : g; }).join('/') };
  }
  function scoreHistory() {
    try { return JSON.parse(localStorage.getItem('ik_h3d_score') || 'null'); } catch (e) { return null; }
  }
  function recordScore(total, cost) {
    try { localStorage.setItem('ik_h3d_score', JSON.stringify({ total: total, cost: cost, at: Date.now() })); } catch (e) { }
  }
  function scoreText(sc, fi, up, prev) {
    var L = ['【基地体检 · house3d】'];
    L.push('综合 ' + sc.grade + ' · ' + sc.total + '/100 · 炸到柜 ' + sc.cost.toLocaleString() + ' 硫 · 炮塔覆盖 ' + sc.coverPct + '% · 回本 ' + sc.payback + '%');
    if (fi && fi.weak) {
      var w = fi.weak;
      L.push('最脆一面：' + w.n + ' · ' + w.cells + ' 块 · C4 要 ' + w.shots + ' 发 / ' + w.sulfur.toLocaleString() + ' 硫 · 最多单块 ' + w.top + ' 发');
      fi.faces.forEach(function (f) {
        if (!f.cells) return;
        L.push('  ' + f.n + ' ' + f.cells + ' 块 · C4×' + f.shots + ' · ' + f.sulfur.toLocaleString() + ' 硫' + (f.k === w.k ? '（最脆）' : ''));
      });
    }
    if (up && !up.none) L.push('把' + up.face.n + '面 ' + up.n + ' 块升到' + up.toName + '：料 ≈' + Math.round(up.matSul).toLocaleString() + ' 硫当量，抄家成本 ' + sc.cost.toLocaleString() + '→' + up.newCost.toLocaleString() + '，评分 ' + sc.total + '→' + up.newTotal + '（' + (up.delta >= 0 ? '+' : '') + up.delta + '）');
    if (prev) L.push('上次评分 ' + prev.total + '（' + new Date(prev.at).toLocaleString() + '）→ 这次 ' + sc.total + '（' + (sc.total - prev.total >= 0 ? '+' : '') + (sc.total - prev.total) + '）');
    try { L.push('分享码：' + shareEncode(snapshot())); } catch (e) { }
    return L.join('\n');
  }
  function score() {
    var sc = scoreBase();
    if (!sc) return toast('先搭基地再评分');
    var fi = facadeInfo(), up = fi ? weakUpgrade(sc) : null, prev = scoreHistory();
    var card = document.getElementById('routeCard');
    var h = '<span class="x" onclick="window.__h3d.routeOff()">✕</span><h4>基地体检</h4>';
    h += '<div class="sum">综合 <b style="font-size:22px">' + sc.grade + '</b> · ' + sc.total + ' / 100 · 回本 ' + sc.payback + '%</div>';
    if (prev) {
      var d = sc.total - prev.total;
      h += '<div class="sum dim">上次 ' + prev.total + ' → 这次 <b style="color:' + (d >= 0 ? '#8fe6b8' : '#ffad9f') + '">' +
        (d >= 0 ? '+' : '') + d + '</b>（' + new Date(prev.at).toLocaleDateString() + '）</div>';
    }
    h += '<ol>';
    h += '<li>抗抄 <b>' + sc.costScore + '</b>/100 · 炸到柜要 ' + sc.cost.toLocaleString() + ' 硫（蜂窝基准 960）</li>';
    h += '<li>炮塔覆盖 <b>' + sc.coverPct + '%</b> 的进路步数（带电炮塔 ' + sc.turrets + ' 座）</li>';
    h += '</ol>';
    // 最脆一面（清单 #3628）
    if (fi && fi.weak) {
      var w = fi.weak;
      h += '<div class="sum" style="margin-top:4px">最脆一面 <b style="color:#ffad9f">' + w.n + '</b> · ' + w.cells +
        ' 块 · C4×<b>' + w.shots + '</b> · ' + w.sulfur.toLocaleString() + ' 硫（整面全炸的价）</div>';
      h += '<div class="sum dim">四面 C4：' + fi.faces.map(function (f) {
        return f.cells ? '<span style="cursor:pointer;text-decoration:underline" onclick="window.__h3d.lookAtFacade(\'' + f.k + '\')">' +
          f.n + f.shots + '</span>' : (f.n + '—');
      }).join(' · ') + '（点数字看那面）</div>';
      // 升级能涨几分（清单 #3638）
      if (up && !up.none) {
        h += '<div class="sum dim" style="color:#cfd9e8">' + w.n + '面 ' + up.n + ' 块→' + up.toName + '：料≈' +
          Math.round(up.matSul).toLocaleString() + ' 硫当量，成本 ' + sc.cost.toLocaleString() + '→' +
          '<b>' + up.newCost.toLocaleString() + '</b>，评分 <b style="color:' + (up.delta >= 0 ? '#8fe6b8' : '#ffad9f') + '">' +
          up.newTotal + '（' + (up.delta >= 0 ? '+' : '') + up.delta + '）</b>' + (up.blocked ? ' · ' + up.blocked + ' 块已是装甲' : '') + '</div>';
      } else if (up && up.none) {
        h += '<div class="sum dim">最脆一面已经是装甲，没得再升</div>';
      }
    }
    h += '<div class="sum dim" style="margin-top:3px">成本 50% · 覆盖 30% · 回本 20%；&lt;52 是送快递，85+ 算铁桶</div>';
    h += '<div class="row2"><button onclick="window.__h3d.lookAtFacade(\'' + (fi && fi.weak ? fi.weak.k : 'N') + '\')">看最脆一面</button>' +
      '<button onclick="window.__h3d.scoreCopy()">复制体检</button></div>';
    card.innerHTML = h; card.classList.add('on');
    window.__h3dScore = sc;
    window.__h3dFacade = fi;
    window.__h3dUp = up;
    recordScore(sc.total, sc.cost);
    try { window.__h3dScoreText = scoreText(sc, fi, up, prev); } catch (e) { }
  }
  function scoreCopy() {
    var t = window.__h3dScoreText;
    if (!t) { score(); t = window.__h3dScoreText; }
    if (!t) return toast('先评分');
    var done = function () { toast('体检已复制'); };
    var fail = function () {
      var ta = document.createElement('textarea'); ta.value = t; ta.style.position = 'fixed'; ta.style.opacity = '0';
      document.body.appendChild(ta); ta.select();
      try { document.execCommand('copy'); done(); } catch (e) { toast('复制失败'); }
      document.body.removeChild(ta);
    };
    if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(t).then(done, fail); else fail();
  }
  // ---------------- 预算反解 ----------------
  function budget(n) {
    if (!lastRoute || !lastRoute.ok) { toast('先算一次路线'); return; }
    var seq = lastRoute.seq || [], acc = 0, k = 0;
    seq.forEach(function (b) { if (acc + b.sulfur <= n) { acc += b.sulfur; k++; } });
    var cap = document.getElementById('budCap');
    if (!cap) { renderRouteCard(); cap = document.getElementById('budCap'); }
    if (!cap) return;
    var txt;
    if (k >= seq.length) {
      txt = '预算 ' + n + ' 硫：够，能一路炸进柜（花 ' + acc.toLocaleString() + ' 硫，剩 ' + (n - acc).toLocaleString() + '）';
    } else {
      var need = 0; seq.slice(k).forEach(function (b) { need += b.sulfur; });
      txt = '预算 ' + n + ' 硫：只够炸开前 ' + k + '/' + seq.length + ' 处，差 ' + need.toLocaleString() + ' 硫到柜';
    }
    cap.textContent = txt;
    cap.classList.add('on');
    window.__h3dBudget = { n: n, canBreach: k, seq: seq.length, spent: acc };
  }

  // ---------------- 拆家对照表 ----------------
  function damageTable() {
    var gs = GRADES, wk = ['c4', 'rocket', 'satchel', 'incen', 'he', 'pick'];
    var rows = [];
    gs.forEach(function (g, gi) {
      var r = { name: g.name, hp: g.hp, cells: [] };
      wk.forEach(function (k) {
        var dmg = EXPL[k].dmg[gi], shots = dmg > 0 ? Math.ceil(g.hp / dmg) : 99;
        r.cells.push({ k: k, shots: shots, sulfur: shots * EXPL[k].sulfur, sec: +(shots * EXPL[k].sec).toFixed(1) });
      });
      rows.push(r);
    });
    var h = '<h3>拆家对照表</h3><div class="sum dim">行=材质，列=弹药；数字是“打穿这块要几发”，括号内为硫磺/耗时</div>';
    h += '<div style="overflow:auto;max-height:52vh"><table style="width:100%;border-collapse:collapse;font-size:10px">';
    h += '<tr><th style="text-align:left;padding:4px">材质</th>';
    wk.forEach(function (k) { h += '<th style="padding:4px;color:#e8c46a">' + EXPL[k].short + '</th>'; });
    h += '</tr>';
    rows.forEach(function (r) {
      h += '<tr><td style="padding:4px;border-top:1px solid rgba(255,255,255,.08)">' + r.name + '<br><span style="color:#8ba0ba">' + r.hp + ' HP</span></td>';
      r.cells.forEach(function (c) {
        h += '<td style="padding:4px;border-top:1px solid rgba(255,255,255,.08);text-align:center">' + c.shots + ' 发<br>' +
          '<span style="color:#8ba0ba;font-size:9px">' + (c.sulfur ? c.sulfur.toLocaleString() + ' 硫 / ' + c.sec + 's' : '近战') + '</span></td>';
      });
      h += '</tr>';
    });
    h += '</table></div><div class="row"><button class="pri" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
  }

  // ---------------- 分享海报 ----------------
  function poster() {
    var W = 1080, H = 1350;
    var rt = new THREE.WebGLRenderTarget(W, H, { minFilter: THREE.LinearFilter, magFilter: THREE.LinearFilter });
    var oldAspect = camera.aspect;
    camera.aspect = W / H; camera.updateProjectionMatrix();
    renderer.setRenderTarget(rt);
    renderer.render(scene, camera);
    var buf = new Uint8Array(W * H * 4);
    renderer.readRenderTargetPixels(rt, 0, 0, W, H, buf);
    renderer.setRenderTarget(null);
    camera.aspect = oldAspect; camera.updateProjectionMatrix();
    renderer.render(scene, camera);
    rt.dispose();
    var c = document.createElement('canvas'); c.width = W; c.height = H;
    var x = c.getContext('2d');
    var img = x.createImageData(W, H);
    for (var y = 0; y < H; y++) {
      var src = (H - 1 - y) * W * 4, dst = y * W * 4;
      img.data.set(buf.subarray(src, src + W * 4), dst);
    }
    x.putImageData(img, 0, 0);
    var g = x.createLinearGradient(0, H * 0.5, 0, H);
    g.addColorStop(0, 'rgba(4,9,16,0)'); g.addColorStop(1, 'rgba(4,9,16,.94)');
    x.fillStyle = g; x.fillRect(0, H * 0.45, W, H * 0.55);
    var cost = totalCost(), tc = tcPiece(), rt2 = computeRoute();
    // 1.42.0（#3776）：海报分中英两套模板
    var enP = LANG === 'en';
    x.fillStyle = '#f3cb84'; x.font = 'bold 44px -apple-system,"PingFang SC",sans-serif';
    x.fillText(enP ? 'IK Base Simulator' : 'IK 建家模拟器 · 3D', 64, H - 250);
    x.fillStyle = '#dbe6f5'; x.font = (enP ? '27px' : '30px') + ' -apple-system,"PingFang SC",sans-serif';
    x.fillText(enP
      ? state.pieces.length + ' blocks · Wood ' + fmtN(cost.wood) + ' / Stone ' + fmtN(cost.stone) + ' / Metal ' + fmtN(cost.metal) + ' / HQM ' + fmtN(cost.hqm)
      : state.pieces.length + ' 块 · 木 ' + fmtN(cost.wood) + ' / 石 ' + fmtN(cost.stone) + ' / 金属 ' + fmtN(cost.metal) + ' / 高金 ' + fmtN(cost.hqm),
      64, H - 190);
    if (rt2 && rt2.ok) {
      var sc = scoreBase();
      x.fillStyle = '#ffd08a';
      x.fillText(enP
        ? 'Raid cost ' + rt2.sulfur.toLocaleString('en-US') + ' sulfur · ' + fmtT(rt2.sec) + ' · Payback ' + Math.round(totalLoot() * 100 / (rt2.sulfur || 1)) + '%' + (sc ? ' · Grade ' + sc.grade : '')
        : '抄家进柜 ' + rt2.sulfur.toLocaleString() + ' 硫 · ' + fmtT(rt2.sec) + ' · 回本 ' + Math.round(totalLoot() * 100 / (rt2.sulfur || 1)) + '%' +
          (sc ? ' · 评分 ' + sc.grade : ''),
        64, H - 130);
    } else {
      x.fillText(enP ? 'No raid route yet' : '还没算出抄家路线', 64, H - 130);
    }
    x.fillStyle = '#7f93ab'; x.font = '24px -apple-system,sans-serif';
    x.fillText('IK Toolbox · house3d 1.58.0 · ' + (enP ? new Date().toLocaleDateString('en-US') : new Date().toLocaleDateString('zh-CN')), 64, H - 74);
    var a = document.createElement('a');
    a.download = 'ik-house3d-' + Date.now() + '.png';
    a.href = c.toDataURL('image/png');
    a.click();
    toast('海报已生成，看下载');
  }

  // ---------------- 存档：IndexedDB（localStorage 兜底双写） ----------------
  var idbP = null;
  function idb() {
    if (idbP) return idbP;
    idbP = new Promise(function (res, rej) {
      if (!window.indexedDB) return rej(new Error('no idb'));
      var rq = indexedDB.open('ik_h3d', 1);
      rq.onupgradeneeded = function () { rq.result.createObjectStore('kv'); };
      rq.onsuccess = function () { res(rq.result); };
      rq.onerror = function () { rej(rq.error); };
    });
    return idbP;
  }
  function idbSet(k, v) {
    return idb().then(function (db) {
      return new Promise(function (res, rej) {
        var tx = db.transaction('kv', 'readwrite');
        tx.objectStore('kv').put(v, k);
        tx.oncomplete = res; tx.onerror = function () { rej(tx.error); };
      });
    });
  }
  function idbGet(k) {
    return idb().then(function (db) {
      return new Promise(function (res, rej) {
        var tx = db.transaction('kv', 'readonly');
        var rq = tx.objectStore('kv').get(k);
        rq.onsuccess = function () { res(rq.result); };
        rq.onerror = function () { rej(rq.error); };
      });
    });
  }

  // ---------------- 炮塔电力 ----------------
  function powerCut() {
    turrets().forEach(function (t) { t.power = 0; });
    toast('所有炮塔已断电（射界清空）');
    fireOn();
  }
  function powerFull() {
    turrets().forEach(function (t) { t.power = 100; t.shots = Math.max(1, t.shots || 30); });
    toast('炮塔满电复位');
    fireOn();
  }

  // ---------------- 静态构件合批 ----------------
  // 件数一多，每块墙一个 Mesh 会堆出上百次 draw call。这里把「同几何 + 同材质」的静态件
  // 收进 InstancedMesh，一次画完一批；本体 mesh 只隐藏不删，拾取仍走它，逻辑零改动。
  var BATCH = { on: true, min: 120, sig: '', groups: [], warned: false };
  function batchAllowed() {
    if (!BATCH.on) return false;
    if (typeof THREE.InstancedMesh !== 'function') return false;
    if (walk.on || SIM.on) return false;                       // 漫游/推演时材质与位置都在变，不合
    if ((fadeSet || []).length) return false;                  // 正在剖切淡出
    return true;
  }
  function batchSig() {
    if (!batchAllowed()) return 'off';
    var n = state.pieces.length, s = n + '#1:';
    for (var i = 0; i < n; i++) {
      var m = state.pieces[i].mesh;
      s += (m && m.geometry && m.material) ? (m.geometry.id + '.' + m.material.id + ',') : 'x,';
    }
    return s;
  }
  function clearBatch() {
    for (var i = 0; i < BATCH.groups.length; i++) {
      var g = BATCH.groups[i];
      scene.remove(g.mesh);
      try { g.mesh.dispose(); } catch (e) { }
      for (var k = 0; k < g.list.length; k++) { if (g.list[k].mesh) g.list[k].mesh.visible = true; }
    }
    BATCH.groups = [];
  }
  function rebuildBatch() {
    clearBatch();
    if (!batchAllowed() || state.pieces.length < BATCH.min) return;
    var map = {}, order = [];
    state.pieces.forEach(function (p) {
      var m = p.mesh;
      if (!m || !m.geometry || !m.material) return;
      var key = m.geometry.id + '|' + m.material.id;
      var b = map[key];
      if (!b) { b = map[key] = { geo: m.geometry, mat: m.material, list: [] }; order.push(b); }
      b.list.push(p);
    });
    var m4 = new THREE.Matrix4(), q = new THREE.Quaternion(), sc = new THREE.Vector3(1, 1, 1), e = new THREE.Euler();
    var made = 0;
    order.forEach(function (b) {
      if (b.list.length < 6) return;                 // 零散几件不值得，继续走原 mesh（描边也在）
      var im;
      try { im = new THREE.InstancedMesh(b.geo, b.mat, b.list.length); } catch (err) { return; }
      im.castShadow = true;
      im.receiveShadow = true;
      im.frustumCulled = false;                      // 合批后整体推翻包围盒判定，交给 GPU
      b.list.forEach(function (p, i2) {
        e.set(0, p.mesh.rotation.y, 0);
        q.setFromEuler(e);
        m4.compose(p.mesh.position, q, sc);
        im.setMatrixAt(i2, m4);
        p.mesh.visible = false;
      });
      im.instanceMatrix.needsUpdate = true;
      scene.add(im);
      BATCH.groups.push({ mesh: im, list: b.list });
      made++;
    });
    if (made && !BATCH.warned) {
      BATCH.warned = true;
      toast('构件较多：已自动合并绘制、精简描边以保帧率');
    }
  }
  function syncBatch() {
    var sig;
    try { sig = batchSig(); } catch (e) { return; }
    if (sig === BATCH.sig) return;
    BATCH.sig = sig;
    try { rebuildBatch(); }
    catch (e) {
      BATCH.on = false; BATCH.sig = '';
      try { clearBatch(); } catch (e2) { }
    }
  }
  window.__h3dBatch = function (v) {
    BATCH.on = (v !== false);
    BATCH.sig = ''; BATCH.warned = false;
    syncBatch(); markDirty();
    return { on: BATCH.on, groups: BATCH.groups.length, pieces: state.pieces.length };
  };

  var lastT = performance.now();
  var fpsAcc = 0, fpsFrames = 0, fpsWarm = 3.5;
  // 按需渲染：没人动、没有推演/碎块/震屏/淡入淡出时不必每帧重画，手机省电省热
  var dirty = true, lastDraw = 0;
  function markDirty() { dirty = true; }
  function fadeBusy() { return false; }

  // ————— 1.37.0（#3733–#3740）：谁在用它就按谁来排（设备适配） —————
  // #3733 诊断导出带存档哈希 / #3734 低端机自动极速 / #3735 平板两侧留视野
  // #3736 横屏 HUD 重排（走 CSS）/ #3737 折叠屏重排不丢状态（见 sheetRedraw）
  // #3738 触控笔压感连放 / #3739 鼠标右键拆 / #3740 手柄摇杆
  var ADAPT = {
    mem: (navigator.deviceMemory || 0), cores: (navigator.hardwareConcurrency || 0),
    pen: false, lowAuto: false, padOk: false, padId: '', errs: []
  };
  var penP = null;

  // FNV-1a 32 位：同一个存档永远同一个哈希，用来判断「和上次导出的那份是不是同一个房子」
  function hash32(str) {
    var h = 0x811c9dc5;
    for (var i = 0; i < str.length; i++) {
      h ^= str.charCodeAt(i);
      h = (h + (h << 1) + (h << 4) + (h << 7) + (h << 8) + (h << 24)) >>> 0;
    }
    return ('0000000' + h.toString(16)).slice(-8);
  }
  function saveHash() { return hash32(snapshot()); }

  function adaptLoad() {
    try {
      var d = JSON.parse(localStorage.getItem('ik_h3d_dev') || '{}');
      if (d.pen) ADAPT.pen = true;
      if (d.autoDone) ADAPT.autoDone = true;
      if (d.perf) ADAPT.autoDone = true;
    } catch (e) {}
  }
  function adaptSave() {
    try { localStorage.setItem('ik_h3d_dev', JSON.stringify({ pen: ADAPT.pen, autoDone: ADAPT.autoDone })); } catch (e) {}
  }

  // #3734：4G 内存 / 4 核以下的机器，第一次打开就先进极速（省得先卡三秒才降档）；用户手动改过就不再自动
  function adaptAuto() {
    adaptLoad();
    if (ADAPT.autoDone) return;
    var low = (ADAPT.mem > 0 && ADAPT.mem <= 4) || (ADAPT.cores > 0 && ADAPT.cores <= 4);
    if (!low) return;
    ADAPT.lowAuto = true; ADAPT.autoDone = true;
    try { setQuality('low'); } catch (e) {}
    try { setPerf(true); } catch (e) {}
    adaptSave();
    setTimeout(function () {
      toast(LANG === 'en'
        ? 'This device (' + (ADAPT.mem ? ADAPT.mem + 'GB' : ADAPT.cores + ' cores') + ') switched to Turbo; can turn off in settings'
        : '这台机子 ' + (ADAPT.mem ? ADAPT.mem + 'G 内存' : ADAPT.cores + ' 核') + '，已先进极速模式（设置里可关）');
    }, 900);
  }

  // #3739：鼠标右键拆一块
  function mouseDel(e) {
    var pc = null, hit = null;
    if (walk.on) { hit = walkAimHit(); pc = hit && hit.piece; }
    else { hit = pick(e.clientX, e.clientY); pc = hit && hit.piece; }
    if (!pc) { toast('右键点在建筑上才能拆'); return; }
    if (lockedAt(pc.l)) { lockWarn(pc.l); return; }
    var nm = KIND_NAME[pc.kind] || pc.kind;
    pushHistory();
    removePiece(pc); recomputeSupport(); refreshCost(); snd('up');
    toast('右键拆了一块（' + nm + '）');
  }
  canvas.addEventListener('contextmenu', function (e) { e.preventDefault(); });

  // #3738：触控笔重按 = 顺手再放一块（沿镜头朝向的后一格）
  function penAfterTap(e) {
    if (!ADAPT.pen || !penP) return;
    var pr = penP.p; penP = null;
    if (pr < 0.55) return;
    if (walk.on || SIM.on || SCAN.on || mode !== 'build' || tool !== 'place') return;
    var hit = pick(e.clientX, e.clientY); if (!hit) return;
    var st = faceStep(), p0 = resolvePlace(curPart, hit);
    if (!p0 || isDeploy(p0.kind)) return;
    var q = Object.assign({}, p0, { x: p0.x + st.dx, z: p0.z + st.dz });
    if (state.index[keyOf(q)] || canPlace(q)) { toast('笔压重按：后面那格放不下'); return; }
    pushHistory();
    if (addPiece(q, true)) { recomputeSupport(); refreshCost(); snd('place'); toast('笔压重按，顺带再放一块'); }
  }

  // #3740：手柄——左摇杆挪镜头、右摇杆转视角、A 放、B 拆
  var PAD = { on: false, b0: false, b1: false };
  function padPoll() {
    if (!navigator.getGamepads) return;
    var gs, g = null, i;
    try { gs = navigator.getGamepads(); } catch (e) { return; }
    if (!gs) return;
    for (i = 0; i < gs.length; i++) if (gs[i] && gs[i].connected) { g = gs[i]; break; }
    if (!g) { if (PAD.on) { PAD.on = false; ADAPT.padOk = false; toast('手柄断开了'); } return; }
    if (!PAD.on) { PAD.on = true; ADAPT.padOk = true; ADAPT.padId = g.id || '手柄'; toast('手柄已连接：' + String(g.id || '').slice(0, 20)); }
    if (walk.on || SIM.on) return;
    var ax = g.axes || [], b = g.buttons || [];
    var lx = ax[0] || 0, ly = ax[1] || 0, rx = ax[2] || 0, ry = ax[3] || 0;
    var moved = false;
    if (Math.abs(lx) > 0.18 || Math.abs(ly) > 0.18) {
      var sp = Math.max(0.6, cam.dist * 0.016);
      var fx = -Math.sin(cam.yaw), fz = -Math.cos(cam.yaw), sx = Math.cos(cam.yaw), sz = -Math.sin(cam.yaw);
      cam.tx += (fx * -ly + sx * lx) * sp;
      cam.tz += (fz * -ly + sz * lx) * sp;
      moved = true;
    }
    if (Math.abs(rx) > 0.16) { cam.yaw -= rx * 0.045; moved = true; }
    if (Math.abs(ry) > 0.16) { cam.pitch = Math.max(0.18, Math.min(1.42, cam.pitch + ry * 0.035)); moved = true; }
    if (moved) updateCamera();
    var b0 = !!(b[0] && b[0].pressed), b1 = !!(b[1] && b[1].pressed);
    if (b0 && !PAD.b0) onTap(innerWidth / 2, innerHeight * 0.46);
    if (b1 && !PAD.b1) {
      var h = pick(innerWidth / 2, innerHeight * 0.46);
      if (h && h.piece) { pushHistory(); removePiece(h.piece); recomputeSupport(); refreshCost(); snd('up'); toast('手柄 B：拆了一块'); }
      else toast('准星里没有建筑');
    }
    PAD.b0 = b0; PAD.b1 = b1;
  }

  // #3733：诊断导出——版本/设备/存档哈希/最近报错，粘给谁都能一眼看明白
  function diagnoseText() {
    var d = {
      app: 'house3d', ver: VER, at: new Date().toISOString(),
      saveHash: saveHash(), pieces: state.pieces.length, levels: (state.pieces.reduce(function (m, q) { return Math.max(m, q.l); }, 0) + 1),
      quality: (typeof quality === 'string' ? quality : autoQ), perfLow: !!perfLow,
      mem: ADAPT.mem, cores: ADAPT.cores, dpr: window.devicePixelRatio || 1,
      w: innerWidth, h: innerHeight,
      pad: PAD.on ? ADAPT.padId : '', pen: !!ADAPT.pen,
      cam: { dist: Math.round(cam.dist * 10) / 10, yaw: Math.round(cam.yaw * 100) / 100, pitch: Math.round(cam.pitch * 100) / 100 },
      fix: FIX.on ? { miss: FIX.miss.length, done: FIX.done.length } : null,
      scan: SCAN.on ? SCAN.list.length : 0,
      errors: ADAPT.errs.slice(-5)
    };
    return JSON.stringify(d, null, 1);
  }
  function diagCopy() {
    var t = diagnoseText();
    try { localStorage.setItem('ik_h3d_diag', t); } catch (e) {}
    var ok = false;
    try { if (navigator.clipboard && navigator.clipboard.writeText) { navigator.clipboard.writeText(t); ok = true; } } catch (e) {}
    if (!ok) {
      var ta = document.createElement('textarea');
      ta.value = t; ta.style.position = 'fixed'; ta.style.opacity = '0';
      document.body.appendChild(ta); ta.select();
      try { ok = document.execCommand('copy'); } catch (e) {}
      document.body.removeChild(ta);
    }
    toast(ok ? '诊断已复制（' + t.length + ' 字符）· 存档哈希 ' + saveHash() : '诊断已存到本机 ik_h3d_diag');
  }

  function penToggle() {
    ADAPT.pen = !ADAPT.pen; adaptSave(); adaptSheet();
    toast(ADAPT.pen ? '笔压连放：开（笔重按一下放两块）' : '笔压连放：关');
  }
  function perfToggle() { setPerf(!perfLow); adaptSheet(); }

  // #3741：帧率上限（高刷屏省电）+ 屏幕刷新率读数
  var FR = { cap: 60, last: 0, hz: 0, gaps: [], prev: 0 };
  (function frLoad() {
    try { var c = parseInt(localStorage.getItem('ik_h3d_fr') || '60', 10); if (c === 0 || c === 60 || c === 90 || c === 120) FR.cap = c; } catch (e) {}
  })();
  function frSet(c) {
    FR.cap = c;
    try { localStorage.setItem('ik_h3d_fr', String(c)); } catch (e) {}
    adaptSheet();
    toast(c ? ('帧率上限 ' + c + 'Hz' + (FR.hz && FR.hz > c + 10 ? '（屏幕是 ' + FR.hz + 'Hz，省点电）' : '')) : '帧率跟随屏幕');
  }
  function rafHz(t) {
    if (FR.prev) { FR.gaps.push(t - FR.prev); if (FR.gaps.length > 60) FR.gaps.shift(); }
    FR.prev = t;
    if (FR.gaps.length >= 10) {
      var a = FR.gaps.slice().sort(function (x, y) { return x - y; });
      var m = a[Math.floor(a.length / 2)];
      if (m > 3) FR.hz = Math.round(1000 / m);
    }
  }

  // #3746：平板 UI 档（紧凑 / 标准 / 放大），双指在屏幕顶部捏合也能切
  var UIK = { k: 'n' };
  function uiApply() {
    var b = document.body;
    b.classList.remove('ui-s', 'ui-l');
    if (UIK.k === 's') b.classList.add('ui-s');
    if (UIK.k === 'l') b.classList.add('ui-l');
  }
  function uiSet(k) {
    UIK.k = (k === 's' || k === 'l') ? k : 'n';
    try { localStorage.setItem('ik_h3d_ui', UIK.k); } catch (e) {}
    uiApply(); applySize(); adaptSheet();
    toast(UIK.k === 'l' ? '界面放大' : (UIK.k === 's' ? '界面紧凑' : '界面标准'));
  }
  (function uiLoad() {
    try { var k = localStorage.getItem('ik_h3d_ui'); if (k === 's' || k === 'l') UIK.k = k; } catch (e) {}
    uiApply();
  })();
  var uiPinch = null;
  document.addEventListener('touchstart', function (e) {
    if (innerWidth < 700 || e.touches.length !== 2) return;
    if (e.touches[0].clientY > 90 || e.touches[1].clientY > 90) return;
    uiPinch = { d: Math.hypot(e.touches[0].clientX - e.touches[1].clientX, e.touches[0].clientY - e.touches[1].clientY), done: false };
  }, { passive: true });
  document.addEventListener('touchmove', function (e) {
    if (!uiPinch || e.touches.length !== 2 || uiPinch.done) return;
    var d = Math.hypot(e.touches[0].clientX - e.touches[1].clientX, e.touches[0].clientY - e.touches[1].clientY);
    var r = d / Math.max(1, uiPinch.d);
    if (r > 1.4) { uiPinch.done = true; uiSet('l'); }
    else if (r < 0.7) { uiPinch.done = true; uiSet('s'); }
  }, { passive: true });
  document.addEventListener('touchend', function () { uiPinch = null; }, { passive: true });

  function devRow() {
    var qn = { low: '低', mid: '中', high: '高' };
    var pr = renderer.getPixelRatio ? renderer.getPixelRatio() : 1;
    return '<div class="row" style="display:block;font-size:11px;line-height:1.9;color:#b9c8dd">' +
      '内存 ' + (ADAPT.mem ? ADAPT.mem + 'G' : '未知') + ' · ' + (ADAPT.cores || '?') + ' 核 · ' +
      '屏 ' + innerWidth + '×' + innerHeight + ' · ' + Math.round((window.devicePixelRatio || 1) * 100) / 100 + 'x<br>' +
      '屏刷新 ' + (FR.hz ? FR.hz + 'Hz' : '—') + ' · 帧率上限 ' + (FR.cap ? FR.cap : '跟随') + ' · 渲染 ' + pr.toFixed(2) + 'x（上限 2）<br>' +
      '界面 ' + (UIK.k === 'l' ? '放大' : (UIK.k === 's' ? '紧凑' : '标准')) + ' · 实际 fps ' + (window.__h3dFps || '—') + '<br>' +
      '画质 ' + (qn[quality] || quality) + ' · 极速 ' + (perfLow ? '开' : '关') +
      ' · 笔压 ' + (ADAPT.pen ? '开' : '关') +
      ' · 手柄 ' + (PAD.on ? '已连' : '未接') +
      (ADAPT.lowAuto ? '<br><span style="color:#f3cb84">这台机身是低配，已自动进过极速</span>' : '') +
      '</div>';
  }
  function adaptSheet() {
    var h = '<h3>设备适配</h3>' +
      '<p>同一个房子，手机、平板、折叠屏、横屏、手柄、鼠标、笔都是同一套存档。这里看它认成了什么，也能改。</p>' +
      devRow() +
      '<div class="row"><button onclick="window.__h3d.perfToggle()">' + (perfLow ? '退出极速模式' : '进极速模式') + '</button>' +
      '<button onclick="window.__h3d.penToggle()">笔压连放：' + (ADAPT.pen ? '开' : '关') + '</button></div>' +
      '<div style="font-size:10px;color:#8fa0b8;margin:6px 0 4px">帧率上限（高刷屏省电）</div>' +
      '<div class="row">' + [0, 60, 90, 120].map(function (c) {
        return '<button class="' + (FR.cap === c ? '' : 'sb') + '" onclick="window.__h3d.frSet(' + c + ')">' + (c ? c + 'Hz' : '跟随') + '</button>';
      }).join('') + '</div>' +
      '<div style="font-size:10px;color:#8fa0b8;margin:6px 0 4px">界面大小（平板可在屏幕顶部双指捏合）</div>' +
      '<div class="row">' + [['s', '紧凑'], ['n', '标准'], ['l', '放大']].map(function (p) {
        return '<button class="' + (UIK.k === p[0] ? '' : 'sb') + '" onclick="window.__h3d.uiSet(\'' + p[0] + '\')">' + p[1] + '</button>';
      }).join('') + '</div>' +
      '<div style="font-size:10px;color:#8fa0b8;margin:6px 0 4px">老设备省电（1.39.0）</div>' +
      '<div class="row"><button onclick="window.__h3d.fxToggle()">爆炸碎屑：' + (LITE.fx ? '全量' : '省电') + '</button>' +
      '<button class="sb" onclick="window.__h3d.liteAsk()">' + (LITE.on ? '已开轻量模式' : '轻量模式') + '</button></div>' +
      '<div class="row"><button onclick="window.__h3d.adaptReflow()">按当前屏幕重排</button>' +
      '<button class="sb" onclick="window.__h3d.diagCopy()">复制诊断</button></div>' +
      '<div style="font-size:10.5px;color:#8fa0b8;line-height:1.8;margin:8px 0 0">' +
      '· 鼠标：左键放、右键拆<br>· 手柄：左摇杆挪、右摇杆转、A 放、B 拆<br>' +
      '· 笔：重按（压力 &gt; 0.55）会顺着朝向再放一块<br>· 存档哈希 ' + saveHash() + '</div>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
  }
  function fxToggle() {
    LITE.fx = !LITE.fx;
    try { localStorage.setItem('ik_h3d_fx', LITE.fx ? '1' : '0'); } catch (err) {}
    adaptSheet();
    toast(LITE.fx ? '爆炸碎屑恢复全量' : '已关碎屑：只震屏，帧率优先');
  }
  function liteAsk() { liteSheet(); }
  function liteSheet() {
    var h = '<h3>轻量模式</h3>' +
      '<p>' + (LITE.on ? '这台机已经自动进了轻量模式。' : '这台机画面正常，没有降级。') + '</p>' +
      '<p style="font-size:11px;color:#9fb0c8;line-height:1.8">' +
      '判定：' + (LITE.why.length ? LITE.why.join('、') : '没发现需要降级的项') +
      (LITE.mem ? '<br>设备内存：' + LITE.mem + ' GB' : '') +
      '<br>轻量模式会关毛玻璃、关阴影、关角标动画，阴影与毛玻璃在老内核上最容易把帧率拖死。' +
      '<br>碎屑：' + (LITE.fx ? '全量（9–13 块）' : '省电（3 块）') + '</p>' +
      '<div class="row"><button class="gray" onclick="window.__h3d.closeSheet()">关闭</button></div>';
    openSheet(h);
  }
  function adaptReflow() {
    applySize(); if (!walk.on) focusBase();
    sheetRedraw();
    toast('已按 ' + innerWidth + '×' + innerHeight + ' 重排并重新取景');
  }

  try {
    window.addEventListener('error', function (ev) {
      ADAPT.errs.push({ t: Date.now(), m: String(ev.message || '').slice(0, 160), at: (ev.filename || '').split('/').pop() + ':' + ev.lineno });
      if (ADAPT.errs.length > 20) ADAPT.errs.shift();
    });
    window.addEventListener('unhandledrejection', function (ev) {
      ADAPT.errs.push({ t: Date.now(), m: 'promise: ' + String((ev.reason && ev.reason.message) || ev.reason || '').slice(0, 160) });
      if (ADAPT.errs.length > 20) ADAPT.errs.shift();
    });
  } catch (e) {}
  // 1.45.0（#3803）：悬空提示 chip 挂在左上造价卡下方
  (function () {
    if (document.getElementById('unsChip')) return;
    var c = document.createElement('div');
    c.id = 'unsChip';
    c.style.cssText = 'position:fixed;left:50%;transform:translateX(-50%);bottom:150px;z-index:8;display:none;' +
      'padding:5px 11px;border-radius:11px;background:rgba(214,92,72,.9);color:#fff;font-size:11px;font-weight:600;' +
      'letter-spacing:.2px;box-shadow:0 6px 16px rgba(0,0,0,.34)';
    c.onclick = function () { unsSheet(); };
    document.body.appendChild(c);
  })();
  setTimeout(adaptAuto, 700);

  var padTick = 0;
  (function loop(now) {
    requestAnimationFrame(loop);
    rafHz(typeof now === 'number' ? now : performance.now());
    if ((padTick++ % 4) === 0) padPoll();
    var t = (typeof now === 'number') ? now : performance.now();
    var raw = (t - lastT) / 1000;
    var dt = Math.min(0.05, raw);
    lastT = t;
    var animating = SIM.on || walk.on || FX.length > 0 || shakeT > 0 || FALL.list.length > 0 || fadeBusy() || (routeGroup && arrowTex);
    if (!dirty && !animating && (t - lastDraw) < 700) return;
    if (RISE.list.length) stepRise(dt);
    if (FALL.list.length) stepFall(dt);
    if (DEB.length) stepDebris(dt);
    stepUpAnim(dt);
    if (walk.on) walkStep(dt);
    updateHeldTool(walk.on, dt);
    updateFade(dt);
    updateFX(dt);
    if (shakeOff) { camera.position.sub(shakeOff); shakeOff = null; }
    if (shakeT > 0) {
      shakeT -= dt;
      var sk = shakeAmp * Math.max(0, shakeT / 0.3);
      shakeOff = new THREE.Vector3((Math.random() - .5) * sk, (Math.random() - .5) * sk * .7, (Math.random() - .5) * sk);
      camera.position.add(shakeOff);
    }
    if (arrowTex && routeGroup) arrowTex.offset.y = (arrowTex.offset.y - dt * 1.15) % 1;
    tickBoom();
    syncBatch();
    // #3741：高刷屏按上限节流渲染（逻辑照跑，只是少画几帧）
    if (FR.cap && (t - FR.last) < (1000 / FR.cap) - 2) { dirty = true; return; }
    FR.last = t;
    renderer.render(scene, camera);
    dirty = false; lastDraw = t;
    // 自适应画质：只看降档，不来回抖（3.5s 预热后开始统计）
    if (fpsWarm > 0) { fpsWarm -= raw; return; }
    fpsAcc += raw; fpsFrames++;
    if (fpsAcc >= 2.4) {
      var fps = fpsFrames / fpsAcc;
      window.__h3dFps = Math.round(fps);
      if (!perfLow && autoQ !== 'low') {
        if (fps < 24 && autoQ === 'mid') { autoQ = 'low'; refreshHud(); }
        else if (fps < 38 && autoQ === 'high') { autoQ = 'mid'; refreshHud(); }
      }
      fpsAcc = 0; fpsFrames = 0;
    }
  })(performance.now());
})();
