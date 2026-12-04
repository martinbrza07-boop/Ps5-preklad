/* PS5 Preklad – prijímač pre LG webOS.
 * Zobrazuje obraz z HDMI (PS5) a české titulky z telefónu.
 * Písané pre webOS 6 (Chromium 79) – bez novších JS konštrukcií.
 */
(function () {
  'use strict';

  var PORT = 8765;
  var TV_VERSION = '1.4.0';
  var KEY = { OK: 13, BACK: 461, UP: 38, DOWN: 40, LEFT: 37, RIGHT: 39, RED: 403 };

  var hdmi = document.getElementById('hdmi');
  var subWrap = document.getElementById('subWrap');
  var sub = document.getElementById('sub');
  var dot = document.getElementById('dot');
  var settings = document.getElementById('settings');
  var ipInput = document.getElementById('ip');
  var origBtn = document.getElementById('origBtn');
  var connInfo = document.getElementById('connInfo');
  var overlay = document.getElementById('overlay');
  var toast = document.getElementById('toast');

  function load(k, d) { try { var v = localStorage.getItem(k); return v === null ? d : v; } catch (e) { return d; } }
  function save(k, v) { try { localStorage.setItem(k, v); } catch (e) {} }

  var cfg = {
    ip: load('ip', ''),
    port: load('hdmi', '1'),
    showOrig: load('orig', '0') === '1',
    fontSize: parseInt(load('font', '46'), 10) || 46,
    pos: parseInt(load('pos', '7'), 10),
    bg: parseInt(load('bg', '72'), 10)
  };
  var lastId = 0;

  /* ---------- HDMI obraz ---------- */
  function startHdmi() {
    while (hdmi.firstChild) hdmi.removeChild(hdmi.firstChild);
    var s = document.createElement('source');
    s.setAttribute('type', 'service/webos-external');
    s.setAttribute('src', 'ext://hdmi:' + cfg.port);
    hdmi.appendChild(s);
    hdmi.load();
    var p = hdmi.play();
    if (p && p.catch) p.catch(function () {});
  }

  /* ---------- Titulky ---------- */
  var hideTimer = null;
  function applyFont() {
    sub.style.fontSize = cfg.fontSize + 'px';
    subWrap.style.bottom = (isNaN(cfg.pos) ? 7 : cfg.pos) + '%';
    var a = (isNaN(cfg.bg) ? 72 : cfg.bg) / 100;
    sub.style.background = 'rgba(0,0,0,' + a + ')';
    sub.style.textShadow = a < 0.3 ? '0 0 6px #000, 0 2px 3px #000, 0 0 2px #000' : '0 2px 4px #000';
  }

  function showSub(text, orig) {
    sub.textContent = text;
    if (cfg.showOrig && orig) {
      var o = document.createElement('span');
      o.className = 'orig';
      o.textContent = orig;
      sub.appendChild(o);
    }
    subWrap.className = '';
    clearTimeout(hideTimer);
    // Pojistka: titulok zmizne sám, ak by neprišla správa „clear“.
    hideTimer = setTimeout(hideSub, Math.max(5000, text.length * 90 + 2500));
  }
  function hideSub() { subWrap.className = 'off'; }

  /* ---------- Preklad celej obrazovky ---------- */
  var toastTimer = null;
  function showToast(text, ms) {
    toast.textContent = text;
    toast.className = '';
    clearTimeout(toastTimer);
    if (ms) toastTimer = setTimeout(function () { toast.className = 'hidden'; }, ms);
  }
  function hideToast() { clearTimeout(toastTimer); toast.className = 'hidden'; }

  function overlayOpen() { return overlay.className !== 'hidden'; }
  function closeOverlay() { overlay.className = 'hidden'; overlay.innerHTML = ''; }

  function requestScan() {
    if (overlayOpen()) { closeOverlay(); return; }
    if (!cfg.ip) { openSettings(); return; }
    showToast('Prekladám obrazovku…', 8000);
    var x = new XMLHttpRequest();
    x.open('GET', 'http://' + cfg.ip + ':' + PORT + '/scan', true);
    x.onerror = function () { showToast('Telefón nedostupný', 3000); };
    x.send();
  }

  function renderOverlay(items) {
    overlay.innerHTML = '';
    var W = window.innerWidth || 1920, H = window.innerHeight || 1080;
    for (var i = 0; i < items.length; i++) {
      var it = items[i];
      var d = document.createElement('div');
      d.className = 'ov';
      d.textContent = it.t;
      var lines = Math.max(1, it.lines || 1);
      var linePx = it.h * H / lines;
      var font = Math.max(18, Math.min(54, Math.round(linePx * 0.8)));
      d.style.fontSize = font + 'px';
      var left = it.x * W, top = it.y * H;
      var minW = it.w * W;
      var maxW = Math.max(minW * 1.15, W * 0.3);
      if (left + maxW > W - 10) maxW = Math.max(minW, W - 10 - left);
      d.style.left = Math.round(left - 6) + 'px';
      d.style.top = Math.round(top - 4) + 'px';
      d.style.minWidth = Math.round(minW + 12) + 'px';
      d.style.maxWidth = Math.round(maxW + 12) + 'px';
      overlay.appendChild(d);
    }
    var b = document.createElement('div');
    b.className = 'banner';
    b.textContent = 'Preklad obrazovky · OK = zavrieť';
    overlay.appendChild(b);
    overlay.className = '';
    hideToast();
  }

  /* ---------- Spojenie s telefónom ---------- */
  var es = null;
  var connected = false;

  function setConn(ok, msg) {
    connected = ok;
    dot.className = ok ? 'ok' : '';
    connInfo.textContent = msg;
  }

  function connect() {
    if (es) { es.close(); es = null; }
    if (!cfg.ip) { setConn(false, 'Zadaj IP adresu telefónu.'); return; }
    setConn(false, 'Pripájam sa k ' + cfg.ip + '…');
    es = new EventSource('http://' + cfg.ip + ':' + PORT + '/events');
    es.onopen = function () { setConn(true, 'Pripojené k telefónu ✔'); };
    es.onerror = function () { setConn(false, 'Telefón nedostupný – beží aplikácia a ste na rovnakej Wi-Fi?'); };
    es.onmessage = function (ev) {
      var m;
      try { m = JSON.parse(ev.data); } catch (e) { return; }
      if (m.type === 'sub') {
        // Staršia replika (napr. neskorý AI preklad) nesmie prepísať novšiu.
        if (m.id < lastId) return;
        lastId = m.id;
        showSub(m.text, m.orig);
      } else if (m.type === 'overlay') {
        renderOverlay(m.items || []);
      } else if (m.type === 'overlayBusy') {
        showToast('Prekladám obrazovku…', 8000);
      } else if (m.type === 'overlayError') {
        showToast(m.text || 'Preklad obrazovky zlyhal', 4000);
      } else if (m.type === 'clear') {
        clearTimeout(hideTimer);
        hideTimer = setTimeout(hideSub, 600);
      } else if (m.type === 'config') {
        if (m.fontSize) { cfg.fontSize = m.fontSize; save('font', String(cfg.fontSize)); }
        if (typeof m.pos === 'number') { cfg.pos = m.pos; save('pos', String(cfg.pos)); }
        applyFont();
        if (typeof m.bg === 'number') { cfg.bg = m.bg; save('bg', String(cfg.bg)); }
        if (typeof m.orig === 'boolean') { cfg.showOrig = m.orig; save('orig', cfg.showOrig ? '1' : '0'); }
        applyFont();
      }
    };
  }

  /* ---------- Nastavenia a ovládanie ---------- */
  function navItems() { return Array.prototype.slice.call(settings.querySelectorAll('.nav')); }
  var focusIdx = 0;
  function focusAt(i) {
    var items = navItems();
    focusIdx = (i + items.length) % items.length;
    items[focusIdx].focus();
  }
  function refreshSettings() {
    ipInput.value = cfg.ip;
    var btns = settings.querySelectorAll('.hdmiBtn');
    for (var i = 0; i < btns.length; i++) {
      btns[i].className = 'nav hdmiBtn' + (btns[i].getAttribute('data-port') === cfg.port ? ' sel' : '');
    }
    origBtn.textContent = 'Anglický originál: ' + (cfg.showOrig ? 'zap.' : 'vyp.');
    var vi = document.getElementById('verInfo');
    if (vi) vi.textContent = 'Verzia ' + TV_VERSION + ' (' + (window.PS5P_SOURCE || 'vstavaná') + ')';
  }
  function openSettings() {
    refreshSettings();
    settings.className = '';
    focusAt(0);
  }
  function closeSettings() {
    settings.className = 'hidden';
    if (document.activeElement) document.activeElement.blur();
  }
  function settingsOpen() { return settings.className !== 'hidden'; }

  settings.addEventListener('click', function (e) {
    var t = e.target;
    if (t.classList.contains('hdmiBtn')) {
      cfg.port = t.getAttribute('data-port'); save('hdmi', cfg.port); refreshSettings(); startHdmi();
    } else if (t === origBtn) {
      cfg.showOrig = !cfg.showOrig; save('orig', cfg.showOrig ? '1' : '0'); refreshSettings();
    } else if (t.id === 'saveBtn') {
      var newIp = ipInput.value.replace(/\s+/g, '');
      var changed = newIp !== cfg.ip;
      cfg.ip = newIp;
      save('ip', cfg.ip);
      // Nová adresa telefónu → reštart, aby sa načítala najnovšia verzia z telefónu.
      if (changed && newIp) { location.reload(); return; }
      connect();
      closeSettings();
    } else if (t.id === 'exitBtn') {
      window.close();
    }
  });

  document.addEventListener('keydown', function (e) {
    var k = e.keyCode;
    if (settingsOpen()) {
      var onInput = document.activeElement === ipInput;
      if (k === KEY.DOWN || (k === KEY.RIGHT && !onInput)) { focusAt(focusIdx + 1); e.preventDefault(); }
      else if (k === KEY.UP || (k === KEY.LEFT && !onInput)) { focusAt(focusIdx - 1); e.preventDefault(); }
      else if (k === KEY.OK && !onInput) { document.activeElement.click(); e.preventDefault(); }
      else if (k === KEY.BACK) { if (cfg.ip) closeSettings(); e.preventDefault(); }
      return;
    }
    if (k === KEY.OK) { requestScan(); e.preventDefault(); }
    else if (k === KEY.RED) { openSettings(); e.preventDefault(); }
    else if (k === KEY.UP) { cfg.fontSize = Math.min(96, cfg.fontSize + 4); save('font', String(cfg.fontSize)); applyFont(); showSub('Veľkosť písma ' + cfg.fontSize); }
    else if (k === KEY.DOWN) { cfg.fontSize = Math.max(24, cfg.fontSize - 4); save('font', String(cfg.fontSize)); applyFont(); showSub('Veľkosť písma ' + cfg.fontSize); }
    else if (k === KEY.BACK) { if (overlayOpen()) closeOverlay(); else openSettings(); e.preventDefault(); }
  });

  /* ---------- Štart ---------- */
  applyFont();
  hideSub();
  startHdmi();
  if (cfg.ip) { connect(); } else { openSettings(); setConn(false, 'Zadaj IP adresu telefónu.'); }
})();
