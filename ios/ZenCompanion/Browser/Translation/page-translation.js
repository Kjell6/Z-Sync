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
 * as the page has them, and the answer is expected to carry the same markers
 * wherever the translation puts those elements. Engines pad the inside of a
 * marker with spaces, so whitespace at a marker's edges is ignored and the
 * spaces around it are rebuilt from the answer's own outside whitespace and
 * the page's, with punctuation and glued words corrected. A block whose text
 * contains "<" or ">" is not marked up, because markers could not be told
 * apart from the page's own text; it is sent as old-style runs, one per piece.
 * Native drops any unit over 5000 characters (maxTextLength), so a marked
 * block over 4000 is sent as runs too, and a run itself is cut into pieces at
 * text-node boundaries; a text node longer than that is left out and splits the
 * run, so the text on either side is still offered.
 *
 * Identity
 * --------
 * A block keeps its id while its node set is stable. When the page replaces
 * translated text, the stored original is replaced and the unit is re-emitted
 * with the same id. Removing every node of a block frees its id. A node the
 * page adds next to a translated range does not replace that range's stored
 * originals: the range stays restorable and the added nodes are units of their
 * own. The same holds when the page removes the separator between two written
 * ranges: each range that is still exactly what this script wrote keeps its
 * originals instead of being merged into one, so Show original restores both
 * sides and does not put the removed separator back.
 *
 * A plain block keeps the original of every text node (nodeOriginal), so a
 * translated plain block is still described by the page's own words. A marked
 * block keeps the page's original top-level nodes and every marked element's
 * original children, so restore puts the page's own nodes back.
 *
 * Own writes
 * ----------
 * Every value this script writes is recorded before it is written
 * (writtenText / writtenAttr / writtenTitle). A unit whose current value still
 * equals what was written keeps its stored original, so the observer does not
 * echo translations back to native. A page that writes something else to a
 * translated node or attribute replaces that original. A node the page changes
 * before this script ever wrote to it also takes its live value as original.
 *
 * Writing a marked block moves elements and creates text nodes, so before
 * writing, pending observer records are handed to the normal handler, and
 * after writing they are taken and discarded. Text nodes this script created
 * are still tracked in writtenText, so a later page edit of them is a page
 * change again.
 *
 * Restore only undoes values that still equal this script's last write and a
 * block structure that is still exactly what this script wrote; page edits and
 * removed attributes are left alone.
 *
 * Lazy units
 * ----------
 * Like Firefox's translations-document.sys.mjs, translation starts at the
 * viewport instead of at the top of the page. A unit is "visible" when its
 * anchor intersects the viewport, and "near" when the anchor lies within 1.5
 * viewport heights above or below it (and 0.5 viewport widths left or right).
 * An anchor whose rect is all zeros (display:none, detached) is neither
 * visible nor near.
 *
 * The anchor of a block is its container element (or the parent of its first
 * node), the anchor of an attr unit is its element, and the title unit always
 * counts as visible. Several units can share one anchor (anchor -> Set of ids).
 *
 * Interface
 * ---------
 * start(options) -> { lang, sample, units: [{ id, text, visible }], deferred }
 *   options.lazy (default true) translates the viewport first. With it, units
 *   holds only untranslated units near the viewport: all visible ones in
 *   document order first, then near ones ordered by distance (closest first).
 *   deferred is the number of untranslated units held back. sample still
 *   covers every untranslated unit of the page, because language detection
 *   needs it. With lazy: false, or when window.IntersectionObserver is
 *   missing, every untranslated unit is returned with visible: true and
 *   deferred is 0. Classification inside start() is synchronous and reads
 *   getBoundingClientRect against window.innerHeight/innerWidth.
 *
 *   Held-back anchors are watched with one IntersectionObserver (root null,
 *   rootMargin "150% 50% 150% 50%"). When an anchor enters the near zone, its
 *   untranslated units that were not requested yet are posted as
 *   { type: "units", units: [{ id, text, visible }] }, batched. When an anchor
 *   of a requested but untranslated unit leaves the near zone, the unit goes
 *   back to deferred and ids are posted as { type: "drop", ids: [...] }; it is
 *   posted again when it comes near. A requested unit whose nodes the page
 *   removes from the document is dropped the same way, so native does not work
 *   on text that is gone. A requested unit that scrolls into the
 *   viewport is promoted: it is posted again as visible: true, which native
 *   treats as "move to the front"; a second IntersectionObserver (root null,
 *   rootMargin "0px") watches for that, and an id is promoted at most once
 *   until it is dropped. Units the page adds or changes follow the same rule.
 *   A unit apply() translates stops being observed.
 *
 * eager() -> number posted. Leaves lazy mode: every deferred untranslated unit
 *   is posted with visible: false and the IntersectionObserver is stopped.
 *   For a future find-in-page, and when the page is printed.
 *
 * apply(results) -> number written. Each result is { id, text, source? }.
 *   source is the text the translation was made from. When it is a string and
 *   no longer matches the unit's current text, that result is stale and is
 *   skipped. Omitting source keeps the old behaviour: always write.
 *   A result is also skipped while the live document no longer holds the text
 *   the unit was built from (a title or text node the page changed before the
 *   debounced scan caught up): the next scan offers the new text instead, so
 *   the page's own update is never overwritten or stored as the original.
 *   text of a marked block carries the same <span id="mN"> markers, anywhere
 *   and in any nesting the translation needs, and in any case and spacing.
 *   An answer whose markers cannot be mapped back to the block (one missing,
 *   one twice, another tag, wrong nesting, an element the page removed) is not
 *   written: the block goes back to being runs, which are posted as a normal
 *   units message, and it is not offered as a block again until its text
 *   changes.
 * restore() -> number of units visited. Disconnects both observers and clears
 *   all deferred state.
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
  // Native drops any unit whose text is longer than this
  // (PageTranslationMessage.maxTextLength), so nothing longer is sent.
  var MAX_TEXT = 5000;
  // A marked block stays well below that once markers and collapsed
  // whitespace are counted; past this it is sent as runs instead.
  var MAX_MARKED = 4000;
  var LETTER = /\p{L}/u;
  // Near zone margins, in viewport fractions (Firefox uses "150% 50%").
  var NEAR_HEIGHT = 1.5;
  var NEAR_WIDTH = 0.5;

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
  var nodeToUnit = new WeakMap();
  var attrUnits = new WeakMap();
  var nodeOriginal = new WeakMap();
  var writtenText = new WeakMap();
  var writtenAttr = new WeakMap();
  // Text of a block that had to go back to runs, by its top-level nodes. It
  // stays in pieces until that text changes.
  var fallbackText = new WeakMap();
  var titleUnit = null;
  var writtenTitle = null;

  var nextId = 1;
  var cap = DEFAULT_MAX_UNITS;
  var active = false;
  var observer = null;
  var timer = null;
  var lastUrl = window.location.href;

  var lazyMode = true;
  var lazyObserver = null;
  var deferred = new Set();
  var requested = new Set();
  var unitAnchor = new Map();
  var anchorUnits = new Map();
  var promoObserver = null;
  var promoAnchors = new Set();
  var visiblePosted = new Set();
  // Ids of requested units that left the page, waiting for one drop message.
  var pendingDrops = [];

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
  }

  // True when every descendant of an element is inline and not skipped, so
  // the element can travel inside a block as one marked piece.
  function inlineOnly(element) {
    var children = element.childNodes;
    for (var i = 0; i < children.length; i++) {
      var child = children[i];
      if (child.nodeType !== 1) {
        continue;
      }
      if (isSkipped(child) || !INLINE[tagOf(child)]) {
        return false;
      }
      if (!inlineOnly(child)) {
        return false;
      }
    }
    return true;
  }

  // Text of an element and its inline descendants, skipped subtrees left out.
  function inlineText(element) {
    var text = "";
    var children = element.childNodes;
    for (var i = 0; i < children.length; i++) {
      var child = children[i];
      if (child.nodeType === 3) {
        text += child.nodeValue;
      } else if (child.nodeType === 1 && !isSkipped(child)) {
        text += inlineText(child);
      }
    }
    return text;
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
   * old-style runs; so is a block that had to fall back after an answer that
   * could not be mapped. Skipped subtrees are not entered at all.
   */
  function scan() {
    var out = [];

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

    function walk(element) {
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
          for (k = 0; k < nodes.length; k++) {
            if (hasAngleNode(nodes[k])) {
              collectRuns(nodes, out);
              return;
            }
          }
        }
        out.push({ kind: "block", container: element, nodes: nodes });
      }

      for (var i = 0; i < children.length; i++) {
        var child = children[i];
        if (child.nodeType === 3) {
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
        if (isSkipped(child)) {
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
          flush();
          if (!info.allInline || !info.letters) {
            // Either the element holds something that is not inline (it is a
            // boundary, but its own content is still the page's) or it has no
            // letters at all ("[2]" in a sup): it stays where it is and ends
            // the block.
            walk(child);
            flush();
          }
          continue;
        }
        flush();
        walk(child);
        flush();
      }
      flush();
    }

    var root = document.body || document.documentElement;
    if (root) {
      if (root === document.body) {
        collectAttributes(root, out);
      }
      walk(root);
    }
    return out;
  }

  function newUnit(kind) {
    var unit = {
      id: nextId++,
      kind: kind,
      text: "",
      plain: "",
      lastEmitted: null,
      translated: false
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
    return unit;
  }

  function dropUnit(unit) {
    if (!unit) {
      return;
    }
    // Native may still have this unit queued. A requested unit that is not
    // translated yet has to be taken out of that queue, or native keeps working
    // on text the page has removed and its answer is thrown away.
    if (requested.has(unit.id) && !unit.translated) {
      pendingDrops.push(unit.id);
    }
    untrack(unit);
    registry.delete(unit.id);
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

  function result(unit, isNew, text) {
    // Anything over MAX_TEXT is not offered at all: native would drop it
    // without telling us. Runs are split before they get here; attributes,
    // titles and marked blocks cannot be split and are simply skipped.
    var eligible = text !== "" && text.length <= MAX_TEXT && LETTER.test(text);
    if (!eligible) {
      // Forget the last emission: when the source turns valid again it has to be
      // offered even if it matches what was sent before.
      unit.lastEmitted = null;
      if (isNew) {
        dropUnit(unit);
        return null;
      }
      return { unit: unit, emit: false };
    }
    var emit = isNew || text !== unit.lastEmitted;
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
  // text this script wrote to it.
  function textIntact(nodes, originals) {
    if (nodes.length !== originals.length) {
      return false;
    }
    for (var i = 0; i < nodes.length; i++) {
      var live = nodes[i].nodeValue;
      if (live === originals[i]) {
        continue;
      }
      var written = writtenText.get(nodes[i]);
      if (written === undefined || live !== written) {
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
        document.title === unit.original ||
        (writtenTitle !== null && document.title === writtenTitle)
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
    return textIntact(unit.nodes || [], unit.originals || []);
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
    return textIntact(nodes, unit.originals) ? nodes : null;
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
        found.push({ at: at, length: range.length });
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

    if (primary && primary.markers.length && blockIntact(primary, nodes)) {
      return { unit: primary, emit: false };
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

    var built = buildBlock(container, nodes);

    if (built.markers.length) {
      var down = fallbackText.get(nodes[0]);
      if (down !== undefined && down === built.source) {
        return syncRunsIn(descriptor);
      }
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
      if (registry.size >= cap || !LETTER.test(built.plain)) {
        return null;
      }
      primary = newUnit("block");
      isNew = true;
    }

    for (i = 0; i < others.length; i++) {
      dropUnit(others[i]);
    }

    var previousOwned = primary.owned;
    primary.container = container;
    primary.nodes = nodes.slice();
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
    return result(primary, isNew, built.source);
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
      var entries;
      if (descriptor.kind === "run") {
        entries = syncRunsForNodes(descriptor.nodes);
      } else if (descriptor.kind === "block") {
        entries = syncBlock(descriptor);
        if (!entries) {
          entries = [];
        } else if (!Array.isArray(entries)) {
          entries = [entries];
        }
      } else {
        entries = [syncAttr(descriptor.element, descriptor.name, descriptor.value)];
      }
      for (var k = 0; k < entries.length; k++) {
        var entry = entries[k];
        if (entry) {
          ordered.push(entry.unit);
          if (entry.emit) {
            changed.push(entry.unit);
          }
        }
      }
    }

    if (posting) {
      publish(changed);
    }
    return ordered;
  }

  function postUnits(items) {
    for (var start = 0; start < items.length; start += MESSAGE_BATCH) {
      var batch = items.slice(start, start + MESSAGE_BATCH);
      if (batch.length) {
        post({ type: "units", units: batch });
      }
    }
  }

  function postDrops(ids) {
    for (var start = 0; start < ids.length; start += MESSAGE_BATCH) {
      var batch = ids.slice(start, start + MESSAGE_BATCH);
      if (batch.length) {
        post({ type: "drop", ids: batch });
      }
    }
  }

  // Everything one scan or prune pass dropped goes out as one message.
  function flushDrops() {
    if (!pendingDrops.length) {
      return;
    }
    var ids = pendingDrops;
    pendingDrops = [];
    postDrops(ids);
  }

  function sendUnits(units) {
    var items = [];
    for (var i = 0; i < units.length; i++) {
      items.push({ id: units[i].id, text: units[i].text });
    }
    postUnits(items);
  }

  // Report units the page added or changed. In lazy mode a unit is only sent
  // once its anchor is near; otherwise it is held back and watched. A held-back
  // unit native still had queued is dropped, so it can be requested again.
  function publish(units) {
    if (!lazyMode) {
      sendUnits(units);
      return;
    }
    var batch = [];
    var drops = [];
    for (var i = 0; i < units.length; i++) {
      var unit = units[i];
      if (unit.translated) {
        continue;
      }
      var zone = zoneOfUnit(unit);
      if (zone.near) {
        mark(unit, zone);
        batch.push({ id: unit.id, text: unit.text, visible: zone.visible });
      } else {
        var wasRequested = requested.has(unit.id);
        mark(unit, zone);
        if (wasRequested) {
          drops.push(unit.id);
        }
      }
    }
    postUnits(batch);
    postDrops(drops);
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

  // ---- Near-viewport tracking -------------------------------------------
  //
  // Everything here is only used in lazy mode. deferred and requested hold ids
  // of untranslated units; unitAnchor maps an id to the element that is
  // watched for it, and anchorUnits maps that element back to the set of ids
  // sharing it.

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

  var FAR = { visible: false, near: false, distance: Infinity };

  function zoneOfRect(rect) {
    if (
      !rect ||
      (rect.width === 0 && rect.height === 0 && rect.top === 0 && rect.left === 0)
    ) {
      return FAR;
    }
    var view = viewportSize();
    var height = view.height;
    var width = view.width;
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
      rect.top <= height + height * NEAR_HEIGHT &&
      rect.bottom >= -height * NEAR_HEIGHT &&
      rect.left <= width + width * NEAR_WIDTH &&
      rect.right >= -width * NEAR_WIDTH;
    return { visible: visible, near: near, distance: Math.sqrt(dx * dx + dy * dy) };
  }

  function zoneOf(element) {
    if (!element || typeof element.getBoundingClientRect !== "function") {
      return FAR;
    }
    try {
      return zoneOfRect(element.getBoundingClientRect());
    } catch (error) {
      return FAR;
    }
  }

  function zoneOfUnit(unit) {
    if (unit.kind === "title") {
      return { visible: true, near: true, distance: 0 };
    }
    return zoneOf(anchorOf(unit));
  }

  function forgetAnchor(anchor, id) {
    var ids = anchorUnits.get(anchor);
    if (!ids) {
      return;
    }
    ids.delete(id);
    if (ids.size === 0) {
      anchorUnits.delete(anchor);
      if (lazyObserver) {
        try {
          lazyObserver.unobserve(anchor);
        } catch (error) {
          // Already detached; nothing to stop watching.
        }
      }
    }
  }

  function track(unit, anchor) {
    var previous = unitAnchor.get(unit.id);
    if (previous === anchor) {
      return;
    }
    if (previous !== undefined) {
      forgetAnchor(previous, unit.id);
    }
    unitAnchor.set(unit.id, anchor);
    var ids = anchorUnits.get(anchor);
    if (!ids) {
      ids = new Set();
      anchorUnits.set(anchor, ids);
    }
    ids.add(unit.id);
    if (lazyObserver) {
      try {
        lazyObserver.observe(anchor);
      } catch (error) {
        // Detached anchor; it can never come near.
      }
    }
  }

  function untrack(unit) {
    deferred.delete(unit.id);
    requested.delete(unit.id);
    visiblePosted.delete(unit.id);
    var anchor = unitAnchor.get(unit.id);
    if (anchor !== undefined) {
      unitAnchor.delete(unit.id);
      forgetAnchor(anchor, unit.id);
      refreshPromotion(anchor);
    }
  }

  // Record where the unit stands now and start watching its anchor.
  function mark(unit, zone) {
    if (unit.kind === "title") {
      requested.add(unit.id);
      visiblePosted.add(unit.id);
      return;
    }
    var anchor = anchorOf(unit);
    if (!anchor) {
      requested.delete(unit.id);
      deferred.add(unit.id);
      visiblePosted.delete(unit.id);
      return;
    }
    track(unit, anchor);
    if (zone.near) {
      requested.add(unit.id);
      deferred.delete(unit.id);
      if (zone.visible) {
        visiblePosted.add(unit.id);
      } else {
        visiblePosted.delete(unit.id);
      }
    } else {
      requested.delete(unit.id);
      deferred.add(unit.id);
      visiblePosted.delete(unit.id);
    }
    refreshPromotion(anchor);
  }

  function ensureLazyObserver() {
    if (lazyObserver || typeof window.IntersectionObserver !== "function") {
      return;
    }
    lazyObserver = new window.IntersectionObserver(onIntersection, {
      root: null,
      rootMargin: "150% 50% 150% 50%"
    });
  }

  // The exact viewport: tells us when a requested unit scrolled into view, so
  // native can move it to the front of its queue.
  function ensurePromotionObserver() {
    if (promoObserver || typeof window.IntersectionObserver !== "function") {
      return;
    }
    promoObserver = new window.IntersectionObserver(onViewport, {
      root: null,
      rootMargin: "0px"
    });
  }

  // Watch an anchor with the viewport observer only while it carries a
  // requested unit that was posted as near and is still untranslated.
  function refreshPromotion(anchor) {
    if (!promoObserver || !anchor) {
      return;
    }
    var ids = anchorUnits.get(anchor);
    var watch = false;
    if (ids) {
      ids.forEach(function (id) {
        if (watch || !requested.has(id) || visiblePosted.has(id)) {
          return;
        }
        var unit = registry.get(id);
        watch = !!unit && !unit.translated;
      });
    }
    if (watch) {
      if (!promoAnchors.has(anchor)) {
        promoAnchors.add(anchor);
        try {
          promoObserver.observe(anchor);
        } catch (error) {
          // Detached anchor; it cannot enter the viewport.
        }
      }
    } else if (promoAnchors.has(anchor)) {
      promoAnchors.delete(anchor);
      try {
        promoObserver.unobserve(anchor);
      } catch (error) {
        // Already detached; nothing to stop watching.
      }
    }
  }

  function onViewport(entries) {
    if (!active || !lazyMode) {
      return;
    }
    var batch = [];
    for (var i = 0; i < entries.length; i++) {
      var entry = entries[i];
      var anchor = entry.target;
      var ids = anchorUnits.get(anchor);
      if (!ids) {
        continue;
      }
      // Trust the observer: an anchor that just reaches the bottom edge can be
      // reported as intersecting with a zero-area rect that the strict
      // visible check rejects, and no second callback follows when it moves
      // one pixel further in.
      if (!entry.isIntersecting) {
        continue;
      }
      var unitIds = [];
      ids.forEach(function (id) {
        unitIds.push(id);
      });
      for (var k = 0; k < unitIds.length; k++) {
        var id = unitIds[k];
        var unit = registry.get(id);
        if (!unit || unit.translated || !requested.has(id) || visiblePosted.has(id)) {
          continue;
        }
        visiblePosted.add(id);
        batch.push({ id: id, text: unit.text, visible: true });
      }
      refreshPromotion(anchor);
    }
    postUnits(batch);
  }

  function stopLazy() {
    if (lazyObserver) {
      lazyObserver.disconnect();
      lazyObserver = null;
    }
    if (promoObserver) {
      promoObserver.disconnect();
      promoObserver = null;
    }
    deferred = new Set();
    requested = new Set();
    unitAnchor = new Map();
    anchorUnits = new Map();
    promoAnchors = new Set();
    visiblePosted = new Set();
  }

  function onIntersection(entries) {
    if (!active || !lazyMode) {
      return;
    }
    var batch = [];
    var drops = [];
    for (var i = 0; i < entries.length; i++) {
      var anchor = entries[i].target;
      var ids = anchorUnits.get(anchor);
      if (!ids) {
        continue;
      }
      // Re-read the rect: the entry only says the anchor crossed into or out of
      // the near zone, and the shadow of the viewport decides which units are
      // visible right now.
      var zone = zoneOf(anchor);
      var unitIds = [];
      ids.forEach(function (id) {
        unitIds.push(id);
      });
      for (var k = 0; k < unitIds.length; k++) {
        var id = unitIds[k];
        var unit = registry.get(id);
        if (!unit || unit.translated) {
          continue;
        }
        if (zone.near) {
          if (requested.has(id)) {
            continue;
          }
          requested.add(id);
          deferred.delete(id);
          if (zone.visible) {
            visiblePosted.add(id);
          } else {
            visiblePosted.delete(id);
          }
          batch.push({ id: id, text: unit.text, visible: zone.visible });
        } else if (requested.has(id)) {
          requested.delete(id);
          visiblePosted.delete(id);
          deferred.add(id);
          drops.push(id);
        }
      }
      refreshPromotion(anchor);
    }
    postUnits(batch);
    postDrops(drops);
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
    if (!active || document.hidden) {
      return;
    }
    checkRoute();
    prune();
    collect(true);
    flushDrops();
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
      attributeFilter: [
        "title",
        "alt",
        "placeholder",
        "aria-label"
      ]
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
    stopLazy();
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
      sample += units[i].kind === "block" ? units[i].plain : units[i].text;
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
    var items = edge(
      normalizeLevel(root.children, unit.markerSpaces, false),
      unit.lead,
      unit.trail
    );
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
    if (!parsed) {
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
        var entry = entries[k];
        if (entry && entry.emit) {
          units.push(entry.unit);
        }
      }
    }
    for (i = 0; i < unit.nodes.length; i++) {
      fallbackText.set(unit.nodes[i], unit.text);
    }
    dropUnit(unit);
    // Each piece has its own anchor and may be far from the viewport even when
    // the block was visible, so publish() classifies and watches every one of
    // them instead of posting them all with the block's flag.
    publish(units);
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
      if (!sourceIntact(unit)) {
        continue;
      }
      if (unit.kind === "run") {
        if (!writeRun(unit, text)) {
          continue;
        }
      } else if (unit.kind === "block") {
        var status = writeBlock(unit, text);
        if (status === "fallback") {
          fallbackBlock(unit);
          continue;
        }
        if (status !== "written") {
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
      untrack(unit);
      written++;
    }
    flushDrops();
    return written;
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

  // Put the page's own nodes back, but only while the block still holds
  // exactly what this script wrote.
  function restoreBlock(unit) {
    if (!unit.markers.length) {
      restoreRun(unit);
      return;
    }
    var top = unit.writtenTop;
    var original = unit.originalNodes;
    if (!top || !original || !blockIntact(unit, top)) {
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
    uninstall();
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
    fallbackText = new WeakMap();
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
    var wantsLazy = !(options && options.lazy === false);
    lazyMode = wantsLazy && typeof window.IntersectionObserver === "function";
    if (lazyMode) {
      ensureLazyObserver();
      ensurePromotionObserver();
    } else {
      // Leaving lazy mode: nothing is held back or watched any more.
      stopLazy();
    }
    if (!active) {
      active = true;
      installObserver();
    }
    prune();
    var ordered = collect(false);
    flushDrops();
    var pending = [];
    for (var i = 0; i < ordered.length; i++) {
      // Native drops units over its text limit without a word, so they are not
      // offered (attributes and titles cannot be split).
      if (!ordered[i].translated && ordered[i].text.length <= MAX_TEXT) {
        pending.push(ordered[i]);
      }
    }
    var started = { lang: langOf(), sample: sampleOf(pending), units: [], deferred: 0 };
    if (!lazyMode) {
      for (i = 0; i < pending.length; i++) {
        started.units.push({ id: pending[i].id, text: pending[i].text, visible: true });
      }
      return started;
    }

    var visible = [];
    var near = [];
    for (i = 0; i < pending.length; i++) {
      var unit = pending[i];
      var zone = zoneOfUnit(unit);
      mark(unit, zone);
      if (zone.near) {
        if (zone.visible) {
          visible.push({ unit: unit, index: i, distance: zone.distance });
        } else {
          near.push({ unit: unit, index: i, distance: zone.distance });
        }
      }
    }
    // Closest to the viewport first; ties keep document order.
    near.sort(function (left, right) {
      return left.distance - right.distance || left.index - right.index;
    });
    for (i = 0; i < visible.length; i++) {
      started.units.push({ id: visible[i].unit.id, text: visible[i].unit.text, visible: true });
    }
    for (i = 0; i < near.length; i++) {
      started.units.push({ id: near[i].unit.id, text: near[i].unit.text, visible: false });
    }
    started.deferred = pending.length - started.units.length;
    return started;
  }

  // Leave lazy mode: everything held back is requested at once, and nothing is
  // watched any more. Used for find-in-page and for printing the page.
  function eager() {
    lazyMode = false;
    var items = [];
    deferred.forEach(function (id) {
      var unit = registry.get(id);
      if (unit && !unit.translated) {
        items.push({ id: unit.id, text: unit.text, visible: false });
      }
    });
    stopLazy();
    postUnits(items);
    return items.length;
  }

  function isActive() {
    return active;
  }

  Object.defineProperty(window, "__zTranslate", {
    value: {
      start: start,
      eager: eager,
      apply: apply,
      restore: restore,
      isActive: isActive
    },
    enumerable: false,
    writable: false,
    configurable: false
  });
})();
