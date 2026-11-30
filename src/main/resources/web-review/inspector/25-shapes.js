/* Module 25: drawn shapes and element selections kept on the page: anchoring a drawing, live rendering, pin rectangles for those items, ring hover preview. */
var SHP_MOD = 'shapes';
var SHP_COLOR = '#e61e28', SHP_HALO = 'rgba(255,255,255,.85)';   // ReviewImageAnnotator.MARK_COLOR (230,30,40)
var SHP_TYPES = { FREEHAND: 1, RECT: 1, ELLIPSE: 1, ARROW: 1, RING: 1 };
var SHP_DEFAULT_WIDTH = 3, SHP_MIN_WIDTH = 1, SHP_MAX_WIDTH = 24, SHP_TARGET_WIDTH = 2, SHP_PREVIEW_WIDTH = 2;
var SHP_CROSS_MAX_POINTS = 128, SHP_COVER_WALK = 3000;
var SHP_CLIP_PAD = 8, SHP_RING_GAP = 6, SHP_FIT = 0.9, SHP_TOLERANCE = 8, SHP_COVER_SLACK = 2, SHP_COVER_MIN_SIDE = 4;
var SHP_HEAD_MIN = 10, SHP_HEAD_PER_WIDTH = 4, SHP_HEAD_SPREAD = 0.45, SHP_HALO_EXTRA = 2, SHP_PREVIEW_ALPHA = 0.8;
var SHP_RETRY_MIN_MS = 300, SHP_RETRY_MAX_MS = 10000;
// the per-item counts come from C.limits (setLimits); SHP_CROSS_MAX_POINTS bounds the O(n*m) crossing test
var shpItems = [];      // {id, sig, shapes: [entry], targets: [entry]}
var shpById = new Map();
var shpRing = null;     // entry of the hover ring preview
var shpCanvas = null;
var shpSelected = {};  // saved item ids (as strings) highlighted by the host
var SHP_ACCENT = '#2f81f7', SHP_SEL_EXTRA = 2, SHP_SEL_MARGIN = 4, SHP_SMALL_SIDE = 160, SHP_HIT_MIN_TOL = 6, SHP_ELLIPSE_STEPS = 48, SHP_MAX_IDS = 200;

function shpViewport() { return { x: 0, y: 0, w: W.innerWidth, h: W.innerHeight }; }
function shpEntry(anchor, shape) { return { a: anchor, sh: shape || null, el: null, retryAt: 0, retryDelay: 0 }; }

/** Looks the anchor element of an entry up; a lost one is retried at most with a doubling backoff unless forced. memo shares one lookup between entries with the same anchor. */
function shpResolve(e, force, memo) {
  if (!e.a) return e.el && e.el.isConnected ? e.el : null;
  if (!force && e.el && e.el.isConnected) return e.el;
  var now = Date.now();
  if (!force && now < e.retryAt) return null;
  var key = [e.a.selector, e.a.xpath, e.a.tag, e.a.text].join('\u0000');
  if (memo && memo.has(key)) e.el = memo.get(key);
  else { e.el = C.resolveAnchor(e.a); if (memo) memo.set(key, e.el); }
  e.retryDelay = e.el ? 0 : Math.min(SHP_RETRY_MAX_MS, (e.retryDelay || SHP_RETRY_MIN_MS / 2) * 2);
  e.retryAt = e.el ? 0 : now + e.retryDelay;
  return e.el;
}

// Geometry is read at most once per element and entry in a task: the cache dies with the microtask checkpoint, and with every data change.
var shpCache = null;
function shpCacheMap() {
  if (!shpCache) { shpCache = new Map(); Promise.resolve().then(function () { shpCache = null; }); }
  return shpCache;
}
function shpVisible(el) {
  var c = shpCacheMap();
  if (!c.has(el)) c.set(el, C.visibleRect(el));
  return c.get(el);
}
/** The live anchor element of an entry; draw paths never look an anchor up (reanchorShapes does). */
function shpEl(e) { return e.el && e.el.isConnected ? e.el : null; }

/** Where the anchor of a selection target lets its outline show (viewport px): its box plus padding, cut by clipping ancestors and the viewport; null = hidden. */
function shpClip(el) {
  if (C.gIsRoot(el)) return shpViewport();
  var b = el.getBoundingClientRect(), p = SHP_CLIP_PAD;
  var r = C.gIntersect({ x: b.left - p, y: b.top - p, w: b.width + 2 * p, h: b.height + 2 * p }, shpViewport());
  var chain = C.clipChain(el);
  for (var i = 0; i < chain.length && r.w > 0 && r.h > 0; i++) r = C.gIntersect(r, chain[i]);
  return r.w > 0 && r.h > 0 ? r : null;
}

function shpPoints(sh, el) {
  if (C.gIsRoot(el) || !sh.rel || !sh.rel.length) {
    return (sh.doc || []).map(function (p) { return { x: p.x - W.scrollX, y: p.y - W.scrollY }; });
  }
  var r = el.getBoundingClientRect();
  return sh.rel.map(function (p) { return { x: r.left + p.x * r.width, y: r.top + p.y * r.height }; });
}

/** {el, clip, pts, box} of a shape entry, or null when it cannot be seen. A shape shows over the whole viewport while any part of its anchor is visible (a stroke may extend past the block); box = its bounds cut by clip. */
function shpView(e) {
  var c = shpCacheMap();
  if (!c.has(e)) c.set(e, shpBuildView(e));
  return c.get(e);
}
function shpBuildView(e) {
  var el = shpEl(e), sh = e.sh;
  if (!el || !sh || !(C.gIsRoot(el) || shpVisible(el))) return null;
  var clip = shpViewport(), pts = [], b, hw = (sh.width || SHP_DEFAULT_WIDTH) / 2 + 1;
  if (sh.type === 'RING') {
    if (C.gIsRoot(el)) return null;
    var r = el.getBoundingClientRect(), g = SHP_RING_GAP + hw;
    b = { x: r.left - g, y: r.top - g, w: r.width + 2 * g, h: r.height + 2 * g };
  } else {
    pts = shpPoints(sh, el);
    if (pts.length < 2) return null;
    var bb = C.gBounds(pts);
    b = { x: bb.x - hw, y: bb.y - hw, w: bb.w + 2 * hw, h: bb.h + 2 * hw };
  }
  var box = C.gIntersect(b, clip);
  return box.w > 0 && box.h > 0 ? { el: el, clip: clip, pts: pts, box: box } : null;
}

function shpTargetView(e) {
  var c = shpCacheMap();
  if (!c.has(e)) {
    var el = shpEl(e), vr = el && shpVisible(el), clip = vr && shpClip(el);
    c.set(e, clip ? { el: el, clip: clip, box: vr } : null);
  }
  return c.get(e);
}

function shpPath(ctx, sh, v, width) {
  var p = v.pts;
  ctx.beginPath();
  if (sh.type === 'RING') { C.elementBoxPath(ctx, v.el, v.el.getBoundingClientRect(), SHP_RING_GAP); return; }
  if (sh.type === 'RECT') { ctx.rect(Math.min(p[0].x, p[1].x), Math.min(p[0].y, p[1].y), Math.abs(p[1].x - p[0].x), Math.abs(p[1].y - p[0].y)); return; }
  if (sh.type === 'ELLIPSE') {
    var cx = (p[0].x + p[1].x) / 2, cy = (p[0].y + p[1].y) / 2;
    ctx.ellipse(cx, cy, Math.abs(p[1].x - p[0].x) / 2, Math.abs(p[1].y - p[0].y) / 2, 0, 0, Math.PI * 2);
    return;
  }
  if (sh.type === 'ARROW') {
    var t = p[0], h = p[1], dx = h.x - t.x, dy = h.y - t.y, len = Math.hypot(dx, dy);
    if (len < 1) return;
    var size = Math.min(len, Math.max(SHP_HEAD_MIN, width * SHP_HEAD_PER_WIDTH)), ux = dx / len, uy = dy / len;
    var bx = h.x - ux * size, by = h.y - uy * size, s = size * SHP_HEAD_SPREAD;
    ctx.moveTo(t.x, t.y); ctx.lineTo(bx, by);
    ctx.moveTo(h.x, h.y); ctx.lineTo(bx - uy * s, by + ux * s); ctx.lineTo(bx + uy * s, by - ux * s); ctx.closePath();
    return;
  }
  ctx.moveTo(p[0].x, p[0].y);
  for (var i = 1; i < p.length; i++) ctx.lineTo(p[i].x, p[i].y);
}

// A white halo pass under the red one keeps the stroke readable on dark and red pages.
function shpPass(ctx, width, build, filled) {
  [[SHP_HALO, width + SHP_HALO_EXTRA], [SHP_COLOR, width]].forEach(function (s) {
    build();
    ctx.strokeStyle = s[0]; ctx.fillStyle = s[0]; ctx.lineWidth = s[1];
    ctx.lineJoin = 'round'; ctx.lineCap = 'round';
    ctx.stroke();
    if (filled) ctx.fill();
  });
}

function shpPaintShape(ctx, e, v, extra) {
  var sh = e.sh, width = (sh.width || SHP_DEFAULT_WIDTH) + (extra || 0);
  ctx.save();
  ctx.beginPath(); ctx.rect(v.clip.x, v.clip.y, v.clip.w, v.clip.h); ctx.clip();
  shpPass(ctx, width, function () { shpPath(ctx, sh, v, width); }, sh.type === 'ARROW');
  ctx.restore();
}
function shpPaintTarget(ctx, v) {
  ctx.save();
  ctx.beginPath(); ctx.rect(v.clip.x, v.clip.y, v.clip.w, v.clip.h); ctx.clip();
  shpPass(ctx, SHP_TARGET_WIDTH, function () { ctx.beginPath(); C.elementBoxPath(ctx, v.el, v.el.getBoundingClientRect(), 0); });
  ctx.restore();
}

function shpContext() {
  if (!shpCanvas) shpCanvas = document.createElement('canvas');
  if (shpCanvas.nextSibling !== C.tip) C.shadow.insertBefore(shpCanvas, C.tip);   // marks sit above the overlay canvases drawn before this pass
  var dpr = W.devicePixelRatio || 1, w = Math.round(W.innerWidth * dpr), h = Math.round(W.innerHeight * dpr);
  if (shpCanvas.width !== w || shpCanvas.height !== h) {
    shpCanvas.width = w; shpCanvas.height = h;
    shpCanvas.style.width = W.innerWidth + 'px'; shpCanvas.style.height = W.innerHeight + 'px';
  }
  var ctx = shpCanvas.getContext('2d');
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  ctx.clearRect(0, 0, W.innerWidth, W.innerHeight);
  return ctx;
}
function shpRelease() {
  if (!shpCanvas) return;
  shpCanvas.width = shpCanvas.height = 0;
  shpCanvas.remove();
  shpCanvas = null;
}

C.layer('shapes', function () {
  shpCache = null;
  var jobs = [];
  function shapeJob(e, extra) { var v = shpView(e); if (v) jobs.push(function (ctx) { shpPaintShape(ctx, e, v, extra); }); }
  shpItems.forEach(function (it) {
    var sel = shpSelected[String(it.id)] === true;
    it.shapes.forEach(function (e) { shapeJob(e, sel ? SHP_SEL_EXTRA : 0); });
    if (sel) {
      var bb = shpItemBox(it);
      if (bb) jobs.push(function (ctx) {
        ctx.save(); ctx.strokeStyle = SHP_ACCENT; ctx.lineWidth = 1.5; ctx.setLineDash([5, 4]);
        ctx.strokeRect(bb.x, bb.y, bb.w, bb.h); ctx.restore();
      });
    }
    it.targets.forEach(function (e) { var v = shpTargetView(e); if (v) jobs.push(function (ctx) { shpPaintTarget(ctx, v); }); });
  });
  if (shpRing) {
    var rv = shpView(shpRing);
    if (rv) jobs.push(function (ctx) { ctx.globalAlpha = SHP_PREVIEW_ALPHA; shpPaintShape(ctx, shpRing, rv); ctx.globalAlpha = 1; });
  }
  if (!jobs.length) return shpRelease();
  var ctx = shpContext();
  jobs.forEach(function (j) { j(ctx); });
}, true);

// ---------- items ----------
function shpWidth(w) { w = Number(w); return isFinite(w) ? Math.max(SHP_MIN_WIDTH, Math.min(SHP_MAX_WIDTH, w)) : SHP_DEFAULT_WIDTH; }
function shpShapeEntries(list) {
  return (Array.isArray(list) ? list : []).slice(0, C.limits.maxShapes).filter(function (s) { return s && SHP_TYPES[String(s.type).toUpperCase()]; })
    .map(function (s) { return shpEntry(s.anchor, Object.assign({}, s, { type: String(s.type).toUpperCase() })); });   // the host sends lower case
}

/** list = [{id, shapes, targets}] of the saved items; entries without shapes and targets are ignored. */
C.setShapes = C.safe(function (list) {
  var keep = {}, memo = new Map();
  shpItems.forEach(function (it) { keep[it.sig] = it; });
  shpItems = (Array.isArray(list) ? list : []).map(function (it) {
    var sig = JSON.stringify([it.id, it.shapes, it.targets]);   // number and kind do not matter here: a deleted item must not rebuild the later ones
    if (keep[sig]) return keep[sig];   // unchanged: keeps its resolved elements, nothing is looked up again
    var item = {
      id: it.id, sig: sig, shapes: shpShapeEntries(it.shapes),
      targets: (Array.isArray(it.targets) ? it.targets : []).slice(0, C.limits.maxTargets).map(function (a) { return shpEntry(a, null); })
    };
    item.shapes.concat(item.targets).forEach(function (e) { shpResolve(e, true, memo); });
    return item;
  }).filter(function (it) { return it.shapes.length || it.targets.length; });
  shpById = new Map(shpItems.map(function (it) { return [it.id, it]; }));
  shpCache = null;
  C.schedule('shapes');
}, undefined, SHP_MOD);

/** Resolves the anchors again: all when force (navigation), else only lost ones within their backoff; the only place that looks anchors up. */
C.reanchorShapes = C.safe(function (force) {
  var memo = new Map();
  shpItems.forEach(function (it) { it.shapes.concat(it.targets).forEach(function (e) { shpResolve(e, force === true, memo); }); });
  shpCache = null;
  C.schedule('shapes');
}, undefined, SHP_MOD);

/** Viewport rect {x,y,w,h} where the pin of a DRAWING (first visible shape) or SELECTION (union of visible targets) item goes; null = hide the pin. */
C.itemRect = C.safe(function (id) {
  var it = shpById.get(id);
  if (!it) return null;
  var boxes = [];
  if (it.shapes.length) {
    for (var i = 0; i < it.shapes.length && !boxes.length; i++) { var v = shpView(it.shapes[i]); if (v) boxes.push(v.box); }
  } else {
    it.targets.forEach(function (e) { var t = shpTargetView(e); if (t) boxes.push(t.box); });
  }
  return C.gUnion(boxes);
}, null, SHP_MOD);

// ---------- ring preview ----------
C.ringPreview = C.safe(function (x, y) {
  var el = C.deepElementAt(Number(x), Number(y));
  el = el && C.liftToItem(el);
  if (!el || C.gIsRoot(el) || (shpRing && shpRing.el === el)) { if (!el || C.gIsRoot(el)) C.clearRingPreview(); return; }
  shpRing = shpEntry(null, { type: 'RING', width: SHP_PREVIEW_WIDTH });
  shpRing.el = el;
  shpCache = null;
  C.schedule('shapes');
}, undefined, SHP_MOD);
C.clearRingPreview = C.safe(function () { if (shpRing) { shpRing = null; shpCache = null; C.schedule('shapes'); } }, undefined, SHP_MOD);

// A removed or added element changes what shows: repaint on the next frame instead of waiting for the debounced reanchor.
new MutationObserver(C.safe(function () { if (shpItems.length) { shpCache = null; C.schedule('shapes'); } }, undefined, SHP_MOD)).observe(document, { childList: true, subtree: true });

// ---------- anchoring a new shape ----------
function shpAxisCover(a0, a1, b0, b1) {
  var len = a1 - a0;
  if (len <= 0) return a0 >= b0 && a0 <= b1 ? 1 : 0;
  return Math.max(0, Math.min(a1, b1) - Math.max(a0, b0)) / len;
}
function shpRound(v, d) { var m = Math.pow(10, d); return Math.round(v * m) / m; }
function shpCovers(b) {
  var out = [], s = SHP_COVER_SLACK;
  C.walk(document.documentElement, function (el) {
    if (out.length >= C.limits.maxCovers) return false;
    var r = el.getBoundingClientRect();
    if (r.width < SHP_COVER_MIN_SIDE || r.height < SHP_COVER_MIN_SIDE) return true;
    if (r.left >= b.x - s && r.top >= b.y - s && r.right <= b.x + b.w + s && r.bottom <= b.y + b.h + s && C.visibleRect(el)) {
      var lite = C.liteAnchor(el);
      if (lite) out.push(lite);
      return false;   // outermost only
    }
    return true;
  }, SHP_COVER_WALK);
  return out;
}

/** {type, pts} of a spec {type, points: [{x,y}] viewport px, width} with the invalid points dropped, or null. */
function shpSpec(spec) {
  var type = spec && String(spec.type || '').toUpperCase();
  if (!SHP_TYPES[type] || !Array.isArray(spec.points)) return null;
  return { type: type, pts: spec.points.filter(function (p) { return p && isFinite(Number(p.x)) && isFinite(Number(p.y)); })
    .map(function (p) { return { x: Number(p.x), y: Number(p.y) }; }) };
}

/** spec as for shpSpec -> shape JSON anchored to the smallest element holding the drawing, or null. */
C.anchorShape = C.safe(function (spec) {
  var s = shpSpec(spec);
  if (!s) return null;
  var type = s.type, pts = s.pts, maxPoints = C.limits.maxPoints;
  if (type === 'RING' ? pts.length < 1 : pts.length < 2) return null;
  if (type === 'RECT' || type === 'ELLIPSE' || type === 'ARROW') pts = [pts[0], pts[pts.length - 1]];
  else if (type === 'FREEHAND' && pts.length > maxPoints) {
    var all = pts;
    pts = [];
    for (var k = 0; k < maxPoints; k++) pts.push(all[Math.round(k * (all.length - 1) / (maxPoints - 1))]);
  }
  var b = C.gBounds(pts);
  var at = type === 'ARROW' ? pts[1] : type === 'RING' ? pts[0] : { x: b.x + b.w / 2, y: b.y + b.h / 2 };
  var hit = C.deepElementAt(at.x, at.y), root = document.documentElement, anchor = root;
  if (type === 'RING') {
    anchor = hit && C.liftToItem(hit);
    if (!anchor || C.gIsRoot(anchor)) return null;
  } else {
    var t = SHP_TOLERANCE;
    for (var el = hit, n = 0; el && !C.gIsRoot(el) && n < 200; el = C.gParent(el), n++) {
      var vr = C.visibleRect(el);
      if (vr && shpAxisCover(b.x, b.x + b.w, vr.x - t, vr.x + vr.w + t) * shpAxisCover(b.y, b.y + b.h, vr.y - t, vr.y + vr.h + t) >= SHP_FIT) { anchor = el; break; }
    }
  }
  var rel = [], rect = anchor.getBoundingClientRect(), desc = C.describe(anchor);
  if (!C.gIsRoot(anchor) && type !== 'RING' && rect.width > 0 && rect.height > 0) {
    rel = pts.map(function (p) { return { x: shpRound((p.x - rect.left) / rect.width, 4), y: shpRound((p.y - rect.top) / rect.height, 4) }; });
  }
  // The root anchor keeps only document coordinates: a zero-size box cannot hold fractions, the host rejects fractions beyond maxRel,
  // and it would cut an over-long selector, which would put the stored fractions on another box.
  var lost = rel.length === 0 || rel.some(function (p) { return Math.abs(p.x) > C.limits.maxRel || Math.abs(p.y) > C.limits.maxRel; }) || C.longAnchor(desc);
  if (type === 'RING' && C.longAnchor(desc)) return null;   // a ring has no document fallback
  if (type !== 'RING' && !C.gIsRoot(anchor) && lost) { anchor = root; desc = C.describe(root); rel = []; }
  var doc = type === 'RING' ? [] : pts.map(function (p) { return { x: shpRound(p.x + W.scrollX, 1), y: shpRound(p.y + W.scrollY, 1) }; });
  return {
    type: type, anchor: desc, rel: C.gIsRoot(anchor) ? [] : rel, doc: doc, width: shpWidth(spec.width),
    covers: type === 'RING' || type === 'ARROW' ? [] : shpCovers(b)
  };
}, null, SHP_MOD);

// ---------- saved marks: hit tests, intersection, selection, boxes ----------
// Pure helpers (viewport px).
function shpSegDist(p, a, b) {
  var dx = b.x - a.x, dy = b.y - a.y, l2 = dx * dx + dy * dy;
  var t = l2 ? Math.max(0, Math.min(1, ((p.x - a.x) * dx + (p.y - a.y) * dy) / l2)) : 0;
  return Math.hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy));
}
function shpCross(o, a, b) { return (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x); }
function shpSegsIntersect(a, b, c, d) {
  var d1 = shpCross(c, d, a), d2 = shpCross(c, d, b), d3 = shpCross(a, b, c), d4 = shpCross(a, b, d);
  return ((d1 > 0) !== (d2 > 0)) && ((d3 > 0) !== (d4 > 0)) && d1 !== 0 && d2 !== 0 && d3 !== 0 && d4 !== 0;
}
function shpSegSegDist(a, b, c, d) {
  if (shpSegsIntersect(a, b, c, d)) return 0;
  return Math.min(shpSegDist(a, c, d), shpSegDist(b, c, d), shpSegDist(c, a, b), shpSegDist(d, a, b));
}
function shpInRect(p, r) { return p.x >= r.x && p.x <= r.x + r.w && p.y >= r.y && p.y <= r.y + r.h; }
function shpInEllipse(p, r) {
  var rx = r.w / 2, ry = r.h / 2;
  if (rx <= 0 || ry <= 0) return false;
  var nx = (p.x - r.x - rx) / rx, ny = (p.y - r.y - ry) / ry;
  return nx * nx + ny * ny <= 1;
}

/** {type, width, closed, box, poly}: a shape as a polyline in viewport px; poly of a closed shape is its boundary. */
function shpGeom(type, pts, width, ringRect) {
  var box, poly;
  if (type === 'RING' || type === 'RECT' || type === 'ELLIPSE') {
    if (ringRect) box = ringRect;
    else {
      var a = pts[0], b = pts[pts.length - 1];
      box = { x: Math.min(a.x, b.x), y: Math.min(a.y, b.y), w: Math.abs(b.x - a.x), h: Math.abs(b.y - a.y) };
    }
    if (type === 'ELLIPSE') {
      poly = [];
      for (var i = 0; i <= SHP_ELLIPSE_STEPS; i++) {
        var t = i / SHP_ELLIPSE_STEPS * Math.PI * 2;
        poly.push({ x: box.x + box.w / 2 + Math.cos(t) * box.w / 2, y: box.y + box.h / 2 + Math.sin(t) * box.h / 2 });
      }
    } else {
      poly = [{ x: box.x, y: box.y }, { x: box.x + box.w, y: box.y }, { x: box.x + box.w, y: box.y + box.h }, { x: box.x, y: box.y + box.h }, { x: box.x, y: box.y }];
    }
    return { type: type, width: width, closed: true, box: box, poly: poly };
  }
  if (type === 'ARROW') pts = [pts[0], pts[pts.length - 1]];
  return { type: type, width: width, closed: false, box: C.gBounds(pts), poly: pts };
}
function shpTol(g) { return Math.max(SHP_HIT_MIN_TOL, g.width / 2 + 4); }
function shpInside(g, p) { return g.type === 'ELLIPSE' ? shpInEllipse(p, g.box) : shpInRect(p, g.box); }
function shpPolyDist(poly, p) {
  if (poly.length === 1) return Math.hypot(p.x - poly[0].x, p.y - poly[0].y);
  var d = Infinity;
  for (var i = 1; i < poly.length; i++) d = Math.min(d, shpSegDist(p, poly[i - 1], poly[i]));
  return d;
}
function shpPolyPolyDist(a, b) {
  if (a.length === 1) return shpPolyDist(b, a[0]);
  if (b.length === 1) return shpPolyDist(a, b[0]);
  var d = Infinity;
  for (var i = 1; i < a.length && d > 0; i++) for (var j = 1; j < b.length && d > 0; j++) d = Math.min(d, shpSegSegDist(a[i - 1], a[i], b[j - 1], b[j]));
  return d;
}

/** Visible geometry of a saved shape entry, or null (hidden shapes never answer). */
function shpEntryGeom(e) {
  var v = shpView(e);
  if (!v) return null;
  var type = e.sh.type, w = e.sh.width || SHP_DEFAULT_WIDTH, ring = null;
  if (type === 'RING') {
    var r = v.el.getBoundingClientRect();
    ring = { x: r.left - SHP_RING_GAP, y: r.top - SHP_RING_GAP, w: r.width + 2 * SHP_RING_GAP, h: r.height + 2 * SHP_RING_GAP };
  }
  var g = shpGeom(type, v.pts, w, ring);
  g.clip = v.clip;
  return g;
}
function shpMarkGeoms() {
  var out = [];
  shpItems.forEach(function (it) {
    if (!it.shapes.length) return;
    var gs = it.shapes.map(shpEntryGeom).filter(Boolean);
    if (gs.length) out.push({ id: it.id, geoms: gs });
  });
  return out;
}
/** Visible bounds of a saved drawing item plus the selection margin, or null when none of its shapes shows. */
function shpItemBox(it) {
  var u = C.gUnion(it.shapes.map(function (e) { var v = shpView(e); return v && v.box; }).filter(Boolean)), m = SHP_SEL_MARGIN;
  return u && { x: u.x - m, y: u.y - m, w: u.w + 2 * m, h: u.h + 2 * m };
}

/** Item id of the topmost saved drawing hit at (x, y); the smallest shape wins, the later drawn on a tie. */
C.markHit = C.safe(function (x, y) {
  var p = { x: Number(x), y: Number(y) }, best = null, bestArea = Infinity;
  if (!isFinite(p.x) || !isFinite(p.y)) return null;
  shpMarkGeoms().forEach(function (m) {
    m.geoms.forEach(function (g) {
      if (!shpInRect(p, g.clip)) return;
      var hit = shpPolyDist(g.poly, p) <= shpTol(g) ||
        shpEnclosesPoint(g, p);
      var area = g.box.w * g.box.h;
      if (hit && area <= bestArea) { best = m.id; bestArea = area; }
    });
  });
  return best;
}, null, SHP_MOD);

/** Item id of a drawn mark or a selection outline (its target boxes' edges) at (x, y), or null. */
C.commentItemAt = C.safe(function (x, y) {
  var hit = C.markHit(x, y);
  if (hit !== null && hit !== undefined) return hit;
  var p = { x: Number(x), y: Number(y) }, found = null, t = SHP_HIT_MIN_TOL;
  shpItems.forEach(function (it) {
    it.targets.forEach(function (e) {
      var v = found === null && shpTargetView(e);
      if (!v) return;
      var b = v.box, outer = { x: b.x - t, y: b.y - t, w: b.w + 2 * t, h: b.h + 2 * t }, inner = { x: b.x + t, y: b.y + t, w: b.w - 2 * t, h: b.h - 2 * t };
      if (shpInRect(p, outer) && !(inner.w > 0 && inner.h > 0 && shpInRect(p, inner))) found = it.id;
    });
  });
  return found;
}, null, SHP_MOD);

/** Uniform decimation (first and last kept) of a long freehand polyline; short ones are returned as is. */
function shpCrossPoly(g) {
  var p = g.poly;
  if (g.type !== 'FREEHAND' || p.length <= SHP_CROSS_MAX_POINTS) return p;
  var out = [];
  for (var k = 0; k < SHP_CROSS_MAX_POINTS; k++) out.push(p[Math.round(k * (p.length - 1) / (SHP_CROSS_MAX_POINTS - 1))]);
  return out;
}
function shpShapesCross(a, b) {
  var pad = (a.width + b.width) / 2 + 2;   // cheap reject: nothing closer than pad can cross, and an enclosed first point lies inside its shape's box
  if (a.box.x - pad > b.box.x + b.box.w || b.box.x - pad > a.box.x + a.box.w || a.box.y - pad > b.box.y + b.box.h || b.box.y - pad > a.box.y + a.box.h) return false;
  if (shpPolyPolyDist(shpCrossPoly(a), shpCrossPoly(b)) <= pad) return true;
  return shpEnclosesPoint(a, b.poly[0]) || shpEnclosesPoint(b, a.poly[0]);
}
function shpEnclosesPoint(g, p) {
  return g.closed && g.box.w < SHP_SMALL_SIDE && g.box.h < SHP_SMALL_SIDE && shpInside(g, p);
}
/** spec as for anchorShape (viewport px) -> ids of the saved visible drawings geometrically crossing it. */
C.intersectingMarks = C.safe(function (spec) {
  var s = shpSpec(spec);
  if (!s || !s.pts.length) return [];
  var g = shpGeom(s.type, s.pts, shpWidth(spec.width), null), ids = [];
  shpMarkGeoms().forEach(function (m) {
    if (ids.length < SHP_MAX_IDS && m.geoms.some(function (o) { return shpShapesCross(g, o); })) ids.push(m.id);
  });
  return ids;
}, [], SHP_MOD);

C.setSelectedMarks = C.safe(function (ids) {
  shpSelected = {};
  (Array.isArray(ids) ? ids : []).slice(0, SHP_MAX_IDS).forEach(function (id) { shpSelected[String(id)] = true; });
  C.schedule('shapes');
}, undefined, SHP_MOD);

/** [{id, x, y, w, h}] viewport boxes (4 px margin) of the given saved drawings' visible shapes. */
C.markBoxes = C.safe(function (ids) {
  var want = {}, out = [];
  (Array.isArray(ids) ? ids : []).slice(0, SHP_MAX_IDS).forEach(function (id) { want[String(id)] = true; });
  shpItems.forEach(function (it) {
    if (!want[String(it.id)] || !it.shapes.length) return;
    var b = shpItemBox(it);
    if (b) out.push({ id: it.id, x: b.x, y: b.y, w: b.w, h: b.h });
  });
  return out;
}, [], SHP_MOD);
