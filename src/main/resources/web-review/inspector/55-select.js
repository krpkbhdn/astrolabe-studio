/* Module 55: marquee and click multi-selection of page elements, outlines, and the `selection` message to the host. */
var SL_MOD = 'select';
var SL_MAX = 200, SL_FULL = 20, SL_BADGES = 50, SL_LEVEL_CAP = 500, SL_PATH_CAP = 5000, SL_TOL = 1;
var SL_REPLACED = { img: 1, svg: 1, input: 1, textarea: 1, select: 1, video: 1, canvas: 1 };
var SL_GENERIC = { div: 1, span: 1 };   // without classes these match every sibling, so they never count as peers
var slSel = [], slCapped = false, slBase = null, slBaseCapped = false, slReq = null, slFrame = 0;

function slUp(el) {
  var p = el.parentNode;
  if (p && p.nodeType === 11 && p.host) return p.host;
  return p && p.nodeType === 1 ? p : null;
}
function slPath(el) {
  var out = [];
  for (var c = el; c && out.length < SL_PATH_CAP; c = slUp(c)) out.unshift(c);
  return out;
}
// 50-similar's grouping, except that a classless div/span is no peer.
function slSig(el) {
  var s = C.similarSignature(el);
  return SL_GENERIC[el.localName] && s === el.localName + '.' ? '' : s;
}
/** Lowest common ancestor of the selection (a selected element's parent when it is itself the ancestor), or null. */
function slContainer(list) {
  if (!list.length) return null;
  var lca = list[0];
  for (var i = 1; i < list.length && lca; i++) {
    var seen = new Set(), c, n;
    for (c = lca, n = 0; c && n < SL_PATH_CAP; c = slUp(c), n++) seen.add(c);
    for (c = list[i], n = 0; c && !seen.has(c) && n < SL_PATH_CAP; c = slUp(c), n++);
    lca = c && seen.has(c) ? c : null;
  }
  return lca && list.indexOf(lca) >= 0 ? slUp(lca) : lca;
}
function slInter(a, b) {
  return Math.min(a.x + a.w, b.x + b.w) - Math.max(a.x, b.x) > 0 && Math.min(a.y + a.h, b.y + b.h) - Math.max(a.y, b.y) > 0;
}
function slInside(v, R) {
  return v.x >= R.x - SL_TOL && v.y >= R.y - SL_TOL && v.x + v.w <= R.x + R.w + SL_TOL && v.y + v.h <= R.y + R.h + SL_TOL;
}
function slOrder(list) {
  return list.sort(function (a, b) { return a === b ? 0 : (a.compareDocumentPosition(b) & 4) ? -1 : 1; });
}
function slNested(a, b) { return a.contains(b) || b.contains(a); }
function slHasAncestorIn(el, set) {
  for (var p = slUp(el); p; p = slUp(p)) if (set.has(p)) return true;
  return false;
}
/** Drops duplicates and every element that has an ancestor in the list (the ancestor wins). */
function slOutermost(list) {
  var set = new Set(list);
  return list.filter(function (el, i) { return list.indexOf(el) === i && !slHasAncestorIn(el, set); });
}

function slOwnTextHit(el, vr, R) {
  for (var n = el.firstChild; n; n = n.nextSibling) {
    if (n.nodeType !== 3 || !/\S/.test(n.data)) continue;
    var rg = document.createRange();
    rg.selectNodeContents(n);
    var rs = rg.getClientRects();
    for (var i = 0; i < rs.length; i++) {
      var t = { x: rs[i].left, y: rs[i].top, w: rs[i].width, h: rs[i].height };
      if (slInter(t, R) && slInter(t, vr)) return true;
    }
  }
  return false;
}

/** Elements the marquee rect R hits, before level alignment (steps 1-4 of the design). */
function slCollect(R) {
  var full = [], lifted = [], vp = document.documentElement;
  var vpArea = (vp.clientWidth || W.innerWidth) * (vp.clientHeight || W.innerHeight);
  C.walk(document.documentElement, function (el) {
    var cs = getComputedStyle(el);
    if (cs.overflowX !== 'visible' || cs.overflowY !== 'visible') {
      var b = el.getBoundingClientRect();
      if (!slInter({ x: b.left, y: b.top, w: b.width, h: b.height }, R)) return false;
    }
    var vr = C.visibleRect(el);
    if (!vr) return true;
    if (slInside(vr, R) && !(vr.w * vr.h > vpArea / 2 && C.isShell(el))) { full.push(el); return false; }   // a shell never counts as covered, its children do
    if (slInter(vr, R) && (SL_REPLACED[el.localName] || slOwnTextHit(el, vr, R))) {
      var it = C.liftToItem(el);
      if (it) lifted.push(it);
    }
    return el.localName !== 'svg';
  });
  return slOutermost(full.concat(lifted)).filter(function (el) {
    return el !== document.body && el !== document.documentElement && !C.isShell(el);
  });
}

function slLevel(el, depth, sig) {
  var level = [el];
  for (var d = 0; d < depth && level.length; d++) {
    var next = [];
    level.forEach(function (e) { for (var i = 0; i < e.children.length && next.length < SL_LEVEL_CAP; i++) next.push(e.children[i]); });
    level = next;
  }
  return level.filter(function (e) { return slSig(e) === sig; });
}

/** Level alignment (step 5): one decision per element against the original list, so the result is deterministic. */
function slAlign(list) {
  if (list.length < 2) return list;
  var paths = list.map(slPath), n = 0;
  while (paths.every(function (p) { return p[n] && p[n] === paths[0][n]; })) n++;
  if (n === 0) return list;
  var info = list.map(function (el, i) { var k = paths[i][n] || el; return { el: el, k: k, direct: k === el, depth: paths[i].length - n - 1 }; });
  var directs = info.filter(function (i) { return i.direct; }), deeper = info.filter(function (i) { return !i.direct; });
  var out = [];
  deeper.forEach(function (t) {
    var ks = slSig(t.k), peers = ks ? directs.filter(function (s) { return slSig(s.el) === ks; }) : [];
    var repeats = peers.some(function (s) { return slLevel(s.el, t.depth, slSig(t.el)).length >= 2; }) && !!slSig(t.el);
    out.push(peers.length && !repeats ? t.k : t.el);
  });
  directs.forEach(function (s) {
    var ss = slSig(s.el), expanded = null;
    if (ss) deeper.some(function (t) {
      if (slSig(t.k) !== ss || !slSig(t.el)) return false;
      var lvl = slLevel(s.el, t.depth, slSig(t.el));
      if (lvl.length >= 2) expanded = lvl;
      return !!expanded;
    });
    if (expanded) out.push.apply(out, expanded); else out.push(s.el);
  });
  return slOutermost(out);
}

function slCompute(R) { return slAlign(slCollect(R)); }

// ---------- state, outlines, host message ----------
function slLimited(a) { return a && !(a.selector && a.selector.length > 1000) && !(a.xpath && a.xpath.length > 1000) ? a : null; }
var SL_POST_GAP_MS = 150, slPostAt = 0, slPostTimer = 0;   // the host budget is 100 page messages/s, a preview must not spend it
function slPostNow() {
  if (slPostTimer) { clearTimeout(slPostTimer); slPostTimer = 0; }
  slPostAt = Date.now();
  slPost();
}
function slPostSoon() {
  var wait = slPostAt + SL_POST_GAP_MS - Date.now();
  if (wait <= 0) return slPostNow();
  if (!slPostTimer) slPostTimer = setTimeout(C.safe(slPostNow, undefined, SL_MOD), wait);   // trailing: the latest state goes out
}
function slPost() {
  var els = [], x0 = Infinity, y0 = Infinity, x1 = -Infinity, y1 = -Infinity;
  slSel.forEach(function (el, i) {
    var a = i < SL_FULL ? slLimited(C.describe(el)) : C.liteAnchor(el);
    if (a) els.push(a);   // the host would truncate an over-long selector, which could name another element
    var v = C.visibleRect(el);
    if (v) { x0 = Math.min(x0, v.x); y0 = Math.min(y0, v.y); x1 = Math.max(x1, v.x + v.w); y1 = Math.max(y1, v.y + v.h); }
  });
  var box = slContainer(slSel);
  C.send({ type: 'selection', elements: els, count: slSel.length, dropped: slSel.length - els.length, container: box && slLimited(C.describe(box)), capped: slCapped, bbox: x0 <= x1 ? { x: x0, y: y0, w: x1 - x0, h: y1 - y0 } : { x: 0, y: 0, w: 0, h: 0 } });
}
function slSet(list, capped, quiet) {
  list = slOrder(list.slice());
  slCapped = !!capped;
  if (list.length > SL_MAX) { list = list.slice(0, SL_MAX); slCapped = true; }
  slSel = list;
  C.schedule('selection');
  if (quiet) slPostSoon(); else slPostNow();
}

C.layer('selection', function (ctx) {
  if (!slSel.length) return;
  ctx.lineWidth = 1.5;
  ctx.font = '600 10px system-ui,sans-serif';
  ctx.textBaseline = 'middle';
  slSel.forEach(function (el, i) {
    var v = C.visibleRect(el);
    if (!v) return;
    ctx.fillStyle = 'rgba(37,99,235,.14)';
    ctx.fillRect(v.x, v.y, v.w, v.h);
    ctx.strokeStyle = 'rgba(37,99,235,.95)';
    ctx.strokeRect(v.x + .75, v.y + .75, Math.max(0, v.w - 1.5), Math.max(0, v.h - 1.5));
    if (i >= SL_BADGES) return;
    var label = String(i + 1), w = ctx.measureText(label).width + 8;
    ctx.fillStyle = 'rgba(37,99,235,.95)';
    ctx.fillRect(v.x, v.y, w, 14);
    ctx.fillStyle = '#fff';
    ctx.fillText(label, v.x + 4, v.y + 7.5);
  });
});

new MutationObserver(function () {
  if (!slSel.length) return;
  var alive = slSel.filter(function (el) { return el.isConnected; });
  if (alive.length !== slSel.length) slSet(alive, slCapped); else C.schedule('selection');
}).observe(document, { childList: true, subtree: true, attributes: true });

// ---------- operations ----------
function slRun(quiet) {
  var M = slCompute(slReq.rect), result = M;
  if (slReq.mode === 'toggle') {
    var base = slBase || [], inBase = new Set(base), inM = new Set(M);
    var added = M.filter(function (e) { return !inBase.has(e); });
    var kept = base.filter(function (e) { return !inM.has(e) && !added.some(function (a) { return slNested(a, e); }); });
    result = kept.concat(added);   // new items win over the ones they nest with
  }
  slSet(result, false, quiet);
}
function marquee(phase, rect, mode) {
  if (phase === 'cancel') {
    if (slFrame) { cancelAnimationFrame(slFrame); slFrame = 0; }
    if (slBase) { var b = slBase; slBase = null; slSet(b, slBaseCapped); }
    return;
  }
  if (phase !== 'preview' && phase !== 'commit') return;
  var x = Number(rect && rect.x), y = Number(rect && rect.y), w = Number(rect && rect.w), h = Number(rect && rect.h);
  if (![x, y, w, h].every(isFinite)) return;
  if (!slBase) { slBase = slSel.slice(); slBaseCapped = slCapped; }
  slReq = { rect: { x: x, y: y, w: Math.max(0, w), h: Math.max(0, h) }, mode: mode === 'toggle' ? 'toggle' : 'replace' };
  if (phase === 'preview') {
    if (!slFrame) slFrame = requestAnimationFrame(C.safe(function () { slFrame = 0; slRun(true); }, undefined, SL_MOD));
    return;
  }
  if (slFrame) { cancelAnimationFrame(slFrame); slFrame = 0; }
  slRun();
  slBase = null;
}
function selectAt(x, y, mode) {
  x = Number(x); y = Number(y);
  if (!isFinite(x) || !isFinite(y)) return;
  var toggle = mode === 'toggle', el = C.deepElementAt(x, y), it = el && el.nodeType === 1 ? (C.liftToItem(el) || el) : null;
  if (!it || it === document.body || it === document.documentElement || C.isShell(it)) { if (!toggle) slSet([], false); return; }
  if (!toggle) { slSet([it], false); return; }
  if (slSel.indexOf(it) >= 0) { slSet(slSel.filter(function (e) { return e !== it; }), false); return; }
  var rest = slSel.filter(function (e) { return !slNested(e, it); });
  slSet(slAlign(rest.concat([it])), false);
}
function clearSelection() {
  if (slFrame) { cancelAnimationFrame(slFrame); slFrame = 0; }
  slBase = null;
  if (slSel.length || slCapped) slSet([], false);
}

C.marquee = C.safe(marquee, undefined, SL_MOD);
C.selectAt = C.safe(selectAt, undefined, SL_MOD);
C.clearSelection = C.safe(clearSelection, undefined, SL_MOD);
C.selectionElements = function () { return slSel.slice(); };
/** Viewport box of the visible selected elements right now (null: none visible); cheap enough to poll while the comment chip follows it. */
C.selectionBox = C.safe(function () {
  var x0 = Infinity, y0 = Infinity, x1 = -Infinity, y1 = -Infinity;
  slSel.forEach(function (el) {
    var v = C.visibleRect(el);
    if (v) { x0 = Math.min(x0, v.x); y0 = Math.min(y0, v.y); x1 = Math.max(x1, v.x + v.w); y1 = Math.max(y1, v.y + v.h); }
  });
  return x0 <= x1 ? { x: x0, y: y0, w: x1 - x0, h: y1 - y0 } : null;
}, null, SL_MOD);
