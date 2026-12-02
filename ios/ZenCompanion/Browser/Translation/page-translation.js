/* Source: scripts/page-translation in the Z-Sync repository.
   Do not edit this copy. */
/*
 * Shared page translation script for Z-Sync.
 *
 * Collects sentence-level text and attribute values from a web page, writes
 * translations back in place, restores the originals, and decides on its own
 * what to translate, in which order and how much at once. Native only
 * translates the text it is handed.
 *
 * Runs in an isolated WKContentWorld on iOS and in the page world on Android.
 * Plain ES2019, no dependencies. Evaluating it twice keeps one instance.
 *
 * All state lives in this closure. Nothing is stored on window (except the
 * frozen API object) or on DOM nodes as properties.
 *
 * Units
 * -----
 * A unit is a "block", one attribute value (title, alt, placeholder,
 * aria-label), or the document title. An input's value is never a unit: a
 * submit, button or reset input submits its value with the form, so translating
 * it would change what the form sends.
 *
 * A block is the maximal run of consecutive children of one container element:
 * text nodes and inline elements (b, strong, i, em, u, s, small, mark, sub, sup,
 * span, abbr, cite, q, font, time, data, bdi, bdo, a, label). It ends at a
 * block-level element, a skipped element, a comment, a line break, an image or
 * embedded content, a button, or an inline element that has no letters at all
 * (a citation such as "[2]" in a sup), which stays where it is and splits the
 * sentence in two. That applies at any depth: an element holding such a nested
 * element is a boundary too, and the letterless element keeps its place; an
 * element holding a comment is a boundary as well, because a marker would move
 * that comment to the element's front. A block without inline elements is plain
 * text and is treated exactly like a run was.
 *
 * A block is translated in one piece, the way Firefox's translations-document
 * handles inline markup: every inline element that has letters is wrapped in
 * <span id="mN">...</span>, numbered per block in document order and nesting
 * as the page has them, and the answer must carry the same markers wherever the
 * translation puts those elements. Engines pad the inside of a marker with
 * spaces, so whitespace at a marker's edges is ignored and the spaces around it
 * are rebuilt from the answer's own outside whitespace and the page's, with
 * punctuation and glued words corrected. A block whose text contains "<" or ">"
 * is not marked up, because markers could not be told apart from the page's own
 * text; it is sent as old-style runs, one per piece. A range this script already
 * wrote keeps its markers and its original tree in that case, and also when the
 * translation left one of its markers without letters ("[2]" became "1"); only
 * the source nodes around it go out as runs. Nothing over 5000 characters is
 * offered (the native limit), so a marked block over 4000 is sent as runs too,
 * and a run itself is cut into pieces at text-node boundaries; a text node
 * longer than that is left out and splits the run, so the text on either side is
 * still offered.
 *
 * Identity, own writes and restore
 * --------------------------------
 * A block keeps its id while its node set is stable; when the page replaces
 * translated text the stored original is replaced and the unit is re-queued
 * under the same id. A node the page adds next to a translated range does not
 * replace that range's originals, and two written ranges separated by a
 * separator the page removed each keep theirs, so the page's own nodes come back
 * and nothing is merged or invented. Every value written is recorded before it
 * is written, so the observer does not echo this script's own writes; a page
 * that writes something else replaces the stored original. Restore only undoes
 * values that still equal the last write and a tree that is still exactly what
 * this script wrote.
 *
 * Skipped subtrees (script, style, code, pre, translate="no", notranslate,
 * contenteditable, other non-textual elements) are never entered, except that
 * an explicit, valid translate="yes" below an inherited translate="no" turns
 * collection back on. A hard exclusion on the page root or above it (scripts,
 * notranslate, contenteditable) ends collection for the whole page, because no
 * descendant can turn it back on. A section the page excludes while an answer
 * is pending keeps its own text.
 *
 * Interface (window.__zTranslate)
 * -------------------------------
 * prepare() -> { lang, sample, count }. Scans the page and returns the document
 *   language (or null), up to 6000 characters of untranslated text for language
 *   detection, and the number of untranslated units. Installs nothing, posts
 *   nothing, and is safe to call again.
 *
 * begin({ run, maxInFlight }) -> { visible }. Starts a translation run. run is a
 *   positive integer chosen by native, new for every run of a tab; maxInFlight
 *   is how many requests may be outstanding at once. Installs the mutation
 *   observer and the viewport observers and starts the pump. visible is the
 *   number of units on screen right now. Calling begin while a run is active
 *   replaces it: every result of the old run is ignored. A new run starts lazy,
 *   whatever the previous one did.
 *
 * deliver(run, request, items) -> number written. items is an array of
 *   [index, text|null] pairs for the "translate" message with that request id;
 *   index is the position in its texts array and null means that item failed.
 *   Native may answer in several calls (streaming), but every index is answered
 *   exactly once in total. An unknown run or request is ignored and writes
 *   nothing. A reply (null or not) for a slot whose source the page has since
 *   replaced is stale, not a failure, and is queued again by the next scan.
 *   Writing follows the DOM rules above: the source must still match, markers
 *   are parsed tolerantly, and a block whose markers cannot be mapped falls
 *   back to runs.
 *
 * eager() -> 1 or 0. Switches the current run from lazy to eager translation:
 *   the rest of the page is translated too instead of only what is visible or
 *   near. Native calls it when the reader opens find-in-page, so a search finds
 *   translated text everywhere, as Firefox does. Answers 1 when a run was
 *   switched or already was eager, 0 when no run is active (an answer from an
 *   old run is harmless). Eager lasts until the run ends.
 *
 * restore() -> number of units restored. Ends the run, disconnects every
 *   observer, and puts the page's own text back.
 *
 * Messages (all while a run is active)
 * ------------------------------------
 * { type: "translate", run, request, texts }. One request: 1..8 indexable
 *   texts, at most ~400 characters in total, each at most 5000. request ids are
 *   unique within the run and increasing. Native must answer every index.
 * { type: "ready", run, translated, failed }. Posted exactly once per run, when
 *   every unit that was visible at begin() has been answered: written, failed,
 *   or stale because the page changed its text or removed it. A unit that
 *   scrolled out of the front set before it was sent leaves the question too:
 *   a lazy run waits for the reader to scroll back. With nothing visible it is
 *   posted at once with 0 and 0. Far units never hold it up, so a lazy run
 *   whose visible work is done posts it while the page is still untranslated
 *   further down.
 * { type: "route", url }. The tab's URL changed during the run (SPA routing).
 *
 * Pump
 * ----
 * Units are pending, in flight (in a request, with the exact text sent), done,
 * or failed. A unit whose text changes is pending again; its late answer is
 * ignored because the source no longer matches. Priorities come from
 * IntersectionObserver state and are never reported to native: visible anchors
 * in document order, then the near zone (one and a half viewports above, three
 * below, half a viewport sideways) by distance, then the rest of the page by
 * distance.
 *
 * A run starts lazy, the way Firefox translates: only visible and near work is
 * sent. A unit further down the page waits until the reader scrolls it into the
 * near zone, at which point the observer reprioritises it and the pump picks it
 * up; a unit that leaves the near zone again simply stays pending. Requests
 * already on their way finish. eager() switches the run to the old behaviour,
 * where the rest of the page is translated as well. Then at most maxInFlight
 * requests are outstanding, but at most one of them may carry nothing but far
 * work, so on-screen work never waits behind background work. Background work
 * is read from a cached order with a cursor, so a stable page never rescans the
 * units earlier requests already sent.
 *
 * Every request, first or not, holds at most 8 units and about 400 characters,
 * so new text on screen never waits behind a big batch. The first unit is taken
 * even when it alone is longer, so a real paragraph goes alone while short
 * labels and links are grouped. A request is complete when all its indices are
 * answered, and the pump then continues. Failed units are not retried until
 * their text changes. The unit cap of 20000 stays.
 */
(function () {
  "use strict";

  if ("__zTranslate" in window) {
    return;
  }

  var DEFAULT_MAX_UNITS = 20000;
  var DEBOUNCE_MS = 400;
  var SAMPLE_LIMIT = 6000;
  // Nothing longer is offered: the native side drops it (maxTextLength).
  var MAX_TEXT = 5000;
  // A marked block stays well below that once markers and collapsed
  // whitespace are counted; past this it is sent as runs instead.
  var MAX_MARKED = 4000;
  // One request holds at most this many units and about this many characters,
  // so a paragraph that comes on screen never waits behind a big batch. The
  // first unit is taken even when it alone is longer: a real paragraph goes
  // alone, while short labels and links are grouped.
  var REQUEST_CHARS = 400;
  var REQUEST_UNITS = 8;
  var LETTER = /\p{L}/u;
  // Near zone margins, in viewport fractions. Asymmetric on purpose: a reader
  // scrolls down, so the page below the viewport is where the next work is.
  var NEAR_ABOVE = 1.5;
  var NEAR_BELOW = 3.0;
  var NEAR_WIDTH = 0.5;
  // The observer uses the same asymmetric zone as zoneOfRect(), in pixels:
  // IntersectionObserver resolves percentage margins against the viewport
  // width, which would put the bottom boundary at a different place than the
  // height-based classification. The margin is rebuilt when the viewport
  // changes.

  var INLINE = wordSet(
    "a label b strong i em u s small mark sub sup span abbr cite q font time " +
      "data bdi bdo"
  );
  // Inline elements as runs knew them. The fallback that sends a block in
  // pieces splits at every other element, so links and labels come apart.
  var RUN_INLINE = wordSet(
    "b strong i em u s small mark sub sup span abbr cite q font time data bdi bdo"
  );
  var SKIP = wordSet(
    "script style noscript template code pre textarea input select option svg " +
      "math kbd samp var iframe canvas"
  );
  var ATTRIBUTES = ["title", "alt", "placeholder", "aria-label"];
  var OPEN_MARKER = /<\s*span\s+id\s*=\s*["']?\s*m(\d+)\s*["']?\s*>/gi;
  var CLOSE_MARKER = /<\s*\/\s*span\s*>/gi;
  // A space never goes before these or after these, whatever the answer or
  // the page says.
  var NO_SPACE_BEFORE = ",.;:!?)]}»\"”";
  var NO_SPACE_AFTER = "([{„“«";
  var WORD = /[\p{L}\p{N}]/u;

  var registry = new Map();
  // Units that count toward the translation cap. An undo-only fragment (page
  // punctuation that came with a range this script wrote) keeps its undo
  // record without taking a slot a translation request could use.
  var cappedUnits = 0;
  var nodeToUnit = new WeakMap();
  var attrUnits = new WeakMap();
  var nodeOriginal = new WeakMap();
  var writtenText = new WeakMap();
  // emptiedByRun() answers per run, and a run can cross thousands of inline
  // elements. The result holds for one scan, so scan() gives it a fresh map.
  var emptiedRunCache = null;
  // Text nodes whose page text replaced this script's write. The next scan
  // offers the unit again even when the new text matches an earlier request.
  var replacedText = new WeakSet();
  var writtenAttr = new WeakMap();
  // Text of a block that had to go back to runs, by its top-level nodes. It
  // stays in pieces until that text changes.
  var fallbackText = new WeakMap();
  var titleUnit = null;
  // The raw text this script last assigned to the title, and the title element
  // it assigned it to. document.title is normalized (whitespace collapsed), so
  // comparing against it would mistake our own write for a page edit.
  var writtenTitle = null;
  var writtenTitleNode = null;

  var nextId = 1;
  var cap = DEFAULT_MAX_UNITS;
  var observer = null;
  var timer = null;
  var resizeTimer = null;
  var lastUrl = window.location.href;

  // ---- The run and its pump --------------------------------------------
  //
  // run is null when no run is active. It carries the run number native chose,
  // the request budget, the units that were visible when it began (with the
  // text they had then, which is what "ready" waits for), the request counter
  // and whether far work may be sent (eager). requests holds every request that
  // still waits for an answer.
  var run = null;
  var lastRun = 0;
  var requests = new Map();
  var openRequests = 0;
  var openFar = 0;
  var pumping = false;

  // Pending work, indexed so no request ever walks the page: pendingIds holds
  // every pending unit, hotIds the ones that are on screen or near, and
  // pendingOrder the cached background order, read from pendingCursor on.
  var pendingIds = new Set();
  var hotIds = new Set();
  var pendingOrder = [];
  var pendingDirty = true;
  // Where the last background request stopped reading pendingOrder. Entries
  // before it were sent, answered or skipped; it only moves forward until the
  // order is rebuilt or a unit leaves the front set and may be offered again.
  var pendingCursor = 0;

  // ---- Where a unit sits -------------------------------------------------
  //
  // Units are ranked from cached IntersectionObserver state, never by reading
  // the whole page: anchorIds maps a watched anchor to the units that sit on
  // it, unitAnchor maps a unit back, and unit.zone holds its last classification.
  var nearObserver = null;
  var viewObserver = null;
  var nearMarginValue = "";
  var anchorIds = new Map();
  var unitAnchor = new Map();

  var VISIBLE_ZONE = { visible: true, near: true, distance: 0 };
  var FAR_ZONE = { visible: false, near: false, distance: Infinity };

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

  // HTML makes translate inherited: the nearest explicit, valid translate
  // attribute on the element or an ancestor decides, and an explicit
  // translate="yes" on a descendant re-enables the text below it. An empty
  // value, the bare attribute included, means "yes"; an invalid value inherits,
  // like an absent attribute.
  function translateFlag(element) {
    var raw = element.getAttribute("translate");
    if (raw === null) {
      return undefined;
    }
    var value = raw.toLowerCase();
    if (value === "no") {
      return true;
    }
    if (value === "" || value === "yes") {
      return false;
    }
    return undefined;
  }

  function translateOff(element) {
    for (var node = element; node && node.nodeType === 1; node = node.parentElement) {
      var flag = translateFlag(node);
      if (flag !== undefined) {
        return flag;
      }
    }
    return false;
  }

  // The exclusions no descendant can turn back on.
  function isHardSkipped(element) {
    if (SKIP[tagOf(element)]) {
      return true;
    }
    if (element.classList && element.classList.contains("notranslate")) {
      return true;
    }
    return isEditable(element);
  }

  function isSkipped(element) {
    return isHardSkipped(element) || translateOff(element);
  }

  function attributesSkipped(element) {
    if (translateOff(element)) {
      return true;
    }
    if (element.classList && element.classList.contains("notranslate")) {
      return true;
    }
    return isEditable(element);
  }

  // The class-based exclusion is the one HTML does not inherit, so an ancestor
  // that gained it is not seen by attributesSkipped(). Only that class is
  // walked up: a skipped tag or an editor above an input says nothing about the
  // input's own placeholder or label.
  function ancestorNotranslate(element) {
    for (var node = element.parentElement; node; node = node.parentElement) {
      if (node.classList && node.classList.contains("notranslate")) {
        return true;
      }
    }
    return false;
  }

  // The hard exclusions of the scan root itself and of the elements above it.
  // Unlike an inherited translate="no", no descendant can turn these back on:
  // an opt-in below them is still not collected.
  function hardSkippedFrom(element) {
    for (var node = element; node && node.nodeType === 1; node = node.parentElement) {
      if (isHardSkipped(node)) {
        return true;
      }
    }
    return false;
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
      } else if (value !== null) {
        // A tracked attribute that became blank still has to reach syncAttr(),
        // so its pending offer is taken back. An attribute with no unit yet is
        // just page whitespace and is ignored.
        var map = attrUnits.get(element);
        if (map && map[name]) {
          out.push({ kind: "attr", element: element, name: name, value: value });
        }
      }
    }
  }

  function hasAngleNode(node) {
    if (node.nodeType === 3) {
      return node.nodeValue.indexOf("<") >= 0 || node.nodeValue.indexOf(">") >= 0;
    }
    if (node.nodeType !== 1 || isSkipped(node)) {
      return false;
    }
    var children = node.childNodes;
    for (var i = 0; i < children.length; i++) {
      if (hasAngleNode(children[i])) {
        return true;
      }
    }
    return false;
  }

  /**
   * Splits text the way runs did before blocks: a run is a maximal set of
   * consecutive text nodes below one inline element, so links, labels, buttons,
   * line breaks and block-level elements all end it. Used for a block whose
   * text carries "<" or ">", and when a marked block has to fall back to pieces.
   */
  function collectRuns(nodes, out) {
    var run = null;

    function flush() {
      if (run && run.length) {
        out.push({ kind: "run", nodes: run });
      }
      run = null;
    }

    function add(node) {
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
          add(child);
          continue;
        }
        if (child.nodeType !== 1) {
          continue;
        }
        if (isSkipped(child)) {
          flush();
          continue;
        }
        if (RUN_INLINE[tagOf(child)]) {
          walk(child);
          continue;
        }
        flush();
        walk(child);
        flush();
      }
    }

    for (var i = 0; i < nodes.length; i++) {
      var node = nodes[i];
      if (node.nodeType === 3) {
        add(node);
        continue;
      }
      if (node.nodeType !== 1) {
        continue;
      }
      if (isSkipped(node)) {
        flush();
        continue;
      }
      if (RUN_INLINE[tagOf(node)]) {
        walk(node);
        continue;
      }
      flush();
      walk(node);
      flush();
    }
    flush();
  }

  /**
   * Walks the document in order and returns descriptors for every candidate
   * unit. A block is a maximal run of consecutive children of one container:
   * text nodes and inline elements that hold only text and inline markup.
   * Everything else ends the block. A block holding "<" or ">" is split into
   * old-style runs, except for a range this script already wrote; so is a
   * block that had to fall back after an answer that could not be mapped.
   * Skipped subtrees are not entered at all; translate="no" is inherited from
   * the document root and any ancestor, and an explicit translate="yes" below
   * it resumes collection.
   */
  function scan() {
    var out = [];
    // emptiedByRun() verifies a whole run; share that work across the inline
    // elements of one scan. A fresh map per scan means later page edits are
    // still seen.
    emptiedRunCache = new WeakMap();

    function inspect(element, targets) {
      var allInline = true;
      var letters = false;
      var children = element.childNodes;
      for (var i = 0; i < children.length; i++) {
        var child = children[i];
        if (child.nodeType === 3) {
          if (LETTER.test(child.nodeValue)) {
            letters = true;
          }
          continue;
        }
        if (child.nodeType !== 1) {
          // A comment inside the element would be moved to its front when the
          // element travels as a marker, so such an element stays in place.
          allInline = false;
          continue;
        }
        if (isSkipped(child) || !INLINE[tagOf(child)]) {
          allInline = false;
          continue;
        }
        targets.push(child);
        var inner = inspect(child, targets);
        // A nested element with no letters of its own (a citation in a sup, an
        // empty span) stays where it is, like one directly in the block: the
        // element holding it cannot travel as a single marker without moving
        // that element out of place, so it is a boundary too.
        if (!inner.allInline || !inner.letters) {
          allInline = false;
        }
        if (inner.letters) {
          letters = true;
        }
      }
      return { allInline: allInline, letters: letters };
    }

    function walk(element, excluded) {
      var block = null;
      var children = element.childNodes;

      function flush() {
        if (!block || !block.length) {
          block = null;
          return;
        }
        var nodes = block;
        block = null;
        var marks = false;
        for (var k = 0; k < nodes.length; k++) {
          if (nodes[k].nodeType === 1) {
            marks = true;
            break;
          }
        }
        if (marks) {
          var angled = false;
          for (k = 0; k < nodes.length; k++) {
            if (hasAngleNode(nodes[k])) {
              angled = true;
              break;
            }
          }
          if (angled) {
            // A range this script already wrote stays as it is: the
            // angle-bracket fallback only takes the source nodes around it, so
            // Show original can still restore the marked translation.
            var owners = [];
            for (k = 0; k < nodes.length; k++) {
              var nodeOwner = nodeToUnit.get(nodes[k]) || null;
              if (nodeOwner && owners.indexOf(nodeOwner) < 0) {
                owners.push(nodeOwner);
              }
            }
            var intact = intactRanges(nodes, owners);
            if (!intact.length) {
              collectRuns(nodes, out);
              return;
            }
            var parts = [];
            var at = 0;
            for (k = 0; k < intact.length; k++) {
              if (intact[k].at > at) {
                parts.push({ start: at, end: intact[k].at, kept: null });
              }
              parts.push({
                start: intact[k].at,
                end: intact[k].at + intact[k].length,
                kept: intact[k].unit
              });
              at = intact[k].at + intact[k].length;
            }
            if (at < nodes.length) {
              parts.push({ start: at, end: nodes.length, kept: null });
            }
            for (k = 0; k < parts.length; k++) {
              var slice = nodes.slice(parts[k].start, parts[k].end);
              if (parts[k].kept) {
                if (parts[k].kept.kind === "run") {
                  out.push({ kind: "run", nodes: slice });
                } else {
                  out.push({ kind: "block", container: element, nodes: slice });
                }
                continue;
              }
              var restAngled = false;
              for (var r = 0; r < slice.length; r++) {
                if (hasAngleNode(slice[r])) {
                  restAngled = true;
                  break;
                }
              }
              if (restAngled) {
                collectRuns(slice, out);
              } else {
                out.push({ kind: "block", container: element, nodes: slice });
              }
            }
            return;
          }
        }
        out.push({ kind: "block", container: element, nodes: nodes });
      }

      for (var i = 0; i < children.length; i++) {
        var child = children[i];
        if (child.nodeType === 3) {
          if (excluded) {
            // Text under an inherited translate="no" stays the page's own.
            flush();
            continue;
          }
          if (!block) {
            block = [];
          }
          block.push(child);
          continue;
        }
        if (child.nodeType !== 1) {
          // A comment or processing instruction keeps its place: it ends the
          // block, so no marker is ever placed across it.
          flush();
          continue;
        }
        collectAttributes(child, out);
        var inside = excluded;
        var flag = translateFlag(child);
        if (flag !== undefined) {
          inside = flag;
        }
        if (isHardSkipped(child)) {
          forgetExcluded(child);
          flush();
          continue;
        }
        if (inside) {
          // Excluded only by an inherited translate="no": its own text stays,
          // but a descendant with an explicit translate attribute may turn
          // translation back on. Without one, the subtree is not entered.
          forgetExcluded(child, true);
          flush();
          if (child.querySelector && child.querySelector("[translate]")) {
            walk(child, true);
          }
          flush();
          continue;
        }
        if (INLINE[tagOf(child)]) {
          var targets = [];
          var info = inspect(child, targets);
          if (info.allInline && info.letters) {
            // The element travels inside the block, so its descendants are
            // never walked; collect their attributes here.
            for (var t = 0; t < targets.length; t++) {
              collectAttributes(targets[t], out);
            }
            if (!block) {
              block = [];
            }
            block.push(child);
            continue;
          }
          // A marker of a block this script already wrote is not a boundary,
          // even when the translation left it without letters ("[2]" became
          // "1"): the range is still exactly what was written, and splitting
          // it would clear the saved tree Show original needs. An untranslated
          // letterless element is still a boundary.
          if (intactMarkerOf(child)) {
            for (var t2 = 0; t2 < targets.length; t2++) {
              collectAttributes(targets[t2], out);
            }
            if (!block) {
              block = [];
            }
            block.push(child);
            continue;
          }
          // A fallback run can cross an inline element, and its own write puts
          // the translation into the run's first text node, leaving that
          // element empty ("Compare 1 < 2 <b>today</b>"). That is not a new
          // boundary while the run that wrote across it is still intact.
          if (block && emptiedByRun(child)) {
            collectAttributes(child, out);
            block.push(child);
            continue;
          }
          flush();
          if (!info.allInline || !info.letters) {
            // Either the element holds something that is not inline (it is a
            // boundary, but its own content is still the page's) or it has no
            // letters at all ("[2]" in a sup): it stays where it is and ends
            // the block.
            walk(child, inside);
            flush();
          }
          continue;
        }
        flush();
        walk(child, inside);
        flush();
      }
      flush();
    }

    var root = document.body || document.documentElement;
    if (root) {
      // A hard exclusion on the root or above it ends collection for the whole
      // page: only a plain translate="no" leaves room for a later opt-in.
      if (hardSkippedFrom(root)) {
        forgetExcluded(root);
        emptiedRunCache = null;
        return out;
      }
      if (root === document.body) {
        collectAttributes(root, out);
      }
      walk(root, translateOff(root));
    }
    emptiedRunCache = null;
    return out;
  }

  function newUnit(kind, undoOnly) {
    var unit = {
      id: nextId++,
      kind: kind,
      text: "",
      plain: "",
      lastEmitted: null,
      translated: false,
      undoOnly: !!undoOnly,
      // Pump state: pending until a request carries it, then in flight, done,
      // or failed. flowText is the exact text that request sent, flowRequest
      // its id. order is the unit's place in the page from the last scan.
      flow: "pending",
      flowFailed: false,
      flowText: null,
      flowRequest: 0,
      zone: FAR_ZONE,
      order: 0
    };
    if (kind === "run") {
      unit.nodes = [];
      unit.originals = [];
    } else if (kind === "block") {
      unit.nodes = [];
      unit.originals = [];
      unit.container = null;
      unit.tree = [];
      unit.markers = [];
      unit.markerSet = new Set();
      unit.markerParent = new Map();
      unit.markerSpaces = [];
      unit.owned = [];
      unit.lead = "";
      unit.trail = "";
    }
    registry.set(unit.id, unit);
    if (!unit.undoOnly) {
      cappedUnits++;
      pendingIds.add(unit.id);
      // New pending work needs its place in the cached background order.
      pendingDirty = true;
    }
    return unit;
  }

  function dropUnit(unit) {
    if (!unit) {
      return;
    }
    untrack(unit);
    // Only a unit the registry still holds gives its slot back: a block that
    // fell back to runs is dropped by syncRun() while it adopts the source
    // nodes, and fallbackBlock() drops the same unit again.
    var registered = registry.delete(unit.id);
    pendingIds.delete(unit.id);
    hotIds.delete(unit.id);
    if (registered && !unit.undoOnly && cappedUnits > 0) {
      cappedUnits--;
    }
    var owned = unit.owned || unit.nodes || [];
    for (var i = 0; i < owned.length; i++) {
      if (nodeToUnit.get(owned[i]) === unit) {
        nodeToUnit.delete(owned[i]);
      }
    }
    if (unit.kind === "attr") {
      var map = attrUnits.get(unit.element);
      if (map && map[unit.name] === unit) {
        delete map[unit.name];
      }
    } else if (unit === titleUnit) {
      titleUnit = null;
    }
  }

  // The same rule for collecting and for dispatching: nothing over the native
  // limit, nothing empty, nothing that has no letters at all.
  function isEligibleText(text) {
    return text !== "" && text.length <= MAX_TEXT && LETTER.test(text);
  }

  // A revision that is no longer eligible stops being pending work: the pump
  // must not offer it, and an answer that is already on its way is rejected by
  // the eligibility check. The stored originals stay, so Show original still
  // works and the unit is offered again when valid text returns.
  function forgetPending(unit) {
    if (unit.flow === "pending" || unit.flow === "inFlight") {
      unit.flow = "failed";
    }
    unit.flowRequest = 0;
    untrack(unit);
  }

  // A subtree the page excluded is not offered for translation while the
  // exclusion holds. Its unit keeps the undo record, but its emission record
  // goes: the same text is offered again once the page lifts the exclusion,
  // even though the text and its anchor did not change. translateOnly says the
  // exclusion is an inherited translate="no", which a descendant can turn
  // back on with translate="yes": that subtree keeps its offers.
  function forgetExcluded(element, translateOnly) {
    forgetExcludedAttrs(element);
    var children = element.childNodes;
    for (var i = 0; i < children.length; i++) {
      var child = children[i];
      if (child.nodeType === 3) {
        var owner = nodeToUnit.get(child);
        // A written unit stays as the page shows it: only a pending offer is
        // taken back.
        if (
          owner &&
          !owner.translated &&
          (owner.lastEmitted !== null ||
            owner.flow === "pending" ||
            owner.flow === "inFlight")
        ) {
          owner.lastEmitted = null;
          forgetPending(owner);
        }
      } else if (child.nodeType === 1) {
        if (translateOnly && translateFlag(child) === false) {
          continue;
        }
        forgetExcluded(child, translateOnly);
      }
    }
  }

  // The same reset for an attribute or title unit: a written one stays as the
  // page shows it, a pending one is offered again once the page lifts the
  // exclusion, even though its text did not change.
  function forgetOffer(unit) {
    if (!unit || unit.translated) {
      return;
    }
    if (
      unit.lastEmitted !== null ||
      unit.flow === "pending" ||
      unit.flow === "inFlight"
    ) {
      unit.lastEmitted = null;
      forgetPending(unit);
    }
    // The exclusion hides this unit, so stop watching its anchor. A later scan
    // that sees the exclusion lifted classifies and tracks it again.
    untrack(unit);
  }

  function forgetExcludedAttrs(element) {
    var map = attrUnits.get(element);
    if (!map) {
      return;
    }
    for (var name in map) {
      forgetOffer(map[name]);
    }
  }

  function result(unit, isNew, text, replaced) {
    // Anything over MAX_TEXT is not offered at all: native would drop it
    // without telling us. Runs are split before they get here; attributes,
    // titles and marked blocks cannot be split and are simply skipped.
    var eligible = isEligibleText(text);
    if (!eligible) {
      // Forget the last emission: when the source turns valid again it has to be
      // offered even if it matches what was sent before. The unit itself keeps
      // its originals, but a revision that is on its way stops counting as
      // pending work.
      unit.lastEmitted = null;
      if (isNew) {
        dropUnit(unit);
        return null;
      }
      forgetPending(unit);
      return { unit: unit, emit: false };
    }
    var emit = isNew || replaced || text !== unit.lastEmitted;
    if (emit) {
      unit.lastEmitted = text;
      unit.translated = false;
    }
    return { unit: unit, emit: emit };
  }

  /**
   * A text node's original value. Our own write is not a page change, so a
   * node that still holds the write we recorded keeps its stored original;
   * anything else becomes the page's new text.
   */
  function originalOf(node) {
    var live = node.nodeValue;
    var stored = nodeOriginal.get(node);
    var written = writtenText.get(node);
    if (stored !== undefined && written !== undefined && live === written) {
      return stored;
    }
    // The page replaced this script's write: it owns the text now, and a later
    // value that happens to equal the old write must not count as ours.
    if (written !== undefined) {
      writtenText.delete(node);
      replacedText.add(node);
    }
    nodeOriginal.set(node, live);
    return live;
  }

  function syncRun(nodes) {
    var owners = [];
    var primary = null;
    var originals = [];
    var i;

    for (i = 0; i < nodes.length; i++) {
      var node = nodes[i];
      var owner = nodeToUnit.get(node) || null;
      // A run only adopts runs. A block that covered these nodes gives way.
      if (owner && owner.kind !== "run") {
        dropUnit(owner);
        owner = null;
      }
      owners.push(owner);
      if (owner && !primary) {
        primary = owner;
      }
      // Test the originals, not the live text: splitting a translated run can
      // leave a node holding only our emptied write while its original still
      // has words.
      originals.push(originalOf(node));
    }

    var isNew = false;
    if (!primary) {
      if (cappedUnits >= cap || !LETTER.test(originals.join(""))) {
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
    primary.parents = [];
    for (i = 0; i < nodes.length; i++) {
      primary.parents.push(nodes[i].parentNode);
    }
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
    var replaced = takeReplaced(nodes);
    return result(primary, isNew, text, replaced);
  }

  // Whether the page replaced this script's write on any of these nodes since
  // the last scan. Consumed here, so the next scan starts clean.
  function takeReplaced(nodes) {
    var replaced = false;
    for (var i = 0; i < nodes.length; i++) {
      if (replacedText.has(nodes[i])) {
        replaced = true;
        replacedText.delete(nodes[i]);
      }
    }
    return replaced;
  }

  /**
   * Whether this script wrote into any of these nodes: a letterless piece of a
   * written range still owns its original for the undo.
   */
  function carriesWrite(nodes) {
    for (var i = 0; i < nodes.length; i++) {
      if (writtenText.get(nodes[i]) !== undefined) {
        return true;
      }
    }
    return false;
  }

  /**
   * Splits the text nodes of one run into consecutive groups whose text fits
   * in MAX_TEXT. Cut points are text-node boundaries only, so no page text node
   * is ever cut and every node keeps its own original; the pieces are ordinary
   * runs over the same nodes. Pieces end after a sentence ("[.!?]" then
   * whitespace) when one is available, then after whitespace, then wherever a
   * node ends. A single node longer than MAX_TEXT has no boundary to cut at;
   * that node is left out and splits the run, so the valid text next to it is
   * still offered and the page keeps its own text node.
   */
  function splitRun(nodes) {
    var values = [];
    var i;
    for (i = 0; i < nodes.length; i++) {
      values.push(originalOf(nodes[i]));
    }
    var groups = [];
    var start = 0;
    while (start < nodes.length) {
      if (values[start].length > MAX_TEXT) {
        start++;
        continue;
      }
      var end = start + 1;
      var length = values[start].length;
      while (
        end < nodes.length &&
        values[end].length <= MAX_TEXT &&
        length + values[end].length <= MAX_TEXT
      ) {
        length += values[end].length;
        end++;
      }
      if (end < nodes.length) {
        var cut = -1;
        for (i = end - 1; i > start; i--) {
          if (/[.!?]\s$/.test(values[i])) {
            cut = i + 1;
            break;
          }
        }
        if (cut < 0) {
          for (i = end - 1; i > start; i--) {
            if (/\s$/.test(values[i])) {
              cut = i + 1;
              break;
            }
          }
        }
        if (cut > start) {
          end = cut;
        }
      }
      groups.push(nodes.slice(start, end));
      start = end;
    }
    return groups;
  }

  // Sync the runs for a set of nodes, splitting them so none is dropped.
  function syncRunsForNodes(nodes) {
    var entries = [];
    var groups = splitRun(nodes);
    var kept = [];
    var i;
    for (i = 0; i < groups.length; i++) {
      var entry = syncRun(groups[i]);
      if (entry) {
        entries.push(entry);
      }
      for (var k = 0; k < groups[i].length; k++) {
        kept.push(groups[i][k]);
      }
    }
    // A node left out of every piece (one over the limit) gives its run up.
    for (i = 0; i < nodes.length; i++) {
      if (kept.indexOf(nodes[i]) >= 0) {
        continue;
      }
      var owner = nodeToUnit.get(nodes[i]);
      if (owner && owner.kind === "run") {
        dropUnit(owner);
      }
    }
    return entries;
  }

  function serialiseTree(list, withMarkers, marks, offset) {
    var text = "";
    var base = offset || 0;
    for (var i = 0; i < list.length; i++) {
      var item = list[i];
      if (item.type === "text") {
        text += item.value;
      } else if (withMarkers) {
        // Marks are recorded against the whole serialised source, so a nested
        // marker reports where its own text starts, not where it starts inside
        // its parent. The spacing lookups read those offsets.
        var open = '<span id="m' + item.n + '">';
        var record = null;
        var start = base + text.length;
        if (marks) {
          record = { n: item.n, start: start, end: 0 };
          marks.push(record);
        }
        text +=
          open +
          serialiseTree(item.children, true, marks, start + open.length) +
          "</span>";
        if (record) {
          record.end = base + text.length;
        }
      } else {
        text += serialiseTree(item.children, false, null);
      }
    }
    return text;
  }

  /**
   * Reads a block from the page and builds the text to translate from it,
   * with every inline element that has letters marked as <span id="mN">.
   * Values come from the originals, so a block that was translated before is
   * described by the page's own text.
   */
  function buildBlock(container, nodes) {
    var texts = [];
    var values = [];
    var owned = [];
    var top = [];
    // The child nodes each marker element held when the block was read, so a
    // write can tell that the page added something there meanwhile.
    var childrenOf = new Map();

    function buildChildren(element) {
      var items = [];
      var text = "";
      var children = element.childNodes;
      for (var i = 0; i < children.length; i++) {
        var child = children[i];
        if (child.nodeType === 3) {
          var value = originalOf(child);
          texts.push(child);
          values.push(value);
          owned.push(child);
          items.push({ type: "text", value: value });
          text += value;
          continue;
        }
        if (child.nodeType !== 1) {
          continue;
        }
        if (isSkipped(child) || !INLINE[tagOf(child)]) {
          continue;
        }
        var inner = buildChildren(child);
        if (!LETTER.test(inner.text)) {
          continue;
        }
        childrenOf.set(child, Array.prototype.slice.call(child.childNodes));
        items.push({ type: "marker", element: child, n: 0, children: inner.items });
        text += inner.text;
      }
      return { items: items, text: text };
    }

    for (var i = 0; i < nodes.length; i++) {
      var node = nodes[i];
      if (node.nodeType === 3) {
        var value = originalOf(node);
        texts.push(node);
        values.push(value);
        owned.push(node);
        top.push({ type: "text", value: value });
        continue;
      }
      if (node.nodeType !== 1) {
        continue;
      }
      var inner = buildChildren(node);
      childrenOf.set(node, Array.prototype.slice.call(node.childNodes));
      top.push({ type: "marker", element: node, n: 0, children: inner.items });
      owned.push(node);
    }

    var markers = [];
    var parents = new Map();
    var next = 1;

    function number(list, parent) {
      for (var k = 0; k < list.length; k++) {
        var item = list[k];
        if (item.type !== "marker") {
          continue;
        }
        item.n = next++;
        markers.push(item.element);
        parents.set(item.element, parent);
        number(item.children, item.element);
      }
    }
    number(top, null);

    var text = serialiseTree(top, false);
    var marks = [];
    var source = serialiseTree(top, true, marks);
    // Where the page itself had whitespace at each marker's boundaries. ML Kit
    // pads inside every marker, so these are what tell a real space from its
    // padding.
    var spaces = [];
    for (var m = 0; m < marks.length; m++) {
      var record = marks[m];
      spaces[record.n - 1] = {
        before: record.start > 0 && /\s/.test(source.charAt(record.start - 1)),
        after: /\s/.test(source.charAt(record.end))
      };
    }
    return {
      tree: top,
      texts: texts,
      values: values,
      owned: owned,
      markers: markers,
      parents: parents,
      spaces: spaces,
      children: childrenOf,
      source: source.replace(/\s+/g, " ").trim(),
      plain: text.replace(/\s+/g, " ").trim(),
      lead: text.match(/^\s*/)[0],
      trail: text.match(/\s*$/)[0]
    };
  }

  function sameNodes(list, array) {
    if (list.length !== array.length) {
      return false;
    }
    for (var i = 0; i < array.length; i++) {
      if (list[i] !== array[i]) {
        return false;
      }
    }
    return true;
  }

  // A marked block is intact while the DOM still holds exactly what this script
  // put there: same nodes, same order, same text.
  function blockIntact(unit, nodes) {
    var top = unit.writtenTop;
    if (!top || top.length !== nodes.length) {
      return false;
    }
    var i;
    for (i = 0; i < top.length; i++) {
      if (top[i] !== nodes[i] || top[i].parentNode !== unit.container) {
        return false;
      }
      if (i > 0 && top[i - 1].nextSibling !== top[i]) {
        return false;
      }
    }
    var lists = unit.writtenChildren;
    if (lists && lists.size) {
      for (i = 0; i < unit.markers.length; i++) {
        var element = unit.markers[i];
        var want = lists.get(element);
        if (!want) {
          continue;
        }
        if (!element.isConnected || !sameNodes(element.childNodes, want)) {
          return false;
        }
      }
    }
    var texts = unit.writtenTexts || [];
    for (i = 0; i < texts.length; i++) {
      if (!texts[i].node.isConnected || texts[i].node.nodeValue !== texts[i].value) {
        return false;
      }
    }
    return true;
  }

  /**
   * The written block a node belongs to, while that block still holds exactly
   * what this script wrote. A marker of a translated block can lose its
   * letters ("[2]" -> "1"), and the scan must not split the range there:
   * Show original still needs the block's saved tree.
   */
  function intactMarkerOf(node) {
    var unit = nodeToUnit.get(node);
    if (!unit || unit.kind !== "block" || !unit.markers || !unit.markers.length) {
      return null;
    }
    var top = unit.writtenTop;
    if (!top || top.indexOf(node) < 0) {
      return null;
    }
    return blockIntact(unit, top) ? unit : null;
  }

  // Every text node in this range, crossing the inline elements a run crosses.
  function textsIn(nodes) {
    var out = [];

    function walk(element) {
      var children = element.childNodes;
      for (var i = 0; i < children.length; i++) {
        var child = children[i];
        if (child.nodeType === 3) {
          out.push(child);
        } else if (child.nodeType === 1 && !isSkipped(child)) {
          walk(child);
        }
      }
    }

    for (var i = 0; i < nodes.length; i++) {
      if (nodes[i].nodeType === 3) {
        out.push(nodes[i]);
      } else if (nodes[i].nodeType === 1) {
        walk(nodes[i]);
      }
    }
    return out;
  }

  /**
   * An inline element the script's own run write emptied: writeRun() puts the
   * translation into the run's first text node and empties the rest, so a run
   * that crossed the element leaves it without letters. Such an element is not
   * a boundary while the run that covers it is still exactly what was written.
   */
  function emptiedByRun(element) {
    var texts = textsIn([element]);
    if (!texts.length) {
      return false;
    }
    var unit = null;
    for (var i = 0; i < texts.length; i++) {
      // writeRun() leaves "" in the nodes it empties and only the run's
      // trailing whitespace in its last node, so both count as the run's own
      // write. Anything else, or a value the page changed since, is a real
      // boundary.
      var live = texts[i].nodeValue;
      if (live.trim() !== "" || writtenText.get(texts[i]) !== live) {
        return false;
      }
      var owner = nodeToUnit.get(texts[i]);
      if (!owner || owner.kind !== "run" || (unit && owner !== unit)) {
        return false;
      }
      unit = owner;
    }
    if (!unit) {
      return false;
    }
    // Every element the run emptied asks the same question: check the run once
    // per scan instead of once per element.
    if (emptiedRunCache && emptiedRunCache.has(unit)) {
      return emptiedRunCache.get(unit);
    }
    var intact = !!intactWrittenRange(unit);
    if (emptiedRunCache) {
      emptiedRunCache.set(unit, intact);
    }
    return intact;
  }

  /**
   * The run a scanned range still covers as a whole while its write is intact.
   * The emptied inline element above makes the scan read one written run in
   * pieces; keeping the whole run together stops the pieces from being offered
   * again as new text. A page boundary or an edited source ends runIntact() and
   * lets them split as before.
   */
  function writtenRunOf(nodes, owners) {
    if (owners.length !== 1 || owners[0].kind !== "run") {
      return null;
    }
    var unit = owners[0];
    var texts = textsIn(nodes);
    if (!texts.length || texts.length !== unit.nodes.length) {
      return null;
    }
    for (var i = 0; i < texts.length; i++) {
      if (texts[i] !== unit.nodes[i]) {
        return null;
      }
    }
    if (!intactWrittenRange(unit) || !runIntact(unit.nodes)) {
      return null;
    }
    return unit;
  }

  // The block could not be written as one piece: hand it back to the old run
  // path for this pass, without creating it again.
  function syncRunsIn(descriptor) {
    var runs = [];
    collectRuns(descriptor.nodes, runs);
    var entries = [];
    for (var i = 0; i < runs.length; i++) {
      var more = syncRunsForNodes(runs[i].nodes);
      for (var k = 0; k < more.length; k++) {
        entries.push(more[k]);
      }
    }
    return entries;
  }

  // Every text node a unit was read from still holds the page's original or the
  // text this script wrote to it, still sits under the parent it was read from,
  // and has not been reordered or separated by a page insertion.
  function textIntact(nodes, originals, parents) {
    if (nodes.length !== originals.length) {
      return false;
    }
    for (var i = 0; i < nodes.length; i++) {
      var live = nodes[i].nodeValue;
      if (live !== originals[i]) {
        var written = writtenText.get(nodes[i]);
        if (written === undefined || live !== written) {
          return false;
        }
      }
      if (parents) {
        if (nodes[i].parentNode !== parents[i]) {
          return false;
        }
        if (i > 0) {
          if (
            parents[i] === parents[i - 1] &&
            nodes[i - 1].nextSibling !== nodes[i]
          ) {
            return false;
          }
          // A run can cross inline elements, so its nodes may sit under
          // different parents and sibling checks alone miss an element the
          // page moved: ask the document whether the pair is still in order.
          // 4 is Node.DOCUMENT_POSITION_FOLLOWING.
          if (!(nodes[i - 1].compareDocumentPosition(nodes[i]) & 4)) {
            return false;
          }
        }
      }
    }
    return true;
  }

  /**
   * The first text node the run's traversal reaches inside an element: a text
   * node itself, undefined when the element holds no text at all (an empty
   * inline element is crossed and adds nothing), or null when a boundary comes
   * first.
   */
  function firstTextIn(element) {
    var children = element.childNodes;
    for (var i = 0; i < children.length; i++) {
      var child = children[i];
      if (child.nodeType === 3) {
        return child;
      }
      if (child.nodeType !== 1 || isSkipped(child) || !RUN_INLINE[tagOf(child)]) {
        return null;
      }
      var found = firstTextIn(child);
      if (found !== undefined) {
        return found;
      }
    }
    return undefined;
  }

  /**
   * The text node a run reaches after `node`, crossing the inline elements runs
   * cross and stopping at anything collectRuns() would split at. Answers null
   * when a boundary comes first, which is where the run ends.
   */
  function nextRunText(node) {
    var current = node;
    while (current) {
      var sibling = current.nextSibling;
      if (sibling) {
        if (sibling.nodeType === 3) {
          return sibling;
        }
        if (
          sibling.nodeType !== 1 ||
          isSkipped(sibling) ||
          !RUN_INLINE[tagOf(sibling)]
        ) {
          return null;
        }
        var found = firstTextIn(sibling);
        if (found === null) {
          return null;
        }
        if (found !== undefined) {
          return found;
        }
        // An inline element with no text is crossed and adds nothing.
        current = sibling;
        continue;
      }
      // Collection only ever climbs out of inline elements: a block around one
      // of them is a boundary, even when the page put it there after the run
      // was read.
      var parent = current.parentNode;
      if (
        !parent ||
        parent.nodeType !== 1 ||
        isSkipped(parent) ||
        !RUN_INLINE[tagOf(parent)]
      ) {
        return null;
      }
      current = parent;
    }
    return null;
  }

  /**
   * The text nodes still form one fallback run: only the same inline elements
   * lie between them. A page that put a boundary (a line break, an image, a
   * block element) between two of them has split the sentence, and the answer
   * must not be written across that boundary. A run that still crosses the
   * same inline elements without a new boundary keeps accepting its reply.
   */
  function runIntact(nodes) {
    for (var i = 1; i < nodes.length; i++) {
      if (nextRunText(nodes[i - 1]) !== nodes[i]) {
        return false;
      }
    }
    return true;
  }

  /**
   * A marked block that was not written yet still holds exactly the nodes it
   * was read from: every marker's own children, and the block's top-level nodes
   * in their place. A page that appends a text node inside a link has changed
   * the block, and writing the old answer would drop that text when the marker
   * is rebuilt, so the write waits for the next scan.
   */
  function sourceStructureIntact(unit) {
    var top = unit.sourceTop;
    if (!top || top.length !== unit.nodes.length) {
      return false;
    }
    var i;
    for (i = 0; i < top.length; i++) {
      if (top[i].parentNode !== unit.container) {
        return false;
      }
      if (i > 0 && top[i - 1].nextSibling !== top[i]) {
        return false;
      }
    }
    var lists = unit.sourceChildren;
    if (!lists) {
      return false;
    }
    for (i = 0; i < unit.markers.length; i++) {
      var element = unit.markers[i];
      var want = lists.get(element);
      if (!want || !element.isConnected || !sameNodes(element.childNodes, want)) {
        return false;
      }
    }
    return true;
  }

  /**
   * The live document still holds what the unit was collected from. A result can
   * arrive before the debounced scan catches a page change; writing it then
   * would overwrite the page's newer text and store the wrong original.
   */
  function sourceIntact(unit) {
    if (unit.kind === "attr") {
      var map = writtenAttr.get(unit.element);
      var written = map ? map[unit.name] : undefined;
      var live = unit.element.getAttribute(unit.name);
      return live === unit.original || (written !== undefined && live === written);
    }
    if (unit.kind === "title") {
      return (
        titleRaw() === unit.original || titleIsOurs()
      );
    }
    if (unit.kind === "block" && unit.markers.length) {
      // A marked block was written with nodes of its own; compare those.
      if (unit.writtenTop) {
        return blockIntact(unit, unit.writtenTop);
      }
      return (
        sourceStructureIntact(unit) && textIntact(unit.texts || [], unit.originals || [])
      );
    }
    return textIntact(unit.nodes || [], unit.originals || [], unit.parents);
  }

  // The index at which `part` appears in `list`, or -1 when it is not a
  // contiguous run of it.
  function indexOfRun(list, part) {
    for (var at = 0; at + part.length <= list.length; at++) {
      var same = true;
      for (var i = 0; i < part.length; i++) {
        if (list[at + i] !== part[i]) {
          same = false;
          break;
        }
      }
      if (same) {
        return at;
      }
    }
    return -1;
  }

  // syncBlock returns one entry, several, or nothing; callers want a list.
  function asEntries(entries) {
    if (!entries) {
      return [];
    }
    return Array.isArray(entries) ? entries : [entries];
  }

  /**
   * The nodes this script wrote for a unit, while the page still holds that
   * write exactly. A marked block knows its written top nodes; a plain block or
   * a run is its own nodes, which count as intact while each still holds its
   * original or the text this script put there.
   */
  function intactWrittenRange(unit) {
    if (unit.kind === "block" && unit.markers.length) {
      var top = unit.writtenTop;
      if (!top || !top.length || !blockIntact(unit, top)) {
        return null;
      }
      return top;
    }
    if (unit.kind !== "run" && unit.kind !== "block") {
      return null;
    }
    if (!unit.translated) {
      return null;
    }
    var nodes = unit.nodes;
    if (!nodes || !nodes.length || nodes.length !== (unit.originals || []).length) {
      return null;
    }
    for (var i = 0; i < nodes.length; i++) {
      if (!nodes[i].isConnected) {
        return null;
      }
    }
    return textIntact(nodes, unit.originals, unit.parents) ? nodes : null;
  }

  // The ranges of this block that are still exactly what this script wrote, in
  // document order and without overlaps.
  function intactRanges(nodes, owners) {
    var found = [];
    var i;
    for (i = 0; i < owners.length; i++) {
      var range = intactWrittenRange(owners[i]);
      if (!range) {
        continue;
      }
      var at = indexOfRun(nodes, range);
      if (at >= 0) {
        found.push({ at: at, length: range.length, unit: owners[i] });
      }
    }
    found.sort(function (left, right) {
      return left.at - right.at;
    });
    var out = [];
    var end = 0;
    for (i = 0; i < found.length; i++) {
      if (found[i].at < end) {
        continue;
      }
      out.push(found[i]);
      end = found[i].at + found[i].length;
    }
    return out;
  }

  /**
   * Keeps one block unit for the given node range, or returns the run units it
   * falls back to. A marked block whose write is still in place is left alone,
   * so the observer never echoes it back.
   */
  function syncBlock(descriptor) {
    var container = descriptor.container;
    var nodes = descriptor.nodes;
    var i;

    var primary = null;
    var owners = [];
    for (i = 0; i < nodes.length; i++) {
      var owner = nodeToUnit.get(nodes[i]) || null;
      if (!owner || owners.indexOf(owner) >= 0) {
        continue;
      }
      owners.push(owner);
      // Only a block gives a new block its id; runs give way.
      if (!primary && owner.kind === "block") {
        primary = owner;
      }
    }
    var others = owners.filter(function (unit) {
      return unit !== primary;
    });

    // The scan read one written run in pieces because its own write emptied an
    // inline element. The run is still exactly what was written, so keep it as
    // one instead of offering the pieces as a new block.
    if (writtenRunOf(nodes, owners)) {
      return syncRunsIn(descriptor);
    }

    if (primary && primary.markers.length && blockIntact(primary, nodes)) {
      return { unit: primary, emit: false };
    }

    // The scan sees only part of a range this script wrote: a link in it became
    // notranslate, or an element was added inside it. The write is still exactly
    // what this script put there, so leave it be. Rebuilding this piece would
    // drop the saved tree Show original needs to put the paragraph back.
    var written = primary ? intactWrittenRange(primary) : null;
    if (
      written &&
      written.length > nodes.length &&
      indexOfRun(written, nodes) >= 0
    ) {
      return { unit: primary, emit: false };
    }

    // The whole range is still one fallback block the page has not touched: keep
    // its runs. Asked before the written ranges are partitioned, since a piece
    // on its own would look like new text and become a marked request again.
    var built = buildBlock(container, nodes);
    var down = fallbackText.get(nodes[0]);
    if (down !== undefined && down === built.source) {
      return syncRunsIn(descriptor);
    }

    // The page may merge ranges this script already wrote into one block: it
    // adds a node next to a translated range, or removes the separator between
    // two. Take every range that is still exactly what this script wrote before
    // any merging, so Show original can restore each side and a separator the
    // page removed is not put back.
    var ranges = intactRanges(nodes, owners);
    var split = false;
    for (i = 0; i < ranges.length && !split; i++) {
      split = ranges[i].at > 0 || ranges[i].at + ranges[i].length < nodes.length;
    }
    if (split) {
      var parts = [];
      var start = 0;
      for (i = 0; i < ranges.length; i++) {
        if (ranges[i].at > start) {
          parts.push([start, ranges[i].at]);
        }
        parts.push([ranges[i].at, ranges[i].at + ranges[i].length]);
        start = ranges[i].at + ranges[i].length;
      }
      if (start < nodes.length) {
        parts.push([start, nodes.length]);
      }
      var entries = [];
      for (i = 0; i < parts.length; i++) {
        var part = parts[i];
        entries = entries.concat(
          asEntries(
            syncBlock({ container: container, nodes: nodes.slice(part[0], part[1]) })
          )
        );
      }
      return entries;
    }

    if (built.markers.length) {
      // A marked block that long would be dropped by native with its markers,
      // so it goes out in runs, the same way a block with "<" does.
      if (built.source.length > MAX_MARKED) {
        if (primary) {
          dropUnit(primary);
        }
        return syncRunsIn(descriptor);
      }
    } else if (built.source.length > MAX_TEXT) {
      // A plain block over the limit is sent as runs so it can be split.
      if (primary) {
        dropUnit(primary);
      }
      return syncRunsIn(descriptor);
    }

    var isNew = false;
    if (!primary) {
      // Page punctuation is not a translation request. A letterless piece of a
      // range this script wrote is: its node still has to come back with the
      // rest of the split, even though it is never translated itself. That
      // undo-only fragment does not take a slot from the translation cap.
      var undoOnly = !LETTER.test(built.plain) && carriesWrite(built.texts);
      if (!LETTER.test(built.plain) && !undoOnly) {
        return null;
      }
      if (!undoOnly && cappedUnits >= cap) {
        return null;
      }
      primary = newUnit("block", undoOnly);
      isNew = true;
    }

    for (i = 0; i < others.length; i++) {
      dropUnit(others[i]);
    }

    var previousOwned = primary.owned;
    primary.container = container;
    primary.nodes = nodes.slice();
    primary.parents = [];
    for (i = 0; i < nodes.length; i++) {
      primary.parents.push(nodes[i].parentNode);
    }
    primary.texts = built.texts;
    primary.originals = built.values;
    primary.tree = built.tree;
    primary.markers = built.markers;
    primary.markerSet = new Set(built.markers);
    primary.markerParent = built.parents;
    primary.markerSpaces = built.spaces;
    primary.sourceChildren = built.children;
    primary.sourceTop = nodes.slice();
    primary.owned = built.owned;
    primary.lead = built.lead;
    primary.trail = built.trail;
    primary.plain = built.plain;
    // The DOM is the page's again; nothing this script wrote is left to undo.
    primary.writtenTop = null;
    primary.writtenChildren = null;
    primary.writtenTexts = null;
    primary.originalNodes = null;
    primary.originalChildren = null;

    for (i = 0; i < built.owned.length; i++) {
      nodeToUnit.set(built.owned[i], primary);
    }
    for (i = 0; i < previousOwned.length; i++) {
      if (
        nodeToUnit.get(previousOwned[i]) === primary &&
        built.owned.indexOf(previousOwned[i]) < 0
      ) {
        nodeToUnit.delete(previousOwned[i]);
      }
    }

    primary.text = built.source;
    var replaced = takeReplaced(built.texts);
    if (!LETTER.test(built.plain)) {
      // Letterless text is never offered: the page's punctuation and digits
      // are not a translation request, and an undo-only piece is only owned
      // for Show original. A pending offer is taken back all the same, so a
      // unit that turns letterless gives up its place in the cached
      // background order; the originals stay, and the same text is offered
      // again when valid text returns.
      primary.lastEmitted = null;
      if (built.plain === "" && isNew) {
        dropUnit(primary);
        return null;
      }
      forgetPending(primary);
      return { unit: primary, emit: false };
    }
    return result(primary, isNew, built.source, replaced);
  }

  function syncAttr(element, name, value) {
    var map = attrUnits.get(element);
    var unit = map ? map[name] : null;
    var isNew = false;
    var replaced = false;

    if (!unit) {
      if (cappedUnits >= cap) {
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
      // wrote. Anything else is the page's new text, and our recorded write is
      // no longer what the attribute holds, so Show original must not put it
      // back.
      if (written === undefined || value !== written) {
        replaced = written !== undefined;
        unit.original = value;
        if (written !== undefined) {
          delete writtenMap[name];
        }
      }
    }

    var text = unit.original.trim();
    unit.text = text;
    return result(unit, isNew, text, replaced);
  }

  function titleElement() {
    var head = document.head || document.documentElement;
    return head && head.querySelector ? head.querySelector("title") : null;
  }

  // The title element's raw text, which is what this script assigns. The
  // document.title getter collapses whitespace, so comparing an assigned value
  // against it would mistake our own write for a page edit.
  function titleRaw() {
    var element = titleElement();
    if (element) {
      return element.textContent || "";
    }
    return document.title || "";
  }

  function titleIsOurs() {
    return (
      writtenTitle !== null &&
      titleRaw() === writtenTitle &&
      (writtenTitleNode === null || titleElement() === writtenTitleNode)
    );
  }

  function syncTitle() {
    var value = titleRaw() || "";
    var isNew = false;
    var replaced = false;

    // An inherited translate="no" on the document root skips the whole page,
    // title included; so does a hard exclusion on it (a "notranslate" class on
    // <html>), which has no opt-in below it. A pending title is offered again
    // when the exclusion goes, even though its text did not change.
    if (
      document.documentElement &&
      (translateOff(document.documentElement) ||
        hardSkippedFrom(document.documentElement))
    ) {
      forgetOffer(titleUnit);
      return null;
    }

    if (!titleUnit) {
      if (cappedUnits >= cap || !LETTER.test(value)) {
        return null;
      }
      titleUnit = newUnit("title");
      titleUnit.original = value;
      isNew = true;
    } else if (titleIsOurs()) {
      // The page still holds this script's own write: its original stays.
    } else {
      // The page owns the title now. Forgetting the recorded write keeps a
      // later value that happens to equal it from being taken for ours, and
      // Show original from putting the page's own title back.
      replaced = writtenTitle !== null;
      titleUnit.original = value;
      writtenTitle = null;
      writtenTitleNode = null;
    }

    var text = titleUnit.original.trim();
    titleUnit.text = text;
    return result(titleUnit, isNew, text, replaced);
  }

  /**
   * Walks the page and returns every unit in document order. posting marks the
   * units whose text is new or changed as pending work for the pump; the units
   * that were collected before but did not change keep their state.
   */
  function collect(posting) {
    var ordered = [];
    var changed = [];
    var order = 0;

    var title = syncTitle();
    if (title) {
      if (title.unit.order !== order && title.unit.flow === "pending") {
        pendingDirty = true;
      }
      title.unit.order = order++;
      ordered.push(title.unit);
      if (title.emit) {
        changed.push(title.unit);
      }
    }

    var descriptors = scan();
    for (var i = 0; i < descriptors.length; i++) {
      var descriptor = descriptors[i];
      var entries;
      if (descriptor.kind === "run") {
        entries = syncRunsForNodes(descriptor.nodes);
      } else if (descriptor.kind === "block") {
        entries = asEntries(syncBlock(descriptor));
      } else {
        entries = [syncAttr(descriptor.element, descriptor.name, descriptor.value)];
      }
      for (var k = 0; k < entries.length; k++) {
        var entry = entries[k];
        if (!entry) {
          continue;
        }
        if (entry.unit.order !== order && entry.unit.flow === "pending") {
          pendingDirty = true;
        }
        entry.unit.order = order++;
        ordered.push(entry.unit);
        // The same text in a new place is pending work in a new zone.
        if (entry.emit || anchorChanged(entry.unit)) {
          changed.push(entry.unit);
        }
      }
    }

    if (posting) {
      for (var c = 0; c < changed.length; c++) {
        markPending(changed[c]);
      }
    }
    return ordered;
  }

  /**
   * A unit the page moved to another paragraph while it waits for its answer:
   * its text did not change, so it is not requested again, but its new anchor is
   * what decides whether it is on screen and which element is watched for it.
   */
  function anchorChanged(unit) {
    if (unit.translated) {
      return false;
    }
    var anchor = unit.kind === "title" ? null : anchorOf(unit);
    var known = unitAnchor.get(unit.id);
    if (known === undefined) {
      return false;
    }
    return known !== anchor;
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
      if (run) {
        post({ type: "route", url: url });
      }
    }
  }

  // ---- The pump ---------------------------------------------------------
  //
  // The script owns the whole schedule. Every unit is pending, in flight (in a
  // request, with the exact text that request carries), done or failed. The
  // pump sends requests while the run has room, always from the highest
  // priority that is pending: visible units in document order, then the near
  // zone by distance, then the rest of the page by distance. A lazy run stops
  // when nothing is visible or near; eager() lets far work in as well.
  //
  // No request ever walks the page: pending units are indexed by id, the ones
  // that are on screen or near live in a small set of their own, and the rest
  // is read from an order that is rebuilt only when pending work appears or a
  // scan renumbers the document.

  function setFlow(unit, flow) {
    if (unit.flow === flow) {
      return;
    }
    unit.flow = flow;
    if (flow === "pending") {
      unit.flowFailed = false;
      pendingIds.add(unit.id);
      pendingDirty = true;
    } else {
      pendingIds.delete(unit.id);
    }
  }

  // Store a unit's zone and keep the small front set (visible and near units)
  // up to date. Zone changes never re-sort anything: the pump reads them.
  function classify(unit) {
    unit.zone = zoneOfUnit(unit);
    if (rankOf(unit) < 2) {
      hotIds.add(unit.id);
    } else if (hotIds.delete(unit.id)) {
      // The unit left the front set: a background read that skipped it as hot
      // has to be able to offer it again.
      pendingCursor = 0;
    }
  }

  function markPending(unit) {
    if (unit.undoOnly || unit.translated) {
      return;
    }
    // A unit that is already on its way with exactly this text is not queued
    // twice: its answer is still good. Its anchor may still have moved, so it
    // is classified again below.
    if (unit.flow !== "inFlight" || unit.flowText !== unit.text) {
      setFlow(unit, "pending");
      unit.flowRequest = 0;
    }
    if (run) {
      classify(unit);
      track(unit);
    }
  }

  function rankOf(unit) {
    if (unit.kind === "title") {
      return 0;
    }
    var zone = unit.zone;
    if (!zone) {
      return 2;
    }
    return zone.visible ? 0 : zone.near ? 1 : 2;
  }

  // Visible work first, in document order; then near and far work by distance.
  function comparePending(left, right) {
    var a = rankOf(left);
    var b = rankOf(right);
    if (a !== b) {
      return a - b;
    }
    if (a !== 0) {
      var da = left.zone ? left.zone.distance : Infinity;
      var db = right.zone ? right.zone.distance : Infinity;
      if (da !== db) {
        return da < db ? -1 : 1;
      }
    }
    return left.order - right.order;
  }

  // The order background work is sent in, closest first, cached until pending
  // work appears or the document order changes. Units that are on screen, near,
  // already in flight or written are skipped while it is read.
  function rebuildOrder() {
    pendingDirty = false;
    pendingCursor = 0;
    pendingOrder = [];
    pendingIds.forEach(function (id) {
      var unit = registry.get(id);
      if (unit && unit.flow === "pending") {
        pendingOrder.push(unit);
      }
    });
    pendingOrder.sort(comparePending);
  }

  /**
   * Builds and posts one request, or returns false when there is nothing to
   * send. On-screen and near work is read from the tracked front set, so a long
   * page does not re-sort itself for every request. A lazy run never sends far
   * work: the rest of the page waits for the reader to scroll to it, or for
   * eager().
   */
  function sendRequest() {
    var selected = [];
    var chars = 0;
    var farOnly = false;
    var i;

    var hot = [];
    hotIds.forEach(function (id) {
      var unit = registry.get(id);
      if (unit && unit.flow === "pending" && isEligibleText(unit.text)) {
        hot.push(unit);
      }
    });
    hot.sort(comparePending);
    for (i = 0; i < hot.length && selected.length < REQUEST_UNITS; i++) {
      if (selected.length && chars + hot[i].text.length > REQUEST_CHARS) {
        break;
      }
      selected.push(hot[i]);
      chars += hot[i].text.length;
    }

    if (!selected.length) {
      // Nothing on screen or near: a lazy run has nothing to do, an eager one
      // sends background work, one request at a time.
      if (!run.eager || openFar > 0) {
        return false;
      }
      farOnly = true;
      if (pendingDirty) {
        rebuildOrder();
      }
      // Read on from where the last background request stopped: a stable page
      // must not rescan the entries earlier requests already sent.
      var at = pendingCursor;
      for (; at < pendingOrder.length && selected.length < REQUEST_UNITS; at++) {
        var unit = pendingOrder[at];
        if (unit.flow !== "pending" || registry.get(unit.id) !== unit) {
          continue;
        }
        if (hotIds.has(unit.id) || !isEligibleText(unit.text)) {
          continue;
        }
        if (selected.length && chars + unit.text.length > REQUEST_CHARS) {
          break;
        }
        selected.push(unit);
        chars += unit.text.length;
      }
      pendingCursor = at;
    }

    if (!selected.length) {
      return false;
    }

    var request = run.nextRequest++;
    var texts = [];
    var slots = [];
    for (i = 0; i < selected.length; i++) {
      var entry = selected[i];
      texts.push(entry.text);
      slots.push({ id: entry.id, text: entry.text, answered: false });
      setFlow(entry, "inFlight");
      entry.flowRequest = request;
      entry.flowText = entry.text;
    }
    requests.set(request, { far: farOnly, slots: slots, open: slots.length });
    openRequests++;
    if (farOnly) {
      openFar++;
    }
    post({ type: "translate", run: run.id, request: request, texts: texts });
    return true;
  }

  function pump() {
    if (!run || pumping) {
      return;
    }
    pumping = true;
    try {
      while (openRequests < run.maxInFlight) {
        if (!sendRequest()) {
          break;
        }
      }
    } finally {
      pumping = false;
    }
    checkReady();
  }

  /**
   * "ready" is posted once per run, as soon as every unit that was visible at
   * begin() has been answered, or has left the question: a unit the page removed
   * or changed, or made ineligible, is simply dropped from the visible set, and
   * a block that fell back to runs hands its pieces over instead. Only an
   * explicit failure from native, or an answer that could not be used, counts as
   * failed. A stale unit goes back to pending, so the run does not wait for it
   * twice.
   */
  function checkReady() {
    var current = run;
    if (!current || current.ready) {
      return;
    }
    var translated = 0;
    var failed = 0;
    var waiting = false;
    var drop = [];
    current.visible.forEach(function (text, id) {
      var unit = registry.get(id);
      if (!unit || unit.text !== text || !isEligibleText(unit.text)) {
        drop.push(id);
        return;
      }
      if (unit.translated) {
        translated++;
        return;
      }
      if (unit.flow === "failed") {
        // A failure only counts while the unit's source still says what the
        // request carried. A page that replaced the text made the reply stale;
        // the rescan queues the new text and this one leaves the question.
        if (unit.flowFailed && sourceIntact(unit)) {
          failed++;
        } else {
          drop.push(id);
        }
        return;
      }
      if (unit.flow === "pending" && !hotIds.has(id)) {
        // On screen when the run began, but scrolled out of the front set
        // before it was sent. A lazy run leaves it for when the reader
        // scrolls back, and waiting for it here would hold "ready" — and the
        // menu's spinner — until then, on a page that already looks done.
        drop.push(id);
        return;
      }
      waiting = true;
    });
    for (var i = 0; i < drop.length; i++) {
      current.visible.delete(drop[i]);
    }
    if (waiting) {
      return;
    }
    current.ready = true;
    post({
      type: "ready",
      run: current.id,
      translated: translated,
      failed: failed
    });
  }

  // ---- Where a unit sits ------------------------------------------------

  function anchorOf(unit) {
    if (unit.kind === "run") {
      return unit.nodes.length ? unit.nodes[0].parentElement : null;
    }
    if (unit.kind === "block") {
      if (unit.container && unit.container.isConnected) {
        return unit.container;
      }
      return unit.nodes.length ? unit.nodes[0].parentElement : null;
    }
    if (unit.kind === "attr") {
      return unit.element;
    }
    return null;
  }

  function viewportSize() {
    var height = window.innerHeight;
    var width = window.innerWidth;
    if (!height && document.documentElement) {
      height = document.documentElement.clientHeight;
    }
    if (!width && document.documentElement) {
      width = document.documentElement.clientWidth;
    }
    return { height: height || 0, width: width || 0 };
  }

  // The near zone margins in rounded pixels. The observer's rootMargin and
  // zoneOfRect() both read them, so a rect between the rounded and the
  // unrounded edge is classified the way the observer sees it.
  function nearPixels() {
    var view = viewportSize();
    return {
      above: Math.round(view.height * NEAR_ABOVE),
      below: Math.round(view.height * NEAR_BELOW),
      side: Math.round(view.width * NEAR_WIDTH)
    };
  }

  // The observer's rootMargin (top right bottom left), in pixels.
  function nearMargin() {
    var near = nearPixels();
    return (
      near.above + "px " + near.side + "px " + near.below + "px " + near.side + "px"
    );
  }

  function zoneOfRect(rect) {
    if (
      !rect ||
      (rect.width === 0 && rect.height === 0 && rect.top === 0 && rect.left === 0)
    ) {
      return FAR_ZONE;
    }
    var view = viewportSize();
    var height = view.height;
    var width = view.width;
    var margin = nearPixels();
    var dx = 0;
    var dy = 0;
    if (rect.bottom < 0) {
      dy = -rect.bottom;
    } else if (rect.top > height) {
      dy = rect.top - height;
    }
    if (rect.right < 0) {
      dx = -rect.right;
    } else if (rect.left > width) {
      dx = rect.left - width;
    }
    var visible =
      rect.bottom > 0 && rect.top < height && rect.right > 0 && rect.left < width;
    var near =
      rect.top <= height + margin.below &&
      rect.bottom >= -margin.above &&
      rect.left <= width + margin.side &&
      rect.right >= -margin.side;
    return { visible: visible, near: near, distance: Math.sqrt(dx * dx + dy * dy) };
  }

  function zoneOf(element) {
    if (!element || typeof element.getBoundingClientRect !== "function") {
      return FAR_ZONE;
    }
    try {
      return zoneOfRect(element.getBoundingClientRect());
    } catch (error) {
      return FAR_ZONE;
    }
  }

  function zoneOfUnit(unit) {
    if (unit.kind === "title") {
      return VISIBLE_ZONE;
    }
    return zoneOf(anchorOf(unit));
  }

  // ---- Observation ------------------------------------------------------
  //
  // One observer watches the near zone, one watches the exact viewport. Both
  // only update the classification of the units on the anchor they report;
  // nothing is posted when a priority changes, because the pump reads the
  // classification when it builds its next request.

  function ensureObservers() {
    if (
      nearObserver ||
      typeof window.IntersectionObserver !== "function"
    ) {
      return;
    }
    nearMarginValue = nearMargin();
    nearObserver = new window.IntersectionObserver(onZoneChange, {
      root: null,
      rootMargin: nearMarginValue
    });
    viewObserver = new window.IntersectionObserver(onZoneChange, {
      root: null,
      rootMargin: "0px"
    });
  }

  function stopObservers() {
    if (nearObserver) {
      nearObserver.disconnect();
      nearObserver = null;
    }
    if (viewObserver) {
      viewObserver.disconnect();
      viewObserver = null;
    }
    nearMarginValue = "";
  }

  // Observe or release one anchor on both observers.
  function observing(anchor, on) {
    var list = [nearObserver, viewObserver];
    for (var i = 0; i < list.length; i++) {
      if (!list[i]) {
        continue;
      }
      try {
        if (on) {
          list[i].observe(anchor);
        } else {
          list[i].unobserve(anchor);
        }
      } catch (error) {
        // Detached anchor: it can never come near.
      }
    }
  }

  // Fresh classification for every unit that sits on one anchor.
  function classifyAnchor(anchor) {
    var ids = anchorIds.get(anchor);
    if (!ids) {
      return;
    }
    var zone = zoneOf(anchor);
    ids.forEach(function (id) {
      var unit = registry.get(id);
      if (!unit || unit.translated) {
        return;
      }
      unit.zone = zone;
      if (zone.visible || zone.near) {
        hotIds.add(id);
      } else if (hotIds.delete(id)) {
        // A pending unit scrolled away from the front set: background work may
        // offer it again, so the read starts over.
        pendingCursor = 0;
      }
    });
  }

  // Units sharing one anchor are watched through it, once.
  function track(unit) {
    if (!run || !nearObserver) {
      return;
    }
    var anchor = unit.kind === "title" ? null : anchorOf(unit);
    var previous = unitAnchor.get(unit.id);
    if (previous !== undefined && previous !== anchor) {
      untrack(unit);
    }
    if (!anchor) {
      return;
    }
    unitAnchor.set(unit.id, anchor);
    var ids = anchorIds.get(anchor);
    if (!ids) {
      ids = new Set();
      anchorIds.set(anchor, ids);
      observing(anchor, true);
    }
    ids.add(unit.id);
  }

  function untrack(unit) {
    var anchor = unitAnchor.get(unit.id);
    if (anchor === undefined) {
      return;
    }
    unitAnchor.delete(unit.id);
    var ids = anchorIds.get(anchor);
    if (!ids) {
      return;
    }
    ids.delete(unit.id);
    if (ids.size === 0) {
      anchorIds.delete(anchor);
      observing(anchor, false);
    }
  }

  function onZoneChange(entries) {
    if (!run) {
      return;
    }
    for (var i = 0; i < entries.length; i++) {
      classifyAnchor(entries[i].target);
    }
    // Work that just scrolled into view has priority now: a free request slot
    // must be filled without waiting for the background request in flight. In a
    // lazy run this is also what starts translating a paragraph at all, so the
    // pump must run even when nothing else changed.
    pump();
  }

  // Rebuilt after a viewport change: the near margin is in pixels, so a new
  // size needs new observers and a fresh classification of the watched anchors.
  function rebuildObservers() {
    var anchors = [];
    anchorIds.forEach(function (ids, anchor) {
      anchors.push(anchor);
    });
    stopObservers();
    ensureObservers();
    for (var i = 0; i < anchors.length; i++) {
      if (anchorIds.has(anchors[i])) {
        observing(anchors[i], true);
        classifyAnchor(anchors[i]);
      }
    }
    pump();
  }

  function onResize() {
    if (!run) {
      return;
    }
    if (resizeTimer !== null) {
      window.clearTimeout(resizeTimer);
    }
    resizeTimer = window.setTimeout(function () {
      resizeTimer = null;
      if (!run) {
        return;
      }
      if (nearMargin() === nearMarginValue && nearObserver) {
        return;
      }
      rebuildObservers();
    }, DEBOUNCE_MS);
  }

  function prune() {
    var dead = [];
    registry.forEach(function (unit) {
      if (unit.kind === "run" || unit.kind === "block") {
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
    if (!run || document.hidden) {
      return;
    }
    checkRoute();
    prune();
    collect(true);
    pump();
  }

  function schedule() {
    if (run && timer === null) {
      timer = window.setTimeout(flush, DEBOUNCE_MS);
    }
  }

  function onMutations() {
    schedule();
  }

  function onVisibilityChange() {
    if (!run || document.hidden) {
      return;
    }
    if (timer !== null) {
      window.clearTimeout(timer);
      timer = null;
    }
    flush();
  }

  function onRouteChange() {
    if (run) {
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
      attributeFilter: [
        "title",
        "alt",
        "placeholder",
        "aria-label",
        // Eligibility itself: a paragraph or subtree switched on or off by
        // translate, notranslate or contenteditable needs a rescan even when
        // its text did not change.
        "translate",
        "class",
        "contenteditable"
      ]
    });
    window.addEventListener("popstate", onRouteChange);
    window.addEventListener("hashchange", onRouteChange);
    window.addEventListener("resize", onResize);
    document.addEventListener("visibilitychange", onVisibilityChange);
  }

  function removeObserver() {
    if (observer) {
      observer.disconnect();
      observer = null;
    }
    window.removeEventListener("popstate", onRouteChange);
    window.removeEventListener("hashchange", onRouteChange);
    window.removeEventListener("resize", onResize);
    document.removeEventListener("visibilitychange", onVisibilityChange);
  }

  // Ends the run without touching the page: observers off, every request
  // forgotten, and units that were on their way are pending again for the next
  // run. Results of the ended run are ignored from here on.
  function stopRun() {
    removeObserver();
    if (timer !== null) {
      window.clearTimeout(timer);
      timer = null;
    }
    if (resizeTimer !== null) {
      window.clearTimeout(resizeTimer);
      resizeTimer = null;
    }
    stopObservers();
    if (run) {
      registry.forEach(function (unit) {
        if (unit.flow === "inFlight") {
          setFlow(unit, "pending");
          unit.flowRequest = 0;
        }
      });
    }
    requests = new Map();
    openRequests = 0;
    openFar = 0;
    anchorIds = new Map();
    unitAnchor = new Map();
    hotIds = new Set();
    pendingCursor = 0;
    run = null;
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
      sample += units[i].kind === "block" ? units[i].plain : units[i].text;
    }
    return sample.length > SAMPLE_LIMIT ? sample.slice(0, SAMPLE_LIMIT) : sample;
  }

  function writeRun(unit, text) {
    var nodes = unit.nodes;
    var originals = unit.originals;
    var parents = unit.parents;
    if (!nodes.length) {
      return false;
    }
    // The answer was built from these nodes: every one of them must still be in
    // the document, under the parent it was read from, in the same order. A
    // page that moved or removed one has changed the sentence, and writing the
    // old answer would empty the wrong node.
    for (var c = 0; c < nodes.length; c++) {
      if (!nodes[c].isConnected) {
        return false;
      }
      if (parents) {
        if (nodes[c].parentNode !== parents[c]) {
          return false;
        }
        if (c > 0 && parents[c] === parents[c - 1] && nodes[c - 1].nextSibling !== nodes[c]) {
          return false;
        }
      }
    }

    // The answer was built from one run: the nodes must still be one run. A
    // boundary the page put between two of them has split the sentence, and
    // writing the whole answer into the first node would empty the text on the
    // far side of that boundary.
    if (!runIntact(nodes)) {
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
    var value = lead + text + trail;
    document.title = value;
    // Record the element the assignment produced and the raw text it holds, so
    // a later title-element replacement stays distinguishable from a text edit.
    writtenTitle = value;
    writtenTitleNode = titleElement();
    return true;
  }

  function settleMutations() {
    if (!observer) {
      return;
    }
    var records = observer.takeRecords();
    if (records.length) {
      // Hand the page's own changes to the normal path before we start moving
      // nodes around.
      onMutations(records);
    }
  }

  function matchAt(re, text, at) {
    re.lastIndex = at;
    var match = re.exec(text);
    return match && match.index === at ? match : null;
  }

  function pushText(owner, value) {
    if (value === "") {
      return;
    }
    var last = owner.children.length ? owner.children[owner.children.length - 1] : null;
    if (last && last.type === "text") {
      last.value += value;
      return;
    }
    owner.children.push({ type: "text", value: value });
  }

  // Every marker element must still sit in the container or marked element it
  // was read from, and the answer must nest its markers the way the page did.
  function checkPlacement(unit, node) {
    for (var i = 0; i < node.children.length; i++) {
      var child = node.children[i];
      if (child.type !== "marker") {
        continue;
      }
      var parent = child.parentN ? unit.markers[child.parentN - 1] : null;
      if (unit.markerParent.get(child.element) !== parent) {
        return false;
      }
      if (child.element.parentNode !== (parent || unit.container)) {
        return false;
      }
      if (!checkPlacement(unit, child)) {
        return false;
      }
    }
    return true;
  }

  /**
   * Reads an answer to a marked block into the tree it describes. Tolerates
   * case and stray whitespace inside the tags, rejects anything it cannot map
   * back: a missing or repeated marker, another tag, broken nesting, a marker
   * that moved to another parent, an element the page removed.
   */
  function parseAnswer(unit, text) {
    var root = { type: "root", children: [], n: 0, element: null };
    var stack = [root];
    var seen = Object.create(null);
    var total = unit.markers.length;
    var i = 0;

    while (i < text.length) {
      var lt = text.indexOf("<", i);
      if (lt < 0) {
        pushText(stack[stack.length - 1], text.slice(i));
        break;
      }
      if (lt > i) {
        pushText(stack[stack.length - 1], text.slice(i, lt));
      }
      var open = matchAt(OPEN_MARKER, text, lt);
      if (open) {
        var id = parseInt(open[1], 10);
        if (!(id >= 1 && id <= total) || seen[id]) {
          return null;
        }
        seen[id] = true;
        var parent = stack[stack.length - 1];
        var node = {
          type: "marker",
          n: id,
          element: unit.markers[id - 1],
          children: [],
          parentN: parent.type === "marker" ? parent.n : 0
        };
        parent.children.push(node);
        stack.push(node);
        i = lt + open[0].length;
        continue;
      }
      var close = matchAt(CLOSE_MARKER, text, lt);
      if (close && stack.length > 1) {
        stack.pop();
        i = lt + close[0].length;
        continue;
      }
      return null;
    }
    if (stack.length !== 1) {
      return null;
    }
    for (var n = 1; n <= total; n++) {
      if (!seen[n]) {
        return null;
      }
    }
    return checkPlacement(unit, root) ? root : null;
  }

  // Whether these items hold nothing but whitespace.
  function wordless(items) {
    for (var i = 0; i < items.length; i++) {
      var item = items[i];
      if (item.type === "text") {
        if (/\S/.test(item.value)) {
          return false;
        }
      } else if (!wordless(item.children)) {
        return false;
      }
    }
    return true;
  }

  // An answer whose markers hold no words at all, only padding: writing it
  // would empty the paragraph and leave its links blank.
  function hasWords(node) {
    return !wordless(node.children);
  }

  /**
   * Every marker the block was read from still carries a label after
   * normalization. An answer such as "Read   here" keeps words outside the
   * links, so hasWords() accepts it, but normalization empties the markers and
   * the page's own link text would be dropped. A nonblank label (even "1")
   * stays valid.
   */
  function labelsIntact(items) {
    for (var i = 0; i < items.length; i++) {
      var item = items[i];
      if (item.type !== "marker") {
        continue;
      }
      if (wordless(item.children) || !labelsIntact(item.children)) {
        return false;
      }
    }
    return true;
  }

  function firstChar(items) {
    for (var i = 0; i < items.length; i++) {
      var item = items[i];
      if (item.type === "text") {
        if (item.value !== "") {
          return item.value.charAt(0);
        }
      } else {
        var head = firstChar(item.children);
        if (head !== "") {
          return head;
        }
      }
    }
    return "";
  }

  function lastChar(items) {
    for (var i = items.length - 1; i >= 0; i--) {
      var item = items[i];
      if (item.type === "text") {
        if (item.value !== "") {
          return item.value.charAt(item.value.length - 1);
        }
      } else {
        var tail = lastChar(item.children);
        if (tail !== "") {
          return tail;
        }
      }
    }
    return "";
  }

  function pushTextValue(out, value) {
    if (value === "") {
      return;
    }
    var last = out.length ? out[out.length - 1] : null;
    if (last && last.type === "text") {
      last.value += value;
      return;
    }
    out.push({ type: "text", value: value });
  }

  /**
   * Collapses whitespace and rebuilds the spacing around markers.
   *
   * ML Kit pads the inside of every marker with spaces, so whitespace at the
   * edges of a marker's own content is ignored. A boundary between a marker and
   * its neighbour then gets one space only when the answer had whitespace
   * outside the tag there, or the page's own text had whitespace at the same
   * boundary of that marker. Punctuation wins over both, and two letters or
   * digits that would be glued get one space. The whole block's edges are
   * handled by edge().
   */
  function normalizeLevel(items, spaces, inner) {
    var list = [];
    var i;

    for (i = 0; i < items.length; i++) {
      var item = items[i];
      if (item.type === "text") {
        pushTextValue(list, item.value.replace(/\s+/g, " "));
        continue;
      }
      list.push({
        type: "marker",
        n: item.n,
        element: item.element,
        children: normalizeLevel(item.children, spaces, true)
      });
    }

    if (inner) {
      if (list.length && list[0].type === "text") {
        list[0].value = list[0].value.replace(/^ +/, "");
      }
      if (list.length && list[list.length - 1].type === "text") {
        list[list.length - 1].value = list[list.length - 1].value.replace(/ +$/, "");
      }
      while (list.length && list[0].type === "text" && list[0].value === "") {
        list.shift();
      }
      while (
        list.length &&
        list[list.length - 1].type === "text" &&
        list[list.length - 1].value === ""
      ) {
        list.pop();
      }
    }

    var out = [];
    for (i = 0; i < list.length; i++) {
      var cur = list[i];
      var prev = i > 0 ? list[i - 1] : null;
      var next = i + 1 < list.length ? list[i + 1] : null;
      var content = "";
      var right = "";

      if (cur.type === "text") {
        content = cur.value;
        if (prev && prev.type === "marker") {
          content = content.replace(/^ +/, "");
        }
        if (next && next.type === "marker") {
          content = content.replace(/ +$/, "");
        }
        right = content.charAt(0);
      } else {
        right = firstChar(cur.children);
      }

      if (prev && (prev.type === "marker" || cur.type === "marker")) {
        var source = false;
        if (prev.type === "marker" && spaces && spaces[prev.n - 1]) {
          source = spaces[prev.n - 1].after;
        }
        if (cur.type === "marker" && spaces && spaces[cur.n - 1]) {
          source = source || spaces[cur.n - 1].before;
        }
        var answer = false;
        if (prev.type === "text" && cur.type === "marker") {
          answer = / $/.test(prev.value);
        } else if (prev.type === "marker" && cur.type === "text") {
          answer = /^ /.test(cur.value);
        }
        var left = lastChar(out);
        var want = source || answer;
        if (
          want &&
          (NO_SPACE_BEFORE.indexOf(right) >= 0 || NO_SPACE_AFTER.indexOf(left) >= 0)
        ) {
          want = false;
        }
        if (!want && left !== "" && right !== "" && WORD.test(left) && WORD.test(right)) {
          want = true;
        }
        if (want && left !== "") {
          pushTextValue(out, " ");
        }
      }

      if (cur.type === "text") {
        pushTextValue(out, content);
      } else {
        out.push(cur);
      }
    }
    return out;
  }

  // The whole block keeps the page's own leading and trailing whitespace.
  function edge(items, lead, trail) {
    var out = [];
    for (var i = 0; i < items.length; i++) {
      if (items[i].type === "text") {
        if (items[i].value !== "") {
          var last = out.length ? out[out.length - 1] : null;
          if (last && last.type === "text") {
            last.value += items[i].value;
          } else {
            out.push({ type: "text", value: items[i].value });
          }
        }
      } else {
        out.push(items[i]);
      }
    }
    if (lead) {
      if (out.length && out[0].type === "text") {
        out[0].value = lead + out[0].value;
      } else {
        out.unshift({ type: "text", value: lead });
      }
    }
    if (trail) {
      if (out.length && out[out.length - 1].type === "text") {
        out[out.length - 1].value += trail;
      } else {
        out.push({ type: "text", value: trail });
      }
    }
    return out;
  }

  function emitLevel(target, items, unit, created) {
    var doc = target.ownerDocument;
    for (var i = 0; i < items.length; i++) {
      var item = items[i];
      if (item.type === "text") {
        if (item.value === "") {
          continue;
        }
        var text = doc.createTextNode(item.value);
        writtenText.set(text, item.value);
        created.push(text);
        target.appendChild(text);
        continue;
      }
      var element = item.element;
      if (!unit.originalChildren) {
        unit.originalChildren = new Map();
      }
      if (!unit.originalChildren.has(element)) {
        unit.originalChildren.set(
          element,
          Array.prototype.slice.call(element.childNodes)
        );
      }
      // Anything that is not text and not one of the markers of this level (an
      // image, an empty span, a comment) stays at the front, in its own order.
      var keep = [];
      var children = element.childNodes;
      for (var k = 0; k < children.length; k++) {
        var child = children[k];
        if (child.nodeType === 3) {
          continue;
        }
        if (child.nodeType === 1 && unit.markerSet.has(child)) {
          continue;
        }
        keep.push(child);
      }
      while (element.firstChild) {
        element.removeChild(element.firstChild);
      }
      for (k = 0; k < keep.length; k++) {
        element.appendChild(keep[k]);
      }
      emitLevel(element, item.children, unit, created);
      target.appendChild(element);
    }
  }

  // Put the translated tree into the page, keeping the original element nodes.
  function placeTree(unit, root) {
    var container = unit.container;
    var nodes = unit.nodes;
    var i;
    for (i = 0; i < nodes.length; i++) {
      if (nodes[i].parentNode !== container) {
        return false;
      }
    }
    var before = nodes[nodes.length - 1].nextSibling;
    var normalized = normalizeLevel(root.children, unit.markerSpaces, false);
    if (!labelsIntact(normalized)) {
      // The answer emptied one of the page's own links: writing it would take
      // the link's text away and put nothing back. The block goes out as runs
      // instead, like any other unusable answer.
      return false;
    }
    var items = edge(normalized, unit.lead, unit.trail);
    var created = [];
    var fragment = container.ownerDocument.createDocumentFragment();
    emitLevel(fragment, items, unit, created);

    for (i = 0; i < nodes.length; i++) {
      if (nodes[i].parentNode === container) {
        container.removeChild(nodes[i]);
      }
    }
    var top = [];
    while (fragment.firstChild) {
      var child = fragment.firstChild;
      top.push(child);
      if (before && before.parentNode === container) {
        container.insertBefore(child, before);
      } else {
        container.appendChild(child);
      }
    }

    if (!unit.originalNodes) {
      unit.originalNodes = nodes.slice();
    }
    var lists = new Map();
    for (i = 0; i < unit.markers.length; i++) {
      lists.set(unit.markers[i], Array.prototype.slice.call(unit.markers[i].childNodes));
    }
    var texts = [];
    for (i = 0; i < created.length; i++) {
      texts.push({ node: created[i], value: writtenText.get(created[i]) });
    }
    var owned = top.slice();
    for (i = 0; i < created.length; i++) {
      owned.push(created[i]);
    }
    for (i = 0; i < unit.markers.length; i++) {
      owned.push(unit.markers[i]);
    }

    var previous = unit.owned;
    unit.writtenTop = top;
    unit.writtenChildren = lists;
    unit.writtenTexts = texts;
    unit.nodes = top.slice();
    unit.owned = owned;
    for (i = 0; i < owned.length; i++) {
      nodeToUnit.set(owned[i], unit);
    }
    for (i = 0; i < previous.length; i++) {
      if (nodeToUnit.get(previous[i]) === unit && owned.indexOf(previous[i]) < 0) {
        nodeToUnit.delete(previous[i]);
      }
    }
    return true;
  }

  function writeBlock(unit, text) {
    if (!unit.markers.length) {
      // Plain text inside a block is written exactly like a run.
      return writeRun(unit, text) ? "written" : "skip";
    }
    if (!unit.container.isConnected) {
      return "skip";
    }
    settleMutations();
    var parsed = parseAnswer(unit, text);
    // Markers and padding are not a translation: a page that would lose every
    // word falls back to its runs, which are translated one by one.
    if (!parsed || !hasWords(parsed)) {
      return "fallback";
    }
    var placed = placeTree(unit, parsed);
    if (observer) {
      observer.takeRecords();
    }
    return placed ? "written" : "fallback";
  }

  // The answer to a marked block could not be used: send the block in the old
  // pieces and keep it that way until its text changes.
  function fallbackBlock(unit) {
    var runs = [];
    var units = [];
    collectRuns(unit.nodes, runs);
    for (var i = 0; i < runs.length; i++) {
      var entries = syncRunsForNodes(runs[i].nodes);
      for (var k = 0; k < entries.length; k++) {
        if (entries[k]) {
          units.push(entries[k].unit);
        }
      }
    }
    for (i = 0; i < unit.nodes.length; i++) {
      fallbackText.set(unit.nodes[i], unit.text);
    }
    // A visible block that could not be written as one piece hands its runs
    // over, so "ready" waits for them and counts what they report.
    var watched = !!run && run.visible.has(unit.id);
    dropUnit(unit);
    if (watched) {
      run.visible.delete(unit.id);
    }
    for (i = 0; i < units.length; i++) {
      markPending(units[i]);
      if (watched && isEligibleText(units[i].text)) {
        run.visible.set(units[i].id, units[i].text);
      }
    }
    pump();
  }

  // A node that now sits in a skipped subtree: notranslate, a SKIP tag or
  // contenteditable (all hard), or translate="no" whose nearest explicit,
  // valid value turns translation off. Editability is not inherited by the
  // scan's bookkeeping, so it is rechecked when a pending answer arrives.
  // Hard exclusions hold wherever they sit; the translate state is the nearest
  // explicit one, so an opt-in below an inherited "no" is still eligible.
  function inSkippedSubtree(node) {
    var element = node && node.nodeType === 1 ? node : node ? node.parentElement : null;
    var off = null;
    for (; element; element = element.parentElement) {
      if (isHardSkipped(element)) {
        return true;
      }
      if (off === null) {
        var flag = translateFlag(element);
        if (flag !== undefined) {
          off = flag;
        }
      }
    }
    return off === true;
  }

  // The unit's source still belongs to a translatable, non-editable subtree. A
  // page that turned a collected paragraph into an editor while an answer was
  // pending must not have that answer written into it. For a marked block every
  // element that travels inside it and every text node it was read from is
  // checked too: a link that becomes editable while the block is pending owns
  // its own text, and rebuilding the markers would overwrite it.
  //
  // The anchor alone does not decide: it can sit under an inherited
  // translate="no" while the text the answer changes has its own explicit
  // translate="yes" (a span opt-in below an excluded div). The nearest explicit
  // attribute wins for the nodes that are written; hard exclusions hold
  // wherever they sit, and text without an opt-in still inherits the exclusion.
  function stillEligible(unit) {
    if (unit.kind === "title") {
      // The same rule syncTitle() collects with: an inherited translate="no"
      // or a hard exclusion on the document root (a "notranslate" class on
      // <html>) skips the title too, so a pending answer must not be written
      // into it.
      return !(
        document.documentElement &&
        (translateOff(document.documentElement) ||
          hardSkippedFrom(document.documentElement))
      );
    }
    if (unit.kind === "attr") {
      return !attributesSkipped(unit.element) && !ancestorNotranslate(unit.element);
    }
    var i;
    // A fallback run can cross inline elements, so its text nodes may sit in
    // subtrees of their own: a link that becomes an editor while the answer is
    // pending owns its text, and the write would empty the editor's node.
    var texts = unit.kind === "run" ? unit.nodes || [] : unit.texts || [];
    for (i = 0; i < texts.length; i++) {
      if (inSkippedSubtree(texts[i])) {
        return false;
      }
    }
    if (unit.kind === "block" && unit.markers.length) {
      for (i = 0; i < unit.markers.length; i++) {
        if (inSkippedSubtree(unit.markers[i])) {
          return false;
        }
      }
    }
    return true;
  }

  /**
   * Writes one answer and says what became of it: "written", "stale" when the
   * page no longer holds what the request was made from (or excluded it),
   * "fallback" when a block has to go out as runs instead, and "rejected" when
   * the answer itself could not be used.
   */
  function writeUnit(unit, text, source) {
    if (!unit) {
      // The page removed the unit while its answer was on its way.
      return "stale";
    }
    // A unit whose current text is not eligible is not pending work: it was
    // not offered, so any reply for it is stale (for example text that became
    // blank while the answer was in flight).
    if (!isEligibleText(unit.text)) {
      return "stale";
    }
    // A source from an older version of the text is a stale reply; writing it
    // would show a translation of words the page no longer has.
    if (typeof source === "string" && source !== unit.text) {
      return "stale";
    }
    var value = text.trim();
    if (value === "") {
      return "rejected";
    }
    if (!sourceIntact(unit)) {
      return "stale";
    }
    if (!stillEligible(unit)) {
      // The page excluded this text while the answer was in flight. The offer
      // is gone with it: when the exclusion lifts and the text is the same, it
      // must be offered again instead of matching the old emission.
      unit.lastEmitted = null;
      return "stale";
    }
    if (unit.kind === "run") {
      if (!writeRun(unit, value)) {
        return "stale";
      }
    } else if (unit.kind === "block") {
      var status = writeBlock(unit, value);
      if (status === "fallback") {
        fallbackBlock(unit);
        return "fallback";
      }
      if (status !== "written") {
        return "stale";
      }
    } else if (unit.kind === "attr") {
      if (!unit.element.isConnected) {
        return "stale";
      }
      writeAttr(unit, value);
    } else {
      writeTitle(unit, value);
    }
    unit.translated = true;
    setFlow(unit, "done");
    unit.flowRequest = 0;
    untrack(unit);
    // A done unit is no longer work the pump may send, so it leaves the front
    // set too: otherwise every finished paragraph stays in the scan that builds
    // each new request.
    hotIds.delete(unit.id);
    return "written";
  }

  function restoreRun(unit) {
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
  }

  // A saved node the page has put back somewhere else no longer belongs to
  // this range: reinserting it would take it out of its new parent. Nodes
  // inside the translated tree this script wrote are still ours (markers and
  // non-text children travel with the block), and detached ones are waiting
  // for the undo.
  function savedNodeReused(unit, node) {
    if (!node || !node.parentNode) {
      return false;
    }
    var top = unit.writtenTop || [];
    for (var parent = node; parent; parent = parent.parentNode) {
      if (top.indexOf(parent) >= 0) {
        return false;
      }
    }
    return true;
  }

  function savedNodesReused(unit) {
    var lists = [unit.originalNodes || []];
    if (unit.originalChildren) {
      unit.originalChildren.forEach(function (nodes) {
        lists.push(nodes);
      });
    }
    for (var i = 0; i < lists.length; i++) {
      for (var k = 0; k < lists[i].length; k++) {
        if (savedNodeReused(unit, lists[i][k])) {
          return true;
        }
      }
    }
    return false;
  }

  // Put the page's own nodes back, but only while the block still holds
  // exactly what this script wrote.
  function restoreBlock(unit) {
    if (!unit.markers.length) {
      restoreRun(unit);
      return;
    }
    var top = unit.writtenTop;
    var original = unit.originalNodes;
    if (!top || !original || !blockIntact(unit, top) || savedNodesReused(unit)) {
      return;
    }
    var parent = unit.container;
    var before = top[top.length - 1].nextSibling;
    var i;
    for (i = 0; i < top.length; i++) {
      if (top[i].parentNode === parent) {
        parent.removeChild(top[i]);
      }
    }
    if (unit.originalChildren) {
      unit.originalChildren.forEach(function (nodes, element) {
        while (element.firstChild) {
          element.removeChild(element.firstChild);
        }
        for (var k = 0; k < nodes.length; k++) {
          element.appendChild(nodes[k]);
        }
      });
    }
    for (i = 0; i < original.length; i++) {
      if (before && before.parentNode === parent) {
        parent.insertBefore(original[i], before);
      } else {
        parent.appendChild(original[i]);
      }
    }
  }

  function restore() {
    var restored = 0;
    stopRun();
    registry.forEach(function (unit) {
      if (unit.kind === "run") {
        restoreRun(unit);
      } else if (unit.kind === "block") {
        restoreBlock(unit);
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
        if (titleIsOurs()) {
          document.title = unit.original;
        }
      }
      restored++;
    });
    registry = new Map();
    cappedUnits = 0;
    pendingIds = new Set();
    hotIds = new Set();
    pendingOrder = [];
    pendingDirty = true;
    pendingCursor = 0;
    nodeToUnit = new WeakMap();
    attrUnits = new WeakMap();
    nodeOriginal = new WeakMap();
    writtenText = new WeakMap();
    replacedText = new WeakSet();
    writtenAttr = new WeakMap();
    fallbackText = new WeakMap();
    titleUnit = null;
    writtenTitle = null;
    writtenTitleNode = null;
    return restored;
  }

  /**
   * Scans the page for the caller: what language it claims, a sample of the
   * untranslated text, and how many units wait for translation. It posts
   * nothing and installs nothing, so it can be called before a run exists.
   */
  function prepare() {
    prune();
    var ordered = collect(!!run);
    var units = [];
    var count = 0;
    for (var i = 0; i < ordered.length; i++) {
      var unit = ordered[i];
      if (unit.translated || unit.undoOnly || !isEligibleText(unit.text)) {
        continue;
      }
      units.push(unit);
      count++;
    }
    return { lang: langOf(), sample: sampleOf(units), count: count };
  }

  /**
   * Starts a run: the page is scanned again, changed units become pending work,
   * the observers go up, and the pump sends its first requests. The run starts
   * lazy, so those are the visible and near units only. A run that is still
   * active is replaced, and its answers are ignored from then on.
   */
  function begin(options) {
    var settings = options || {};
    var number =
      typeof settings.run === "number" && isFinite(settings.run) && settings.run > 0
        ? Math.floor(settings.run)
        : lastRun + 1;
    var budget =
      typeof settings.maxInFlight === "number" &&
      isFinite(settings.maxInFlight) &&
      settings.maxInFlight >= 1
        ? Math.floor(settings.maxInFlight)
        : 1;

    stopRun();
    lastRun = number;
    installObserver();
    ensureObservers();

    var watching = new Map();
    run = {
      id: number,
      maxInFlight: budget,
      visible: watching,
      ready: false,
      // A run starts lazy: far work waits for the reader or for eager().
      eager: false,
      nextRequest: 1
    };

    // Units the page disconnected since the last scan must give their slots
    // back before collection runs into the cap, or new visible text on a page
    // that replaced its own paragraphs would get no unit at all.
    prune();
    var ordered = collect(true);
    for (var i = 0; i < ordered.length; i++) {
      var unit = ordered[i];
      if (unit.translated || unit.undoOnly) {
        continue;
      }
      // The same eligibility rule as collection: an ineligible revision is not
      // pending work, but keeps its originals so valid text can come back.
      if (!isEligibleText(unit.text)) {
        forgetPending(unit);
        continue;
      }
      // A new run asks again for everything that is not written yet, including
      // the units an earlier run failed on.
      if (unit.flow !== "pending") {
        setFlow(unit, "pending");
        unit.flowRequest = 0;
        unit.flowText = null;
      }
      classify(unit);
      track(unit);
      if (unit.zone.visible) {
        watching.set(unit.id, unit.text);
      }
    }

    pump();
    return { visible: watching.size };
  }

  /**
   * Lets the current run translate far work too. Native calls this when the
   * reader opens find-in-page, so a search finds translated text everywhere.
   * Answers 1 when a run is active (switched now or already eager) and 0 when
   * there is none; a call for an old run is harmless. The run goes back to
   * lazy when the next one begins.
   */
  function eager() {
    var current = run;
    if (!current) {
      return 0;
    }
    current.eager = true;
    pump();
    return 1;
  }

  /**
   * Answers the request with that id. items is a list of [index, text|null]
   * pairs; a null text reports that item as failed. Each index is answered once
   * in total, so a native side that translates in several calls can deliver
   * them one after another. An unknown run or request is ignored.
   */
  function deliver(runId, requestId, items) {
    var current = run;
    if (!current || current.id !== runId) {
      return 0;
    }
    if (typeof requestId !== "number") {
      return 0;
    }
    var request = requests.get(requestId);
    if (!request) {
      return 0;
    }
    if (!items || typeof items.length !== "number") {
      return 0;
    }
    var written = 0;
    for (var i = 0; i < items.length; i++) {
      var item = items[i];
      if (!item || typeof item.length !== "number" || item.length < 2) {
        continue;
      }
      var index = item[0];
      if (
        typeof index !== "number" ||
        index % 1 !== 0 ||
        index < 0 ||
        index >= request.slots.length
      ) {
        continue;
      }
      var slot = request.slots[index];
      if (slot.answered) {
        continue;
      }
      slot.answered = true;
      request.open--;
      var unit = registry.get(slot.id);
      var status = "failed";
      if (typeof item[1] === "string") {
        if (unit && (unit.flow !== "inFlight" || unit.flowRequest !== requestId)) {
          // A newer request carries this unit again (its text changed away and
          // back while this request was open). The slot is consumed, but the
          // unit belongs to its current request: writing or falling back here
          // would drop a block whose newer answer is still on its way.
          status = "stale";
        } else {
          status = writeUnit(unit, item[1], slot.text);
        }
      } else if (
        !unit ||
        !isEligibleText(unit.text) ||
        slot.text !== unit.text ||
        !sourceIntact(unit)
      ) {
        // A failure report for words the page has already replaced is not a
        // translation failure: the answer is stale, and the scan that the
        // page's change scheduled asks for the new text instead.
        status = "stale";
      }
      if (status === "written") {
        written++;
      } else if (unit && unit.flow === "inFlight" && unit.flowRequest === requestId) {
        if (status === "stale") {
          if (slot.text !== unit.text) {
            // The scan has already seen other text for this unit: queue it
            // again under that text instead of dropping its work.
            setFlow(unit, "pending");
            unit.flowRequest = 0;
          } else {
            // The page changed the source before the answer arrived. The unit
            // is not pending work until the scheduled scan reads it again, and
            // this stale reply is not a failure.
            if (!sourceIntact(unit)) {
              // The page's new source may rescan to the same string ("Hello
              // world" with a double space collapses back): without the
              // emission record that scan offers the text again.
              unit.lastEmitted = null;
            }
            forgetPending(unit);
          }
        } else {
          // An explicit null from native and an answer that could not be used
          // count as failed; a stale or excluded unit does not, and a scan
          // that changes its text queues it again.
          setFlow(unit, "failed");
          unit.flowFailed = status === "failed" || status === "rejected";
          unit.flowText = slot.text;
        }
      }
    }
    if (request.open <= 0 && requests.get(requestId) === request) {
      requests.delete(requestId);
      openRequests = openRequests > 0 ? openRequests - 1 : 0;
      if (request.far && openFar > 0) {
        openFar--;
      }
    }
    pump();
    return written;
  }

  Object.defineProperty(window, "__zTranslate", {
    value: {
      prepare: prepare,
      begin: begin,
      deliver: deliver,
      eager: eager,
      restore: restore
    },
    enumerable: false,
    writable: false,
    configurable: false
  });
})();
