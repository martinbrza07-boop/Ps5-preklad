/* PS5 Preklad – prijímač pre LG webOS.
 * Zobrazuje obraz z HDMI (PS5), české titulky z telefónu a prehráva dabing.
 * Písané pre webOS 6 (Chromium 79) – bez novších JS konštrukcií.
 */
(function () {
  'use strict';

  var PORT = 8765;
  var KEY = { OK: 13, BACK: 461, UP: 38, DOWN: 40, LEFT: 37, RIGHT: 39, RED: 403 };

  var hdmi = document.getElementById('hdmi');
  var subWrap = document.getElementById('subWrap');
  var sub = document.getElementById('sub');
  var dot = document.getElementById('dot');
  var settings = document.getElementById('settings');
  var ipInput = document.getElementById('ip');
  var origBtn = document.getElementById('origBtn');
  var connInfo = document.getElementById('connInfo');

  function load(k, d) { try { var v = localStorage.getItem(k); return v === null ? d : v; } catch (e) { return d; } }
  function save(k, v) { try { localStorage.setItem(k, v); } catch (e) {} }

  var cfg = {
    ip: load('ip', ''),
    port: load('hdmi', '1'),
    showOrig: load('orig', '0') === '1',
    fontSize: parseInt(load('font', '46'), 10) || 46,
    dub: true
  };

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
  function applyFont() { sub.style.fontSize = cfg.fontSize + 'px'; }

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

  /* ---------- Dabing ---------- */
  var queue = [];
  var player = new Audio();
  var playing = false;

  function duck(on) {
    // Pokus stíšiť zvuk hry počas českej reči (nemusí fungovať na každom modeli).
    try { hdmi.volume = on ? 0.35 : 1.0; } catch (e) {}
  }

  function enqueueAudio(url) {
    if (!cfg.dub) return;
    queue.push(url);
    // Ak dabing zaostáva, staré repliky zahodíme – čaká najviac jedna, tá najnovšia.
    while (queue.length > 1) queue.shift();
    if (!playing) playNext();
  }

  function playNext() {
    var url = queue.shift();
    if (!url) { playing = false; duck(false); return; }
    playing = true;
    duck(true);
    player.src = 'http://' + cfg.ip + ':' + PORT + url;
    var p = player.play();
    if (p && p.catch) p.catch(function () { playNext(); });
  }
  player.addEventListener('ended', playNext);
  player.addEventListener('error', playNext);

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
        showSub(m.text, m.orig);
      } else if (m.type === 'clear') {
        clearTimeout(hideTimer);
        hideTimer = setTimeout(hideSub, 600);
      } else if (m.type === 'audio') {
        enqueueAudio(m.url);
      } else if (m.type === 'config') {
        if (m.fontSize) { cfg.fontSize = m.fontSize; save('font', String(cfg.fontSize)); applyFont(); }
        cfg.dub = m.dub !== false;
        if (!cfg.dub) { queue = []; try { player.pause(); } catch (e) {} playing = false; duck(false); }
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
      cfg.ip = ipInput.value.replace(/\s+/g, '');
      save('ip', cfg.ip);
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
    if (k === KEY.OK || k === KEY.RED) { openSettings(); e.preventDefault(); }
    else if (k === KEY.UP) { cfg.fontSize = Math.min(96, cfg.fontSize + 4); save('font', String(cfg.fontSize)); applyFont(); showSub('Veľkosť písma ' + cfg.fontSize); }
    else if (k === KEY.DOWN) { cfg.fontSize = Math.max(24, cfg.fontSize - 4); save('font', String(cfg.fontSize)); applyFont(); showSub('Veľkosť písma ' + cfg.fontSize); }
    else if (k === KEY.BACK) { window.close(); }
  });

  /* ---------- Štart ---------- */
  applyFont();
  hideSub();
  startHdmi();
  if (cfg.ip) { connect(); } else { openSettings(); setConn(false, 'Zadaj IP adresu telefónu.'); }
})();
