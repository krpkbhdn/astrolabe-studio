/* Module 55: marquee and click multi-selection of page elements, outlines, and the `selection` message to the host. */
var SL_MOD = 'select';
var SL_FULL = 20, SL_BADGES = 50, SL_LEVEL_CAP = 500, SL_PATH_CAP = 5000, SL_TOL = 1;
var SL_REPLACED = { img: 1, svg: 1, input: 1, textarea: 1, select: 1, video: 1, canvas: 1 };
var SL_GENERIC = { div: 1, span: 1 };   // without classes these match every sibling, so they never count as peers
var slSel = [], slCapped = false, slWalkCapped = false, slBase = null, slBaseCapped = false, slReq = null, slFrame = 0;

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
// 50-similar's grouping, except that a classless div/span is no peer (any other classless tag still groups by its tag name).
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
function slHit(a, b) {
  var i = C.gIntersect(a, b);
  return i.w > 0 && i.h > 0;
}
function slInside(v, R) {
  var i = C.gIntersect(v, R);
  return i.w > 0 && i.h > 0 && i.x - v.x <= SL_TOL && i.y - v.y <= SL_TOL && v.x + v.w - i.x - i.w <= SL_TOL && v.y + v.h - i.y - i.h <= SL_TOL;
}
function slOrder(list) {
  return list.sort(function (a, b) { return a === b ? 0 : (a.compareDocumentPosition(b) & 4) ? -1 : 1; });
}
function slHasAncestorIn(el, set) {
  for (var p = slUp(el); p; p = slUp(p)) if (set.has(p)) return true;
  return false;
}
/** Drops duplicates and every element that has an ancestor in the list (the ancestor wins). */
function slOutermost(list) {
  var set = new Set(list), seen = new Set();
  return list.filter(function (el) {
    if (seen.has(el)) return false;
    seen.add(el);
    return !slHasAncestorIn(el, set);
  });
}
/** list without the elements that contain, or sit inside, one of added (contains() would not cross a shadow boundary). */
function slWithoutNested(list, added) {
  var below = new Set(added), above = new Set();
  added.forEach(function (a) { for (var p = slUp(a); p; p = slUp(p)) above.add(p); });
  return list.filter(function (e) { return !above.has(e) && !slHasAncestorIn(e, below); });
}

function slOwnTextHit(el, vr, R) {
  for (var n = el.firstChild; n; n = n.nextSibling) {
    if (n.nodeType !== 3 || !/\S/.test(n.data)) continue;
    var rg = document.createRange();
    rg.selectNodeContents(n);
    var rs = rg.getClientRects();
    for (var i = 0; i < rs.length; i++) {
      var t = { x: rs[i].left, y: rs[i].top, w: rs[i].width, h: rs[i].height };
      if (slHit(t, R) && slHit(t, vr)) return true;
    }
  }
  return false;
}

/** Elements the marquee rect R hits, before level alignment (steps 1-4 of the design); sets slWalkCapped. */
function slCollect(R) {
  var full = [], lifted = [], vp = document.documentElement;
  var vpArea = (vp.clientWidth || W.innerWidth) * (vp.clientHeight || W.innerHeight);
  slWalkCapped = !!C.walk(document.documentElement, function (el) {
    var b = el.getBoundingClientRect();
    if (!slHit({ x: b.left, y: b.top, w: b.width, h: b.height }, R)) return true;   // cheap reject; descendants may still escape this box
    var vr = C.visibleRect(el);
    if (!vr) return true;
    // body is entered, never covered: a short page dragged whole would otherwise select nothing
    if (slInside(vr, R) && !C.gIsRoot(el) && !(vr.w * vr.h > vpArea / 2 && C.isShell(el))) { full.push(el); return false; }   // a shell never counts as covered, its children do
    if (slHit(vr, R) && (SL_REPLACED[el.localName] || slOwnTextHit(el, vr, R))) {
      var it = C.liftToItem(el);
      if (it) lifted.push(it);
    }
    return el.localName !== 'svg';
  });
  return slOutermost(full.concat(lifted)).filter(function (el) { return !C.gIsRoot(el) && !C.isShell(el); });
}

function slLevel(el, depth, sig) {
  var level = [el];
  for (var d = 0; d < depth && level.length; d++) {
    var next = [];
    level.forEach(function (e) { for (var i = 0; i < e.children.length && next.length < SL_LEVEL_CAP; i++) next.push(e.children[i]); });
    level = next;
  }
  return level.filter(function (e) { return slSig(e) === sig && C.visibleRect(e); });   // clipped or hidden peers are not part of what the user sees
}

/** Level alignment (step 5): one decision per element against the original list, so the result is deterministic; with only, no other element changes. */
function slAlign(list, only) {
  if (list.length < 2) return list;
  var paths = list.map(slPath), n = 0;
  while (paths.every(function (p) { return p[n] && p[n] === paths[0][n]; })) n++;
  if (n === 0) return list;
  var info = list.map(function (el, i) {
    var k = paths[i][n];
    return { el: el, k: k, direct: k === el, depth: paths[i].length - n - 1, sig: slSig(el), ksig: slSig(k) };
  });
  var directs = info.filter(function (i) { return i.direct; }), deeper = info.filter(function (i) { return !i.direct; });
  var out = [];
  deeper.forEach(function (t) {
    if (only && t.el !== only) { out.push(t.el); return; }
    var peers = t.ksig ? directs.filter(function (s) { return s.sig === t.ksig; }) : [];
    var repeats = !!t.sig && peers.some(function (s) { return slLevel(s.el, t.depth, t.sig).length >= 2; });
    out.push(peers.length && !repeats ? t.k : t.el);
  });
  directs.forEach(function (s) {
    if (only && s.el !== only) { out.push(s.el); return; }
    var expanded = null;
    if (s.sig) deeper.some(function (t) {
      if (t.ksig !== s.sig || !t.sig) return false;
      var lvl = slLevel(s.el, t.depth, t.sig);
      if (lvl.length >= 2) expanded = lvl;
      return !!expanded;
    });
    if (expanded) out.push.apply(out, expanded); else out.push(s.el);
  });
  return slOutermost(out);
}

function slCompute(R) { return slAlign(slCollect(R)); }

// ---------- state, outlines, host message ----------
function slLimited(a) { return a && !C.longAnchor(a) ? a : null; }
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
/** Viewport box of the visible selected elements right now, or null when none is visible. */
function slBounds() { return C.gUnion(slSel.map(function (el) { return C.visibleRect(el); }).filter(Boolean)); }
function slPost() {
  var els = [];
  slSel.forEach(function (el, i) {
    var a = i < SL_FULL ? slLimited(C.describe(el)) : C.liteAnchor(el);   // the host would truncate an over-long selector, which could name another element
    if (a) { a.number = i + 1; els.push(a); }   // the number keeps the host's numbering equal to the page badges when an element is dropped
  });
  var box = slContainer(slSel), bb = slBounds();
  C.send({ type: 'selection', elements: els, count: slSel.length, dropped: slSel.length - els.length, container: box && slLimited(C.describe(box)), capped: slCapped, bbox: bb || { x: 0, y: 0, w: 0, h: 0 } });
}
function slSet(list, capped, quiet) {
  list = slOrder(list.slice());
  slCapped = !!capped;
  if (list.length > C.limits.maxTargets) { list = list.slice(0, C.limits.maxTargets); slCapped = true; }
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
var slRunAt = 0, slRunTimer = 0;   // a preview recomputes at most every SL_POST_GAP_MS; outlines still redraw per frame from the last result
function slRun(quiet) {
  slRunAt = Date.now();
  var M = slCompute(slReq.rect), result = M;
  if (slReq.mode === 'toggle') {
    var inBase = new Set(slBase || []), inM = new Set(M);
    var added = M.filter(function (e) { return !inBase.has(e); });
    result = slWithoutNested((slBase || []).filter(function (e) { return !inM.has(e); }), added).concat(added);   // new items win over the ones they nest with
  }
  slSet(result, slWalkCapped, quiet);
}
function slRunSoon() {
  var wait = slRunAt + SL_POST_GAP_MS - Date.now();
  if (wait <= 0) return slRun(true);
  if (!slRunTimer) slRunTimer = setTimeout(C.safe(function () { slRunTimer = 0; slRun(true); }, undefined, SL_MOD), wait);
}
function slStop() {
  if (slFrame) { cancelAnimationFrame(slFrame); slFrame = 0; }
  if (slRunTimer) { clearTimeout(slRunTimer); slRunTimer = 0; }
}
function marquee(phase, rect, mode) {
  if (phase === 'cancel') {
    slStop();
    if (slBase) { var b = slBase; slBase = null; slSet(b, slBaseCapped); }
    return;
  }
  if (phase !== 'preview' && phase !== 'commit') return;
  var x = Number(rect && rect.x), y = Number(rect && rect.y), w = Number(rect && rect.w), h = Number(rect && rect.h);
  if (![x, y, w, h].every(isFinite)) return;
  if (!slBase) { slBase = slSel.slice(); slBaseCapped = slCapped; }
  slReq = { rect: { x: x, y: y, w: Math.max(0, w), h: Math.max(0, h) }, mode: mode === 'toggle' ? 'toggle' : 'replace' };
  if (phase === 'preview') {
    if (!slFrame) slFrame = requestAnimationFrame(C.safe(function () { slFrame = 0; slRunSoon(); }, undefined, SL_MOD));
    return;
  }
  slStop();
  try { slRun(); } finally { slBase = null; }
}
function selectAt(x, y, mode) {
  x = Number(x); y = Number(y);
  if (!isFinite(x) || !isFinite(y)) return;
  var toggle = mode === 'toggle', el = C.deepElementAt(x, y), it = el && el.nodeType === 1 ? (C.liftToItem(el) || el) : null;
  if (!it || C.gIsRoot(it) || C.isShell(it)) { if (!toggle) slSet([], false); return; }
  if (!toggle) { slSet([it], false); return; }
  if (slSel.indexOf(it) >= 0) { slSet(slSel.filter(function (e) { return e !== it; }), false); return; }
  slSet(slAlign(slWithoutNested(slSel, [it]).concat([it]), it), false);   // only the new element is aligned, earlier clicks stay as they are
}
function clearSelection() {
  slStop();
  slBase = null;
  if (slSel.length || slCapped) slSet([], false);
}

C.marquee = C.safe(marquee, undefined, SL_MOD);
C.selectAt = C.safe(selectAt, undefined, SL_MOD);
C.clearSelection = C.safe(clearSelection, undefined, SL_MOD);
C.selectionElements = function () { return slSel.slice(); };
/** Viewport box of the visible selected elements right now (null: none visible); cheap enough to poll while the comment chip follows it. */
C.selectionBox = C.safe(slBounds, null, SL_MOD);
