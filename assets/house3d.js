/* 建家模拟器 · 3D  ——  three.js 单页引擎
 * 数值口径：Rust 现行建筑 HP 与爆炸伤害（见 GRADES / EXPL）
 */
(function () {
  'use strict';

  var CELL = 3, H = 3;                 // 一格 3 米，一层 3 米
  var GRADES = [
    { id: 'twig',  name: '树枝', hp: 10,   color: 0xc08a4a },
    { id: 'wood',  name: '木',   hp: 250,  color: 0xa06a38 },
    { id: 'stone', name: '石',   hp: 500,  color: 0x9aa1aa },
    { id: 'sheet', name: '金属', hp: 1000, color: 0x7f95ae },
    { id: 'armor', name: '装甲', hp: 1000, color: 0x5b6376 }
  ];
  // 爆炸伤害（对建筑块），硫磺为等效成本
  var EXPL = {
    c4:      { name: 'C4',     short: 'C4', sulfur: 2200, dmg: [550, 550, 250, 250, 125] },
    rocket:  { name: '火箭',   short: '火箭', sulfur: 1400, dmg: [275, 275, 125, 125, 62.5] },
    satchel: { name: '布袋炸药', short: '布袋', sulfur: 480,  dmg: [250, 250, 125, 100, 62.5] },
    incen:   { name: '燃烧火箭', short: '燃烧', sulfur: 1050, dmg: [120, 120, 60, 30, 15] },
    he:      { name: '40mm 高爆', short: 'HE', sulfur: 60,   dmg: [60, 60, 30, 20, 10] },
    pick:    { name: '镐',     short: '镐',   sulfur: 0,    dmg: [10, 6, 3, 1.5, 0.8] }
  };
  // 建造配方（twig 起步，逐级累加）
  var RECIPE = {
    foundation: { wood: 50, stone: 200, metal: 150, hqm: 25 },
    tri:        { wood: 35, stone: 150, metal: 110, hqm: 20 },
    wall:       { wood: 25, stone: 150, metal: 100, hqm: 20 },
    doorway:    { wood: 25, stone: 150, metal: 100, hqm: 20 },
    window:     { wood: 25, stone: 150, metal: 100, hqm: 20 },
    floor:      { wood: 25, stone: 150, metal: 100, hqm: 20 },
    stairs:     { wood: 25, stone: 150, metal: 100, hqm: 20 },
    roof:       { wood: 25, stone: 150, metal: 100, hqm: 20 },
    door:       { wood: 20, stone: 0,   metal: 0,   hqm: 0  }
  };
  var PARTS = [
    { k: 'foundation', n: '地基',   i: '▢' },
    { k: 'tri',        n: '三角',   i: '◺' },
    { k: 'wall',       n: '墙',     i: '▮' },
    { k: 'doorway',    n: '门框',   i: '⌷' },
    { k: 'door',       n: '门',     i: '▯' },
    { k: 'window',     n: '窗',     i: '⊞' },
    { k: 'floor',      n: '楼板',   i: '▤' },
    { k: 'stairs',     n: '楼梯',   i: '◣' },
    { k: 'roof',       n: '屋顶',   i: '△' }
  ];
  var DIRN = ['N', 'E', 'S', 'W'];

  // ---------------- 场景 ----------------
  var canvas = document.getElementById('gl');
  var renderer = new THREE.WebGLRenderer({ canvas: canvas, antialias: true });
  renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
  renderer.shadowMap.enabled = true;
  renderer.shadowMap.type = THREE.PCFSoftShadowMap;
  var scene = new THREE.Scene();
  (function sky() {
    var c = document.createElement('canvas'); c.width = 2; c.height = 256;
    var g = c.getContext('2d').createLinearGradient(0, 0, 0, 256);
    g.addColorStop(0, '#0d1725'); g.addColorStop(0.55, '#0a1220'); g.addColorStop(1, '#060a11');
    var ctx = c.getContext('2d'); ctx.fillStyle = g; ctx.fillRect(0, 0, 2, 256);
    var tex = new THREE.CanvasTexture(c);
    scene.background = tex;
  })();
  scene.fog = new THREE.Fog(0x080d15, 46, 130);

  var camera = new THREE.PerspectiveCamera(50, 1, 0.1, 400);
  var cam = { yaw: 0.72, pitch: 0.72, dist: 26, tx: 0, ty: 1.4, tz: 0 };

  scene.add(new THREE.HemisphereLight(0xd8e6ff, 0x233040, 1.15));
  var sun = new THREE.DirectionalLight(0xfff2dc, 1.05);
  sun.position.set(26, 38, 20);
  var fill = new THREE.DirectionalLight(0x6f8fb8, 0.45);
  fill.position.set(-30, 12, -24);
  scene.add(fill);
  sun.castShadow = true;
  sun.shadow.mapSize.set(1024, 1024);
  sun.shadow.camera.left = -34; sun.shadow.camera.right = 34;
  sun.shadow.camera.top = 34; sun.shadow.camera.bottom = -34;
  sun.shadow.camera.near = 1; sun.shadow.camera.far = 120;
  sun.shadow.bias = -0.0012;
  scene.add(sun);

  // 地面
  var groundMat = new THREE.MeshBasicMaterial({ color: 0x111c2b, transparent: true, opacity: 0.95 });
  var ground = new THREE.Mesh(new THREE.PlaneGeometry(240, 240), groundMat);
  ground.rotation.x = -Math.PI / 2;
  ground.position.y = -0.01;
  ground.receiveShadow = true;
  scene.add(ground);

  var grid = new THREE.GridHelper(120, 40, 0x24405c, 0x152232);
  grid.position.y = 0.005;
  scene.add(grid);

  // ---------------- 几何 ----------------
  function box(w, h, d, x, y, z) {
    var g = new THREE.BoxGeometry(w, h, d);
    g.translate(x || 0, y || 0, z || 0);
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
  function partGeo(kind, sub) {
    if (kind === 'foundation') return box(CELL, 0.3, CELL, 0, 0.15, 0);
    if (kind === 'tri') return triGeo(sub | 0);
    if (kind === 'floor') return box(CELL, 0.15, CELL, 0, 0, 0);
    if (kind === 'wall') return box(CELL, H, 0.16, 0, 0, 0);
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
    if (kind === 'door') return box(1.16, 2.34, 0.1, -0.62, -0.32, 0);
    if (kind === 'stairs') {
      var list = [];
      for (var i = 0; i < 8; i++) {
        var hgt = (i + 1) * (H / 8);
        list.push(box(CELL, hgt, CELL / 8, 0, -H / 2 + hgt / 2, -CELL / 2 + (i + 0.5) * (CELL / 8)));
      }
      return mergeGeos(list);
    }
    if (kind === 'roof') {
      var g = box(CELL, 0.16, CELL * 1.06, 0, 0, 0);
      g.rotateX(-0.62);
      g.translate(0, 0.9, 0);
      return g;
    }
    return box(1, 1, 1);
  }

  var geoCache = {}, matCache = {};
  function geoOf(kind, sub) {
    var key = kind + ':' + (sub || 0);
    if (!geoCache[key]) geoCache[key] = partGeo(kind, sub);
    return geoCache[key];
  }
  function matOf(grade) {
    if (!matCache[grade]) {
      matCache[grade] = new THREE.MeshPhongMaterial({ color: GRADES[grade].color, shininess: 12, flatShading: true, specular: 0x223040 });
      matCache[grade].userData = { base: GRADES[grade].color };
    }
    return matCache[grade];
  }
  var edgeCache = {}, edgeMat = new THREE.LineBasicMaterial({ color: 0x0b121c, transparent: true, opacity: 0.55 });
  function edgeOf(kind, sub) {
    var key = kind + ':' + (sub || 0);
    if (!edgeCache[key]) edgeCache[key] = new THREE.EdgesGeometry(geoOf(kind, sub), 25);
    return edgeCache[key];
  }
  var ghostMat = new THREE.MeshBasicMaterial({ color: 0x4fc08d, transparent: true, opacity: 0.42, depthWrite: false });

  // ---------------- 数据 ----------------
  var state = { pieces: [], index: {}, name: '我的基地', seq: 1 };
  var history = [], future = [];

  function keyOf(p) {
    if (p.kind === 'wall' || p.kind === 'doorway' || p.kind === 'window' || p.kind === 'door')
      return 'w:' + p.x + ',' + p.z + ',' + p.l + ',' + p.d;
    if (p.kind === 'tri') return 'c:' + p.x + ',' + p.z + ',' + p.l + ':tri' + (p.t | 0);
    return 'c:' + p.x + ',' + p.z + ',' + p.l + ':' + p.kind;
  }
  function cellKey(x, z, l, kind) { return 'c:' + x + ',' + z + ',' + l + ':' + kind; }
  function wallKey(x, z, l, d) { return 'w:' + x + ',' + z + ',' + l + ',' + d; }
  function at(key) { return state.index[key]; }

  function posOf(p) {
    var cx = p.x * CELL + CELL / 2, cz = p.z * CELL + CELL / 2, y = p.l * H;
    if (p.kind === 'wall' || p.kind === 'doorway' || p.kind === 'window' || p.kind === 'door') {
      var rot = [0, Math.PI / 2, Math.PI, -Math.PI / 2][p.d];
      var px = [cx, p.x * CELL + CELL, cx, p.x * CELL][p.d];
      var pz = [p.z * CELL, cz, p.z * CELL + CELL, cz][p.d];
      return { x: px, y: y + H / 2, z: pz, rot: rot };
    }
    if (p.kind === 'foundation') return { x: cx, y: y, z: cz, rot: 0 };
    if (p.kind === 'floor') return { x: cx, y: y, z: cz, rot: 0 };
    if (p.kind === 'stairs') return { x: cx, y: y + H / 2, z: cz, rot: 0 };
    if (p.kind === 'roof') return { x: cx, y: y + 0.15, z: cz, rot: p.d * (Math.PI / 2) };
    if (p.kind === 'tri') return { x: cx, y: y, z: cz, rot: 0 };
    return { x: cx, y: y, z: cz, rot: 0 };
  }

  function addPiece(p, silent) {
    p.id = state.seq++;
    p.hp = p.hpMax = GRADES[p.g].hp;
    p.key = keyOf(p);
    if (state.index[p.key]) return null;
    var pos = posOf(p);
    var mesh = new THREE.Mesh(geoOf(p.kind, p.t), matOf(p.g));
    mesh.position.set(pos.x, pos.y, pos.z);
    mesh.rotation.y = pos.rot;
    mesh.userData.piece = p;
    mesh.castShadow = true; mesh.receiveShadow = true;
    var eg = edgeOf(p.kind, p.t);
    if (eg) { var line = new THREE.LineSegments(eg, edgeMat); mesh.add(line); }
    scene.add(mesh);
    p.mesh = mesh;
    state.pieces.push(p);
    state.index[p.key] = p;
    if (!silent) recomputeSupport();
    return p;
  }
  function removePiece(p, silent) {
    var i = state.pieces.indexOf(p);
    if (i >= 0) state.pieces.splice(i, 1);
    delete state.index[p.key];
    if (p.mesh) { scene.remove(p.mesh); p.mesh = null; }
    if (!silent) recomputeSupport();
  }
  function clearAll() {
    state.pieces.slice().forEach(function (p) { removePiece(p, true); });
    state.pieces = []; state.index = {}; state.seq = 1;
    recomputeSupport(); refreshHud();
  }

  // ---------------- 支撑 ----------------
  function recomputeSupport() {
    var i, p;
    for (i = 0; i < state.pieces.length; i++) {
      p = state.pieces[i];
      p.support = (p.kind === 'foundation' || p.kind === 'tri') ? 6 : -99;
    }
    for (var it = 0; it < 40; it++) {
      var changed = false;
      for (i = 0; i < state.pieces.length; i++) {
        p = state.pieces[i];
        if (p.kind === 'foundation' || p.kind === 'tri') continue;
        var best = -99;
        var cellGround = at(cellKey(p.x, p.z, p.l, 'foundation')) || at(cellKey(p.x, p.z, p.l, 'floor')) ||
          at(cellKey(p.x, p.z, p.l, 'stairs'));
        if (cellGround && cellGround !== p) best = Math.max(best, cellGround.support - 1);
        if (p.kind === 'floor' || p.kind === 'stairs' || p.kind === 'roof') {
          var below = at(cellKey(p.x, p.z, p.l - 1, 'foundation')) || at(cellKey(p.x, p.z, p.l - 1, 'floor')) ||
            at(cellKey(p.x, p.z, p.l - 1, 'stairs'));
          if (below) best = Math.max(best, below.support - 1);
          var nb = [[1, 0], [-1, 0], [0, 1], [0, -1]];
          for (var k = 0; k < 4; k++) {
            var nx = p.x + nb[k][0], nz = p.z + nb[k][1];
            var q = at(cellKey(nx, nz, p.l, 'floor')) || at(cellKey(nx, nz, p.l, 'stairs'));
            if (q) best = Math.max(best, q.support - 1);
          }
        }
        if (best > p.support) { p.support = best; changed = true; }
      }
      if (!changed) break;
    }
    for (i = 0; i < state.pieces.length; i++) {
      p = state.pieces[i];
      var mat = p.mesh && p.mesh.material;
      if (!mat) continue;
      var unstable = p.support <= 0;
      mat.color.setHex(unstable ? 0x7a2f2f : GRADES[p.g].color);
    }
    refreshHud();
  }

  // ---------------- 造价 ----------------
  function costOf(p) {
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
  function resolvePlace(kind, hit) {
    var p = hit.point;
    var gx = Math.floor(p.x / CELL), gz = Math.floor(p.z / CELL);
    if (kind === 'foundation' || kind === 'tri') {
      return { x: gx, z: gz, l: 0, g: curGrade, kind: kind, t: kind === 'tri' ? curTri : 0, d: 0 };
    }
    if (kind === 'roof') {
      return { x: gx, z: gz, l: Math.max(0, Math.floor(p.y / H)), g: curGrade, kind: kind, t: 0, d: curDir };
    }
    if (kind === 'floor' || kind === 'stairs') {
      var l = Math.max(1, Math.floor(p.y / H) + 1);
      return { x: gx, z: gz, l: l, g: curGrade, kind: kind, t: 0, d: kind === 'roof' ? curDir : 0 };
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
    return { x: cand.x, z: cand.z, l: lvl, g: curGrade, kind: kind, t: 0, d: cand.d };
  }

  function canPlace(p) {
    if (p.kind === 'door') {
      if (!at(wallKey(p.x, p.z, p.l, p.d))) return '先放门框';
      var frame = at(wallKey(p.x, p.z, p.l, p.d));
      if (frame.kind !== 'doorway') return '这里不是门框';
      return null;
    }
    if (p.kind === 'wall' || p.kind === 'doorway' || p.kind === 'window') {
      var g = at(cellKey(p.x, p.z, p.l, 'foundation')) || at(cellKey(p.x, p.z, p.l, 'floor')) ||
        at(cellKey(p.x, p.z, p.l, 'stairs'));
      if (!g) return p.l > 0 ? '这一层还没有地板' : '先放地基';
      return null;
    }
    if (p.kind === 'floor' || p.kind === 'stairs') {
      var below = at(cellKey(p.x, p.z, p.l - 1, 'foundation')) || at(cellKey(p.x, p.z, p.l - 1, 'floor')) ||
        at(cellKey(p.x, p.z, p.l - 1, 'stairs'));
      if (!below) return '下面没有支撑';
      return null;
    }
    if (p.kind === 'roof') {
      var g2 = at(cellKey(p.x, p.z, p.l, 'foundation')) || at(cellKey(p.x, p.z, p.l, 'floor')) ||
        at(cellKey(p.x, p.z, p.l, 'stairs'));
      if (!g2) return '屋顶要放在楼板或地基上';
      return null;
    }
    return null;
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
  }
  function hideGhost() { if (ghost && ghost.mesh) { scene.remove(ghost.mesh); ghost.mesh = null; ghost.key = ''; } }

  // ---------------- 交互 ----------------
  var curPart = 'foundation', curGrade = 1, curTri = 0, curDir = 0;
  var mode = 'build', tool = 'place', wpn = 'c4';
  var raidStats = { swings: 0, sulfur: 0, broke: 0, by: {} };

  var pointers = {}, dragging = false, moved = 0, lastX = 0, lastY = 0, pinchD = 0, downTime = 0;

  function pointDist(a, b) { return Math.hypot(a.x - b.x, a.y - b.y); }

  canvas.addEventListener('pointerdown', function (e) {
    canvas.setPointerCapture && canvas.setPointerCapture(e.pointerId);
    pointers[e.pointerId] = { x: e.clientX, y: e.clientY };
    var n = Object.keys(pointers).length;
    if (n === 1) { dragging = true; moved = 0; lastX = e.clientX; lastY = e.clientY; downTime = Date.now(); }
    if (n === 2) { var ids = Object.keys(pointers); pinchD = pointDist(pointers[ids[0]], pointers[ids[1]]); }
  });

  canvas.addEventListener('pointermove', function (e) {
    if (!pointers[e.pointerId]) return;
    pointers[e.pointerId] = { x: e.clientX, y: e.clientY };
    var ids = Object.keys(pointers), n = ids.length;
    if (n === 1 && dragging) {
      var dx = e.clientX - lastX, dy = e.clientY - lastY;
      moved += Math.abs(dx) + Math.abs(dy);
      cam.yaw -= dx * 0.006;
      cam.pitch = Math.max(0.18, Math.min(1.42, cam.pitch + dy * 0.005));
      lastX = e.clientX; lastY = e.clientY;
      updateCamera();
    } else if (n === 2) {
      var d = pointDist(pointers[ids[0]], pointers[ids[1]]);
      if (pinchD > 0) {
        cam.dist = Math.max(7, Math.min(70, cam.dist * (pinchD / Math.max(1, d))));
        updateCamera();
      }
      pinchD = d;
    }
    if (mode === 'build' && tool === 'place' && dragging && moved < 10) {
      var hit = pick(e.clientX, e.clientY);
      showGhost(hit ? resolvePlace(curPart, hit) : null);
    }
  });

  canvas.addEventListener('pointerup', function (e) {
    var ids = Object.keys(pointers);
    delete pointers[e.pointerId];
    if (ids.length <= 1) {
      var isTap = dragging && moved < 10 && (Date.now() - downTime) < 500;
      dragging = false; pinchD = 0;
      if (isTap) onTap(e.clientX, e.clientY);
    }
  });
  canvas.addEventListener('pointercancel', function (e) { delete pointers[e.pointerId]; dragging = false; pinchD = 0; });

  function onTap(cx, cy) {
    var hit = pick(cx, cy);
    if (!hit) return;
    if (mode === 'raid') {
      if (hit.piece) doExplode(hit.piece, wpn); else toast('点在建筑上才能打');
      return;
    }
    if (tool === 'upgrade') {
      if (!hit.piece) return toast('点一块建筑升级');
      if (hit.piece.g >= 4) return toast('已经是装甲了');
      hit.piece.g++;
      hit.piece.hpMax = GRADES[hit.piece.g].hp;
      hit.piece.hp = hit.piece.hpMax;
      hit.piece.mesh.material = matOf(hit.piece.g);
      recomputeSupport(); pushHistory(); refreshCost(); toast('升级为 ' + GRADES[hit.piece.g].name);
      return;
    }
    if (tool === 'del') {
      if (!hit.piece) return;
      removePiece(hit.piece); pushHistory(); refreshCost();
      return;
    }
    var p = resolvePlace(curPart, hit);
    var bad = canPlace(p);
    if (bad) return toast(bad);
    var made = addPiece(p);
    if (!made) return toast('这里已经有同类构件了');
    pushHistory(); refreshCost();
  }

  function doExplode(piece, w) {
    var d = EXPL[w].dmg[piece.g];
    var before = piece.hp;
    piece.hp -= d;
    raidStats.swings++;
    raidStats.sulfur += EXPL[w].sulfur;
    raidStats.by[w] = (raidStats.by[w] || 0) + 1;
    // 溅射
    var c = piece.mesh ? piece.mesh.position : null;
    if (c) {
      state.pieces.forEach(function (o) {
        if (o === piece || !o.mesh) return;
        var dist = o.mesh.position.distanceTo(c);
        if (dist < 4.5 && dist > 0.01) {
          var f = dist < 2.4 ? 0.45 : 0.2;
          o.hp -= d * f;
        }
      });
    }
    if (piece.hp <= 0) {
      raidStats.broke++;
      removePiece(piece, true);
      toast('打穿一块（' + EXPL[w].name + ' ×' + raidStats.swings + '）');
    } else {
      toast(GRADES[piece.g].name + ' 剩 ' + Math.max(0, Math.round(piece.hp)) + ' / ' + piece.hpMax +
        '，还差 ' + Math.ceil(piece.hp / d) + ' 发');
    }
    // 清理被打碎的邻居
    state.pieces.slice().forEach(function (o) { if (o.hp <= 0) { raidStats.broke++; removePiece(o, true); } });
    recomputeSupport(); refreshRaid();
  }

  // ---------------- 撤销 ----------------
  function snapshot() {
    return JSON.stringify(state.pieces.map(function (p) {
      return [p.kind, p.x, p.z, p.l, p.g, p.d || 0, p.t || 0, p.hp | 0];
    }));
  }
  function pushHistory() {
    history.push(snapshot());
    if (history.length > 60) history.shift();
    future.length = 0;
  }
  function restore(json) {
    var arr = JSON.parse(json);
    state.pieces.slice().forEach(function (p) { removePiece(p, true); });
    state.pieces = []; state.index = {}; state.seq = 1;
    arr.forEach(function (a) {
      var p = { kind: a[0], x: a[1], z: a[2], l: a[3], g: a[4], d: a[5], t: a[6], hp: a[7] };
      var made = addPiece(p, true);
      if (made && a[7] != null && a[7] > 0) made.hp = a[7];
    });
    recomputeSupport(); refreshCost();
  }
  function undo() {
    if (!history.length) return toast('没有可撤销的操作');
    future.push(snapshot());
    restore(history.pop());
  }
  function redo() {
    if (!future.length) return;
    history.push(snapshot());
    restore(future.pop());
  }

  // ---------------- 存档 ----------------
  function save() {
    var data = { v: 1, name: state.name, at: Date.now(), pieces: JSON.parse(snapshot()) };
    try {
      var a = localStorage.getItem('ik_h3d_a');
      if (a) localStorage.setItem('ik_h3d_b', a);
      localStorage.setItem('ik_h3d_a', JSON.stringify(data));
      toast('已存档（双槽备份）');
    } catch (e) { toast('存档失败：' + e.message); }
  }
  function load() {
    try {
      var raw = localStorage.getItem('ik_h3d_a');
      if (!raw) return toast('还没有存档');
      var data = JSON.parse(raw);
      restore(JSON.stringify(data.pieces || []));
      toast('已读取 ' + new Date(data.at).toLocaleString());
    } catch (e) { toast('读档失败'); }
  }
  function share() {
    var s = snapshot();
    var code = btoa(unescape(encodeURIComponent(s)));
    openSheet('<h3>分享码</h3><textarea readonly>' + code + '</textarea>' +
      '<div class="row"><button class="pri" onclick="window.__h3d.copyShare()">复制</button>' +
      '<button onclick="window.__h3d.closeSheet()">关闭</button></div>');
    window.__h3d._shareCode = code;
  }
  function importCode() {
    var ta = document.querySelector('#sheetBox textarea');
    if (!ta) return;
    try {
      var s = decodeURIComponent(escape(atob(ta.value.trim())));
      restore(s); pushHistory(); toast('导入成功'); closeSheet();
    } catch (e) { toast('码无效'); }
  }

  // ---------------- UI ----------------
  var $ = function (s) { return document.querySelector(s); };
  var toastEl = $('#toast'), toastT = 0;
  function toast(msg) {
    toastEl.textContent = msg; toastEl.classList.add('on');
    clearTimeout(toastT); toastT = setTimeout(function () { toastEl.classList.remove('on'); }, 1900);
  }
  function openSheet(html) { $('#sheetBox').innerHTML = html; $('#sheet').classList.add('on'); }
  function closeSheet() { $('#sheet').classList.remove('on'); }
  $('#sheet').addEventListener('click', function (e) { if (e.target.id === 'sheet') closeSheet(); });

  function buildParts() {
    var box = $('#parts');
    box.innerHTML = '';
    PARTS.forEach(function (p) {
      var b = document.createElement('button');
      b.className = 'part' + (p.k === curPart ? ' on' : '');
      b.innerHTML = '<em>' + p.i + '</em>' + p.n;
      b.onclick = function () {
        curPart = p.k; tool = 'place';
        document.querySelectorAll('.part').forEach(function (x) { x.classList.remove('on'); });
        b.classList.add('on');
        document.querySelectorAll('.tools button').forEach(function (x) { x.classList.remove('on'); });
        if (p.k === 'tri') toast('三角地基：点一下换朝向');
      };
      box.appendChild(b);
    });
  }
  function buildGrades() {
    var box = $('#grades');
    box.innerHTML = '';
    GRADES.forEach(function (g, i) {
      var b = document.createElement('button');
      b.className = 'grade' + (i === curGrade ? ' on' : '');
      b.innerHTML = '<i style="background:#' + g.color.toString(16).padStart(6, '0') + '"></i>' + g.name;
      b.onclick = function () {
        curGrade = i;
        document.querySelectorAll('.grade').forEach(function (x) { x.classList.remove('on'); });
        b.classList.add('on');
      };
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
  function refreshHud() {
    var unstable = state.pieces.filter(function (p) { return p.support <= 0; }).length;
    $('#cBlocks').innerHTML = '块 <b>' + state.pieces.length + '</b>';
    var st = $('#cStab');
    st.className = 'chip' + (unstable ? ' bad' : '');
    st.innerHTML = '稳定 <b>' + (unstable ? unstable + ' 块不稳' : '全部') + '</b>';
  }
  function refreshCost() {
    var t = totalCost();
    $('#kWood').textContent = t.wood.toLocaleString();
    $('#kStone').textContent = t.stone.toLocaleString();
    $('#kMetal').textContent = t.metal.toLocaleString();
    $('#kHqm').textContent = t.hqm.toLocaleString();
  }
  function refreshRaid() {
    refreshHud();
    var parts = [];
    Object.keys(raidStats.by).forEach(function (k) { parts.push(EXPL[k].short + ' ×' + raidStats.by[k]); });
    toast('已打 ' + raidStats.swings + ' 次 · 破 ' + raidStats.broke + ' 块 · 硫磺 ' + raidStats.sulfur.toLocaleString());
  }

  $('#modeSeg').addEventListener('click', function (e) {
    var b = e.target.closest('button'); if (!b) return;
    mode = b.dataset.mode;
    document.querySelectorAll('#modeSeg button').forEach(function (x) { x.classList.toggle('on', x === b); });
    $('#raidbar').classList.toggle('on', mode === 'raid');
    document.querySelectorAll('.part').forEach(function (x) { x.style.display = mode === 'raid' ? 'none' : ''; });
    hideGhost();
    if (mode === 'raid') toast('抄家模式：选炸药，点建筑');
  });

  $('#btnUp').onclick = function () { tool = tool === 'upgrade' ? 'place' : 'upgrade'; this.classList.toggle('on', tool === 'upgrade'); };
  $('#btnDel').onclick = function () { tool = tool === 'del' ? 'place' : 'del'; this.classList.toggle('on', tool === 'del'); };
  $('#btnUndo').onclick = undo;
  $('#btnSave').onclick = save;
  $('#btnLoad').onclick = load;
  $('#btnShare').onclick = share;

  window.addEventListener('resize', onResize);
  function onResize() {
    var w = window.innerWidth, h = window.innerHeight;
    renderer.setSize(w, h, false);
    camera.aspect = w / h; camera.updateProjectionMatrix();
    updateCamera();
  }
  function updateCamera() {
    var x = cam.tx + cam.dist * Math.cos(cam.pitch) * Math.sin(cam.yaw);
    var z = cam.tz + cam.dist * Math.cos(cam.pitch) * Math.cos(cam.yaw);
    var y = cam.ty + cam.dist * Math.sin(cam.pitch);
    camera.position.set(x, Math.max(1.2, y), z);
    camera.lookAt(cam.tx, cam.ty, cam.tz);
  }

  // 三角朝向 & 屋顶朝向需要循环键
  var triTap = 0;
  document.addEventListener('keydown', function (e) {
    if (e.key === 'r' || e.key === 'R') {
      if (curPart === 'tri') { curTri = (curTri + 1) % 4; toast('三角朝向 ' + (curTri + 1)); }
      else { curDir = (curDir + 1) % 4; toast('朝向 ' + DIRN[curDir]); }
    }
    if (e.key === 'Escape') closeSheet();
  });

  // 对外
  window.__h3d = {
    closeSheet: closeSheet,
    importCode: importCode,
    copyShare: function () {
      var ta = document.querySelector('#sheetBox textarea');
      if (!ta) return;
      ta.select();
      try { document.execCommand('copy'); toast('已复制'); } catch (e) {}
    },
    /* ---- 调试 / 自检钩子 ---- */
    addAt: function (kind, x, z, l, g, d, t) {
      return addPiece({ kind: kind, x: x, z: z, l: l, g: g == null ? 1 : g, d: d || 0, t: t || 0 });
    },
    stats: function () {
      return {
        pieces: state.pieces.length,
        unstable: state.pieces.filter(function (p) { return p.support <= 0; }).length,
        cost: totalCost(),
        supports: state.pieces.map(function (p) { return p.kind + '@' + p.x + ',' + p.z + ',' + p.l + '=' + p.support; })
      };
    },
    hitFirst: function (w) {
      var p = state.pieces.filter(function (q) { return q.kind !== 'foundation'; })[0];
      if (p) doExplode(p, w || 'c4');
      return p ? p.kind : null;
    },
    raid: function () { return raidStats; },
    clear: clearAll
  };

  // ---------------- 启动 ----------------
  buildParts(); buildGrades(); buildRaidbar();
  onResize(); updateCamera(); refreshCost(); refreshHud();
  // 默认演示小屋：2x2 地基 + 四面墙 + 门 + 二层 + 屋顶
  (function demo() {
    var i, j;
    for (i = 0; i < 2; i++) for (j = 0; j < 2; j++) addPiece({ kind: 'foundation', x: i, z: j, l: 0, g: 2, d: 0, t: 0 }, true);
    addPiece({ kind: 'wall', x: 0, z: 0, l: 0, g: 2, d: 0 }, true);
    addPiece({ kind: 'wall', x: 1, z: 0, l: 0, g: 2, d: 0 }, true);
    addPiece({ kind: 'doorway', x: 0, z: 0, l: 0, g: 2, d: 2 }, true);
    addPiece({ kind: 'door', x: 0, z: 0, l: 0, g: 0, d: 2 }, true);
    addPiece({ kind: 'window', x: 0, z: 0, l: 0, g: 2, d: 1 }, true);
    addPiece({ kind: 'wall', x: 1, z: 0, l: 0, g: 2, d: 1 }, true);
    addPiece({ kind: 'wall', x: 0, z: 0, l: 0, g: 2, d: 3 }, true);
    addPiece({ kind: 'wall', x: 1, z: 0, l: 0, g: 2, d: 3 }, true);
    addPiece({ kind: 'wall', x: 1, z: 1, l: 0, g: 2, d: 2 }, true);
    addPiece({ kind: 'wall', x: 0, z: 1, l: 0, g: 2, d: 0 }, true);
    addPiece({ kind: 'floor', x: 0, z: 0, l: 1, g: 2 }, true);
    addPiece({ kind: 'floor', x: 1, z: 1, l: 1, g: 2 }, true);

    recomputeSupport();
  })();
  refreshCost(); pushHistory();

  (function loop() {
    requestAnimationFrame(loop);
    renderer.render(scene, camera);
  })();
})();
