"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const { JSDOM } = require("jsdom");

const script = fs.readFileSync(path.join(__dirname, "..", "page-translation.js"), "utf8");

function setup(body, options) {
  const settings = options || {};
  const title = settings.title === undefined ? "" : settings.title;
  const dom = new JSDOM(
    "<!doctype html><html lang=\"en\"><head><title>" +
      title +
      "</title></head><body>" +
      body +
      "</body></html>",
    {
      url: "https://example.com/",
      pretendToBeVisual: true,
      runScripts: "outside-only"
    }
  );
  const posted = [];
  dom.window.zTranslate = {
    postMessage(raw) {
      posted.push(JSON.parse(raw));
    }
  };
  // jsdom has no layout, so every element reports an all-zero rect, which lazy
  // mode would treat as neither visible nor near. Give elements a default rect
  // in the viewport so tests that do not care about geometry see every unit;
  // individual tests override it with setRect().
  dom.window.Element.prototype.getBoundingClientRect = function () {
    return { top: 0, left: 0, width: 300, height: 20, right: 300, bottom: 20 };
  };
  const observers = [];
  if (!settings.noIO) {
    dom.window.IntersectionObserver = class FakeIntersectionObserver {
      constructor(callback, observerOptions) {
        this.callback = callback;
        this.options = observerOptions;
        this.elements = new Set();
        this.disconnected = false;
        observers.push(this);
      }
      observe(element) {
        this.elements.add(element);
      }
      unobserve(element) {
        this.elements.delete(element);
      }
      disconnect() {
        this.disconnected = true;
        this.elements.clear();
      }
      trigger(targets) {
        this.callback(
          Array.from(targets, function (target) {
            return { target: target, isIntersecting: true };
          })
        );
      }
    };
  }
  dom.window.eval(script);
  return {
    dom: dom,
    window: dom.window,
    doc: dom.window.document,
    posted: posted,
    api: dom.window.__zTranslate,
    observers: observers
  };
}

// jsdom reports no geometry; give one element an explicit rect. The viewport
// of a jsdom window with pretendToBeVisual is 1024x768.
function setRect(element, top, left, width, height) {
  const l = left || 0;
  const w = width === undefined ? 300 : width;
  const h = height === undefined ? 20 : height;
  element.getBoundingClientRect = function () {
    return { top: top, left: l, width: w, height: h, right: l + w, bottom: top + h };
  };
}

function delay(ms) {
  return new Promise(function (resolve) {
    setTimeout(resolve, ms);
  });
}

// Arrays built inside the jsdom window have a different prototype, so copy
// them into this realm before comparing.
function textsOf(units) {
  return Array.from(units, function (unit) {
    return unit.text;
  });
}

function idsOf(units) {
  return Array.from(units, function (unit) {
    return unit.id;
  });
}

// Translates a unit without knowing its markup: every word outside a marker
// tag is shouted, the tags themselves stay as they are.
function shout(text) {
  return text
    .split(/(<\/?span[^>]*>)/i)
    .map(function (part, index) {
      return index % 2 === 0 ? part.toUpperCase() : part;
    })
    .join("");
}

test("collect, apply and restore round-trip keeps the body markup identical", function () {
  const page = setup(
    "<h1>Heading <b>bold</b></h1>" +
      "<p title=\"Tip\">Hello <b>big</b> <em>world</em>, <a href=\"#\">link</a>.</p>" +
      "<ul><li>First</li><li>Second <u>item</u></li></ul>"
  );
  const before = page.doc.body.innerHTML;
  const started = page.api.start();

  assert.ok(started.units.length > 0);
  const drafted = started.units.map(function (unit) {
    return { id: unit.id, text: shout(unit.text) };
  });
  assert.equal(page.api.apply(drafted), started.units.length);
  assert.notEqual(page.doc.body.innerHTML, before);

  assert.equal(page.api.restore(), started.units.length);
  assert.equal(page.doc.body.innerHTML, before);
  assert.equal(page.api.isActive(), false);
});

test("inline formatting and links join one sentence into one block", function () {
  const page = setup(
    "<p>Hello <b>big</b> world</p><p>Read <a href=\"#\">more</a> here</p>"
  );
  const texts = textsOf(page.api.start().units);
  assert.deepEqual(texts, [
    'Hello <span id="m1">big</span> world',
    'Read <span id="m1">more</span> here'
  ]);
});

test("a paragraph with two links is one unit with markers in document order", function () {
  const page = setup(
    "<p>De stad wordt in het <a href=\"/ams\">Amsterdams</a> ook " +
      "<a href=\"/mokum\">Mokum</a> genoemd</p>"
  );
  const units = page.api.start().units;
  assert.equal(units.length, 1);
  assert.equal(
    units[0].text,
    'De stad wordt in het <span id="m1">Amsterdams</span> ook ' +
      '<span id="m2">Mokum</span> genoemd'
  );
});

test("a reordered answer moves the page's own link nodes", function () {
  const page = setup(
    "<p>De stad wordt in het <a href=\"/ams\">Amsterdams</a> ook " +
      "<a href=\"/mokum\">Mokum</a> genoemd</p>"
  );
  const doc = page.doc;
  const ams = doc.querySelectorAll("a")[0];
  const mokum = doc.querySelectorAll("a")[1];
  const units = page.api.start().units;

  assert.equal(
    page.api.apply([
      {
        id: units[0].id,
        text:
          'The city is also called <span id="m2">Mokum</span> in ' +
          '<span id="m1">Amsterdam</span>'
      }
    ]),
    1
  );

  assert.equal(
    doc.querySelector("p").innerHTML,
    'The city is also called <a href="/mokum">Mokum</a> in ' +
      '<a href="/ams">Amsterdam</a>'
  );
  assert.equal(doc.querySelectorAll("a")[0], mokum);
  assert.equal(doc.querySelectorAll("a")[1], ams);
  assert.equal(ams.getAttribute("href"), "/ams");
  assert.equal(ams.textContent, "Amsterdam");
});

test("an answer with uppercase tags and loose spacing is understood", function () {
  const page = setup("<p>Hello <a href=\"#\">world</a></p>");
  const units = page.api.start().units;
  assert.equal(
    page.api.apply([{ id: units[0].id, text: '<Span ID = "M1"> Welt </ Span>' }]),
    1
  );
  // The padding inside the tag is ML Kit's, not the page's.
  assert.equal(page.doc.querySelector("p").innerHTML, '<a href="#">Welt</a>');
});

test("spaces around markers survive and none is invented", function () {
  const page = setup("<p>foo <a href=\"#\">bar</a> baz</p>");
  const units = page.api.start().units;
  assert.equal(
    page.api.apply([{ id: units[0].id, text: 'x <span id="m1">y</span> z' }]),
    1
  );
  assert.equal(page.doc.querySelector("p").innerHTML, 'x <a href="#">y</a> z');

  const other = setup("<p>He said <a href=\"#\">hi</a>.</p>");
  const more = other.api.start().units;
  assert.equal(
    other.api.apply([
      { id: more[0].id, text: 'He said <span id="m1">hi</span>.' }
    ]),
    1
  );
  assert.equal(
    other.doc.querySelector("p").innerHTML,
    'He said <a href="#">hi</a>.'
  );
});

test("a letterless inline element splits the block and stays in place", function () {
  const page = setup("<p>Text <sup>[2]</sup> more</p>");
  const started = page.api.start();
  assert.deepEqual(textsOf(started.units), ["Text", "more"]);

  page.api.apply(
    started.units.map(function (unit) {
      return { id: unit.id, text: "T:" + unit.text };
    })
  );
  assert.equal(
    page.doc.querySelector("p").innerHTML,
    "T:Text <sup>[2]</sup> T:more"
  );
});

test("padding inside a marker does not put a space before a period", function () {
  const page = setup(
    "<p>Het <a href=\"#a\">land</a> werd <a href=\"#b\">rijk</a> en " +
      "<a href=\"#c\">machtig</a>: het <a href=\"#d\">Koninkrijk der Nederlanden</a>. " +
      "De stad ligt aan het water.</p>"
  );
  const units = page.api.start().units;
  assert.equal(units.length, 1);
  assert.equal(
    page.api.apply([
      {
        id: units[0].id,
        text:
          'The <Span ID = "M1"> country </ span> became <Span ID = "M2"> rich </ span> ' +
          'and <Span ID = "M3"> powerful </ span>: the<Span ID = "M4"> Kingdom of the ' +
          "Netherlands </ Span>. The city is on the water."
      }
    ]),
    1
  );
  assert.equal(
    page.doc.querySelector("p").textContent,
    "The country became rich and powerful: the Kingdom of the " +
      "Netherlands. The city is on the water."
  );
});

test("padding inside a marker after an opening bracket is ignored", function () {
  const page = setup("<p>Hauskatze (<a href=\"#\">Felis catus</a>)</p>");
  const units = page.api.start().units;
  assert.equal(
    page.api.apply([
      { id: units[0].id, text: 'Domestic cat (<span id = "m1"> Felis Catus </ span>)' }
    ]),
    1
  );
  assert.equal(
    page.doc.querySelector("p").textContent,
    "Domestic cat (Felis Catus)"
  );
});

test("a reordered marker keeps the space the page had", function () {
  const page = setup(
    "<p>De <a href=\"#a\">dam</a> in de <a href=\"#b\">Amstel</a></p>"
  );
  const units = page.api.start().units;
  assert.equal(
    page.api.apply([
      {
        id: units[0].id,
        text: 'The<span id="m2">Amstel</span> in the<span id="m1">dam</span>'
      }
    ]),
    1
  );
  assert.equal(
    page.doc.querySelector("p").textContent,
    "The Amstel in the dam"
  );
  assert.equal(page.doc.querySelectorAll("a")[0].getAttribute("href"), "#b");
});

test("a marker glued to the next word gets a space", function () {
  const page = setup(
    "<p>Een toestroom van buitenlanders leidde tot " +
      "<a href=\"#\">stadsuitbreidingen</a>, waaronder de grachten.</p>"
  );
  const units = page.api.start().units;
  assert.equal(
    page.api.apply([
      {
        id: units[0].id,
        text:
          'An influx of foreigners led to <span id = "m1"> urban expansions ' +
          "</ span>including the canals."
      }
    ]),
    1
  );
  assert.equal(
    page.doc.querySelector("p").textContent,
    "An influx of foreigners led to urban expansions including the canals."
  );
});

test("nested inline elements nest their markers", function () {
  const page = setup("<p>Go <a href=\"#\"><b>here</b> now</a> please</p>");
  const units = page.api.start().units;
  assert.equal(
    units[0].text,
    'Go <span id="m1"><span id="m2">here</span> now</span> please'
  );

  assert.equal(
    page.api.apply([
      {
        id: units[0].id,
        text: 'Geh <span id="m1">bitte <span id="m2">hier</span> jetzt</span>'
      }
    ]),
    1
  );
  assert.equal(
    page.doc.querySelector("p").innerHTML,
    'Geh <a href="#">bitte <b>hier</b> jetzt</a>'
  );
});

test("a nested marker keeps the space the page had before it", function () {
  const page = setup("<p>Read <a href=\"#\">foo <b>—bar</b></a> tail</p>");
  const units = page.api.start().units;
  assert.equal(
    units[0].text,
    'Read <span id="m1">foo <span id="m2">—bar</span></span> tail'
  );

  // The answer leaves out the space before the nested marker; the page had one.
  assert.equal(
    page.api.apply([
      {
        id: units[0].id,
        text: 'Read <span id="m1">foo<span id="m2">—baz</span></span> tail'
      }
    ]),
    1
  );
  assert.equal(page.doc.querySelector("p").textContent, "Read foo —baz tail");
  assert.equal(page.doc.querySelector("b").textContent, "—baz");
});

test("a citation nested in a marked element stays in place", function () {
  const page = setup("<p>Intro <span>Read this<sup>[2]</sup></span></p>");
  const started = page.api.start();
  // The sup has no letters, so it ends the sentence instead of travelling in a
  // marker and being moved in front of the translation.
  assert.deepEqual(textsOf(started.units), ["Intro", "Read this"]);

  page.api.apply(
    started.units.map(function (unit) {
      return { id: unit.id, text: "T:" + unit.text };
    })
  );
  assert.equal(
    page.doc.querySelector("p").innerHTML,
    "T:Intro <span>T:Read this<sup>[2]</sup></span>"
  );

  page.api.restore();
  assert.equal(
    page.doc.querySelector("p").innerHTML,
    "Intro <span>Read this<sup>[2]</sup></span>"
  );
});

test("a block with an angle bracket in its text is sent as runs", function () {
  const page = setup("<p>1 &lt; 2 and <a href=\"#\">more</a></p>");
  const texts = textsOf(page.api.start().units);
  assert.deepEqual(texts, ["1 < 2 and", "more"]);
  texts.forEach(function (text) {
    assert.equal(text.indexOf("<span"), -1);
  });
});

test("an answer without a marker falls back to runs until the text changes", async function () {
  const page = setup("<p id=\"p\">Read <a href=\"#\">more</a> here</p>");
  const started = page.api.start();
  assert.equal(started.units.length, 1);
  assert.equal(page.api.apply([{ id: started.units[0].id, text: "Lies hier" }]), 0);

  const posted = messagesOf(page.posted, "units");
  assert.equal(posted.length, 1);
  assert.deepEqual(textsOf(posted[0].units), ["Read", "more", "here"]);
  assert.ok(posted[0].units[0].id > started.units[0].id);

  // A page change elsewhere does not offer the block again.
  const other = page.doc.createElement("p");
  other.textContent = "Elsewhere";
  page.doc.body.appendChild(other);
  await delay(500);
  const again = messagesOf(page.posted, "units");
  assert.equal(again.length, 2);
  assert.deepEqual(textsOf(again[1].units), ["Elsewhere"]);

  // Changing the block's text does.
  page.doc.getElementById("p").firstChild.nodeValue = "Read on ";
  await delay(500);
  const last = messagesOf(page.posted, "units")[2];
  assert.equal(last.units.length, 1);
  assert.match(last.units[0].text, /<span id="m1">more<\/span>/);
});

test("fallback runs use their own viewport classification", function () {
  // The paragraph is visible, but its link sits far below the near zone.
  const page = setup("<p id=\"p\">Read <a href=\"#\" id=\"a\">more</a> here</p>");
  const doc = page.doc;
  const paragraph = doc.getElementById("p");
  const link = doc.getElementById("a");
  setRect(paragraph, 0);
  setRect(link, 6000);

  const started = page.api.start();
  assert.equal(started.units.length, 1);
  // An answer without the marker makes the block fall back to runs.
  assert.equal(page.api.apply([{ id: started.units[0].id, text: "Lies hier" }]), 0);

  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.deepEqual(textsOf(units[0].units), ["Read", "here"]);
  assert.deepEqual(flagsOf(units[0].units), [true, true]);

  // The link's own run is deferred and watched, not posted as visible.
  const observer = page.observers[0];
  assert.ok(observer.elements.has(link), "the far link run should be observed");

  setRect(link, 100);
  observer.trigger([link]);
  const later = messagesOf(page.posted, "units")[1];
  assert.deepEqual(textsOf(later.units), ["more"]);
  assert.deepEqual(flagsOf(later.units), [true]);
});

test("writing a marked block does not echo units", async function () {
  const page = setup("<p>Own <a href=\"#\">write</a> test</p>");
  const units = page.api.start().units;
  assert.equal(
    page.api.apply([
      { id: units[0].id, text: 'Eigen <span id="m1">schrijf</span> test' }
    ]),
    1
  );
  await delay(500);
  assert.deepEqual(page.posted, []);
});

test("the sample of a marked block has no markers", function () {
  const page = setup("<p>Hello <a href=\"#\">big</a> world</p>", { title: "Doc" });
  const started = page.api.start();
  assert.equal(started.sample, "Doc\nHello big world");
  assert.equal(started.sample.indexOf("<span"), -1);
});

function longText(length, letter) {
  return new Array(length + 1).join(letter);
}

test("a marked block over 4000 characters is sent as runs", function () {
  const page = setup(
    "<p>" +
      longText(2100, "a") +
      " <a href=\"#\">" +
      longText(2100, "b") +
      "</a> " +
      longText(100, "c") +
      "</p>"
  );
  const units = page.api.start().units;
  assert.equal(units.length, 3);
  textsOf(units).forEach(function (text) {
    assert.equal(text.indexOf("<span"), -1);
  });
  assert.equal(units[0].text.length, 2100);
  assert.equal(units[1].text.length, 2100);
});

test("a plain block over the text limit is split at its text nodes", function () {
  const chunk = longText(1000, "x");
  const page = setup("<p id=\"p\"></p>");
  const paragraph = page.doc.getElementById("p");
  // Adjacent text nodes stay separate in the DOM, so the paragraph is one block
  // of six nodes; a page's own node is never cut.
  for (let i = 0; i < 6; i++) {
    paragraph.appendChild(page.doc.createTextNode(chunk));
  }
  const units = page.api.start().units;
  assert.equal(units.length, 2);
  assert.ok(units[0].text.length <= 5000, String(units[0].text.length));
  assert.ok(units[1].text.length <= 5000, String(units[1].text.length));
  assert.equal(units[0].text.length + units[1].text.length, 6000);

  page.api.apply(
    units.map(function (unit) {
      return { id: unit.id, text: "T" + unit.id };
    })
  );
  assert.equal(
    paragraph.textContent,
    "T" + units[0].id + "T" + units[1].id
  );

  page.api.restore();
  assert.equal(paragraph.textContent, chunk + chunk + chunk + chunk + chunk + chunk);
});

test("text over the limit that cannot be split is not sent", function () {
  const page = setup(
    "<p>" + longText(6000, "z") + "</p>" +
      "<img alt=\"" + longText(5100, "y") + "\">"
  );
  assert.deepEqual(textsOf(page.api.start().units), []);
});

test("one oversized text node does not hide the text next to it", function () {
  const big = longText(5001, "x");
  const page = setup(
    "<p>Alpha text<!--c-->" + big + "<!--c-->Omega text</p>"
  );
  const paragraph = page.doc.querySelector("p");
  const units = page.api.start().units;
  assert.deepEqual(textsOf(units), ["Alpha text", "Omega text"]);

  page.api.apply(
    units.map(function (unit) {
      return { id: unit.id, text: "T:" + unit.text };
    })
  );
  assert.equal(paragraph.childNodes[2].nodeValue, big);

  page.api.restore();
  assert.equal(paragraph.textContent, "Alpha text" + big + "Omega text");
});

test("skipped subtrees, editable blocks and letterless text are not units", function () {
  const page = setup(
    "<p>Visible</p>" +
      "<code>code text</code>" +
      "<pre>pre text</pre>" +
      "<p class=\"notranslate\">class skip</p>" +
      "<div translate=\"no\">attribute skip</div>" +
      "<div contenteditable=\"true\">edited text</div>" +
      "<script>var x = 1;</script>" +
      "<p>12345</p>" +
      "<p>!!!</p>"
  );
  const texts = textsOf(page.api.start().units);
  assert.deepEqual(texts, ["Visible"]);
});

test("attributes and the document title are units, translated and restored", function () {
  const page = setup(
    "<img alt=\"A photo\">" +
      "<input placeholder=\"Search\">" +
      "<div aria-label=\"Close\">x</div>" +
      "<button title=\"Save\">Go</button>",
    { title: "Page Title" }
  );
  const doc = page.doc;
  const started = page.api.start();
  const texts = started.units.map(function (unit) {
    return unit.text;
  });
  ["Page Title", "A photo", "Search", "Close", "Save", "Go"].forEach(function (text) {
    assert.ok(texts.indexOf(text) >= 0, "missing unit for " + text);
  });

  page.api.apply(
    started.units.map(function (unit) {
      return { id: unit.id, text: "T:" + unit.text };
    })
  );

  assert.equal(doc.title, "T:Page Title");
  assert.equal(doc.querySelector("img").getAttribute("alt"), "T:A photo");
  assert.equal(doc.querySelector("input").getAttribute("placeholder"), "T:Search");
  assert.equal(doc.querySelector("div[aria-label]").getAttribute("aria-label"), "T:Close");
  assert.equal(doc.querySelector("button").getAttribute("title"), "T:Save");

  page.api.restore();
  assert.equal(doc.title, "Page Title");
  assert.equal(doc.querySelector("img").getAttribute("alt"), "A photo");
  assert.equal(doc.querySelector("input").getAttribute("placeholder"), "Search");
  assert.equal(doc.querySelector("div[aria-label]").getAttribute("aria-label"), "Close");
  assert.equal(doc.querySelector("button").getAttribute("title"), "Save");
});

test("leading and trailing whitespace survive a write", function () {
  const page = setup("<p> Hello <b>world</b> </p>");
  const started = page.api.start();
  assert.equal(started.units[0].text, 'Hello <span id="m1">world</span>');

  const paragraph = page.doc.querySelector("p");
  const bold = paragraph.querySelector("b");

  page.api.apply([
    { id: started.units[0].id, text: 'Hallo <span id="m1">Welt</span>' }
  ]);

  assert.equal(paragraph.firstChild.nodeValue, " Hallo ");
  assert.equal(bold.firstChild.nodeValue, "Welt");
  assert.equal(paragraph.lastChild.nodeValue, " ");

  page.api.restore();
  assert.equal(paragraph.innerHTML, " Hello <b>world</b> ");
  assert.equal(paragraph.firstChild.nodeValue, " Hello ");
});

test("new page content is posted in batches and own writes are not echoed", async function () {
  const page = setup("<p>Hello</p>");
  const started = page.api.start();
  page.api.apply([{ id: started.units[0].id, text: "Hallo" }]);
  await delay(500);
  assert.deepEqual(page.posted, []);

  const paragraph = page.doc.createElement("p");
  paragraph.textContent = "New words";
  page.doc.body.appendChild(paragraph);
  await delay(500);

  const messages = page.posted.filter(function (message) {
    return message.type === "units";
  });
  assert.equal(messages.length, 1);
  assert.deepEqual(textsOf(messages[0].units), ["New words"]);
});

test("the page replacing translated text re-posts that unit with the same id", async function () {
  const page = setup("<p>Hello</p>");
  const started = page.api.start();
  const id = started.units[0].id;
  page.api.apply([{ id: id, text: "Hallo" }]);

  page.doc.querySelector("p").firstChild.nodeValue = "Changed by page";
  await delay(500);

  const messages = page.posted.filter(function (message) {
    return message.type === "units";
  });
  assert.equal(messages.length, 1);
  assert.equal(messages[0].units[0].id, id);
  assert.equal(messages[0].units[0].text, "Changed by page");

  page.api.restore();
  assert.equal(page.doc.querySelector("p").textContent, "Changed by page");
});

test("a page change inside a marked block re-posts it with the same id", async function () {
  const page = setup("<p id=\"p\">Old <a href=\"#\">link</a> tail</p>");
  const started = page.api.start();
  const id = started.units[0].id;
  page.api.apply([{ id: id, text: 'Neu <span id="m1">Link</span> Ende' }]);

  page.doc.getElementById("p").firstChild.nodeValue = "Page says ";
  await delay(500);

  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.equal(units[0].units[0].id, id);
  assert.equal(
    units[0].units[0].text,
    'Page says <span id="m1">Link</span> Ende'
  );
});

test("removed nodes are pruned and their ids stop applying", async function () {
  const page = setup("<p>Hello</p><p>Other</p>");
  const started = page.api.start();
  const id = started.units[0].id;

  page.doc.querySelector("p").remove();
  await delay(500);

  assert.equal(page.api.apply([{ id: id, text: "Hallo" }]), 0);
});

test("a pushState route change is reported on the next flush", async function () {
  const page = setup("<p>Hello</p>");
  page.api.start();
  page.window.history.pushState({}, "", "/next-page");
  page.doc.querySelector("p").appendChild(page.doc.createTextNode(" more"));
  await delay(500);

  const route = page.posted.filter(function (message) {
    return message.type === "route";
  })[0];
  assert.ok(route, "expected a route message");
  assert.ok(route.url.indexOf("/next-page") >= 0, route.url);
});

test("evaluating the script twice keeps one instance", function () {
  const page = setup("<p>Hello</p>");
  const first = page.api;
  const started = first.start();

  page.window.eval(script);

  assert.equal(page.window.__zTranslate, first);
  const again = page.window.__zTranslate.start();
  assert.deepEqual(idsOf(again.units), idsOf(started.units));

  const descriptor = Object.getOwnPropertyDescriptor(page.window, "__zTranslate");
  assert.equal(descriptor.enumerable, false);
  assert.equal(descriptor.writable, false);
  assert.equal(descriptor.configurable, false);
});

test("start again returns only the units still pending", function () {
  const page = setup("<p>One</p><p>Two</p>");
  const first = page.api.start();
  assert.equal(first.units.length, 2);
  page.api.apply([{ id: first.units[0].id, text: "Eins" }]);

  const again = page.api.start();
  assert.deepEqual(idsOf(again.units), [first.units[1].id]);
});

test("maxUnits caps how many units are registered", function () {
  const page = setup("<p>One</p><p>Two</p><p>Three</p>");
  const started = page.api.start({ maxUnits: 2 });
  assert.deepEqual(textsOf(started.units), ["One", "Two"]);
});

test("start reports the page language and a sample of unit texts", function () {
  const page = setup("<p>Hello</p><p>World</p>", { title: "Doc" });
  const started = page.api.start();
  assert.equal(started.lang, "en");
  assert.equal(started.sample, "Doc\nHello\nWorld");
  assert.equal(started.units.length, 3);
});

test("restore disconnects the observer and clears activity", async function () {
  const page = setup("<p>Hello</p>");
  page.api.start();
  assert.equal(page.api.isActive(), true);
  page.api.restore();
  assert.equal(page.api.isActive(), false);

  const paragraph = page.doc.createElement("p");
  paragraph.textContent = "Later text";
  page.doc.body.appendChild(paragraph);
  await delay(500);
  assert.deepEqual(page.posted, []);
  assert.equal(page.api.apply([{ id: 1, text: "Spät" }]), 0);
});

test("an input's value is never a unit and never changes", function () {
  const page = setup(
    "<input type=\"submit\" value=\"Save\">" +
      "<input type=\"submit\" name=\"action\" value=\"Send\">" +
      "<input type=\"button\" value=\"Open\">" +
      "<input type=\"reset\" name=\"reset\" value=\"Reset\">" +
      "<input type=\"submit\" value=\"Named later\" aria-label=\"Save order\">" +
      "<button>Go</button>"
  );
  const doc = page.doc;
  const values = function () {
    return Array.from(doc.querySelectorAll("input"), function (input) {
      return input.getAttribute("value");
    });
  };
  const started = page.api.start();
  // Only the label attributes and the button's own text are offered: a submit
  // input's value is form data, not page wording.
  assert.deepEqual(textsOf(started.units), ["Save order", "Go"]);

  page.api.apply(
    started.units.map(function (unit) {
      return { id: unit.id, text: "T:" + unit.text };
    })
  );
  assert.deepEqual(values(), ["Save", "Send", "Open", "Reset", "Named later"]);

  // Naming the input in the same task still gives the page's own value.
  const input = doc.querySelector("input[value=\"Save\"]");
  input.setAttribute("name", "action2");
  assert.equal(input.getAttribute("value"), "Save");
  assert.equal(input.value, "Save");

  page.api.restore();
  assert.deepEqual(values(), ["Save", "Send", "Open", "Reset", "Named later"]);
});

test("a node changed before the first write is re-emitted as the original", function () {
  const page = setup("<p>Loading</p>");
  const started = page.api.start();
  assert.deepEqual(textsOf(started.units), ["Loading"]);

  page.doc.querySelector("p").firstChild.nodeValue = "Ready";

  const again = page.api.start();
  assert.deepEqual(idsOf(again.units), idsOf(started.units));
  assert.deepEqual(textsOf(again.units), ["Ready"]);
});

test("split nodes of a plain block still restore their own originals", async function () {
  const page = setup("<p>Hello world</p>");
  const paragraph = page.doc.querySelector("p");
  // Two adjacent text nodes form one plain block.
  paragraph.firstChild.splitText(6);
  const started = page.api.start();
  assert.deepEqual(textsOf(started.units), ["Hello world"]);
  const first = paragraph.firstChild;
  const second = paragraph.lastChild;
  assert.equal(first.nodeValue, "Hello ");
  assert.equal(second.nodeValue, "world");

  assert.equal(page.api.apply([{ id: started.units[0].id, text: "Hallo Welt" }]), 1);
  assert.equal(first.nodeValue, "Hallo Welt");
  assert.equal(second.nodeValue, "");

  // The page splits the translated block with a break between its own nodes.
  paragraph.insertBefore(page.doc.createElement("br"), second);
  await delay(500);

  page.api.restore();
  assert.equal(first.nodeValue, "Hello ");
  assert.equal(second.nodeValue, "world");
  assert.equal(paragraph.querySelector("br").isConnected, true);
  assert.equal(paragraph.textContent, "Hello world");
});

test("a node the page appends keeps the translated range restorable", async function () {
  const page = setup("<p id=\"p\">Old <a href=\"#\">link</a> tail</p>");
  const doc = page.doc;
  const paragraph = doc.getElementById("p");
  const started = page.api.start();
  assert.equal(
    page.api.apply([
      { id: started.units[0].id, text: 'Neu <span id="m1">Link</span> Ende' }
    ]),
    1
  );

  // The page extends the paragraph; the translated range is untouched.
  paragraph.appendChild(doc.createTextNode(" more"));
  await delay(500);

  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.deepEqual(textsOf(units[0].units), ["more"]);

  // Show original puts the translated range back and leaves the new node be.
  page.api.restore();
  assert.equal(
    doc.body.innerHTML,
    '<p id="p">Old <a href="#">link</a> tail more</p>'
  );
});

test("text the page appends inside a marker is never lost to an old answer", async function () {
  const page = setup("<p id=\"p\">Old <a href=\"#\">link</a> tail</p>");
  const doc = page.doc;
  const link = doc.querySelector("a");
  const units = page.api.start().units;

  // The page adds text inside the link before the first translation arrives.
  link.appendChild(doc.createTextNode(" more"));

  // The answer was built from the old text: it must not be written, or the
  // marker would be rebuilt without the page's new node.
  assert.equal(
    page.api.apply([
      { id: units[0].id, text: 'Neu <span id="m1">Link</span> Ende' }
    ]),
    0
  );
  assert.equal(link.textContent, "link more");

  await delay(500);
  const messages = messagesOf(page.posted, "units");
  assert.equal(messages.length, 1);
  assert.equal(messages[0].units[0].id, units[0].id);
  assert.equal(
    messages[0].units[0].text,
    'Old <span id="m1">link more</span> tail'
  );

  page.api.restore();
  assert.equal(
    doc.body.innerHTML,
    '<p id="p">Old <a href="#">link more</a> tail</p>'
  );
});

test("a node the page appends next to a translated plain block is its own unit", async function () {
  const page = setup("<p id=\"p\">Hello</p>");
  const doc = page.doc;
  const paragraph = doc.getElementById("p");
  const started = page.api.start();
  assert.equal(page.api.apply([{ id: started.units[0].id, text: "Hallo" }]), 1);

  // The page extends the paragraph; the translated range is untouched.
  paragraph.appendChild(doc.createTextNode(" more"));
  await delay(500);

  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.deepEqual(textsOf(units[0].units), ["more"]);

  page.api.restore();
  assert.equal(paragraph.textContent, "Hello more");
});

test("a marked block keeps the page's own nodes for restore", function () {
  const page = setup("<p>Old <a href=\"#\">link</a> tail</p>");
  const doc = page.doc;
  const before = doc.body.innerHTML;
  const link = doc.querySelector("a");
  const units = page.api.start().units;

  assert.equal(
    page.api.apply([{ id: units[0].id, text: 'Neu <span id="m1">Link</span> Ende' }]),
    1
  );
  assert.equal(doc.body.innerHTML, '<p>Neu <a href="#">Link</a> Ende</p>');
  assert.equal(doc.querySelector("a"), link);

  page.api.restore();
  assert.equal(doc.body.innerHTML, before);
  assert.equal(doc.querySelector("a"), link);
});

test("restore leaves a page edit made after translation alone", function () {
  const page = setup("<p>Old <a href=\"#\">link</a> tail</p>");
  const units = page.api.start().units;
  page.api.apply([{ id: units[0].id, text: 'Neu <span id="m1">Link</span> Ende' }]);

  page.doc.querySelector("a").firstChild.nodeValue = "Page edit";
  page.api.restore();

  assert.equal(
    page.doc.body.innerHTML,
    '<p>Neu <a href="#">Page edit</a> Ende</p>'
  );
});

test("apply ignores a stale source and writes a matching one", function () {
  const page = setup("<p>Hello</p>");
  const started = page.api.start();
  const unit = started.units[0];
  const paragraph = page.doc.querySelector("p");

  assert.equal(page.api.apply([{ id: unit.id, text: "Alt", source: "Older words" }]), 0);
  assert.equal(paragraph.textContent, "Hello");

  assert.equal(page.api.apply([{ id: unit.id, text: "Hallo", source: "Hello" }]), 1);
  assert.equal(paragraph.textContent, "Hallo");

  // Without source the old always-write behaviour stays.
  assert.equal(page.api.apply([{ id: unit.id, text: "Servus" }]), 1);
  assert.equal(paragraph.textContent, "Servus");
});

test("restore leaves page edits and removed attributes alone", function () {
  const page = setup(
    "<p title=\"Original tip\">Hello</p>" +
      "<p>Other</p>" +
      "<img alt=\"Photo\">"
  );
  const doc = page.doc;
  const started = page.api.start();
  page.api.apply(
    started.units.map(function (unit) {
      return { id: unit.id, text: "T:" + unit.text };
    })
  );

  const paragraphs = doc.querySelectorAll("p");
  paragraphs[0].firstChild.nodeValue = "Page edit";
  doc.querySelector("img").removeAttribute("alt");

  page.api.restore();
  assert.equal(paragraphs[0].textContent, "Page edit");
  assert.equal(doc.querySelector("img").getAttribute("alt"), null);
  assert.equal(paragraphs[1].textContent, "Other");
  assert.equal(paragraphs[0].getAttribute("title"), "Original tip");
});

function flagsOf(units) {
  return Array.from(units, function (unit) {
    return unit.visible;
  });
}

function messagesOf(posted, type) {
  return posted.filter(function (message) {
    return message.type === type;
  });
}

function observerWithMargin(page, margin) {
  return page.observers.filter(function (observer) {
    return observer.options.rootMargin === margin;
  })[0];
}

test("lazy start returns visible units first, then near units closest first", function () {
  const page = setup(
    "<p id=\"one\">One</p>" +
      "<p id=\"two\">Two</p>" +
      "<p id=\"three\">Three</p>" +
      "<p id=\"four\">Four</p>" +
      "<p id=\"five\">Five</p>"
  );
  const doc = page.doc;
  setRect(doc.getElementById("one"), 0);
  setRect(doc.getElementById("two"), 900);
  setRect(doc.getElementById("three"), 5000);
  setRect(doc.getElementById("four"), 400);
  setRect(doc.getElementById("five"), 1500);

  const started = page.api.start();

  assert.deepEqual(textsOf(started.units), ["One", "Four", "Two", "Five"]);
  assert.deepEqual(flagsOf(started.units), [true, true, false, false]);
  assert.equal(started.deferred, 1);
  assert.equal(started.units.length + started.deferred, 5);
});

test("lazy sample still covers every untranslated unit of the page", function () {
  const page = setup(
    "<p id=\"one\">One</p>" +
      "<p id=\"two\">Two</p>" +
      "<p id=\"three\">Three</p>",
    { title: "Doc" }
  );
  const doc = page.doc;
  setRect(doc.getElementById("one"), 0);
  setRect(doc.getElementById("two"), 200);
  setRect(doc.getElementById("three"), 8000);

  const started = page.api.start();

  assert.equal(started.sample, "Doc\nOne\nTwo\nThree");
  assert.deepEqual(textsOf(started.units), ["Doc", "One", "Two"]);
  assert.equal(started.deferred, 1);
});

test("an anchor entering the near zone posts its units", function () {
  const page = setup("<p id=\"near\">Near</p><p id=\"far\">Far</p>");
  const doc = page.doc;
  const near = doc.getElementById("near");
  const far = doc.getElementById("far");
  setRect(near, 0);
  setRect(far, 6000);

  const started = page.api.start();
  assert.deepEqual(textsOf(started.units), ["Near"]);
  assert.equal(page.observers.length, 2);
  const observer = page.observers[0];
  assert.equal(observer.options.rootMargin, "150% 50% 150% 50%");
  assert.equal(observer.options.root, null);
  assert.ok(observer.elements.has(far), "far anchor should be observed");
  assert.ok(observer.elements.has(near), "near anchor is watched so it can leave");

  setRect(far, 0);
  observer.trigger([far]);

  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.deepEqual(textsOf(units[0].units), ["Far"]);
  assert.deepEqual(flagsOf(units[0].units), [true]);
  assert.ok(units[0].units[0].id > 0);
});

test("lazy mode holds a marked block back until its container is near", function () {
  const page = setup("<p id=\"target\">A <a href=\"#\">link</a> here</p>");
  const anchor = page.doc.getElementById("target");
  setRect(anchor, 7000);

  const started = page.api.start();
  assert.equal(started.units.length, 0);
  assert.equal(started.deferred, 1);
  const observer = page.observers[0];
  assert.ok(observer.elements.has(anchor), "the block's container is its anchor");

  setRect(anchor, 100);
  observer.trigger([anchor]);
  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.equal(
    units[0].units[0].text,
    'A <span id="m1">link</span> here'
  );
  assert.equal(units[0].units[0].visible, true);
});

test("a requested unit that leaves the near zone is dropped and posted again", function () {
  const page = setup("<p id=\"target\">Target</p>");
  const anchor = page.doc.getElementById("target");
  setRect(anchor, 900);

  const started = page.api.start();
  const id = started.units[0].id;
  assert.deepEqual(flagsOf(started.units), [false]);

  setRect(anchor, 6000);
  page.observers[0].trigger([anchor]);
  const drops = messagesOf(page.posted, "drop");
  assert.equal(drops.length, 1);
  assert.deepEqual(Array.from(drops[0].ids), [id]);
  assert.equal(messagesOf(page.posted, "units").length, 0);

  setRect(anchor, 100);
  page.observers[0].trigger([anchor]);
  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.deepEqual(idsOf(units[0].units), [id]);
  assert.deepEqual(flagsOf(units[0].units), [true]);
});

test("a mutation on a far element is held back until its anchor is near", async function () {
  const page = setup("<p>Hello</p>");
  page.api.start();

  const paragraph = page.doc.createElement("p");
  paragraph.textContent = "Later words";
  setRect(paragraph, 7000);
  page.doc.body.appendChild(paragraph);
  await delay(500);

  assert.deepEqual(messagesOf(page.posted, "units"), []);
  const observer = page.observers[0];
  assert.ok(observer.elements.has(paragraph), "far mutation anchor should be observed");

  setRect(paragraph, 300);
  observer.trigger([paragraph]);
  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.deepEqual(textsOf(units[0].units), ["Later words"]);
  assert.deepEqual(flagsOf(units[0].units), [true]);
});

test("eager posts every deferred unit once and stops the observer", function () {
  const page = setup("<p id=\"one\">One</p><p id=\"two\">Two</p>");
  const doc = page.doc;
  setRect(doc.getElementById("one"), 0);
  setRect(doc.getElementById("two"), 6000);

  const started = page.api.start();
  assert.equal(started.deferred, 1);
  const observer = page.observers[0];

  assert.equal(page.api.eager(), 1);
  assert.equal(observer.disconnected, true);
  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.deepEqual(textsOf(units[0].units), ["Two"]);
  assert.deepEqual(flagsOf(units[0].units), [false]);

  assert.equal(page.api.eager(), 0);
  assert.equal(messagesOf(page.posted, "units").length, 1);

  // Back in eager mode the mutation path posts immediately, even when far.
  const paragraph = doc.createElement("p");
  paragraph.textContent = "Later words";
  setRect(paragraph, 9000);
  doc.body.appendChild(paragraph);
  return delay(500).then(function () {
    assert.deepEqual(textsOf(messagesOf(page.posted, "units")[1].units), ["Later words"]);
  });
});

test("lazy:false returns every unit with visible true and nothing deferred", function () {
  const page = setup("<p id=\"one\">One</p><p id=\"two\">Two</p>");
  const doc = page.doc;
  setRect(doc.getElementById("one"), 0);
  setRect(doc.getElementById("two"), 7000);

  const started = page.api.start({ lazy: false });
  assert.deepEqual(textsOf(started.units), ["One", "Two"]);
  assert.deepEqual(flagsOf(started.units), [true, true]);
  assert.equal(started.deferred, 0);
});

test("without IntersectionObserver the full list is returned", function () {
  const page = setup("<p id=\"one\">One</p><p id=\"two\">Two</p>", { noIO: true });
  const doc = page.doc;
  setRect(doc.getElementById("one"), 0);
  setRect(doc.getElementById("two"), 7000);

  const started = page.api.start();
  assert.deepEqual(textsOf(started.units), ["One", "Two"]);
  assert.deepEqual(flagsOf(started.units), [true, true]);
  assert.equal(started.deferred, 0);
});

test("restore disconnects the near observer and clears deferred units", function () {
  const page = setup("<p id=\"one\">One</p><p id=\"two\">Two</p>");
  const doc = page.doc;
  setRect(doc.getElementById("one"), 0);
  setRect(doc.getElementById("two"), 7000);

  page.api.start();
  const observer = page.observers[0];
  assert.equal(page.api.isActive(), true);

  page.api.restore();
  assert.equal(observer.disconnected, true);
  assert.equal(page.api.eager(), 0);
  assert.deepEqual(messagesOf(page.posted, "units"), []);
});

test("translating a unit stops observing its anchor", function () {
  const page = setup("<p id=\"target\">Target</p>");
  const anchor = page.doc.getElementById("target");
  setRect(anchor, 7000);

  const started = page.api.start();
  assert.equal(started.units.length, 0);
  assert.equal(started.deferred, 1);
  const observer = page.observers[0];
  assert.ok(observer.elements.has(anchor));

  setRect(anchor, 100);
  observer.trigger([anchor]);
  const posted = messagesOf(page.posted, "units")[0].units[0];
  assert.equal(page.api.apply([{ id: posted.id, text: "Ziel" }]), 1);

  assert.equal(observer.elements.has(anchor), false);
  assert.equal(messagesOf(page.posted, "drop").length, 0);
});

test("a near unit that scrolls into the viewport is promoted to visible", function () {
  const page = setup("<p id=\"target\">Target</p>");
  const anchor = page.doc.getElementById("target");
  setRect(anchor, 900);

  const started = page.api.start();
  const id = started.units[0].id;
  assert.deepEqual(flagsOf(started.units), [false]);

  const promo = observerWithMargin(page, "0px");
  assert.ok(promo, "expected an exact-viewport observer");
  assert.equal(promo.options.root, null);
  assert.ok(promo.elements.has(anchor));

  setRect(anchor, 100);
  promo.trigger([anchor]);

  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.deepEqual(idsOf(units[0].units), [id]);
  assert.deepEqual(textsOf(units[0].units), ["Target"]);
  assert.deepEqual(flagsOf(units[0].units), [true]);
  assert.equal(promo.elements.has(anchor), false);
});

test("an anchor at the viewport edge is still promoted", function () {
  const page = setup("<p id=\"target\">Target</p>");
  const anchor = page.doc.getElementById("target");
  setRect(anchor, 900);

  const started = page.api.start();
  const id = started.units[0].id;
  const promo = observerWithMargin(page, "0px");
  assert.ok(promo);

  // The observer reports the anchor as intersecting while its rect still sits
  // exactly on the bottom edge, where the strict visible check says no.
  setRect(anchor, page.window.innerHeight);
  promo.trigger([anchor]);

  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.deepEqual(idsOf(units[0].units), [id]);
  assert.deepEqual(flagsOf(units[0].units), [true]);
});

test("a unit is promoted at most once", function () {
  const page = setup("<p id=\"target\">Target</p>");
  const anchor = page.doc.getElementById("target");
  setRect(anchor, 900);

  page.api.start();
  const promo = observerWithMargin(page, "0px");
  setRect(anchor, 100);
  promo.trigger([anchor]);
  promo.trigger([anchor]);

  assert.equal(messagesOf(page.posted, "units").length, 1);
});

test("a translated unit is not promoted", function () {
  const page = setup("<p id=\"target\">Target</p>");
  const anchor = page.doc.getElementById("target");
  setRect(anchor, 900);

  const started = page.api.start();
  const promo = observerWithMargin(page, "0px");
  assert.ok(promo.elements.has(anchor));
  assert.equal(page.api.apply([{ id: started.units[0].id, text: "Ziel" }]), 1);
  assert.equal(promo.elements.has(anchor), false);

  setRect(anchor, 100);
  promo.trigger([anchor]);
  assert.equal(messagesOf(page.posted, "units").length, 0);
});

test("restore and eager disconnect the promotion observer", function () {
  const first = setup("<p id=\"target\">Target</p>");
  setRect(first.doc.getElementById("target"), 900);
  first.api.start();
  const restoredPromo = observerWithMargin(first, "0px");
  assert.ok(restoredPromo.elements.size > 0);
  first.api.restore();
  assert.equal(restoredPromo.disconnected, true);

  const second = setup("<p id=\"target\">Target</p>");
  setRect(second.doc.getElementById("target"), 900);
  second.api.start();
  const eagerPromo = observerWithMargin(second, "0px");
  second.api.eager();
  assert.equal(eagerPromo.disconnected, true);
});

test("a result is not written when the page changed the title meanwhile", async function () {
  const page = setup("<p>Hello</p>", { title: "Bestellung offen" });
  const started = page.api.start();
  const title = started.units[0];
  assert.equal(title.text, "Bestellung offen");

  // The site updates its title before the debounced scan sees it.
  page.doc.title = "Bestellung storniert";
  assert.equal(
    page.api.apply([
      { id: title.id, text: "Order cancelled", source: "Bestellung offen" }
    ]),
    0
  );
  assert.equal(page.doc.title, "Bestellung storniert");

  // The next scan offers the new title, which is then written normally.
  await delay(500);
  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.equal(units[0].units[0].text, "Bestellung storniert");
  assert.equal(page.api.apply([{ id: units[0].units[0].id, text: "Order cancelled" }]), 1);
  assert.equal(page.doc.title, "Order cancelled");
});

test("a result is not written when the page changed the text meanwhile", async function () {
  const page = setup("<p>Hello</p>");
  const started = page.api.start();
  const paragraph = page.doc.querySelector("p");
  paragraph.firstChild.nodeValue = "Hello again";

  assert.equal(
    page.api.apply([
      { id: started.units[0].id, text: "Hallo", source: "Hello" }
    ]),
    0
  );
  assert.equal(paragraph.textContent, "Hello again");

  await delay(500);
  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.equal(units[0].units[0].id, started.units[0].id);
  assert.equal(units[0].units[0].text, "Hello again");
});

test("a result is not written when the page changed a translated title again", function () {
  const page = setup("<p>Hello</p>", { title: "Ready" });
  const started = page.api.start();
  const title = started.units[0];
  assert.equal(page.api.apply([{ id: title.id, text: "Bereit" }]), 1);
  assert.equal(page.doc.title, "Bereit");

  // A second answer for the same unit is fine while the title still holds the
  // script's own write.
  assert.equal(page.api.apply([{ id: title.id, text: "Fertig" }]), 1);
  assert.equal(page.doc.title, "Fertig");
});

test("a page that removes a separator keeps both written ranges restorable", async function () {
  const page = setup("<p id=\"p\">Hello<br>Old <a href=\"#\">link</a> tail</p>");
  const doc = page.doc;
  const paragraph = doc.getElementById("p");
  const link = doc.querySelector("a");
  const started = page.api.start();
  assert.deepEqual(textsOf(started.units), [
    "Hello",
    'Old <span id="m1">link</span> tail'
  ]);

  assert.equal(
    page.api.apply([
      { id: started.units[0].id, text: "Hallo" },
      { id: started.units[1].id, text: 'Alt <span id="m1">Link</span> Ende' }
    ]),
    2
  );
  assert.equal(paragraph.innerHTML, 'Hallo<br>Alt <a href="#">Link</a> Ende');

  // The page removes the separator only. Both ranges are still exactly what
  // this script wrote, so neither is offered again and neither is merged.
  paragraph.querySelector("br").remove();
  await delay(500);
  assert.deepEqual(messagesOf(page.posted, "units"), []);

  page.api.restore();
  // The page removed the only separator between the two words, so the two
  // originals now sit next to each other. Both sides come back; no <br> is
  // made up.
  assert.equal(paragraph.innerHTML, 'HelloOld <a href="#">link</a> tail');
  assert.equal(doc.querySelector("a"), link);
  assert.equal(paragraph.querySelector("br"), null);
});

test("a comment keeps its position around a marked block", function () {
  const page = setup("<p id=\"p\">Hello <!--anchor--><b>world</b></p>");
  const paragraph = page.doc.getElementById("p");
  const original = Array.prototype.slice.call(paragraph.childNodes);
  const started = page.api.start();
  assert.deepEqual(textsOf(started.units), ["Hello", '<span id="m1">world</span>']);
  assert.equal(
    page.api.apply(
      started.units.map(function (unit) {
        return { id: unit.id, text: shout(unit.text) };
      })
    ),
    2
  );
  assert.equal(paragraph.innerHTML, 'HELLO <!--anchor--><b>WORLD</b>');

  page.api.restore();
  assert.equal(paragraph.innerHTML, 'Hello <!--anchor--><b>world</b>');
  assert.deepEqual(Array.prototype.slice.call(paragraph.childNodes), original);
});

test("a requested unit the page removes is dropped from the native queue", async function () {
  const page = setup("<p id=\"target\">Target</p><p>Keep</p>");
  const started = page.api.start();
  assert.equal(started.units.length, 2);
  const removed = started.units[0].id;

  page.doc.getElementById("target").remove();
  await delay(500);

  const drops = messagesOf(page.posted, "drop");
  assert.equal(drops.length, 1);
  assert.deepEqual(Array.from(drops[0].ids), [removed]);
  assert.equal(messagesOf(page.posted, "units").length, 0);
});

test("a source that becomes eligible again is offered again", async function () {
  const page = setup("<p>Hello</p>", { title: "Ready" });
  const started = page.api.start();
  const title = started.units[0];
  assert.equal(title.text, "Ready");
  assert.equal(page.api.apply([{ id: title.id, text: "Bereit" }]), 1);
  await delay(500);
  assert.deepEqual(messagesOf(page.posted, "units"), []);

  // Too long to send: not offered, and its emission record is forgotten.
  page.doc.title = longText(5001, "a");
  await delay(500);
  assert.deepEqual(messagesOf(page.posted, "units"), []);

  // Back to the previous valid text, which was already sent once.
  page.doc.title = "Ready";
  await delay(500);
  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.equal(units[0].units[0].id, title.id);
  assert.equal(units[0].units[0].text, "Ready");
});

