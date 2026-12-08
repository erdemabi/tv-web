(function () {
  if (window.__tvnav) return;
  window.__tvnav = true;

  // While the app's right-click menu is open, swallow clicks so this page stays put.
  ['click', 'mousedown', 'mouseup', 'pointerdown', 'pointerup', 'auxclick', 'contextmenu', 'touchstart', 'touchend']
    .forEach(function (type) {
      window.addEventListener(type, function (e) {
        if (window.__tvBlockNav && Date.now() < window.__tvBlockNav) {
          e.preventDefault();
          e.stopImmediatePropagation();
        }
      }, true);
    });

  var style = document.createElement('style');
  style.textContent =
    '.__tvf{outline:4px solid #ffcc00 !important;outline-offset:2px !important;' +
    'box-shadow:0 0 0 7px rgba(0,0,0,.55) !important;border-radius:4px;}';
  (document.head || document.documentElement).appendChild(style);

  var NATIVE = 'a[href],button,input,select,textarea,summary,video,iframe,label[for],' +
    '[onclick],[role="button"],[role="link"],[role="menuitem"],[role="tab"],[role="option"],' +
    '[tabindex]:not([tabindex="-1"])';

  var cur = null;
  var pointerCache = [];
  var pointerCacheAt = 0;

  function isVisible(el) {
    var r = el.getBoundingClientRect();
    if (r.width < 4 || r.height < 4) return false;
    var s = window.getComputedStyle(el);
    return s.visibility !== 'hidden' && s.display !== 'none' && parseFloat(s.opacity) > 0.05;
  }

  // Many sites build menus from <div>/<li> with a click handler and cursor:pointer.
  function pointerElements() {
    var now = Date.now();
    if (now - pointerCacheAt < 1500) return pointerCache;
    var out = [];
    var all = document.querySelectorAll('div,li,span,img,h2,h3,h4,p');
    var limit = Math.min(all.length, 3000);
    for (var i = 0; i < limit; i++) {
      var el = all[i];
      if (el.closest(NATIVE)) continue;
      if (window.getComputedStyle(el).cursor !== 'pointer') continue;
      var p = el.parentElement;
      if (p && window.getComputedStyle(p).cursor === 'pointer') continue; // keep outermost only
      out.push(el);
    }
    pointerCache = out;
    pointerCacheAt = now;
    return out;
  }

  function candidates() {
    var list = [];
    var nat = document.querySelectorAll(NATIVE);
    for (var i = 0; i < nat.length; i++) {
      var el = nat[i];
      // skip a native element nested inside another native one (e.g. <img> inside <a>)
      var outer = el.parentElement && el.parentElement.closest(NATIVE);
      if (outer && outer.tagName !== 'FORM') continue;
      if (isVisible(el)) list.push(el);
    }
    var ptr = pointerElements();
    for (var j = 0; j < ptr.length; j++) if (isVisible(ptr[j])) list.push(ptr[j]);
    return list;
  }

  function gap(a1, a2, b1, b2) {
    if (b2 < a1) return a1 - b2;
    if (b1 > a2) return b1 - a2;
    return 0;
  }

  function findNext(dir) {
    var list = candidates();
    if (!cur || !document.contains(cur) || !isVisible(cur)) {
      var best0 = null, s0 = Infinity, vh = window.innerHeight;
      list.forEach(function (el) {
        var r = el.getBoundingClientRect();
        if (r.bottom < 0 || r.top > vh) return;
        var s = r.top * 3 + r.left;
        if (s < s0) { s0 = s; best0 = el; }
      });
      return best0;
    }
    var f = cur.getBoundingClientRect();
    var fx = f.left + f.width / 2, fy = f.top + f.height / 2;
    var best = null, bestScore = Infinity;
    list.forEach(function (el) {
      if (el === cur || el.contains(cur) || cur.contains(el)) return;
      var r = el.getBoundingClientRect();
      var cx = r.left + r.width / 2, cy = r.top + r.height / 2;
      var main, cross;
      if (dir === 'right') { if (cx <= fx + 4 || r.right <= f.right - 2) return; main = Math.max(0, r.left - f.right); cross = gap(f.top, f.bottom, r.top, r.bottom); }
      else if (dir === 'left') { if (cx >= fx - 4 || r.left >= f.left + 2) return; main = Math.max(0, f.left - r.right); cross = gap(f.top, f.bottom, r.top, r.bottom); }
      else if (dir === 'down') { if (cy <= fy + 4 || r.bottom <= f.bottom - 2) return; main = Math.max(0, r.top - f.bottom); cross = gap(f.left, f.right, r.left, r.right); }
      else { if (cy >= fy - 4 || r.top >= f.top + 2) return; main = Math.max(0, f.top - r.bottom); cross = gap(f.left, f.right, r.left, r.right); }
      var score = main + cross * 3 + (cross > 0 ? 40 : 0);
      if (score < bestScore) { bestScore = score; best = el; }
    });
    return best;
  }

  function fire(el, type) {
    try { el.dispatchEvent(new MouseEvent(type, { bubbles: type !== 'mouseenter' && type !== 'mouseleave', cancelable: true, view: window })); } catch (e) {}
  }

  function select(el) {
    if (cur) { cur.classList.remove('__tvf'); fire(cur, 'mouseout'); fire(cur, 'mouseleave'); }
    cur = el;
    el.classList.add('__tvf');
    fire(el, 'mouseover'); fire(el, 'mouseenter'); // opens hover dropdown menus
    el.scrollIntoView({ block: 'center', inline: 'nearest' });
  }

  function isTextField(el) {
    if (!el) return false;
    if (el.tagName === 'TEXTAREA') return true;
    if (el.tagName !== 'INPUT') return false;
    var t = (el.type || 'text').toLowerCase();
    return ['text', 'search', 'email', 'url', 'password', 'number', 'tel'].indexOf(t) >= 0;
  }

  function activate(el) {
    if (el.tagName === 'IFRAME') {
      // Embedded players live in a separate frame: hand over to the cursor mode.
      var r = el.getBoundingClientRect();
      if (window.TVBridge) TVBridge.cursorAt(r.left + r.width / 2, r.top + r.height / 2, window.innerWidth);
      return;
    }
    if (el.tagName === 'VIDEO') { el.paused ? el.play() : el.pause(); return; }
    if (isTextField(el) || el.tagName === 'SELECT') { el.focus(); el.click(); return; }
    fire(el, 'mousedown'); fire(el, 'mouseup');
    el.click();
  }

  function seek(v, d) { try { v.currentTime = Math.max(0, v.currentTime + d); } catch (e) {} }

  var KEYS = { ArrowUp: 'up', ArrowDown: 'down', ArrowLeft: 'left', ArrowRight: 'right', Up: 'up', Down: 'down', Left: 'left', Right: 'right' };

  window.addEventListener('keydown', function (e) {
    var dir = KEYS[e.key];
    var isEnter = e.key === 'Enter' || e.keyCode === 13 || e.keyCode === 23;
    var active = document.activeElement;

    // While typing, left/right move inside the text and Enter submits as usual.
    if (isTextField(active) && (dir === 'left' || dir === 'right' || isEnter)) return;

    if (cur && cur.tagName === 'VIDEO' && (dir === 'left' || dir === 'right')) {
      seek(cur, dir === 'left' ? -10 : 10);
      e.preventDefault(); e.stopPropagation();
      return;
    }

    if (dir) {
      if (isTextField(active)) active.blur();
      var next = findNext(dir);
      if (next) select(next);
      else if (dir === 'down' || dir === 'up') window.scrollBy(0, (dir === 'down' ? 1 : -1) * window.innerHeight * 0.6);
      e.preventDefault(); e.stopPropagation();
      return;
    }
    if (isEnter && cur && document.contains(cur)) {
      activate(cur);
      e.preventDefault(); e.stopPropagation();
    }
  }, true);

  // Called from the app while a video is fullscreen.
  window.__tvKey = function (cmd) {
    var v = (document.fullscreenElement && document.fullscreenElement.querySelector &&
             document.fullscreenElement.querySelector('video')) ||
            (document.fullscreenElement && document.fullscreenElement.tagName === 'VIDEO' && document.fullscreenElement) ||
            document.querySelector('video');
    if (!v) return;
    if (cmd === 'left') seek(v, -10);
    else if (cmd === 'right') seek(v, 10);
    else if (cmd === 'ok') { v.paused ? v.play() : v.pause(); }
  };
})();
