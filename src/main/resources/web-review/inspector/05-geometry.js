/* Module 05: geometry helpers (visible rect, clip chain, interactive test, lift to item, page shells, element walk) shared by later modules through C. */
var G_MOD = 'geometry';
var G_SKIP_TAGS = { script: 1, style: 1, noscript: 1, template: 1 };
var G_SHELL_SHARE = 0.9, G_COLLAPSE_SLACK = 4;
var G_INTERACTIVE = 'a[href],button,input,select,textarea,label,summary,' +
  '[role=button],[role=link],[role=menuitem],[role=tab],[role=checkbox],[role=switch],[role=option],' +
  '[contenteditable]:not([contenteditable=false])';

/** Parent in the flat tree: slot for a slotted node, the host for a shadow root child; null at the document. */
function gParent(el) {
  if (el.assignedSlot) return el.assignedSlot;
  var p = el.parentNode;
  if (p && p.nodeType === 11 && p.host) return p.host;
  return p && p.nodeType === 1 ? p : null;
}
function gViewport() {
  var d = document.documentElement;
  return { x: 0, y: 0, w: d.clientWidth || W.innerWidth, h: d.clientHeight || W.innerHeight };
}
function gIntersect(a, b) {
  var x = Math.max(a.x, b.x), y = Math.max(a.y, b.y);
  return { x: x, y: y, w: Math.min(a.x + a.w, b.x + b.w) - x, h: Math.min(a.y + a.h, b.y + b.h) - y };
}
/** Union {x,y,w,h} of rects {x,y,w,h}; null for none. */
function gUnion(rects) {
  var x0 = Infinity, y0 = Infinity, x1 = -Infinity, y1 = -Infinity;
  rects.forEach(function (r) { x0 = Math.min(x0, r.x); y0 = Math.min(y0, r.y); x1 = Math.max(x1, r.x + r.w); y1 = Math.max(y1, r.y + r.h); });
  return x0 <= x1 ? { x: x0, y: y0, w: x1 - x0, h: y1 - y0 } : null;
}
function gBounds(points) { return gUnion(points.map(function (p) { return { x: p.x, y: p.y, w: 0, h: 0 }; })); }
// Does ancestor a (computed style cs) hold the containing block of an element positioned as pos?
function gIsContainingBlock(cs, pos) {
  if (pos !== 'absolute' && pos !== 'fixed') return true;
  var moved = cs.transform !== 'none' || cs.perspective !== 'none' || cs.filter !== 'none' || /paint|layout|strict|content/.test(cs.contain);
  return moved || (pos === 'absolute' && cs.position !== 'static');
}

/** Rects (viewport CSS px, padding boxes of clipping ancestors) that cut el; the viewport itself is not included. */
function clipChain(el) {
  var out = [], pending = getComputedStyle(el).position;
  // shortcut: html/body overflow is treated as the viewport's, so they never clip; revisit if a page sets overflow on body only for itself.
  for (var a = gParent(el), n = 0; a && n < 500; a = gParent(a), n++) {
    if (a === document.documentElement || a === document.body) continue;
    var cs = getComputedStyle(a);
    if (cs.display === 'contents' || !gIsContainingBlock(cs, pending)) continue;
    pending = cs.position;
    var ox = cs.overflowX !== 'visible', oy = cs.overflowY !== 'visible';
    if (!ox && !oy) continue;
    var r = a.getBoundingClientRect(), x = r.left + a.clientLeft, y = r.top + a.clientTop;
    out.push({
      x: ox ? x : -Infinity, y: oy ? y : -Infinity,
      w: ox ? a.clientWidth : Infinity, h: oy ? a.clientHeight : Infinity
    });
  }
  return out;
}

/** Border box of el cut by every clipping ancestor and the viewport, or null when nothing of it can be seen. */
function visibleRect(el) {
  if (!el || !el.isConnected || getComputedStyle(el).display === 'none') return null;
  var b = el.getBoundingClientRect();
  if (!(b.width > 0 && b.height > 0)) return null;
  var r = gIntersect({ x: b.left, y: b.top, w: b.width, h: b.height }, gViewport());
  var chain = clipChain(el);
  for (var i = 0; i < chain.length && r.w > 0 && r.h > 0; i++) r = gIntersect(r, chain[i]);
  return r.w > 0 && r.h > 0 ? r : null;
}

function isInteractive(el) {
  if (!el || el.nodeType !== 1) return false;
  if (el.matches(G_INTERACTIVE)) return true;
  var t = el.getAttribute('tabindex');
  return t !== null && parseInt(t, 10) >= 0;
}

function isShell(el) {
  var r = visibleRect(el), v = gViewport();
  return !!r && v.w * v.h > 0 && r.w * r.h >= G_SHELL_SHARE * v.w * v.h;
}

function gIsRoot(el) { return !el || el === document.body || el === document.documentElement; }
function gHasOwnText(el) {
  for (var n = el.firstChild; n; n = n.nextSibling) if (n.nodeType === 3 && /\S/.test(n.data)) return true;
  return false;
}
function gRenderedChildren(el) {
  return Array.prototype.filter.call(el.children, function (c) {
    return !G_SKIP_TAGS[c.localName] && getComputedStyle(c).display !== 'none';
  });
}
function gSameBox(a, b) {
  var ra = a.getBoundingClientRect(), rb = b.getBoundingClientRect();
  return Math.abs(ra.left - rb.left) <= G_COLLAPSE_SLACK && Math.abs(ra.top - rb.top) <= G_COLLAPSE_SLACK &&
    Math.abs(ra.right - rb.right) <= G_COLLAPSE_SLACK && Math.abs(ra.bottom - rb.bottom) <= G_COLLAPSE_SLACK;
}

/** The element a person means when pointing at el: nearest block or interactive ancestor, then wrappers that only repeat its box. */
function liftToItem(el) {
  var d;
  while (el && !gIsRoot(el) && !isInteractive(el) && ((d = getComputedStyle(el).display) === 'inline' || d === 'contents')) {
    var up = gParent(el);
    if (gIsRoot(up)) break;
    el = up;
  }
  for (var p = gParent(el); el && !gIsRoot(el) && p && !gIsRoot(p); p = gParent(el)) {
    var kids = gRenderedChildren(p);
    if (kids.length !== 1 || kids[0] !== el || gHasOwnText(p) || !gSameBox(p, el) || isShell(p)) break;
    el = p;
  }
  return el;
}

/** Visits element descendants of root (open shadow roots included, in document order); visitor returning false prunes that subtree. Returns true when the visit limit cut the walk short. */
function walk(root, visitor, maxVisited) {
  var limit = maxVisited || C.MAX_VISITED, visited = 0, stack = [];
  function pushChildren(node) {
    var kids = [];
    if (node.shadowRoot) kids = kids.concat(Array.prototype.slice.call(node.shadowRoot.children));
    if (node.children) kids = kids.concat(Array.prototype.slice.call(node.children));
    for (var i = kids.length - 1; i >= 0; i--) stack.push(kids[i]);
  }
  pushChildren(root);
  while (stack.length && visited++ < limit) {
    var el = stack.pop();
    if (el === C.host || G_SKIP_TAGS[el.localName]) continue;
    var cs = getComputedStyle(el);
    if (cs.display === 'none') continue;
    if (cs.display !== 'contents' && cs.visibility !== 'hidden') {
      var r = el.getBoundingClientRect();
      if (r.width > 0 && r.height > 0 && visitor(el) === false) continue;
    }
    // hidden or empty boxes can still have visible descendants (floats, overflow), so they are entered but not reported
    pushChildren(el);
  }
  return stack.length > 0;
}

/** Lite anchor {selector, xpath, tag, text, rect (document px)} of el; null when the selector or xpath exceeds the host's length limit. */
function liteAnchor(el) {
  var r = el.getBoundingClientRect(), selector = C.selectorOf(el), xpath = C.xpathOf(el);
  if (C.tooLong(selector) || C.tooLong(xpath)) return null;
  return { selector: selector, xpath: xpath, tag: el.localName, text: C.textOf(el),
    rect: { x: r.left + W.scrollX, y: r.top + W.scrollY, w: r.width, h: r.height } };
}

C.gIntersect = gIntersect;
C.gUnion = gUnion;
C.gBounds = gBounds;
C.gParent = gParent;
C.gIsRoot = gIsRoot;
C.liteAnchor = C.safe(liteAnchor, null, G_MOD);
C.clipChain = C.safe(clipChain, [], G_MOD);
C.visibleRect = C.safe(visibleRect, null, G_MOD);
C.isShell = C.safe(isShell, false, G_MOD);
C.liftToItem = C.safe(liftToItem, null, G_MOD);
C.walk = C.safe(walk, undefined, G_MOD);
