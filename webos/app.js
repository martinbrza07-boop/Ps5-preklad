/* PS5 Preklad – prijímač pre LG webOS.
 * Zobrazuje obraz z HDMI (PS5) a české titulky z telefónu.
 * Písané pre webOS 6 (Chromium 79) – bez novších JS konštrukcií.
 */
(function () {
  'use strict';

  var PORT = 8765;
  var TV_VERSION = '1.6.4';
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
    bg: parseInt(load('bg', '72'), 10),
    width: parseInt(load('width', '90'), 10) || 90,
    readPct: parseInt(load('readPct', '120'), 10) || 120,
    minShow: parseFloat(load('minShow', '3')) || 3,
    stack: load('stack', '1') === '1'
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
  /* Každý titulok ostane na obrazovke aspoň tak dlho, ako treba na jeho prečítanie.
   * Keď príde ďalšia replika skôr, predchádzajúca sa posunie vyššie a dočíta sa. */
  var items = [];          // { id, el, minEnd, cleared }
  var ticker = null;
  var bgAlpha = 0.72;

  function applyFont() {
    sub.style.fontSize = cfg.fontSize + 'px';
    subWrap.style.bottom = (isNaN(cfg.pos) ? 7 : cfg.pos) + '%';
    var side = (100 - Math.max(40, Math.min(100, cfg.width))) / 2;
    subWrap.style.left = side + '%';
    subWrap.style.right = side + '%';
    bgAlpha = (isNaN(cfg.bg) ? 72 : cfg.bg) / 100;
    for (var i = 0; i < items.length; i++) styleItem(items[i].el);
  }
  function styleItem(el) {
    el.style.background = 'rgba(0,0,0,' + bgAlpha + ')';
    el.style.textShadow = bgAlpha < 0.3 ? '0 0 6px #000, 0 2px 3px #000, 0 0 2px #000' : '0 2px 4px #000';
  }
  /** Čas na prečítanie: ~15 znakov za sekundu pri 100 %, najmenej minShow sekúnd. */
  function readMs(text) {
    var perChar = 67 * (cfg.readPct / 100);
    return Math.max(cfg.minShow * 1000, 700 + text.length * perChar);
  }
  function fill(el, text, orig) {
    el.textContent = text;
    if (cfg.showOrig && orig) {
      var o = document.createElement('span');
      o.className = 'orig';
      o.textContent = orig;
      el.appendChild(o);
    }
  }
  function removeItem(it) {
    var i = items.indexOf(it);
    if (i >= 0) items.splice(i, 1);
    if (it.el.parentNode) it.el.parentNode.removeChild(it.el);
  }
  function markOld() {
    for (var i = 0; i < items.length; i++) items[i].el.className = (i < items.length - 1) ? 'item old' : 'item';
  }
  function tick() {
    var now = Date.now();
    for (var i = items.length - 1; i >= 0; i--) {
      var it = items[i];
      var last = i === items.length - 1;
      // staršia replika: preč, keď uplynul čas na prečítanie
      // posledná: preč, keď z hry zmizla (clear) a uplynul čas, alebo poistka 8 s navyše
      if ((!last && now >= it.minEnd) || (last && it.cleared && now >= it.minEnd) || now >= it.minEnd + 8000) removeItem(it);
    }
    markOld();
    if (!items.length) { clearInterval(ticker); ticker = null; }
  }
  function ensureTicker() { if (!ticker) ticker = setInterval(tick, 200); }

  function showSub(text, orig, id) {
    var now = Date.now();
    var lastIt = items.length ? items[items.length - 1] : null;
    // Ten istý text už na obrazovke je → len predĺžime jeho čas (žiadne zdvojenie).
    for (var k = 0; k < items.length; k++) {
      if (items[k].text === text) {
        items[k].minEnd = Math.max(items[k].minEnd, now + readMs(text) * 0.5);
        items[k].cleared = false;
        if (id) items[k].id = id;
        return;
      }
    }
    if (id && lastIt && lastIt.id === id) {
      // tá istá replika (napr. presnejší AI preklad) – len vymeníme text a predĺžime čas
      fill(lastIt.el, text, orig);
      lastIt.text = text;
      lastIt.minEnd = Math.max(lastIt.minEnd, now + readMs(text) * 0.6);
      return;
    }
    var el = document.createElement('div');
    el.className = 'item';
    styleItem(el);
    fill(el, text, orig);
    var it = { id: id, text: text, el: el, minEnd: now + readMs(text), cleared: false };
    // bez skladania: predchádzajúcu nahradí hneď
    if (!cfg.stack) { while (items.length) removeItem(items[0]); }
    items.push(it);
    sub.appendChild(el);
    while (items.length > 2) removeItem(items[0]);
    markOld();
    subWrap.className = '';
    ensureTicker();
  }
  function clearSubs() {
    for (var i = 0; i < items.length; i++) items[i].cleared = true;
    ensureTicker();
  }
  function hideSub() { while (items.length) removeItem(items[0]); }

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
  function closeOverlay(silent) {
    if (!overlayOpen()) return;
    overlay.className = 'hidden'; overlay.innerHTML = '';
    if (silent || !cfg.ip) return;
    try {
      var x = new XMLHttpRequest();
      x.open('GET', 'http://' + cfg.ip + ':' + PORT + '/overlay-closed', true);
      x.send();
    } catch (e) {}
  }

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
        showSub(m.text, m.orig, m.id);
      } else if (m.type === 'overlay') {
        renderOverlay(m.items || []);
      } else if (m.type === 'overlayClose') {
        hideToast();
        closeOverlay(true);
      } else if (m.type === 'overlayBusy') {
        showToast('Prekladám obrazovku…', 8000);
      } else if (m.type === 'overlayError') {
        showToast(m.text || 'Preklad obrazovky zlyhal', 4000);
      } else if (m.type === 'clear') {
        clearSubs();
      } else if (m.type === 'config') {
        if (m.fontSize) { cfg.fontSize = m.fontSize; save('font', String(cfg.fontSize)); }
        if (typeof m.pos === 'number') { cfg.pos = m.pos; save('pos', String(cfg.pos)); }
        applyFont();
        if (typeof m.bg === 'number') { cfg.bg = m.bg; save('bg', String(cfg.bg)); }
        if (typeof m.orig === 'boolean') { cfg.showOrig = m.orig; save('orig', cfg.showOrig ? '1' : '0'); }
        if (typeof m.width === 'number') { cfg.width = m.width; save('width', String(cfg.width)); }
        if (typeof m.readPct === 'number') { cfg.readPct = m.readPct; save('readPct', String(cfg.readPct)); }
        if (typeof m.minShow === 'number') { cfg.minShow = m.minShow; save('minShow', String(cfg.minShow)); }
        if (typeof m.stack === 'boolean') { cfg.stack = m.stack; save('stack', cfg.stack ? '1' : '0'); }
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
    if (vi) vi.textContent = 'Verzia ' + TV_VERSION + ' (' + (window.PS5P_SOURCE || 'vstavaná') + ') · ' + ssInfo + (hdmiRestarts ? ' · HDMI obnovené ' + hdmiRestarts + '×' : '');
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

  /* ---------- Šetrič obrazovky ----------
   * LG nezapína šetrič, kým beží video na celej obrazovke. Obraz z HDMI sa ale
   * môže zastaviť (zmena rozlíšenia/HDR na PS5, krátky výpadok signálu) a TV
   * potom aplikáciu považuje za nečinnú. Preto ho strážime a hneď znova spúšťame.
   * Navyše skúsime TV priamo požiadať, aby šetrič nezapínala. */
  var ssInfo = 'šetrič: –', ssKeep = [], hdmiRestarts = 0;
  function lunaCall(uri, params, cb) {
    if (typeof PalmServiceBridge === 'undefined') return null;
    try {
      var b = new PalmServiceBridge();
      b.onservicecallback = function (msg) {
        var r; try { r = JSON.parse(msg); } catch (e) { r = {}; }
        if (cb) cb(r);
      };
      b.call(uri, JSON.stringify(params || {}));
      ssKeep.push(b); if (ssKeep.length > 20) ssKeep.splice(1, 1);
      return b;
    } catch (e) { return null; }
  }
  function blockScreenSaver() {
    var name = 'sk.ps5preklad.tv';
    var b = lunaCall('luna://com.webos.service.tvpower/power/registerScreenSaverRequest',
      { subscribe: true, clientName: name }, function (r) {
        if (!r || r.returnValue === false) {
          ssInfo = 'šetrič: TV nedovolila (' + ((r && (r.errorText || r.errorCode)) || '?') + ')';
          return;
        }
        if (r.timestamp !== undefined) {
          lunaCall('luna://com.webos.service.tvpower/power/responseScreenSaverRequest',
            { clientName: name, ack: false, timestamp: r.timestamp });
          ssInfo = 'šetrič: odmietnutý';
        } else {
          ssInfo = 'šetrič: strážený';
        }
      });
    if (!b) ssInfo = 'šetrič: nedostupné';
  }
  function hdmiWatch() {
    var bad = hdmi.paused || hdmi.ended || hdmi.error || hdmi.readyState === 0;
    if (bad) { hdmiRestarts++; startHdmi(); }
  }
  var restartTimer = null;
  function restartSoon() {
    clearTimeout(restartTimer);
    restartTimer = setTimeout(hdmiWatch, 1500);
  }
  ['ended', 'error', 'stalled', 'emptied', 'pause', 'abort'].forEach(function (ev) {
    hdmi.addEventListener(ev, restartSoon);
  });
  document.addEventListener('visibilitychange', function () { if (!document.hidden) restartSoon(); });
  setInterval(hdmiWatch, 5000);

  /* ---------- Štart ---------- */
  blockScreenSaver();
  applyFont();
  hideSub();
  startHdmi();
  if (cfg.ip) { connect(); } else { openSettings(); setConn(false, 'Zadaj IP adresu telefónu.'); }
})();
