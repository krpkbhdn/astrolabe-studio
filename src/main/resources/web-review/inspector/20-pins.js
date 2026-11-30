/* Module 20: annotation pins laid over the page, setAnnotations and focusAnnotation. */
var safe = C.safe, send = C.send, shadow = C.shadow, schedule = C.schedule;
var PIN_SIZE = 20, PIN_GAP = 2, PINS_PER_ROW = 6;
var COLORS = { open: '#F2B93B', sent: '#D97757', done: '#3DD68C' };
var pins = [];            // {ann, el, node, box, rect}
var selectedId = null;
var hoveredId = null;
var CTIP_MAX = 300, CTIP_DX = 12, CTIP_DY = 16, CTIP_EDGE = 4;
var ctip = document.createElement('div'), ctipId = null;
ctip.className = 'ctip';
shadow.appendChild(ctip);

function commentOf(id) {
  var p = pins.filter(function (x) { return String(x.ann.id) === String(id); })[0];
  var t = p && typeof p.ann.comment === 'string' ? p.ann.comment.trim() : '';
  return t.length > CTIP_MAX ? t.slice(0, CTIP_MAX) + '…' : t;
}
function hideCommentTip() {
  if (ctipId === null && ctip.style.display === 'none') return;
  ctip.style.display = 'none';
  ctipId = null;
}
/** Shows the comment of item id next to (x, y), clamped into the viewport; no comment = no tooltip. Returns the shown text or ''. */
function showCommentTip(id, x, y) {
  var t = commentOf(id);
  if (!t) { hideCommentTip(); return ''; }
  if (shadow.lastChild !== ctip) shadow.appendChild(ctip);   // above the pins
  if (ctipId !== String(id) || ctip.textContent !== t) ctip.textContent = t;
  ctipId = String(id);
  ctip.style.display = 'block';
  var r = ctip.getBoundingClientRect();
  var left = Math.max(CTIP_EDGE, Math.min(W.innerWidth - r.width - CTIP_EDGE, x + CTIP_DX));
  var top = y + CTIP_DY + r.height > W.innerHeight - CTIP_EDGE ? y - CTIP_DY - r.height : y + CTIP_DY;
  ctip.style.left = left + 'px';
  ctip.style.top = Math.max(CTIP_EDGE, top) + 'px';
  return t;
}
C.hideCommentTip = hideCommentTip;
/** The tooltip for whatever carries a comment under (x, y): a pin, a drawn mark or a selection outline. */
C.hoverAt = function (x, y) {
  x = Number(x); y = Number(y);
  if (!isFinite(x) || !isFinite(y)) return '';
  var p = pinAt(x, y);
  var id = p ? p.ann.id : (C.commentItemAt ? C.commentItemAt(x, y) : null);
  return id === null || id === undefined ? (hideCommentTip(), '') : showCommentTip(id, x, y);
};
C.api('hoverAt', function (x, y) { return C.hoverAt(x, y); });
C.api('hoverClear', hideCommentTip);

// Pins sharing a corner position (one element, or parent and child) fan out along the top edge, so their count is visible.
C.layer('pins', function () {
  var seen = new Map();   // pins sharing a rounded corner position, whatever their element
  pins.forEach(function (p) {
    var n = p.node, b = p.box, x, y, w = 0, h = 0, lost = false;
    var item = /^(DRAWING|SELECTION)$/i.test(p.ann.kind);   // pinned to its shapes or targets, drawn by module 25
    if (item) {
      var ir = C.itemRect && C.itemRect(p.ann.id);
      if (!ir) { n.style.display = 'none'; b.style.display = 'none'; return; }
      x = ir.x; y = ir.y; w = ir.w; h = ir.h;
    } else if (p.el && p.el.isConnected) {
      var r = p.el.getBoundingClientRect();
      x = r.left; y = r.top; w = r.width; h = r.height;
      if (r.width === 0 && r.height === 0) lost = true;
    } else lost = true;
    if (lost) {
      var a = p.ann.anchor && p.ann.anchor.rect;
      if (!a) { n.style.display = 'none'; b.style.display = 'none'; return; }
      x = a.x - W.scrollX; y = a.y - W.scrollY; w = a.w; h = a.h;
    }
    p.rect = { x: x, y: y, w: w, h: h };
    var sel = p.ann.id === selectedId;
    b.style.display = item || lost || w <= 0 || h <= 0 ? 'none' : 'block';
    b.style.cssText += ';left:' + x + 'px;top:' + y + 'px;width:' + w + 'px;height:' + h + 'px;outline:' + (sel ? '2px solid ' : '1px solid ') + p.color + ';outline-offset:' + (sel ? '1px' : '0');
    var radii = lost || item ? null : C.radiiOf(p.el, w, h);   // the outline follows the element's corners (cached)
    b.style.borderRadius = radii ? radii.map(function (c) { return c.x + 'px'; }).join(' ') + ' / ' + radii.map(function (c) { return c.y + 'px'; }).join(' ') : '';
    b.style.background = sel ? p.color + '33' : 'transparent';
    n.style.transform = sel ? 'scale(1.3)' : '';
    n.style.boxShadow = sel ? '0 0 0 3px ' + p.color + ', 0 1px 4px rgba(0,0,0,.5)' : '';
    n.classList.toggle('lost', lost);
    var top = h > 0 && y < 0 && y + h > 0 ? 0 : y;   // a tall element scrolled past its top keeps its pins at the viewport edge
    var key = Math.round(x) + '|' + Math.round(top), i = seen.get(key) || 0, step = PIN_SIZE + PIN_GAP, col = i % PINS_PER_ROW;
    seen.set(key, i + 1);
    var atRight = x - PIN_SIZE / 2 >= W.innerWidth - PIN_SIZE;   // fan leftwards from the edge so clamped pins do not stack
    var left = atRight ? W.innerWidth - PIN_SIZE - col * step : x - PIN_SIZE / 2 + col * step;
    var pinTop = top - PIN_SIZE / 2 + Math.floor(i / PINS_PER_ROW) * step;
    var visible = left >= -PIN_SIZE && left <= W.innerWidth && pinTop >= -PIN_SIZE && pinTop <= W.innerHeight && (!atRight || x <= W.innerWidth);
    n.style.display = visible ? 'block' : 'none';
    n.style.left = Math.max(0, Math.min(W.innerWidth - PIN_SIZE, left)) + 'px';
    n.style.top = Math.max(0, Math.min(W.innerHeight - PIN_SIZE, pinTop)) + 'px';
  });
}, true);

/** Moves the pin hover to p (or none), sending leave for the old pin and hover for the new one. */
function hoverPin(p) {
  var id = p ? p.ann.id : null;
  if (id === hoveredId) return;
  if (hoveredId !== null) send({ type: 'annotationLeave' });
  hoveredId = id;
  if (p) { var r = p.node.getBoundingClientRect(); showCommentTip(id, r.left + PIN_SIZE / 2, r.top + PIN_SIZE / 2); } else hideCommentTip();
  if (p) send({ type: 'annotationHover', id: id, rect: p.rect });
}
/** The topmost visible pin under the point, from the pin nodes' rects (no real mouse needed). */
function pinAt(x, y) {
  for (var i = pins.length - 1; i >= 0; i--) {
    var n = pins[i].node;
    if (n.style.display === 'none') continue;
    var r = n.getBoundingClientRect();
    if (x >= r.left && x <= r.right && y >= r.top && y <= r.bottom) return pins[i];
  }
  return null;
}
C.pinPointer = function (kind, x, y) {
  var p = kind === 'leave' ? null : pinAt(x, y);
  if (kind === 'click') { if (p) send({ type: 'annotationClick', id: p.ann.id }); return !!p; }
  hoverPin(p);
  return !!p;
};

var RETRY_MIN_MS = 300, RETRY_MAX_MS = 10000;
/** Resolves pin anchors: all of them when force, otherwise only the lost ones, each with its own doubling backoff. */
C.reanchor = function (force) {
  C.mount();
  var now = Date.now();
  if (C.reanchorShapes) C.reanchorShapes(force);
  pins.forEach(function (p) {
    if (!force && p.el && p.el.isConnected) return;
    if (!force && now < p.retryAt) return;
    p.el = safe(C.resolveAnchor, null)(p.ann.anchor);
    p.retryDelay = p.el ? RETRY_MIN_MS : Math.min(RETRY_MAX_MS, (p.retryDelay || RETRY_MIN_MS / 2) * 2);
    p.retryAt = p.el ? 0 : now + p.retryDelay;
  });
  schedule();
};

C.api('setAnnotations', function (list) {
  C.mount();
  // Incremental: a pin whose annotation is unchanged keeps its nodes and resolved element; only new or changed ones are built and resolved.
  var keep = {};
  pins.forEach(function (p) { (keep[p.sig] = keep[p.sig] || []).push(p); });
  var reused = new Set();
  var items = Array.isArray(list) ? list : [];
  pins = items.map(function (ann) {
    var plain = Object.assign({}, ann);
    delete plain.comment;   // a new comment text must not rebuild the pin or look its element up again
    var sig = JSON.stringify(plain);
    var same = keep[sig] && keep[sig].shift();
    if (same) { same.ann.comment = ann.comment; reused.add(same); return same; }
    var node = document.createElement('div');
    node.className = 'pin';
    node.textContent = String(ann.n);
    var color = COLORS[String(ann.status).toLowerCase()] || COLORS.open;
    node.style.background = color;
    var box = document.createElement('div');
    box.style.cssText = 'position:fixed;pointer-events:none;display:none;box-sizing:border-box';
    var p = { ann: ann, sig: sig, el: null, node: node, box: box, color: color, rect: null, retryAt: 0, retryDelay: 0 };
    node.addEventListener('click', function (e) { e.stopPropagation(); send({ type: 'annotationClick', id: ann.id }); });
    node.addEventListener('mouseenter', function () { hoverPin(p); });
    node.addEventListener('mouseleave', function () { if (hoveredId === ann.id) hoverPin(null); });
    shadow.appendChild(box);
    shadow.appendChild(node);
    return p;
  });
  Object.keys(keep).forEach(function (k) { keep[k].forEach(function (p) { p.node.remove(); p.box.remove(); }); });
  // a reused pin gets no new mouseenter, so its hover (and the host's hover state) must survive; only a rebuilt or removed one resets it
  var hovered = hoveredId !== null && pins.filter(function (p) { return p.ann.id === hoveredId && reused.has(p); })[0];
  if (!hovered) { hoveredId = null; hideCommentTip(); }
  else if (ctipId === String(hoveredId)) { var t = commentOf(hoveredId); if (t) ctip.textContent = t; else hideCommentTip(); }
  if (C.setShapes) C.setShapes(items.map(function (a) { return { id: a.id, shapes: a.shapes, targets: a.targets }; }));
  C.reanchor(false);   // resolves what is new (nothing resolved yet); unchanged pins and shapes are not looked up again
});

C.api('focusAnnotation', function (id) {
  var p = pins.filter(function (x) { return x.ann.id === id; })[0];
  var el = p && (p.el && p.el.isConnected ? p.el : C.resolveAnchor(p.ann.anchor));
  if (!el) return false;
  el.scrollIntoView({ block: 'center', inline: 'center', behavior: 'instant' });
  requestAnimationFrame(safe(function () {
    // a drawing or selection flashes (and is centred) where its own shapes or targets are, not on the big element it hangs on
    var ir = /^(DRAWING|SELECTION)$/i.test(p.ann.kind) && C.itemRect && C.itemRect(p.ann.id);
    if (ir && (ir.x < 0 || ir.y < 0 || ir.x + ir.w > W.innerWidth || ir.y + ir.h > W.innerHeight)) {
      W.scrollBy(ir.x + ir.w / 2 - W.innerWidth / 2, ir.y + ir.h / 2 - W.innerHeight / 2);
      ir = C.itemRect(p.ann.id) || ir;
    }
    var r = ir ? { left: ir.x, top: ir.y, width: ir.w, height: ir.h } : el.getBoundingClientRect(), f = document.createElement('div');
    f.className = 'flash';
    f.style.cssText = 'left:' + r.left + 'px;top:' + r.top + 'px;width:' + r.width + 'px;height:' + r.height + 'px';
    shadow.appendChild(f);
    setTimeout(function () { f.remove(); }, 1300);
    schedule();
  }));
  return true;
});

C.api('selectAnnotation', function (id) {
  selectedId = id ? String(id) : null;
  schedule();
});
