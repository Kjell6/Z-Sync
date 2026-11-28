/* Source: scripts/page-translation in the Z-Sync repository.
   Do not edit this copy. */
/*
 * Shared page translation script for Z-Sync.
 *
 * Collects sentence-level text and attribute values from a web page, writes
 * translations back in place, restores the originals, and reports text the
 * page adds or changes while it is translated.
 *
 * Runs in an isolated WKContentWorld on iOS and in the page world on Android.
 * Plain ES2019, no dependencies. Evaluating it twice keeps one instance.
 *
 * All state lives in this closure. Nothing is stored on window (except the
 * frozen API object) or on DOM nodes as properties.
 *
 * Units
 * -----
 * A unit is either a "run" of consecutive text nodes, one attribute value, or
 * the document title. A run groups text nodes that share the nearest
 * non-inline ancestor and are separated only by inline formatting elements
 * (b, strong, i, em, u, s, small, mark, sub, sup, span, abbr, cite, q, font,
 * time, data, bdi, bdo). Links, buttons, labels, line breaks, images and
 * block-level elements all end a run.
 *
 * Identity
 * --------
 * A run keeps its id while its text node set is stable. When the page replaces
 * translated text, the stored original for that node is replaced and the unit
 * is re-emitted with the same id. Removing every node of a run frees its id.
 *
 * The original of a run is kept per text node (nodeOriginal), not per run, so
 * regrouping the nodes of a translated run (for example when the page inserts
 * a line break) still restores every node's own original text.
 *
 * Own writes
 * ----------
 * Every value this script writes is recorded before it is written
 * (writtenText / writtenAttr / writtenTitle). A unit whose current value still
 * equals what was written keeps its stored original, so the observer does not
 * echo translations back to native. A page that writes something else to a
 * translated node or attribute replaces that original. A node the page changes
 * before this script ever wrote to it also takes its live value as original.
 * Restore only undoes values that still equal this script's last write; page
 * edits and removed attributes are left alone.
 *
 * Interface
 * ---------
 * start() -> { lang, sample, units: [{ id, text }] }
 * apply(results) -> number written. Each result is { id, text, source? }.
 *   source is the text the translation was made from. When it is a string and
 *   no longer matches the unit's current text, that result is stale and is
 *   skipped. Omitting source keeps the old behaviour: always write.
 * restore() -> number of units visited.
 */
(function () {
  "use strict";

  if ("__zTranslate" in window) {
    return;
  }

  var DEFAULT_MAX_UNITS = 20000;
  var MESSAGE_BATCH = 200;
  var DEBOUNCE_MS = 400;
  var SAMPLE_LIMIT = 6000;
  var LETTER = /\p{L}/u;

  var INLINE = wordSet(
    "b strong i em u s small mark sub sup span abbr cite q font time data bdi bdo"
  );
  var SKIP = wordSet(
    "script style noscript template code pre textarea input select option svg " +
      "math kbd samp var iframe canvas"
  );
  var ATTRIBUTES = ["title", "alt", "placeholder", "aria-label"];

  var registry = new Map();
  var nodeToUnit = new WeakMap();
  var attrUnits = new WeakMap();
  var nodeOriginal = new WeakMap();
  var writtenText = new WeakMap();
  var writtenAttr = new WeakMap();
  var titleUnit = null;
  var writtenTitle = null;

  var nextId = 1;
  var cap = DEFAULT_MAX_UNITS;
  var active = false;
  var observer = null;
  var timer = null;
  var lastUrl = window.location.href;

  function wordSet(words) {
    var set = Object.create(null);
    var parts = words.split(" ");
    for (var i = 0; i < parts.length; i++) {
      if (parts[i]) {
        set[parts[i]] = true;
      }
    }
    return set;
  }

  function tagOf(element) {
    return element.tagName ? element.tagName.toLowerCase() : "";
  }

  function isEditable(element) {
    var raw = element.getAttribute("contenteditable");
    if (raw !== null) {
      var value = raw.toLowerCase();
      if (value === "" || value === "true" || value === "plaintext-only") {
        return true;
      }
    }
    return element.isContentEditable === true;
  }

  function isSkipped(element) {
    if (SKIP[tagOf(element)]) {
      return true;
    }
    if ((element.getAttribute("translate") || "").toLowerCase() === "no") {
      return true;
    }
    if (element.classList && element.classList.contains("notranslate")) {
      return true;
    }
    return isEditable(element);
  }

  function attributesSkipped(element) {
    if ((element.getAttribute("translate") || "").toLowerCase() === "no") {
      return true;
    }
    if (element.classList && element.classList.contains("notranslate")) {
      return true;
    }
    return isEditable(element);
  }

  function collectAttributes(element, out) {
    if (attributesSkipped(element)) {
      return;
    }
    for (var i = 0; i < ATTRIBUTES.length; i++) {
      var name = ATTRIBUTES[i];
      var value = element.getAttribute(name);
      if (value !== null && value.trim() !== "") {
        out.push({ kind: "attr", element: element, name: name, value: value });
      }
    }
    if (tagOf(element) === "input") {
      var type = (element.getAttribute("type") || "").toLowerCase();
      // A named submit/button/reset input submits its value with the form, so
      // translating it would change what the form sends. Unnamed ones only
      // show the value and are safe to translate.
      var inputName = element.getAttribute("name");
      // A whitespace-only name is still submitted, so only "" counts as unnamed.
      var named = inputName !== null && inputName !== "";
      if (!named && (type === "button" || type === "submit" || type === "reset")) {
        var text = element.getAttribute("value");
        if (text !== null && text.trim() !== "") {
          out.push({ kind: "attr", element: element, name: "value", value: text });
        }
      }
    }
  }

  /**
   * Walks the document in order and returns descriptors for every candidate
   * unit. A run is flushed whenever an element that is not inline formatting
   * is entered or left, so runs never span links, buttons, line breaks or
   * blocks. Skipped subtrees are not entered at all.
   */
  function scan() {
    var out = [];
    var run = null;

    function flush() {
      if (run && run.length) {
        out.push({ kind: "run", nodes: run });
      }
      run = null;
    }

    function addText(node) {
      if (!run) {
        run = [];
      }
      run.push(node);
    }

    function walk(element) {
      var children = element.childNodes;
      for (var i = 0; i < children.length; i++) {
        var child = children[i];
        if (child.nodeType === 3) {
          addText(child);
          continue;
        }
        if (child.nodeType !== 1) {
          continue;
        }
        collectAttributes(child, out);
        if (isSkipped(child)) {
          flush();
          continue;
        }
        if (INLINE[tagOf(child)]) {
          walk(child);
          continue;
        }
        flush();
        walk(child);
        flush();
      }
    }

    var root = document.body || document.documentElement;
    if (root) {
      if (root === document.body) {
        collectAttributes(root, out);
      }
      walk(root);
    }
    flush();
    return out;
  }

  function newUnit(kind) {
    var unit = {
      id: nextId++,
      kind: kind,
      text: "",
      lastEmitted: null,
      translated: false
    };
    if (kind === "run") {
      unit.nodes = [];
      unit.originals = [];
    }
    registry.set(unit.id, unit);
    return unit;
  }

  function dropUnit(unit) {
    if (!unit) {
      return;
    }
    registry.delete(unit.id);
    if (unit.kind === "run") {
      for (var i = 0; i < unit.nodes.length; i++) {
        if (nodeToUnit.get(unit.nodes[i]) === unit) {
          nodeToUnit.delete(unit.nodes[i]);
        }
      }
    } else if (unit.kind === "attr") {
      var map = attrUnits.get(unit.element);
      if (map && map[unit.name] === unit) {
        delete map[unit.name];
      }
    } else if (unit === titleUnit) {
      titleUnit = null;
    }
  }

  function result(unit, isNew, text) {
    var emit = (isNew || text !== unit.lastEmitted) && text !== "" && LETTER.test(text);
    if (emit) {
      unit.lastEmitted = text;
      unit.translated = false;
    }
    if (isNew && !emit) {
      dropUnit(unit);
      return null;
    }
    return { unit: unit, emit: emit };
  }

  function syncRun(nodes) {
    var owners = [];
    var primary = null;
    var originals = [];
    var i;

    for (i = 0; i < nodes.length; i++) {
      var node = nodes[i];
      var owner = nodeToUnit.get(node) || null;
      owners.push(owner);
      if (owner && !primary) {
        primary = owner;
      }
      var live = node.nodeValue;
      var stored = nodeOriginal.get(node);
      var written = writtenText.get(node);
      // Keep a node's stored original only while it still holds our last write.
      // Anything else, including a change made before we ever wrote to it, is
      // the page's new text and becomes the original.
      var original;
      if (stored !== undefined && written !== undefined && live === written) {
        original = stored;
      } else {
        original = live;
        nodeOriginal.set(node, live);
      }
      originals.push(original);
    }

    var isNew = false;
    if (!primary) {
      // Test the originals, not the live text: splitting a translated run can
      // leave a node holding only our emptied write while its original still
      // has words.
      if (registry.size >= cap || !LETTER.test(originals.join(""))) {
        return null;
      }
      primary = newUnit("run");
      isNew = true;
    }

    for (i = 0; i < owners.length; i++) {
      if (owners[i] && owners[i] !== primary) {
        dropUnit(owners[i]);
      }
    }

    var previousNodes = primary.nodes;
    primary.nodes = nodes.slice();
    primary.originals = originals;
    for (i = 0; i < nodes.length; i++) {
      nodeToUnit.set(nodes[i], primary);
    }
    for (i = 0; i < previousNodes.length; i++) {
      if (nodeToUnit.get(previousNodes[i]) === primary && nodes.indexOf(previousNodes[i]) < 0) {
        nodeToUnit.delete(previousNodes[i]);
      }
    }

    var text = originals.join("").trim();
    primary.text = text;
    return result(primary, isNew, text);
  }

  function syncAttr(element, name, value) {
    var map = attrUnits.get(element);
    var unit = map ? map[name] : null;
    var isNew = false;

    if (!unit) {
      if (registry.size >= cap) {
        return null;
      }
      unit = newUnit("attr");
      unit.element = element;
      unit.name = name;
      unit.original = value;
      if (!map) {
        map = Object.create(null);
        attrUnits.set(element, map);
      }
      map[name] = unit;
      isNew = true;
    } else {
      var writtenMap = writtenAttr.get(element);
      var written = writtenMap ? writtenMap[name] : undefined;
      // Keep our stored original only while the attribute still holds what we
      // wrote. Anything else is the page's new text.
      unit.original = written !== undefined && value === written ? unit.original : value;
    }

    var text = unit.original.trim();
    unit.text = text;
    return result(unit, isNew, text);
  }

  function syncTitle() {
    var value = document.title || "";
    var isNew = false;

    if (!titleUnit) {
      if (registry.size >= cap || !LETTER.test(value)) {
        return null;
      }
      titleUnit = newUnit("title");
      titleUnit.original = value;
      isNew = true;
    } else {
      titleUnit.original =
        writtenTitle !== null && value === writtenTitle ? titleUnit.original : value;
    }

    var text = titleUnit.original.trim();
    titleUnit.text = text;
    return result(titleUnit, isNew, text);
  }

  function collect(posting) {
    var ordered = [];
    var changed = [];

    var title = syncTitle();
    if (title) {
      ordered.push(title.unit);
      if (title.emit) {
        changed.push(title.unit);
      }
    }

    var descriptors = scan();
    for (var i = 0; i < descriptors.length; i++) {
      var descriptor = descriptors[i];
      var entry;
      if (descriptor.kind === "run") {
        entry = syncRun(descriptor.nodes);
      } else {
        entry = syncAttr(descriptor.element, descriptor.name, descriptor.value);
      }
      if (entry) {
        ordered.push(entry.unit);
        if (entry.emit) {
          changed.push(entry.unit);
        }
      }
    }

    if (posting) {
      sendUnits(changed);
    }
    return ordered;
  }

  function sendUnits(units) {
    for (var start = 0; start < units.length; start += MESSAGE_BATCH) {
      var batch = [];
      for (var i = start; i < start + MESSAGE_BATCH && i < units.length; i++) {
        batch.push({ id: units[i].id, text: units[i].text });
      }
      if (batch.length) {
        post({ type: "units", units: batch });
      }
    }
  }

  function post(message) {
    try {
      var webkit = window.webkit;
      if (
        webkit &&
        webkit.messageHandlers &&
        webkit.messageHandlers.zTranslate &&
        typeof webkit.messageHandlers.zTranslate.postMessage === "function"
      ) {
        webkit.messageHandlers.zTranslate.postMessage(message);
        return;
      }
      if (window.zTranslate && typeof window.zTranslate.postMessage === "function") {
        window.zTranslate.postMessage(JSON.stringify(message));
      }
    } catch (error) {
      // No bridge on this page; nothing to report to.
    }
  }

  function checkRoute() {
    var url = window.location.href;
    if (url !== lastUrl) {
      lastUrl = url;
      post({ type: "route", url: url });
    }
  }

  function prune() {
    var dead = [];
    registry.forEach(function (unit) {
      if (unit.kind === "run") {
        var live = false;
        for (var i = 0; i < unit.nodes.length; i++) {
          if (unit.nodes[i].isConnected) {
            live = true;
            break;
          }
        }
        if (!live) {
          dead.push(unit);
        }
      } else if (unit.kind === "attr") {
        if (!unit.element.isConnected || unit.element.getAttribute(unit.name) === null) {
          dead.push(unit);
        }
      }
    });
    for (var i = 0; i < dead.length; i++) {
      dropUnit(dead[i]);
    }
  }

  function flush() {
    timer = null;
    if (!active || document.hidden) {
      return;
    }
    checkRoute();
    prune();
    collect(true);
  }

  function schedule() {
    if (timer === null) {
      timer = window.setTimeout(flush, DEBOUNCE_MS);
    }
  }

  function onMutations() {
    schedule();
  }

  function onVisibilityChange() {
    if (document.hidden) {
      return;
    }
    if (timer !== null) {
      window.clearTimeout(timer);
      timer = null;
    }
    flush();
  }

  function onRouteChange() {
    if (active) {
      checkRoute();
    }
  }

  function installObserver() {
    if (observer || !document.documentElement) {
      return;
    }
    observer = new MutationObserver(onMutations);
    observer.observe(document.documentElement, {
      childList: true,
      subtree: true,
      characterData: true,
      attributes: true,
      attributeFilter: ["title", "alt", "placeholder", "aria-label", "value"]
    });
    window.addEventListener("popstate", onRouteChange);
    window.addEventListener("hashchange", onRouteChange);
    document.addEventListener("visibilitychange", onVisibilityChange);
  }

  function uninstall() {
    if (observer) {
      observer.disconnect();
      observer = null;
    }
    if (timer !== null) {
      window.clearTimeout(timer);
      timer = null;
    }
    window.removeEventListener("popstate", onRouteChange);
    window.removeEventListener("hashchange", onRouteChange);
    document.removeEventListener("visibilitychange", onVisibilityChange);
    active = false;
  }

  function langOf() {
    var lang = document.documentElement.getAttribute("lang");
    if (lang === null) {
      return null;
    }
    lang = lang.trim();
    return lang === "" ? null : lang;
  }

  function sampleOf(units) {
    var sample = "";
    for (var i = 0; i < units.length; i++) {
      if (sample.length >= SAMPLE_LIMIT) {
        break;
      }
      if (i > 0) {
        sample += "\n";
      }
      sample += units[i].text;
    }
    return sample.length > SAMPLE_LIMIT ? sample.slice(0, SAMPLE_LIMIT) : sample;
  }

  function writeRun(unit, text) {
    var nodes = unit.nodes;
    var originals = unit.originals;
    if (!nodes.length) {
      return false;
    }
    var connected = false;
    for (var c = 0; c < nodes.length; c++) {
      if (nodes[c].isConnected) {
        connected = true;
        break;
      }
    }
    if (!connected) {
      return false;
    }

    var first = -1;
    for (var i = 0; i < originals.length; i++) {
      if (originals[i].trim() !== "" && first < 0) {
        first = i;
      }
    }
    if (first < 0) {
      first = 0;
    }

    var joined = originals.join("");
    var lead = joined.match(/^\s*/)[0];
    var trail = joined.match(/\s*$/)[0];
    var last = nodes.length - 1;

    for (var k = 0; k < nodes.length; k++) {
      var value = "";
      if (k === first) {
        value = lead + text + (last === first ? trail : "");
      } else if (k === last && last !== first) {
        value = trail;
      }
      writtenText.set(nodes[k], value);
      if (nodes[k].nodeValue !== value) {
        nodes[k].nodeValue = value;
      }
    }
    return true;
  }

  function writeAttr(unit, text) {
    var original = unit.original;
    var lead = original.match(/^\s*/)[0];
    var trail = original.match(/\s*$/)[0];
    var value = lead + text + trail;
    var map = writtenAttr.get(unit.element);
    if (!map) {
      map = Object.create(null);
      writtenAttr.set(unit.element, map);
    }
    map[unit.name] = value;
    unit.element.setAttribute(unit.name, value);
    return true;
  }

  function writeTitle(unit, text) {
    var original = unit.original;
    var lead = original.match(/^\s*/)[0];
    var trail = original.match(/\s*$/)[0];
    writtenTitle = lead + text + trail;
    document.title = writtenTitle;
    return true;
  }

  function apply(results) {
    if (!results || typeof results.length !== "number") {
      return 0;
    }
    var written = 0;
    for (var i = 0; i < results.length; i++) {
      var result = results[i];
      if (!result || typeof result.id !== "number" || typeof result.text !== "string") {
        continue;
      }
      var unit = registry.get(result.id);
      if (!unit) {
        continue;
      }
      // A source from an older version of the text is a stale reply; writing it
      // would show a translation of words the page no longer has.
      if (typeof result.source === "string" && result.source !== unit.text) {
        continue;
      }
      var text = result.text.trim();
      if (text === "") {
        continue;
      }
      if (unit.kind === "run") {
        if (!writeRun(unit, text)) {
          continue;
        }
      } else if (unit.kind === "attr") {
        if (!unit.element.isConnected) {
          continue;
        }
        writeAttr(unit, text);
      } else {
        writeTitle(unit, text);
      }
      unit.translated = true;
      written++;
    }
    return written;
  }

  function restore() {
    var restored = 0;
    uninstall();
    registry.forEach(function (unit) {
      if (unit.kind === "run") {
        for (var i = 0; i < unit.nodes.length; i++) {
          var node = unit.nodes[i];
          var written = writtenText.get(node);
          // Only undo our own writes. A node the page changed since, or one we
          // never wrote, already holds its own text.
          if (written === undefined || node.nodeValue !== written) {
            continue;
          }
          var original = nodeOriginal.get(node);
          if (original === undefined) {
            original = unit.originals[i];
          }
          if (original !== undefined && node.nodeValue !== original) {
            node.nodeValue = original;
          }
        }
      } else if (unit.kind === "attr") {
        var map = writtenAttr.get(unit.element);
        var writtenValue = map ? map[unit.name] : undefined;
        // Do not re-create an attribute the page removed, and do not overwrite
        // a value the page changed.
        if (
          writtenValue !== undefined &&
          unit.element.getAttribute(unit.name) === writtenValue
        ) {
          unit.element.setAttribute(unit.name, unit.original);
        }
      } else {
        if (writtenTitle !== null && document.title === writtenTitle) {
          document.title = unit.original;
        }
      }
      restored++;
    });
    registry = new Map();
    nodeToUnit = new WeakMap();
    attrUnits = new WeakMap();
    nodeOriginal = new WeakMap();
    writtenText = new WeakMap();
    writtenAttr = new WeakMap();
    titleUnit = null;
    writtenTitle = null;
    return restored;
  }

  function start(options) {
    if (
      options &&
      typeof options.maxUnits === "number" &&
      isFinite(options.maxUnits) &&
      options.maxUnits > 0
    ) {
      cap = Math.floor(options.maxUnits);
    }
    if (!active) {
      active = true;
      installObserver();
    }
    prune();
    var ordered = collect(false);
    var pending = [];
    for (var i = 0; i < ordered.length; i++) {
      if (!ordered[i].translated) {
        pending.push({ id: ordered[i].id, text: ordered[i].text });
      }
    }
    return { lang: langOf(), sample: sampleOf(pending), units: pending };
  }

  function isActive() {
    return active;
  }

  Object.defineProperty(window, "__zTranslate", {
    value: {
      start: start,
      apply: apply,
      restore: restore,
      isActive: isActive
    },
    enumerable: false,
    writable: false,
    configurable: false
  });
})();
