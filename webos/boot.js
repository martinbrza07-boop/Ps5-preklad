/* PS5 Preklad – zavádzač pre LG webOS.
 * Ak TV pozná IP adresu telefónu, načíta si z neho najnovšiu verziu aplikácie
 * (telefón ju má pribalenú). TV aplikáciu tak netreba znova nahrávať cez počítač –
 * stačí aktualizovať telefón. Ak telefón nie je dostupný, použije sa vstavaná verzia.
 */
(function () {
  'use strict';
  var PORT = 8765;
  var ip = null;
  try { ip = localStorage.getItem('ip'); } catch (e) {}

  function addScript(src, onerror) {
    var s = document.createElement('script');
    s.src = src;
    if (onerror) s.onerror = onerror;
    document.body.appendChild(s);
  }
  function loadLocal() {
    window.PS5P_SOURCE = 'vstavaná';
    addScript('app.js');
  }
  // Ak sa verzia z telefónu nedávno nepodarilo spustiť, použijeme vstavanú (bez nekonečného reštartovania).
  var failedAt = 0;
  try { failedAt = parseInt(localStorage.getItem('bootFail') || '0', 10); } catch (e) {}
  if (!ip || Date.now() - failedAt < 120000) { loadLocal(); return; }

  var base = 'http://' + ip + ':' + PORT + '/tv/';
  var done = false;
  var timer = setTimeout(function () { if (!done) { done = true; loadLocal(); } }, 2500);

  var x = new XMLHttpRequest();
  x.open('GET', base + 'index.html?t=' + Date.now(), true);
  x.onload = function () {
    if (done) return;
    done = true;
    clearTimeout(timer);
    if (x.status !== 200) { loadLocal(); return; }
    try {
      var doc = new DOMParser().parseFromString(x.responseText, 'text/html');
      var scripts = doc.body.querySelectorAll('script');
      for (var i = 0; i < scripts.length; i++) scripts[i].parentNode.removeChild(scripts[i]);
      document.body.innerHTML = doc.body.innerHTML;
      var links = document.querySelectorAll('link[rel="stylesheet"]');
      for (var j = 0; j < links.length; j++) links[j].href = base + 'style.css?t=' + Date.now();
      window.PS5P_SOURCE = 'z telefónu';
      addScript(base + 'app.js?t=' + Date.now(), function () {
        try { localStorage.setItem('bootFail', String(Date.now())); } catch (e) {}
        location.reload();
      });
    } catch (e) {
      loadLocal();
    }
  };
  x.onerror = function () { if (!done) { done = true; clearTimeout(timer); loadLocal(); } };
  x.send();
})();
