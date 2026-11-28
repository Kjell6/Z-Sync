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
  dom.window.eval(script);
  return {
    dom: dom,
    window: dom.window,
    doc: dom.window.document,
    posted: posted,
    api: dom.window.__zTranslate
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
