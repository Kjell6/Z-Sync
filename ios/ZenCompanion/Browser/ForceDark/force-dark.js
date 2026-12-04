// "Force dark mode" for the mini-browser. Runs right after darkreader.js in
// the top document. It defines `window.__zsForceDark(active)`; the app calls
// it once at document start and again whenever the setting or the device's
// appearance changes. A site that is already dark keeps its own look: Dark
// Reader stays off (or is turned off again) on it.
//
// Android copy: android/app/src/main/assets/force-dark/force-dark.js (identical).
(function () {
  try {
    if (window.self !== window.top) return;
  } catch (e) {
    return;
  }
  if (window.__zsForceDark) return;
  var DR = window.__zsDarkReader;
  if (!DR) return;
  try {
    DR.setFetchMethod(window.fetch.bind(window));
  } catch (e) {}

  var THEME = { mode: 1, brightness: 100, contrast: 100, sepia: 0 };
  var wanted = false; // what the app asks for
  var ownDark = false; // the site turned out to be dark by itself

  function parse(color) {
    var m = /rgba?\(([^)]+)\)/.exec(color || '');
    if (!m) return null;
    var p = m[1].split(/[\s,\/]+/).filter(Boolean).map(parseFloat);
    return { r: p[0], g: p[1], b: p[2], a: p.length > 3 ? p[3] : 1 };
  }

  function luminance(c) {
    function ch(v) {
      v /= 255;
      return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }
    return 0.2126 * ch(c.r) + 0.7152 * ch(c.g) + 0.0722 * ch(c.b);
  }

  // The page's own background, with Dark Reader's sheets switched off for
  // the read. Synchronous, so nothing paints in between.
  function siteIsDark() {
    var root = document.documentElement;
    if (!root || !document.body) return false;
    var off = [];
    var nodes = document.querySelectorAll('style.darkreader, link.darkreader');
    for (var i = 0; i < nodes.length; i++) {
      var sheet = nodes[i].sheet;
      if (sheet && !sheet.disabled) {
        sheet.disabled = true;
        off.push(sheet);
      }
    }
    var adopted = null;
    if (document.adoptedStyleSheets && document.adoptedStyleSheets.length) {
      adopted = document.adoptedStyleSheets;
      try {
        document.adoptedStyleSheets = [];
      } catch (e) {
        adopted = null;
      }
    }
    var dark = false;
    try {
      var bg = null;
      var layers = [document.body, root];
      for (var j = 0; j < layers.length; j++) {
        var c = parse(getComputedStyle(layers[j]).backgroundColor);
        if (c && c.a > 0.5) {
          bg = c;
          break;
        }
      }
      if (bg) {
        dark = luminance(bg) < 0.2;
      } else {
        // No background of its own: the canvas, dark only with a dark scheme.
        var scheme = getComputedStyle(root).colorScheme || '';
        dark =
          /dark/.test(scheme) &&
          (!/light/.test(scheme) || window.matchMedia('(prefers-color-scheme: dark)').matches);
      }
    } catch (e) {}
    if (adopted) {
      try {
        document.adoptedStyleSheets = adopted;
      } catch (e) {}
    }
    for (var k = 0; k < off.length; k++) off[k].disabled = false;
    return dark;
  }

  function check() {
    if (!wanted || ownDark || !document.body) return;
    if (siteIsDark()) {
      ownDark = true;
      DR.disable();
    }
  }

  window.__zsForceDark = function (active) {
    wanted = !!active;
    if (!wanted) {
      DR.disable();
      return;
    }
    // Ask again on every switch-on: the site's look may follow the device.
    ownDark = false;
    if (document.readyState !== 'loading' && siteIsDark()) {
      ownDark = true;
      DR.disable();
      return;
    }
    enableWhenReady();
  };

  // Dark Reader needs a <head>; at document start there is none yet. The
  // head comes before anything paints, so waiting for it shows no flash.
  var waiting = null;
  function enableWhenReady() {
    if (document.head) {
      if (wanted && !ownDark) DR.enable(THEME);
      return;
    }
    if (waiting) return;
    waiting = new MutationObserver(function () {
      if (!document.head) return;
      waiting.disconnect();
      waiting = null;
      enableWhenReady();
    });
    waiting.observe(document, { childList: true, subtree: true });
  }

  document.addEventListener('DOMContentLoaded', check);
  window.addEventListener('load', check);
})();
