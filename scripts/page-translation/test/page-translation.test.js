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
    return { id: unit.id, text: "T" + unit.id };
  });
  assert.equal(page.api.apply(drafted), started.units.length);
  assert.notEqual(page.doc.body.innerHTML, before);

  assert.equal(page.api.restore(), started.units.length);
  assert.equal(page.doc.body.innerHTML, before);
  assert.equal(page.api.isActive(), false);
});

test("inline formatting joins a sentence, links break it into pieces", function () {
  const page = setup(
    "<p>Hello <b>big</b> world</p><p>Read <a href=\"#\">more</a> here</p>"
  );
  const texts = textsOf(page.api.start().units);
  assert.deepEqual(texts, ["Hello big world", "Read", "more", "here"]);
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
      "<button title=\"Save\">Go</button>" +
      "<input type=\"submit\" value=\"Send\">",
    { title: "Page Title" }
  );
  const doc = page.doc;
  const started = page.api.start();
  const texts = started.units.map(function (unit) {
    return unit.text;
  });
  ["Page Title", "A photo", "Search", "Close", "Save", "Send", "Go"].forEach(function (text) {
    assert.ok(texts.indexOf(text) >= 0, "missing unit for " + text);
  });

  page.api.apply(
    started.units.map(function (unit) {
      return { id: unit.id, text: "T:" + unit.text };
    })
  );

  assert.equal(doc.title, "T:Page Title");
  assert.equal(doc.querySelector("img").getAttribute("alt"), "T:A photo");
  assert.equal(doc.querySelector("input[placeholder]").getAttribute("placeholder"), "T:Search");
  assert.equal(doc.querySelector("div[aria-label]").getAttribute("aria-label"), "T:Close");
  assert.equal(doc.querySelector("button").getAttribute("title"), "T:Save");
  assert.equal(doc.querySelector("input[type=submit]").getAttribute("value"), "T:Send");

  page.api.restore();
  assert.equal(doc.title, "Page Title");
  assert.equal(doc.querySelector("img").getAttribute("alt"), "A photo");
  assert.equal(doc.querySelector("input[placeholder]").getAttribute("placeholder"), "Search");
  assert.equal(doc.querySelector("div[aria-label]").getAttribute("aria-label"), "Close");
  assert.equal(doc.querySelector("button").getAttribute("title"), "Save");
  assert.equal(doc.querySelector("input[type=submit]").getAttribute("value"), "Send");
});

test("leading and trailing whitespace survive a write", function () {
  const page = setup("<p> Hello <b>world</b> </p>");
  const started = page.api.start();
  assert.equal(started.units[0].text, "Hello world");

  const paragraph = page.doc.querySelector("p");
  const inline = paragraph.querySelector("b").firstChild;
  const tail = paragraph.lastChild;

  page.api.apply([{ id: started.units[0].id, text: "Hallo" }]);

  assert.equal(paragraph.firstChild.nodeValue, " Hallo");
  assert.equal(inline.nodeValue, "");
  assert.equal(tail.nodeValue, " ");

  page.api.restore();
  assert.equal(paragraph.firstChild.nodeValue, " Hello ");
  assert.equal(inline.nodeValue, "world");
  assert.equal(tail.nodeValue, " ");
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

test("named submit inputs keep their value, unnamed ones are translated", function () {
  const page = setup(
    "<input type=\"submit\" name=\"action\" value=\"Save changes\">" +
      "<input type=\"submit\" value=\"Unnamed send\">" +
      "<input type=\"button\" name=\"named\" value=\"Named button\">" +
      "<input type=\"reset\" value=\"Unnamed reset\">" +
      "<input type=\"submit\" name=\" \" value=\"Blank name\">"
  );
  const texts = textsOf(page.api.start().units);
  assert.deepEqual(texts, ["Unnamed send", "Unnamed reset"]);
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

test("splitting a translated run keeps every node's original", async function () {
  const page = setup("<p>Hello <b>world</b></p>");
  const started = page.api.start();
  assert.deepEqual(textsOf(started.units), ["Hello world"]);

  const paragraph = page.doc.querySelector("p");
  const bold = paragraph.querySelector("b").firstChild;

  assert.equal(page.api.apply([{ id: started.units[0].id, text: "Hallo Welt" }]), 1);
  assert.equal(paragraph.firstChild.nodeValue, "Hallo Welt");
  assert.equal(bold.nodeValue, "");

  paragraph.insertBefore(page.doc.createElement("br"), paragraph.querySelector("b"));
  await delay(500);

  page.api.restore();
  assert.equal(paragraph.firstChild.nodeValue, "Hello ");
  assert.equal(bold.nodeValue, "world");
  assert.equal(paragraph.innerHTML, "Hello <br><b>world</b>");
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
