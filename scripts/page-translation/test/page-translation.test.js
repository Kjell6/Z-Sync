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
  // jsdom has no layout, so every element reports an all-zero rect, which the
  // script would treat as neither visible nor near. Give elements a default
  // rect in the viewport so tests that do not care about geometry see every
  // unit; individual tests override it with setRect().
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
    observers: observers,
    run: 0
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

/**
 * Messages of one type. The script posts its work as "translate" requests;
 * asking for "units" returns those requests with a units array (text and the
 * index inside the request) so tests can read the text the script asked for.
 */
function messagesOf(posted, type) {
  if (type === "units") {
    return posted
      .filter(function (message) {
        return message.type === "translate";
      })
      .map(function (message) {
        return {
          type: "translate",
          run: message.run,
          request: message.request,
          texts: message.texts,
          units: message.texts.map(function (text, index) {
            return {
              run: message.run,
              request: message.request,
              index: index,
              text: text
            };
          })
        };
      });
  }
  return posted.filter(function (message) {
    return message.type === type;
  });
}

/** Every unit the requests posted so far carry, in request order. */
function unitsOf(page, from) {
  const units = [];
  messagesOf(page.posted, "translate")
    .slice(from || 0)
    .forEach(function (message) {
      message.texts.forEach(function (text, index) {
        units.push({
          run: message.run,
          request: message.request,
          index: index,
          text: text
        });
      });
    });
  return units;
}

/**
 * Starts a run. maxInFlight defaults to 1, so the run posts exactly the first
 * request and the visible and near work in it is easy to assert; tests that
 * care about concurrency pass their own budget.
 */
function start(page, options) {
  const settings = options || {};
  page.posted.length = 0;
  const prepared = page.api.prepare();
  page.run = page.run + 1;
  const run = settings.run === undefined ? page.run : settings.run;
  const began = page.api.begin({
    run: run,
    maxInFlight: settings.maxInFlight === undefined ? 1 : settings.maxInFlight
  });
  const units = unitsOf(page);
  // Only what the run asks for next stays in posted, unless the test wants to
  // see the requests of begin() too: they are reachable through units anyway.
  if (!settings.keep) {
    for (let i = page.posted.length - 1; i >= 0; i--) {
      if (page.posted[i].type === "translate") {
        page.posted.splice(i, 1);
      }
    }
  }
  return {
    run: run,
    visible: began.visible,
    units: units,
    lang: prepared.lang,
    sample: prepared.sample,
    count: prepared.count
  };
}

/** Answers one unit of a request. */
function answer(page, unit, text) {
  return page.api.deliver(unit.run, unit.request, [[unit.index, text]]);
}

/**
 * Answers every unit, grouped per request, and returns the number written.
 * make is a function of (text, index) or one fixed value; null means failed.
 */
function translate(page, units, make) {
  const groups = new Map();
  units.forEach(function (unit) {
    const key = unit.run + ":" + unit.request;
    if (!groups.has(key)) {
      groups.set(key, { run: unit.run, request: unit.request, items: [] });
    }
    groups.get(key).items.push([
      unit.index,
      typeof make === "function" ? make(unit.text, unit.index) : make
    ]);
  });
  let written = 0;
  groups.forEach(function (group) {
    written += page.api.deliver(group.run, group.request, group.items);
  });
  return written;
}

function requestsOf(page) {
  return messagesOf(page.posted, "translate");
}

/** Answers every index of one request with null, which completes it. */
function failAll(page, request) {
  return page.api.deliver(
    request.run,
    request.request,
    request.texts.map(function (text, index) {
      return [index, null];
    })
  );
}

function readyOf(page) {
  return messagesOf(page.posted, "ready");
}

test("messages go to the iOS message handler when it exists", function () {
  const page = setup("<p>Hello</p>");
  const received = [];
  page.window.webkit = {
    messageHandlers: {
      zTranslate: {
        postMessage(message) {
          received.push(message);
        }
      }
    }
  };

  page.api.begin({ run: 1, maxInFlight: 1 });

  assert.equal(received.length, 1);
  assert.equal(received[0].type, "translate");
  assert.equal(received[0].run, 1);
  // The page-world bridge is not used while the native handler is there.
  assert.deepEqual(page.posted, []);
});

test("collect, apply and restore round-trip keeps the body markup identical", function () {
  const page = setup(
    "<h1>Heading <b>bold</b></h1>" +
      "<p title=\"Tip\">Hello <b>big</b> <em>world</em>, <a href=\"#\">link</a>.</p>" +
      "<ul><li>First</li><li>Second <u>item</u></li></ul>"
  );
  const before = page.doc.body.innerHTML;
  const started = start(page);

  assert.ok(started.units.length > 0);
  assert.equal(translate(page, started.units, shout), started.units.length);
  assert.notEqual(page.doc.body.innerHTML, before);

  assert.equal(page.api.restore(), started.units.length);
  assert.equal(page.doc.body.innerHTML, before);
  // restore ended the run: a late answer writes nothing.
  assert.equal(answer(page, started.units[0], "Late"), 0);
});

test("inline formatting and links join one sentence into one block", function () {
  const page = setup(
    "<p>Hello <b>big</b> world</p><p>Read <a href=\"#\">more</a> here</p>"
  );
  const texts = textsOf(start(page).units);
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
  const units = start(page).units;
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
  const units = start(page).units;

  assert.equal(
    answer(
      page,
      units[0],
      'The city is also called <span id="m2">Mokum</span> in ' +
        '<span id="m1">Amsterdam</span>'
    ),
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
  const units = start(page).units;
  assert.equal(answer(page, units[0], '<Span ID = "M1"> Welt </ Span>'), 1);
  // The padding inside the tag is ML Kit's, not the page's.
  assert.equal(page.doc.querySelector("p").innerHTML, '<a href="#">Welt</a>');
});

test("spaces around markers survive and none is invented", function () {
  const page = setup("<p>foo <a href=\"#\">bar</a> baz</p>");
  const units = start(page).units;
  assert.equal(answer(page, units[0], 'x <span id="m1">y</span> z'), 1);
  assert.equal(page.doc.querySelector("p").innerHTML, 'x <a href="#">y</a> z');

  const other = setup("<p>He said <a href=\"#\">hi</a>.</p>");
  const more = start(other).units;
  assert.equal(
    answer(other, more[0], 'He said <span id="m1">hi</span>.'),
    1
  );
  assert.equal(
    other.doc.querySelector("p").innerHTML,
    'He said <a href="#">hi</a>.'
  );
});

test("a letterless inline element splits the block and stays in place", function () {
  const page = setup("<p>Text <sup>[2]</sup> more</p>");
  const started = start(page);
  assert.deepEqual(textsOf(started.units), ["Text", "more"]);

  translate(page, started.units, function (text) {
    return "T:" + text;
  });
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
  const units = start(page).units;
  assert.equal(units.length, 1);
  assert.equal(
    answer(
      page,
      units[0],
      'The <Span ID = "M1"> country </ span> became <Span ID = "M2"> rich </ span> ' +
        'and <Span ID = "M3"> powerful </ span>: the<Span ID = "M4"> Kingdom of the ' +
        "Netherlands </ Span>. The city is on the water."
    ),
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
  const units = start(page).units;
  assert.equal(
    answer(page, units[0], 'Domestic cat (<span id = "m1"> Felis Catus </ span>)'),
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
  const units = start(page).units;
  assert.equal(
    answer(
      page,
      units[0],
      'The<span id="m2">Amstel</span> in the<span id="m1">dam</span>'
    ),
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
  const units = start(page).units;
  assert.equal(
    answer(
      page,
      units[0],
      'An influx of foreigners led to <span id = "m1"> urban expansions ' +
        "</ span>including the canals."
    ),
    1
  );
  assert.equal(
    page.doc.querySelector("p").textContent,
    "An influx of foreigners led to urban expansions including the canals."
  );
});

test("nested inline elements nest their markers", function () {
  const page = setup("<p>Go <a href=\"#\"><b>here</b> now</a> please</p>");
  const units = start(page).units;
  assert.equal(
    units[0].text,
    'Go <span id="m1"><span id="m2">here</span> now</span> please'
  );

  assert.equal(
    answer(
      page,
      units[0],
      'Geh <span id="m1">bitte <span id="m2">hier</span> jetzt</span>'
    ),
    1
  );
  assert.equal(
    page.doc.querySelector("p").innerHTML,
    'Geh <a href="#">bitte <b>hier</b> jetzt</a>'
  );
});

test("a nested marker keeps the space the page had before it", function () {
  const page = setup("<p>Read <a href=\"#\">foo <b>—bar</b></a> tail</p>");
  const units = start(page).units;
  assert.equal(
    units[0].text,
    'Read <span id="m1">foo <span id="m2">—bar</span></span> tail'
  );

  // The answer leaves out the space before the nested marker; the page had one.
  assert.equal(
    answer(
      page,
      units[0],
      'Read <span id="m1">foo<span id="m2">—baz</span></span> tail'
    ),
    1
  );
  assert.equal(page.doc.querySelector("p").textContent, "Read foo —baz tail");
  assert.equal(page.doc.querySelector("b").textContent, "—baz");
});

test("a citation nested in a marked element stays in place", function () {
  const page = setup("<p>Intro <span>Read this<sup>[2]</sup></span></p>");
  const started = start(page);
  // The sup has no letters, so it ends the sentence instead of travelling in a
  // marker and being moved in front of the translation.
  assert.deepEqual(textsOf(started.units), ["Intro", "Read this"]);

  translate(page, started.units, function (text) {
    return "T:" + text;
  });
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
  const texts = textsOf(start(page).units);
  assert.deepEqual(texts, ["1 < 2 and", "more"]);
  texts.forEach(function (text) {
    assert.equal(text.indexOf("<span"), -1);
  });
});

test("an answer without a marker falls back to runs until the text changes", async function () {
  const page = setup("<p id=\"p\">Read <a href=\"#\">more</a> here</p>");
  // Room for the three fallback runs while the block's own request is open.
  const started = start(page, { maxInFlight: 4 });
  assert.equal(started.units.length, 1);
  assert.equal(answer(page, started.units[0], "Lies hier"), 0);

  const posted = messagesOf(page.posted, "units");
  assert.equal(posted.length, 1);
  assert.deepEqual(textsOf(posted[0].units), ["Read", "more", "here"]);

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

test("a marked answer with no words falls back to its runs", function () {
  const page = setup("<p id=\"p\">Read <a href=\"/more\">more</a> here</p>");
  const started = start(page);
  assert.equal(started.units.length, 1);

  // The engine answered the link's marker with padding only: no words at all.
  // Writing it would clear the paragraph and leave the link empty.
  assert.equal(answer(page, started.units[0], '<span id="m1"> </span>'), 0);

  // The page keeps its words, and the runs go out for translation instead.
  assert.equal(page.doc.getElementById("p").textContent, "Read more here");
  assert.equal(page.doc.querySelector("a").textContent, "more");
  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.deepEqual(textsOf(units[0].units), ["Read", "more", "here"]);
});

test("a marked answer that would empty a link falls back to its runs", function () {
  const page = setup('<p id="p">Read <a href="/more">more</a> here</p>');
  const started = start(page);
  assert.equal(started.units.length, 1);

  // The words outside the marker are real, so the answer passes the word check;
  // normalization then empties the marker. Writing it would take the link's
  // text away and put nothing back, so the block goes out as runs instead.
  assert.equal(
    answer(page, started.units[0], 'Lies <span id="m1">   </span> hier'),
    0
  );
  assert.equal(page.doc.getElementById("p").textContent, "Read more here");
  assert.equal(page.doc.querySelector("a").textContent, "more");
  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.deepEqual(textsOf(units[0].units), ["Read", "more", "here"]);
});

test("a nonblank label inside a marker stays a valid answer", function () {
  const page = setup('<p id="p">Read <a href="/more">more</a> here</p>');
  const started = start(page);
  assert.equal(
    answer(page, started.units[0], 'Lies <span id="m1">1</span> hier'),
    1
  );
  assert.equal(page.doc.querySelector("a").textContent, "1");
  assert.equal(page.doc.getElementById("p").textContent, "Lies 1 hier");
});

test("writing a marked block does not echo units", async function () {
  const page = setup("<p>Own <a href=\"#\">write</a> test</p>");
  const units = start(page).units;
  assert.equal(
    answer(page, units[0], 'Eigen <span id="m1">schrijf</span> test'),
    1
  );
  await delay(500);
  assert.deepEqual(requestsOf(page), []);
});

test("a run whose own write emptied an inline element is not offered again", async function () {
  const page = setup('<p id="p">Compare 1 &lt; 2 <b>today</b> and more</p>');
  const paragraph = page.doc.getElementById("p");
  const started = start(page);
  assert.deepEqual(textsOf(started.units), ["Compare 1 < 2 today and more"]);

  assert.equal(answer(page, started.units[0], "Vergelijk 1 < 2 vandaag en meer"), 1);
  assert.equal(paragraph.textContent, "Vergelijk 1 < 2 vandaag en meer");
  // writeRun puts the whole answer into the run's first text node, so the
  // inline element and the text after it are empty now.
  assert.equal(paragraph.querySelector("b").textContent, "");

  // That emptied element is the script's own write, not a boundary the page
  // added: the pieces must not go out as new units.
  await delay(500);
  assert.deepEqual(requestsOf(page), []);
  assert.equal(paragraph.textContent, "Vergelijk 1 < 2 vandaag en meer");

  page.api.restore();
  assert.equal(paragraph.textContent, "Compare 1 < 2 today and more");
  assert.equal(paragraph.querySelector("b").textContent, "today");
});

test("a run keeps its trailing whitespace inline element intact", async function () {
  // writeRun() leaves the run's trailing whitespace in its last node, so this
  // bold element holds " " after the write, not "".
  const page = setup('<p id="p">Compare 1 &lt; 2 <b>today </b></p>');
  const paragraph = page.doc.getElementById("p");
  const started = start(page);
  assert.deepEqual(textsOf(started.units), ["Compare 1 < 2 today"]);

  assert.equal(answer(page, started.units[0], "Vergelijk 1 < 2 vandaag"), 1);
  assert.equal(paragraph.querySelector("b").textContent, " ");

  // Whitespace the script wrote is still its own write: the element is no
  // boundary and the pieces are not offered again.
  await delay(500);
  assert.deepEqual(requestsOf(page), []);
  assert.equal(paragraph.textContent, "Vergelijk 1 < 2 vandaag ");

  page.api.restore();
  assert.equal(paragraph.textContent, "Compare 1 < 2 today ");
});

test("an emptied inline element splits a run again after the page edits it", async function () {
  const page = setup('<p id="p">Compare 1 &lt; 2 <b>today</b> tail</p>');
  const paragraph = page.doc.getElementById("p");
  const started = start(page, { maxInFlight: 4 });
  assert.deepEqual(textsOf(started.units), ["Compare 1 < 2 today tail"]);
  assert.equal(answer(page, started.units[0], "Vergelijk 1 < 2 vandaag staart"), 1);
  assert.equal(paragraph.querySelector("b").textContent, "");

  // One scan reads the written run and records that the emptied element is its
  // own write, so nothing is offered again.
  await delay(500);
  assert.deepEqual(requestsOf(page), []);

  // The page then replaces the run's write and adds text after the emptied
  // element. That record lasts one scan only: the next scan must see the broken
  // run, treat the element as a boundary again and offer the text on both sides
  // instead of keeping it as one unit.
  paragraph.firstChild.nodeValue = "Nieuw begin";
  paragraph.appendChild(page.doc.createTextNode(" extra"));
  await delay(500);

  const again = requestsOf(page);
  assert.equal(again.length, 1);
  assert.deepEqual(again[0].texts, ["Nieuw begin", "today", "tail extra"]);
});

test("the sample of a marked block has no markers", function () {
  const page = setup("<p>Hello <a href=\"#\">big</a> world</p>", { title: "Doc" });
  const started = start(page);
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
  const units = start(page, { maxInFlight: 4 }).units;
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
  const units = start(page, { maxInFlight: 4 }).units;
  assert.equal(units.length, 2);
  assert.ok(units[0].text.length <= 5000, String(units[0].text.length));
  assert.ok(units[1].text.length <= 5000, String(units[1].text.length));
  assert.equal(units[0].text.length + units[1].text.length, 6000);

  let n = 0;
  translate(page, units, function () {
    return "T" + n++;
  });
  assert.equal(paragraph.textContent, "T0T1");

  page.api.restore();
  assert.equal(paragraph.textContent, chunk + chunk + chunk + chunk + chunk + chunk);
});

test("text over the limit that cannot be split is not sent", function () {
  const page = setup(
    "<p>" + longText(6000, "z") + "</p>" +
      "<img alt=\"" + longText(5100, "y") + "\">"
  );
  assert.deepEqual(textsOf(start(page).units), []);
});

test("one oversized text node does not hide the text next to it", function () {
  const big = longText(5001, "x");
  const page = setup("<p id=\"p\"></p>");
  const paragraph = page.doc.getElementById("p");
  // Three adjacent text nodes form one run: a whole-run discard would lose the
  // short nodes too, not just the oversized one.
  const alpha = page.doc.createTextNode("Alpha text");
  const oversized = page.doc.createTextNode(big);
  const omega = page.doc.createTextNode("Omega text");
  paragraph.appendChild(alpha);
  paragraph.appendChild(oversized);
  paragraph.appendChild(omega);

  const units = start(page).units;
  assert.deepEqual(textsOf(units), ["Alpha text", "Omega text"]);

  translate(page, units, function (text) {
    return "T:" + text;
  });
  assert.equal(alpha.nodeValue, "T:Alpha text");
  assert.equal(oversized.nodeValue, big);
  assert.equal(omega.nodeValue, "T:Omega text");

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
  const texts = textsOf(start(page).units);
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
  const started = start(page, { maxInFlight: 4 });
  const texts = started.units.map(function (unit) {
    return unit.text;
  });
  ["Page Title", "A photo", "Search", "Close", "Save", "Go"].forEach(function (text) {
    assert.ok(texts.indexOf(text) >= 0, "missing unit for " + text);
  });

  translate(page, started.units, function (text) {
    return "T:" + text;
  });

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
  const units = start(page).units;
  assert.equal(units[0].text, 'Hello <span id="m1">world</span>');

  const paragraph = page.doc.querySelector("p");
  const bold = paragraph.querySelector("b");

  answer(page, units[0], 'Hallo <span id="m1">Welt</span>');

  assert.equal(paragraph.firstChild.nodeValue, " Hallo ");
  assert.equal(bold.firstChild.nodeValue, "Welt");
  assert.equal(paragraph.lastChild.nodeValue, " ");

  page.api.restore();
  assert.equal(paragraph.innerHTML, " Hello <b>world</b> ");
  assert.equal(paragraph.firstChild.nodeValue, " Hello ");
});
test("new page content is posted and own writes are not echoed", async function () {
  const page = setup("<p>Hello</p>");
  const started = start(page);
  answer(page, started.units[0], "Hallo");
  await delay(500);
  assert.deepEqual(requestsOf(page), []);

  const paragraph = page.doc.createElement("p");
  paragraph.textContent = "New words";
  page.doc.body.appendChild(paragraph);
  await delay(500);

  const messages = messagesOf(page.posted, "units");
  assert.equal(messages.length, 1);
  assert.deepEqual(textsOf(messages[0].units), ["New words"]);
});

test("the page replacing translated text re-posts that unit", async function () {
  const page = setup("<p>Hello</p>");
  const started = start(page);
  answer(page, started.units[0], "Hallo");

  page.doc.querySelector("p").firstChild.nodeValue = "Changed by page";
  await delay(500);

  const messages = messagesOf(page.posted, "units");
  assert.equal(messages.length, 1);
  assert.equal(messages[0].units[0].text, "Changed by page");

  page.api.restore();
  assert.equal(page.doc.querySelector("p").textContent, "Changed by page");
});

test("a page change inside a marked block re-posts the block", async function () {
  const page = setup("<p id=\"p\">Old <a href=\"#\">link</a> tail</p>");
  const started = start(page);
  answer(page, started.units[0], 'Neu <span id="m1">Link</span> Ende');

  page.doc.getElementById("p").firstChild.nodeValue = "Page says ";
  await delay(500);

  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.equal(
    units[0].units[0].text,
    'Page says <span id="m1">Link</span> Ende'
  );
});

test("removed nodes are pruned and their answers are ignored", async function () {
  const page = setup("<p>Hello</p><p>Other</p>");
  const started = start(page);
  const unit = started.units[0];

  page.doc.querySelector("p").remove();
  await delay(500);

  assert.equal(answer(page, unit, "Hallo"), 0);
});

test("a pushState route change is reported on the next flush", async function () {
  const page = setup("<p>Hello</p>");
  start(page);
  page.window.history.pushState({}, "", "/next-page");
  page.doc.querySelector("p").appendChild(page.doc.createTextNode(" more"));
  await delay(500);

  const route = messagesOf(page.posted, "route")[0];
  assert.ok(route, "expected a route message");
  assert.ok(route.url.indexOf("/next-page") >= 0, route.url);
});

test("evaluating the script twice keeps one instance", function () {
  const page = setup("<p>Hello</p>");
  const first = page.api;
  const started = start(page);

  page.window.eval(script);

  assert.equal(page.window.__zTranslate, first);
  const again = start(page);
  assert.deepEqual(textsOf(again.units), textsOf(started.units));

  const descriptor = Object.getOwnPropertyDescriptor(page.window, "__zTranslate");
  assert.equal(descriptor.enumerable, false);
  assert.equal(descriptor.writable, false);
  assert.equal(descriptor.configurable, false);
  assert.deepEqual(Object.keys(first).sort(), [
    "begin",
    "deliver",
    "eager",
    "prepare",
    "restore"
  ]);
});

test("a new run asks again only for the text that is not written yet", function () {
  const page = setup("<p>One</p><p>Two</p>");
  const first = start(page);
  assert.equal(first.units.length, 2);
  answer(page, first.units[0], "Eins");

  const again = start(page);
  assert.deepEqual(textsOf(again.units), ["Two"]);
});

test("prepare reports the language, a sample and how much waits", function () {
  const page = setup("<p>Hello</p><p>World</p>", { title: "Doc" });
  const prepared = page.api.prepare();
  assert.equal(prepared.lang, "en");
  assert.equal(prepared.sample, "Doc\nHello\nWorld");
  assert.equal(prepared.count, 3);
  // prepare only looks: nothing is posted and no observer is installed.
  assert.deepEqual(page.posted, []);
  assert.equal(page.observers.length, 0);

  page.api.begin({ run: 1, maxInFlight: 1 });
  assert.equal(page.observers.length, 2);
});

test("restore disconnects the observers and ends the run", async function () {
  const page = setup("<p>Hello</p>");
  const started = start(page);
  assert.equal(page.api.restore(), 1);
  assert.equal(page.observers[0].disconnected, true);
  assert.equal(page.observers[1].disconnected, true);

  const paragraph = page.doc.createElement("p");
  paragraph.textContent = "Later text";
  page.doc.body.appendChild(paragraph);
  await delay(500);
  assert.deepEqual(page.posted, []);
  assert.equal(answer(page, started.units[0], "Spät"), 0);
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
  const started = start(page);
  // Only the label attributes and the button's own text are offered: a submit
  // input's value is form data, not page wording.
  assert.deepEqual(textsOf(started.units), ["Save order", "Go"]);

  translate(page, started.units, function (text) {
    return "T:" + text;
  });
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
  const started = start(page);
  assert.deepEqual(textsOf(started.units), ["Loading"]);

  page.doc.querySelector("p").firstChild.nodeValue = "Ready";

  const again = start(page);
  assert.deepEqual(textsOf(again.units), ["Ready"]);
});

test("split nodes of a plain block still restore their own originals", async function () {
  const page = setup("<p>Hello world</p>");
  const paragraph = page.doc.querySelector("p");
  // Two adjacent text nodes form one plain block.
  paragraph.firstChild.splitText(6);
  const started = start(page);
  assert.deepEqual(textsOf(started.units), ["Hello world"]);
  const first = paragraph.firstChild;
  const second = paragraph.lastChild;
  assert.equal(first.nodeValue, "Hello ");
  assert.equal(second.nodeValue, "world");

  assert.equal(answer(page, started.units[0], "Hallo Welt"), 1);
  assert.equal(first.nodeValue, "Hallo Welt");
  assert.equal(second.nodeValue, "");

  // The page splits the translated block with a break between its own nodes.
  paragraph.insertBefore(page.doc.createElement("br"), second);
  await delay(500);

  // The mutation scan must have read the split before restore: the two
  // letter-bearing pieces are pending work of their own now.
  const pieces = messagesOf(page.posted, "units");
  assert.equal(pieces.length, 1);
  assert.deepEqual(textsOf(pieces[0].units), ["Hello", "world"]);

  page.api.restore();
  assert.equal(first.nodeValue, "Hello ");
  assert.equal(second.nodeValue, "world");
  assert.equal(paragraph.querySelector("br").isConnected, true);
  assert.equal(paragraph.textContent, "Hello world");
});

test("a pending unit whose subtree is excluded is offered again when it is not", async function () {
  const page = setup('<p id="p">Hello</p>');
  const paragraph = page.doc.getElementById("p");
  const started = start(page);
  const unit = started.units[0];
  assert.equal(unit.text, "Hello");

  // The paragraph gains notranslate while its answer is pending: the script
  // rejects the reply.
  paragraph.classList.add("notranslate");
  await delay(500);
  assert.equal(answer(page, unit, "Hallo"), 0);

  // The page lifts the exclusion again. The text and its anchor never changed,
  // but the offer was taken back, so it has to come once more.
  paragraph.classList.remove("notranslate");
  await delay(500);

  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.equal(units[0].units[0].text, "Hello");
});

test("a reply rejected while excluded does not suppress the next offer", async function () {
  const page = setup('<div id="host"></div>');
  start(page);

  // A paragraph the page adds is offered by a scan, which records what was
  // sent: the rejected reply below has an emission to forget.
  const host = page.doc.getElementById("host");
  host.innerHTML = '<p id="p">Hello</p>';
  await delay(500);
  const offered = messagesOf(page.posted, "units");
  assert.equal(offered.length, 1);
  const unit = offered[0].units[0];

  // The paragraph gains notranslate while its answer is in flight, and the
  // exclusion lifts again before any scan sees it: only the rejected reply can
  // take the recorded emission back.
  const paragraph = page.doc.getElementById("p");
  paragraph.classList.add("notranslate");
  assert.equal(answer(page, unit, "Hallo"), 0);
  paragraph.classList.remove("notranslate");
  await delay(500);

  // The text never changed, so it has to be offered once more.
  const again = messagesOf(page.posted, "units");
  assert.equal(again.length, 2);
  assert.equal(again[1].units[0].text, "Hello");
});

test("an explicit translate=yes below an excluded ancestor accepts its answer", function () {
  const page = setup(
    '<div translate="no"><span translate="yes">Translate me</span></div>'
  );
  const started = start(page);
  assert.deepEqual(textsOf(started.units), ['<span id="m1">Translate me</span>']);

  // The block's anchor is the excluded div, but the text the answer changes
  // sits under the span's own translate="yes", so the reply is written.
  assert.equal(
    answer(page, started.units[0], '<span id="m1">Übersetze mich</span>'),
    1
  );
  assert.equal(page.doc.querySelector("span").textContent, "Übersetze mich");
});

test("a letterless fragment split off a written range still restores its text", async function () {
  const page = setup("<p>Hello!</p>");
  const paragraph = page.doc.querySelector("p");
  // Two adjacent text nodes form one plain block: "Hello" and "!".
  paragraph.firstChild.splitText(5);
  const started = start(page);
  assert.deepEqual(textsOf(started.units), ["Hello!"]);
  const first = paragraph.firstChild;
  const second = paragraph.lastChild;
  assert.equal(answer(page, started.units[0], "Hallo!"), 1);
  assert.equal(first.nodeValue, "Hallo!");
  assert.equal(second.nodeValue, "");

  // The page splits the written range with a break. The "!" node keeps no
  // letters, so it is never a unit of its own, but its own text still has to
  // come back with the rest.
  paragraph.insertBefore(page.doc.createElement("br"), second);
  await delay(500);

  // The scan has run: only the letter-bearing piece is requested again, and the
  // "!" fragment is kept for the undo alone.
  const pieces = messagesOf(page.posted, "units");
  assert.equal(pieces.length, 1);
  assert.deepEqual(textsOf(pieces[0].units), ["Hello"]);

  page.api.restore();
  assert.equal(first.nodeValue, "Hello");
  assert.equal(second.nodeValue, "!");
  assert.equal(paragraph.textContent, "Hello!");
});

test("a node the page appends keeps the translated range restorable", async function () {
  const page = setup("<p id=\"p\">Old <a href=\"#\">link</a> tail</p>");
  const doc = page.doc;
  const paragraph = doc.getElementById("p");
  const started = start(page);
  assert.equal(
    answer(page, started.units[0], 'Neu <span id="m1">Link</span> Ende'),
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
  const units = start(page).units;

  // The page adds text inside the link before the first translation arrives.
  link.appendChild(doc.createTextNode(" more"));

  // The answer was built from the old text: it must not be written, or the
  // marker would be rebuilt without the page's new node.
  assert.equal(
    answer(page, units[0], 'Neu <span id="m1">Link</span> Ende'),
    0
  );
  assert.equal(link.textContent, "link more");

  await delay(500);
  const messages = messagesOf(page.posted, "units");
  assert.equal(messages.length, 1);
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
  const started = start(page);
  assert.equal(answer(page, started.units[0], "Hallo"), 1);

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
  const units = start(page).units;

  assert.equal(answer(page, units[0], 'Neu <span id="m1">Link</span> Ende'), 1);
  assert.equal(doc.body.innerHTML, '<p>Neu <a href="#">Link</a> Ende</p>');
  assert.equal(doc.querySelector("a"), link);

  page.api.restore();
  assert.equal(doc.body.innerHTML, before);
  assert.equal(doc.querySelector("a"), link);
});

test("restore leaves a page edit made after translation alone", function () {
  const page = setup("<p>Old <a href=\"#\">link</a> tail</p>");
  const units = start(page).units;
  answer(page, units[0], 'Neu <span id="m1">Link</span> Ende');

  page.doc.querySelector("a").firstChild.nodeValue = "Page edit";
  page.api.restore();

  assert.equal(
    page.doc.body.innerHTML,
    '<p>Neu <a href="#">Page edit</a> Ende</p>'
  );
});

test("restore leaves page edits and removed attributes alone", function () {
  const page = setup(
    "<p title=\"Original tip\">Hello</p>" +
      "<p>Other</p>" +
      "<img alt=\"Photo\">"
  );
  const doc = page.doc;
  const started = start(page);
  translate(page, started.units, function (text) {
    return "T:" + text;
  });

  const paragraphs = doc.querySelectorAll("p");
  paragraphs[0].firstChild.nodeValue = "Page edit";
  doc.querySelector("img").removeAttribute("alt");

  page.api.restore();
  assert.equal(paragraphs[0].textContent, "Page edit");
  assert.equal(doc.querySelector("img").getAttribute("alt"), null);
  assert.equal(paragraphs[1].textContent, "Other");
  assert.equal(paragraphs[0].getAttribute("title"), "Original tip");
});

test("a page that removes a separator keeps both written ranges restorable", async function () {
  const page = setup("<p id=\"p\">Hello<br>Old <a href=\"#\">link</a> tail</p>");
  const doc = page.doc;
  const paragraph = doc.getElementById("p");
  const link = doc.querySelector("a");
  const started = start(page);
  assert.deepEqual(textsOf(started.units), [
    "Hello",
    'Old <span id="m1">link</span> tail'
  ]);

  assert.equal(
    translate(page, started.units, function (text) {
      return text === "Hello" ? "Hallo" : 'Alt <span id="m1">Link</span> Ende';
    }),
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
  const started = start(page);
  assert.deepEqual(textsOf(started.units), ["Hello", '<span id="m1">world</span>']);
  assert.equal(translate(page, started.units, shout), 2);
  assert.equal(paragraph.innerHTML, 'HELLO <!--anchor--><b>WORLD</b>');

  page.api.restore();
  assert.equal(paragraph.innerHTML, 'Hello <!--anchor--><b>world</b>');
  assert.deepEqual(Array.prototype.slice.call(paragraph.childNodes), original);
});
// ---- Scheduling: what the script asks for and when ----------------------

test("visible work comes first, then near work by distance, then the far page", function () {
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

  const started = start(page, { keep: true });

  // Visible units in document order, then near ones closest first. The far
  // paragraph waits: a run starts lazy.
  assert.deepEqual(textsOf(started.units), ["One", "Four", "Two", "Five"]);
  assert.equal(started.visible, 2);
  assert.equal(started.count, 5);
  assert.equal(requestsOf(page).length, 1);

  // Eager sends the far unit as soon as a slot is free.
  assert.equal(page.api.eager(), 1);
  failAll(page, requestsOf(page)[0]);
  assert.deepEqual(requestsOf(page)[1].texts, ["Three"]);
});

test("the near zone reaches further below the viewport than above", function () {
  const page = setup(
    "<p id=\"above\">Above</p>" +
      "<p id=\"close\">Close</p>" +
      "<p id=\"here\">Here</p>" +
      "<p id=\"below\">Below</p>"
  );
  const doc = page.doc;
  const height = page.window.innerHeight;
  // 2.5 screens above: outside the zone. 1.4 screens above: inside it, because
  // the zone reaches 1.5 viewports up. 2.5 screens below: inside it as well.
  setRect(doc.getElementById("above"), -2.5 * height);
  setRect(doc.getElementById("close"), -1.4 * height);
  setRect(doc.getElementById("here"), 100);
  setRect(doc.getElementById("below"), 2.5 * height);

  const started = start(page);

  assert.deepEqual(textsOf(started.units), ["Here", "Close", "Below"]);
  assert.equal(started.visible, 1);
  assert.equal(started.count, 4);
});

test("the near observer margin matches the height-based near zone", function () {
  const page = setup("<p id=\"target\">Target</p>");
  setRect(page.doc.getElementById("target"), 6000);

  start(page);
  const observer = page.observers[0];
  const height = page.window.innerHeight;
  const width = page.window.innerWidth;
  assert.equal(observer.options.root, null);
  assert.equal(
    observer.options.rootMargin,
    Math.round(height * 1.5) +
      "px " +
      Math.round(width / 2) +
      "px " +
      Math.round(height * 3) +
      "px " +
      Math.round(width / 2) +
      "px"
  );
});

test("the near zone uses the observer's rounded horizontal margin", function () {
  const page = setup('<p id="here">Here</p><p id="target">Target</p>');
  Object.defineProperty(page.window, "innerWidth", {
    value: 401,
    configurable: true
  });
  // The observer's right edge is 401 + Math.round(401 * 0.5) = 602 px. A rect
  // just inside that edge is near; the unrounded 601.5 px edge would call it
  // far and leave it for the background work.
  setRect(page.doc.getElementById("here"), 100);
  setRect(page.doc.getElementById("target"), 100, 601.75);

  const started = start(page);

  // One request slot: the near target goes out with the visible paragraph. If
  // the rounded margin were smaller, it would be far, and a lazy run would not
  // ask for it at all.
  assert.deepEqual(textsOf(started.units), ["Here", "Target"]);
  assert.equal(started.visible, 1);
});

test("the near zone uses the observer's rounded vertical margin", function () {
  const page = setup('<p id="here">Here</p><p id="target">Target</p>');
  Object.defineProperty(page.window, "innerHeight", {
    value: 769,
    configurable: true
  });
  // The observer's top edge is Math.round(769 * 1.5) = 1154 px above the
  // viewport. A rect just inside that edge is near; the unrounded 1153.5 px
  // edge would call it far.
  setRect(page.doc.getElementById("here"), 100);
  setRect(page.doc.getElementById("target"), -1173.75, 0, 300, 20);

  const started = start(page);

  assert.deepEqual(textsOf(started.units), ["Here", "Target"]);
  assert.equal(started.visible, 1);
});

test("a viewport change rebuilds the near observer", async function () {
  const page = setup("<p id=\"target\">Target</p>");
  const anchor = page.doc.getElementById("target");
  const height = page.window.innerHeight;
  // Beyond the height-based near zone now, inside it at a 2000px viewport.
  setRect(anchor, Math.round(height * 4) + 100);

  start(page);
  const before = page.observers[0];
  assert.ok(before.elements.has(anchor));

  Object.defineProperty(page.window, "innerHeight", {
    value: 2000,
    configurable: true
  });
  page.window.dispatchEvent(new page.window.Event("resize"));
  await delay(500);

  const rebuilt = page.observers[page.observers.length - 2];
  assert.notEqual(rebuilt, before);
  assert.equal(before.disconnected, true);
  assert.equal(
    rebuilt.options.rootMargin,
    "3000px " + page.window.innerWidth / 2 + "px 6000px " + page.window.innerWidth / 2 + "px"
  );
  assert.ok(rebuilt.elements.has(anchor));
});

test("a unit scrolled into the near zone is asked for before the rest", function () {
  let body = "";
  for (let i = 0; i < 8; i++) {
    body += "<p id=\"p" + i + "\">W" + i + "</p>";
  }
  const page = setup(body);
  const doc = page.doc;
  for (let i = 0; i < 8; i++) {
    setRect(doc.getElementById("p" + i), 12000 + (7 - i) * 1000);
  }

  const started = start(page, { keep: true });
  // A lazy run sends nothing while the whole page is far away.
  assert.deepEqual(started.units, []);
  assert.equal(requestsOf(page).length, 0);

  // Scrolling one paragraph into view is what starts it off; the paragraphs
  // that are still off screen stay pending.
  setRect(doc.getElementById("p0"), 100);
  page.observers[1].trigger([doc.getElementById("p0")]);
  assert.deepEqual(requestsOf(page)[0].texts, ["W0"]);
});

test("a pending unit moved into the viewport is classified again", async function () {
  let body = "<p id=\"near\"></p>";
  for (let i = 0; i < 8; i++) {
    body += "<p id=\"p" + i + "\">W" + i + "</p>";
  }
  const page = setup(body);
  const doc = page.doc;
  setRect(doc.getElementById("near"), 0);
  for (let i = 0; i < 8; i++) {
    setRect(doc.getElementById("p" + i), 12000 + (7 - i) * 1000);
  }

  const started = start(page, { keep: true });
  assert.deepEqual(started.units, []);

  // The page moves the farthest paragraph's text into the visible one, leaving
  // its words alone: the source did not change, but its place did.
  doc.getElementById("near").appendChild(doc.getElementById("p0").firstChild);
  await delay(500);

  assert.deepEqual(requestsOf(page)[0].texts, ["W0"]);
});

test("a far unit scrolled into the near zone is sent", function () {
  const page = setup("<p id=\"here\">Here</p><p id=\"later\">Later</p>");
  const doc = page.doc;
  const height = page.window.innerHeight;
  setRect(doc.getElementById("here"), 100);
  setRect(doc.getElementById("later"), 5000);

  const started = start(page, { maxInFlight: 2 });
  assert.deepEqual(textsOf(started.units), ["Here"]);

  // Two and a half viewports down is in the near zone, though still off screen.
  // The observer reports the move, and the free slot lets the lazy run ask for
  // the paragraph.
  setRect(doc.getElementById("later"), 2.5 * height);
  page.observers[0].trigger([doc.getElementById("later")]);

  assert.deepEqual(requestsOf(page)[0].texts, ["Later"]);
});

test("a lazy run sends no far work once the near work is done", async function () {
  const page = setup(
    "<p id=\"near\">Near</p>" +
      "<p id=\"far1\">Far one</p>" +
      "<p id=\"far2\">Far two</p>"
  );
  const doc = page.doc;
  setRect(doc.getElementById("near"), 100);
  setRect(doc.getElementById("far1"), 9000);
  setRect(doc.getElementById("far2"), 12000);

  const started = start(page, { maxInFlight: 4, keep: true });
  assert.deepEqual(textsOf(started.units), ["Near"]);
  assert.equal(translate(page, started.units, shout), 1);
  await delay(500);

  // The visible text is answered and nothing more is sent: the far units stay
  // pending, however much room the request budget would give them.
  assert.equal(requestsOf(page).length, 1);
  assert.equal(doc.getElementById("near").textContent, "NEAR");
  const ready = readyOf(page);
  assert.equal(ready.length, 1);
  assert.equal(ready[0].translated, 1);
  assert.equal(ready[0].failed, 0);
  // The page below is untouched.
  assert.equal(doc.getElementById("far1").textContent, "Far one");
});

test("eager makes the rest of the page go out", async function () {
  const page = setup(
    "<p id=\"near\">Near</p>" +
      "<p id=\"far1\">Far one</p>" +
      "<p id=\"far2\">Far two</p>"
  );
  const doc = page.doc;
  setRect(doc.getElementById("near"), 100);
  setRect(doc.getElementById("far1"), 9000);
  setRect(doc.getElementById("far2"), 12000);

  const started = start(page, { maxInFlight: 4, keep: true });
  assert.equal(translate(page, started.units, shout), 1);
  await delay(500);
  assert.equal(requestsOf(page).length, 1);

  // Find-in-page asks for the whole page to be translated.
  assert.equal(page.api.eager(), 1);
  const requests = requestsOf(page);
  assert.equal(requests.length, 2);
  assert.deepEqual(requests[1].texts, ["Far one", "Far two"]);
});

test("eager answers 0 when no run is active", function () {
  const page = setup("<p>Hello</p>");
  assert.equal(page.api.eager(), 0);

  start(page);
  assert.equal(page.api.eager(), 1);
  // Already eager: 1 again, and nothing worse happens.
  assert.equal(page.api.eager(), 1);

  page.api.restore();
  assert.equal(page.api.eager(), 0);
});

test("begin after eager starts a lazy run again", function () {
  const page = setup("<p id=\"far\">Far</p>");
  setRect(page.doc.getElementById("far"), 9000);

  start(page, { maxInFlight: 1 });
  assert.deepEqual(requestsOf(page), []);
  assert.equal(page.api.eager(), 1);
  assert.equal(requestsOf(page).length, 1);

  // A new run is lazy again: the far unit waits for the reader.
  const again = start(page, { maxInFlight: 1 });
  assert.deepEqual(textsOf(again.units), []);
  assert.deepEqual(requestsOf(page), []);
});

test("a text change while a unit is in flight queues it again", async function () {
  const page = setup("<p id=\"p\">Hello</p>");
  const started = start(page);
  const stale = started.units[0];

  page.doc.getElementById("p").firstChild.nodeValue = "Hello again";
  await delay(500);

  // The answer was made from the old text: it writes nothing.
  assert.equal(answer(page, stale, "HALLO"), 0);
  assert.equal(page.doc.getElementById("p").textContent, "Hello again");

  // The pump asks for the new text, and that answer is written.
  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.deepEqual(textsOf(units[0].units), ["Hello again"]);
  assert.equal(answer(page, units[0].units[0], "HALLO NEU"), 1);
  assert.equal(page.doc.getElementById("p").textContent, "HALLO NEU");
});

test("a late answer for an older request does not drop the block", async function () {
  const page = setup('<p id="p">Read <a href="/more">more</a> here</p>');
  const paragraph = page.doc.getElementById("p");
  const started = start(page, { maxInFlight: 4 });
  const first = started.units[0];

  // The block's text changes away and back while its first request is open, so
  // the unit id and the text are the same again, but a newer request owns it.
  paragraph.firstChild.nodeValue = "Open ";
  await delay(500);
  paragraph.firstChild.nodeValue = "Read ";
  await delay(500);
  const requests = messagesOf(page.posted, "units");
  assert.equal(requests.length, 2);
  const current = requests[1].units[0];
  assert.equal(current.text, 'Read <span id="m1">more</span> here');

  // The first request's late answer carries no markers. It must not fall the
  // block back to runs: the newer request's answer still has to be written.
  assert.equal(answer(page, first, "Lies hier"), 0);
  assert.equal(
    answer(page, current, 'Lies <span id="m1">meer</span> hier'),
    1
  );
  assert.equal(paragraph.textContent, "Lies meer hier");
});

test("failed units are not retried until their text changes", async function () {
  const page = setup("<p id=\"p\">Hello</p>");
  const started = start(page);
  assert.equal(answer(page, started.units[0], null), 0);
  await delay(500);
  assert.deepEqual(requestsOf(page), []);

  page.doc.getElementById("p").firstChild.nodeValue = "Hello again";
  await delay(500);
  assert.deepEqual(textsOf(messagesOf(page.posted, "units")[0].units), [
    "Hello again"
  ]);
});

test("deliver may answer one request in several calls", function () {
  const page = setup("<p>Alpha</p><p>Beta</p>");
  const started = start(page);
  const units = started.units;
  assert.equal(units.length, 2);
  assert.equal(units[0].request, units[1].request);

  assert.equal(answer(page, units[0], "ALPHA"), 1);
  assert.equal(page.doc.body.textContent, "ALPHABeta");
  // An index is answered once in total.
  assert.equal(answer(page, units[0], "AGAIN"), 0);
  assert.equal(answer(page, units[1], "BETA"), 1);
  assert.equal(page.doc.body.textContent, "ALPHABETA");
});

test("an answer for another run is ignored", function () {
  const page = setup("<p>Hello</p>");
  const first = start(page);
  const old = first.units[0];
  const second = start(page);

  assert.equal(page.api.deliver(first.run, old.request, [[0, "Alt"]]), 0);
  assert.equal(page.doc.querySelector("p").textContent, "Hello");
  assert.equal(answer(page, second.units[0], "Hallo"), 1);
  assert.equal(page.doc.querySelector("p").textContent, "Hallo");
});

test("ready is posted once, with what was written and what failed", function () {
  const page = setup("<p>Alpha</p><p>Beta</p>");
  const started = start(page);
  const units = started.units;
  assert.deepEqual(readyOf(page), []);

  assert.equal(page.api.deliver(started.run, units[0].request, [[0, "ALPHA"]]), 1);
  // The other visible unit is still on its way.
  assert.deepEqual(readyOf(page), []);

  assert.equal(page.api.deliver(started.run, units[0].request, [[1, null]]), 0);
  const ready = readyOf(page);
  assert.equal(ready.length, 1);
  assert.deepEqual(ready[0], {
    type: "ready",
    run: started.run,
    translated: 1,
    failed: 1
  });

  // A late answer for the same request changes nothing.
  assert.equal(page.api.deliver(started.run, units[0].request, [[0, "X"]]), 0);
  assert.equal(readyOf(page).length, 1);
});

test("ready is posted at once when nothing is visible", function () {
  const page = setup("<p id=\"p\">Hello</p>");
  setRect(page.doc.getElementById("p"), 7000);
  const started = start(page);

  assert.equal(started.visible, 0);
  assert.deepEqual(readyOf(page), [
    { type: "ready", run: started.run, translated: 0, failed: 0 }
  ]);
  // A lazy run leaves the off-screen text alone until it comes near.
  assert.deepEqual(textsOf(started.units), []);
});

test("ready does not wait for a visible unit that scrolled away unsent", function () {
  let body = "";
  for (let i = 0; i < 10; i++) {
    body += "<p id=\"p" + i + "\">W" + i + "</p>";
  }
  const page = setup(body);
  const doc = page.doc;

  // One request carries eight of the ten visible units; the other two are
  // still pending when the reader scrolls them away.
  const started = start(page, { maxInFlight: 1, keep: true });
  assert.equal(started.units.length, 8);

  setRect(doc.getElementById("p8"), 12000);
  setRect(doc.getElementById("p9"), 13000);
  page.observers[1].trigger([doc.getElementById("p8"), doc.getElementById("p9")]);

  // They left the first paint without an answer due: ready waits for the work
  // in flight, not for them.
  assert.deepEqual(readyOf(page), []);
  assert.equal(translate(page, started.units, shout), 8);
  const ready = readyOf(page);
  assert.equal(ready.length, 1);
  assert.equal(ready[0].translated, 8);
  assert.equal(ready[0].failed, 0);
  // A lazy run leaves them for when the reader scrolls back.
  assert.equal(doc.getElementById("p8").textContent, "W8");
});

test("a unit translated after the first paint is put back by restore", function () {
  const page = setup("<p id=\"near\">Near</p><p id=\"far\">Far one</p>");
  const doc = page.doc;
  setRect(doc.getElementById("near"), 100);
  setRect(doc.getElementById("far"), 9000);

  const started = start(page, { maxInFlight: 2 });
  assert.equal(translate(page, started.units, shout), 1);
  assert.equal(doc.getElementById("near").textContent, "NEAR");

  // The reader scrolls down: the lazy run asks for the paragraph and writes it.
  setRect(doc.getElementById("far"), 100);
  page.observers[1].trigger([doc.getElementById("far")]);
  const later = unitsOf(page);
  assert.deepEqual(textsOf(later), ["Far one"]);
  assert.equal(translate(page, later, shout), 1);
  assert.equal(doc.getElementById("far").textContent, "FAR ONE");

  // Show original puts back everything this script wrote, whether it was
  // written for the first paint or while scrolling.
  assert.equal(page.api.restore(), 2);
  assert.equal(doc.getElementById("near").textContent, "Near");
  assert.equal(doc.getElementById("far").textContent, "Far one");
});

test("a visible unit that becomes stale leaves ready without a failure", async function () {
  const page = setup("<p id=\"p\">Hello</p>");
  const started = start(page);
  page.doc.getElementById("p").firstChild.nodeValue = "Changed";
  await delay(500);

  const ready = readyOf(page);
  assert.equal(ready.length, 1);
  assert.equal(ready[0].translated, 0);
  // The page changed the text; that is not a translation failure.
  assert.equal(ready[0].failed, 0);
  assert.equal(started.visible, 1);
});

test("a null reply for text the page replaced is stale, not failed", async function () {
  const page = setup('<p id="p">Hello</p>');
  const started = start(page);
  assert.equal(started.visible, 1);

  // The page replaces the text before the debounced scan sees it, and native
  // reports the old text as failed first.
  page.doc.getElementById("p").firstChild.nodeValue = "New text";
  assert.equal(answer(page, started.units[0], null), 0);

  // The source is obsolete, so this is not a translation failure and it leaves
  // ready without waiting.
  const ready = readyOf(page);
  assert.equal(ready.length, 1);
  assert.equal(ready[0].translated, 0);
  assert.equal(ready[0].failed, 0);

  // The rescan asks for the new text, which is then written.
  await delay(500);
  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.deepEqual(textsOf(units[0].units), ["New text"]);
  assert.equal(answer(page, units[0].units[0], "Neuer Text"), 1);
  assert.equal(page.doc.getElementById("p").textContent, "Neuer Text");
});

test("a stale reply does not hide a source that collapses to the same text", async function () {
  const page = setup("<p>Hello world</p>");
  const started = start(page);
  assert.equal(started.units[0].text, "Hello world");

  // The page replaces the text before the debounced scan sees it. A scan
  // collapses the extra space, so the source it reads is the same string as
  // before; only the reply can notice that the live source changed.
  page.doc.querySelector("p").firstChild.nodeValue = "Hello  world";
  assert.equal(answer(page, started.units[0], "Hallo Welt"), 0);

  // The reply was stale, so it is not written; the rescan offers the same text
  // again because the failed source intactness took the emission record back.
  await delay(500);
  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.deepEqual(textsOf(units[0].units), ["Hello world"]);
  assert.equal(page.doc.querySelector("p").textContent, "Hello  world");
});

test("ready does not count a failure for text the page replaced meanwhile", function () {
  const page = setup('<p id="a">Alpha</p><p id="b">Beta</p>');
  const started = start(page);
  assert.equal(started.units.length, 2);

  // Alpha fails while Beta is still on its way, so "ready" is not posted yet.
  assert.equal(answer(page, started.units[0], null), 0);
  assert.deepEqual(readyOf(page), []);

  // The page replaces Alpha's text before the scan runs. Beta's answer
  // completes the visible work: Alpha left the question with its obsolete text
  // and must not be counted as a translation failure.
  page.doc.getElementById("a").firstChild.nodeValue = "Changed";
  assert.equal(answer(page, started.units[1], "BETA"), 1);

  const ready = readyOf(page);
  assert.equal(ready.length, 1);
  assert.equal(ready[0].translated, 1);
  assert.equal(ready[0].failed, 0);
});

test("a visible block that falls back to runs keeps ready waiting for them", function () {
  const page = setup('<p id="p">Read <a href="#">more</a> here</p>');
  const started = start(page, { maxInFlight: 4 });
  assert.deepEqual(readyOf(page), []);

  // An answer the block cannot use makes it go out as runs instead.
  assert.equal(answer(page, started.units[0], "Ohne Marker"), 0);
  const runs = messagesOf(page.posted, "units")[0].units;
  assert.deepEqual(textsOf(runs), ["Read", "more", "here"]);
  // ready now waits for the runs, not for the block.
  assert.deepEqual(readyOf(page), []);

  assert.equal(
    translate(page, runs, function (text) {
      return text.toUpperCase();
    }),
    3
  );
  const ready = readyOf(page);
  assert.equal(ready.length, 1);
  assert.equal(ready[0].translated, 3);
  assert.equal(ready[0].failed, 0);
});

test("a visible unit the page removes does not block ready", async function () {
  const page = setup("<p>Hello</p>");
  start(page);
  page.doc.querySelector("p").remove();
  await delay(500);

  const ready = readyOf(page);
  assert.equal(ready.length, 1);
  assert.equal(ready[0].translated, 0);
  assert.equal(ready[0].failed, 0);
});

test("a visible unit that becomes ineligible does not block ready", async function () {
  const page = setup('<img id="i" alt="Words">');
  const image = page.doc.getElementById("i");
  start(page);
  image.setAttribute("alt", longText(5001, "w"));
  await delay(500);

  const ready = readyOf(page);
  assert.equal(ready.length, 1);
  assert.equal(ready[0].translated, 0);
  assert.equal(ready[0].failed, 0);
});

test("requests stop at maxInFlight", function () {
  let body = "";
  for (let i = 0; i < 40; i++) {
    body += "<p>Words " + i + "</p>";
  }
  const page = setup(body);

  start(page, { maxInFlight: 2, keep: true });
  let requests = requestsOf(page);
  assert.equal(requests.length, 2);
  assert.deepEqual(requests.map((message) => message.texts.length), [8, 8]);

  // Answering one request frees its slot for the next one.
  failAll(page, requests[0]);
  requests = requestsOf(page);
  assert.equal(requests.length, 3);
  assert.deepEqual(requests.map((message) => message.texts.length), [8, 8, 8]);
  assert.equal(requests[2].texts[0], "Words 16");
});

test("only one far-only request is outstanding at a time", async function () {
  let body = "";
  for (let i = 0; i < 40; i++) {
    body += "<p id=\"p" + i + "\">Words " + i + "</p>";
  }
  const page = setup(body);
  for (let i = 0; i < 40; i++) {
    setRect(page.doc.getElementById("p" + i), 20000 + i * 20);
  }

  start(page, { maxInFlight: 3, keep: true });
  // Far work only flows in an eager run.
  assert.equal(page.api.eager(), 1);
  assert.equal(requestsOf(page).length, 1);
  const far = requestsOf(page)[0];

  // Partially answered background work keeps its one slot: no second far-only
  // request may start, however much room the budget would allow.
  page.api.deliver(far.run, far.request, [[0, "X"], [1, "X"], [2, "X"]]);
  assert.equal(requestsOf(page).length, 1);

  // Completing it lets exactly one more background request start.
  page.api.deliver(far.run, far.request, [
    [3, "X"],
    [4, "X"],
    [5, "X"],
    [6, "X"],
    [7, "X"]
  ]);
  assert.equal(requestsOf(page).length, 2);
  page.api.deliver(requestsOf(page)[1].run, requestsOf(page)[1].request, []);
  assert.equal(requestsOf(page).length, 2);

  // Far work leaves a free slot for on-screen work that appears meanwhile.
  const paragraph = page.doc.createElement("p");
  paragraph.textContent = "New on screen";
  page.doc.body.appendChild(paragraph);
  await delay(500);
  const requests = requestsOf(page);
  assert.equal(requests[requests.length - 1].texts[0], "New on screen");
});

test("work that scrolls into view takes a free request slot at once", function () {
  let body = "";
  for (let i = 0; i < 12; i++) {
    body += "<p id=\"p" + i + "\">W" + i + "</p>";
  }
  const page = setup(body);
  const doc = page.doc;
  // Everything off screen, nearest first: W11 is closest, W0 the farthest.
  for (let i = 0; i < 12; i++) {
    setRect(doc.getElementById("p" + i), 12000 + (11 - i) * 1000);
  }

  const started = start(page, { maxInFlight: 2, keep: true });
  assert.deepEqual(started.units, []);
  // Eager translation: one background request holds eight units, the other
  // slot stays free for on-screen work.
  assert.equal(page.api.eager(), 1);
  assert.deepEqual(requestsOf(page)[0].texts, [
    "W11",
    "W10",
    "W9",
    "W8",
    "W7",
    "W6",
    "W5",
    "W4"
  ]);
  assert.equal(requestsOf(page).length, 1);

  // The farthest paragraph scrolls into view without a DOM change. The second
  // slot is free, so it must go out now instead of behind the background work.
  setRect(doc.getElementById("p0"), 100);
  page.observers[1].trigger([doc.getElementById("p0")]);

  const after = requestsOf(page);
  assert.equal(after.length, 2);
  assert.deepEqual(after[1].texts, ["W0"]);
});

test("a long paragraph goes alone", function () {
  const page = setup(
    "<p id=\"long\">" + longText(600, "a") + "</p>" +
      "<p id=\"short\">Short</p>"
  );
  start(page, { maxInFlight: 2, keep: true });

  const requests = requestsOf(page);
  assert.equal(requests.length, 2);
  // The paragraph alone is over the character budget, so it is still taken,
  // and the label next to it goes in the next request.
  assert.equal(requests[0].texts.length, 1);
  assert.equal(requests[0].texts[0].length, 600);
  assert.deepEqual(requests[1].texts, ["Short"]);
});

test("short units are grouped up to eight per request", function () {
  let body = "";
  for (let i = 0; i < 10; i++) {
    body += "<p>S" + i + "</p>";
  }
  const page = setup(body);
  start(page, { maxInFlight: 4, keep: true });

  assert.deepEqual(
    requestsOf(page).map(function (message) {
      return message.texts.length;
    }),
    [8, 2]
  );
});

test("a request stops at about 400 characters", function () {
  let body = "";
  for (let i = 0; i < 6; i++) {
    body += "<p>" + longText(90, String.fromCharCode(97 + i)) + "</p>";
  }
  const page = setup(body);
  start(page, { maxInFlight: 8, keep: true });

  const requests = requestsOf(page);
  // Four units fit in 360 characters; the fifth would pass 400.
  assert.deepEqual(
    requests.map(function (message) {
      return message.texts.length;
    }),
    [4, 2]
  );
  requests.forEach(function (message) {
    const chars = message.texts.reduce(function (sum, text) {
      return sum + text.length;
    }, 0);
    assert.ok(chars <= 400, String(chars));
  });
});

test("a request holds at most 8 units and about 400 characters", function () {
  let body = "";
  for (let i = 0; i < 3; i++) {
    body += "<p id=\"p" + i + "\">" + longText(3000, "a") + " " + i + "</p>";
  }
  const page = setup(body);
  const started = start(page, { maxInFlight: 8, keep: true });
  assert.equal(started.units.length, 3);
  requestsOf(page).forEach(function (message) {
    assert.equal(message.texts.length, 1);
  });
});

test("a run can start again after restore", function () {
  const page = setup("<p>Hello</p>");
  const first = start(page);
  assert.equal(answer(page, first.units[0], "Hallo"), 1);
  page.api.restore();
  assert.equal(page.doc.querySelector("p").textContent, "Hello");

  const again = start(page);
  assert.deepEqual(textsOf(again.units), ["Hello"]);
  assert.equal(answer(page, again.units[0], "Servus"), 1);
  assert.equal(page.doc.querySelector("p").textContent, "Servus");
});

test("without IntersectionObserver the pump still ranks by position", function () {
  const page = setup("<p id=\"one\">One</p><p id=\"two\">Two</p>", { noIO: true });
  setRect(page.doc.getElementById("one"), 7000);
  setRect(page.doc.getElementById("two"), 100);

  const started = start(page);

  assert.equal(page.observers.length, 0);
  assert.equal(started.visible, 1);
  assert.deepEqual(textsOf(started.units), ["Two"]);
});

test("a long page is not re-sorted for every request", function () {
  let body = "";
  for (let i = 0; i < 5000; i++) {
    body += "<p>Words " + i + "</p>";
  }
  const page = setup(body);
  const paragraphs = page.doc.querySelectorAll("p");
  for (let i = 0; i < paragraphs.length; i++) {
    // Off screen, nearest first, so the order is exactly document order.
    setRect(paragraphs[i], 20000 + i * 10);
  }

  // Only page-sized sorts matter: jsdom sorts a few tiny arrays of its own.
  const sorts = [];
  const sort = page.window.Array.prototype.sort;
  page.window.Array.prototype.sort = function (compare) {
    if (this.length > 100) {
      sorts.push(this.length);
    }
    return sort.call(this, compare);
  };

  start(page, { maxInFlight: 4, keep: true });
  assert.equal(page.api.eager(), 1);
  // Background work goes out in distance order.
  assert.deepEqual(requestsOf(page)[0].texts, [
    "Words 0",
    "Words 1",
    "Words 2",
    "Words 3",
    "Words 4",
    "Words 5",
    "Words 6",
    "Words 7"
  ]);

  // Answering request after request must reuse the cached order.
  for (let i = 0; i < 40; i++) {
    const request = requestsOf(page)[i];
    assert.ok(request, "expected request " + i);
    failAll(page, request);
  }
  assert.equal(requestsOf(page)[1].texts[0], "Words 8");
  assert.equal(requestsOf(page)[2].texts[0], "Words 16");
  // One sort for the whole page, not one per request.
  assert.ok(sorts.length <= 3, "sorted " + sorts.length + " times");
});

test("background work added before the read cursor is still selected", async function () {
  let body = "";
  for (let i = 0; i < 12; i++) {
    body += "<p id=\"p" + i + "\">W" + i + "</p>";
  }
  const page = setup(body);
  const doc = page.doc;
  // Off screen, nearest first: W11 is closest, W0 the farthest.
  for (let i = 0; i < 12; i++) {
    setRect(doc.getElementById("p" + i), 12000 + (11 - i) * 1000);
  }

  const started = start(page, { keep: true });
  assert.deepEqual(started.units, []);
  assert.equal(page.api.eager(), 1);
  // The first background request holds W11..W4 and stops after eight units.
  assert.equal(requestsOf(page)[0].texts.length, 8);

  // A paragraph nearer than everything still waiting appears after the first
  // background request stopped reading. The order is rebuilt, so its beginning
  // is read again and the new work must not be left behind the cursor.
  const extra = doc.createElement("p");
  extra.id = "extra";
  extra.textContent = "Extra";
  doc.body.appendChild(extra);
  setRect(extra, 11000);
  await delay(500);

  failAll(page, requestsOf(page)[0]);
  assert.deepEqual(requestsOf(page)[1].texts, [
    "Extra",
    "W3",
    "W2",
    "W1",
    "W0"
  ]);
});

test("restore stops the pump", async function () {
  const page = setup("<p>Hello</p>");
  const started = start(page);
  const unit = started.units[0];
  page.api.restore();
  const before = page.posted.length;

  const paragraph = page.doc.createElement("p");
  paragraph.textContent = "Later";
  page.doc.body.appendChild(paragraph);
  await delay(500);

  assert.equal(page.posted.length, before);
  assert.equal(answer(page, unit, "Hallo"), 0);
});
test("an answer is not written when the page changed the title meanwhile", async function () {
  const page = setup("<p>Hello</p>", { title: "Bestellung offen" });
  const started = start(page, { maxInFlight: 2 });
  const title = started.units[0];
  assert.equal(title.text, "Bestellung offen");

  // The site updates its title before the debounced scan sees it.
  page.doc.title = "Bestellung storniert";
  assert.equal(answer(page, title, "Order cancelled"), 0);
  assert.equal(page.doc.title, "Bestellung storniert");

  // The next scan offers the new title, which is then written normally.
  await delay(500);
  const units = messagesOf(page.posted, "units");
  const retried = units.filter(function (message) {
    return message.units[0].text === "Bestellung storniert";
  });
  assert.equal(retried.length, 1);
  assert.equal(answer(page, retried[0].units[0], "Order cancelled"), 1);
  assert.equal(page.doc.title, "Order cancelled");
});

test("an answer is not written when the page changed the text meanwhile", async function () {
  const page = setup("<p>Hello</p>");
  const started = start(page);
  const paragraph = page.doc.querySelector("p");
  paragraph.firstChild.nodeValue = "Hello again";

  assert.equal(answer(page, started.units[0], "Hallo"), 0);
  assert.equal(paragraph.textContent, "Hello again");

  await delay(500);
  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.equal(units[0].units[0].text, "Hello again");
});

test("a source that becomes eligible again is offered again", async function () {
  const page = setup("<p>Hello</p>", { title: "Ready" });
  const started = start(page);
  assert.equal(translate(page, started.units, function (text) {
    return text === "Ready" ? "Bereit" : "Hallo";
  }), 2);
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
  assert.equal(units[0].units[0].text, "Ready");
});

test("an appended angle node does not discard the written translation", async function () {
  const page = setup("<p id=\"p\">Old <a href=\"#\">link</a> tail</p>");
  const doc = page.doc;
  const paragraph = doc.getElementById("p");
  const started = start(page);
  assert.equal(
    answer(page, started.units[0], 'Neu <span id="m1">Link</span> Ende'),
    1
  );

  // The page appends a text node carrying "<", which used to send the whole
  // paragraph to the runs fallback and throw the marked translation away.
  paragraph.appendChild(doc.createTextNode(" < more"));
  await delay(500);

  const messages = messagesOf(page.posted, "units");
  assert.equal(messages.length, 1);
  assert.equal(messages[0].units.length, 1);
  assert.equal(messages[0].units[0].text, "< more");
  assert.equal(paragraph.textContent, "Neu Link Ende < more");

  // Show original still restores the marked range and leaves the new node be.
  page.api.restore();
  assert.equal(paragraph.textContent, "Old link tail < more");
  assert.equal(doc.querySelector("a").textContent, "link");
});

test("translate=no on the document root skips the page, its attributes and title", function () {
  const page = setup(
    "<p title=\"Skipped\">Keep this</p>" +
      "<p title=\"Tip\" translate=\"yes\">Translate this</p>",
    { title: "Page title" }
  );
  page.doc.documentElement.setAttribute("translate", "no");

  const started = start(page);
  // The inherited mode skips the first paragraph's text and tooltip and the
  // title; the explicit translate="yes" below resumes collection, and only its
  // own tooltip is offered.
  assert.deepEqual(textsOf(started.units), ["Tip", "Translate this"]);
  assert.equal(page.doc.title, "Page title");
});

test("a descendant's translate=yes re-enables text inside translate=no", function () {
  const page = setup(
    '<div translate="no">' +
      '<p title="Hidden tip">Hidden</p>' +
      '<p id="shown" title="Shown tip" translate="yes">Shown</p>' +
      '<p translate="bogus">Invalid inherits</p>' +
      '<p translate="yes"><span class="notranslate">Keep</span> Words</p>' +
      "</div>" +
      "<p>Outer</p>"
  );

  const started = start(page);
  // The nearest explicit, valid translate attribute decides: the opt-ins below
  // the inherited exclusion are read, an invalid value inherits, and the
  // notranslate class stays a hard exclusion.
  assert.deepEqual(textsOf(started.units), [
    "Shown tip",
    "Shown",
    "Words",
    "Outer"
  ]);

  // Delivery uses the same rule: the answer is written although the paragraph
  // sits inside translate="no".
  const shown = started.units.filter(function (unit) {
    return unit.text === "Shown";
  })[0];
  assert.equal(answer(page, shown, "Sichtbar"), 1);
  assert.equal(page.doc.getElementById("shown").textContent, "Sichtbar");
});

test("a hard exclusion on the root wins over a translate=yes descendant", function () {
  const markup = '<p translate="yes" title="Tip">Opted in</p><p>Plain</p>';

  // The notranslate class is a hard exclusion, so no descendant can opt back in:
  // neither the text nor the tooltip below it is collected.
  const body = setup(markup);
  body.doc.body.classList.add("notranslate");
  assert.deepEqual(textsOf(start(body).units), []);
  assert.equal(body.api.prepare().count, 0);

  // The same holds for an element above the scan root.
  const html = setup(markup);
  html.doc.documentElement.classList.add("notranslate");
  assert.deepEqual(textsOf(start(html).units), []);

  // Without the exclusion the same opt-in is read: it is the hard exclusion
  // that ends collection, not the markup.
  const open = setup(markup);
  assert.deepEqual(textsOf(start(open).units), ["Tip", "Opted in", "Plain"]);
});

test("a notranslate class on the document root skips and holds back the title", function () {
  // The class is a hard exclusion on <html>, so the title in <head> is not
  // offered either, and no descriptor below it can opt back in.
  const page = setup("<p>Hello</p>", { title: "Page title" });
  page.doc.documentElement.classList.add("notranslate");
  assert.deepEqual(textsOf(start(page).units), []);
  assert.equal(page.api.prepare().count, 0);

  // A title offered while the page was open is not written after the class
  // arrives, the same rule the inherited translate="no" already follows.
  const open = setup("<p>Hello</p>", { title: "Page title" });
  const title = start(open).units[0];
  assert.equal(title.text, "Page title");
  open.doc.documentElement.classList.add("notranslate");
  assert.equal(answer(open, title, "Seitentitel"), 0);
  assert.equal(open.doc.title, "Page title");
});

test("an empty or bare translate attribute opts back in", function () {
  const page = setup(
    '<div translate="no">' +
      "<p id=\"bare\" translate>Bare</p>" +
      '<p id="empty" translate="">Empty</p>' +
      "<p>Inherited</p>" +
      "</div>" +
      "<p>Outer</p>"
  );

  const started = start(page);
  // HTML reads an empty value, including the bare attribute, as translate=yes:
  // both paragraphs opt back in, while a missing or invalid value still
  // inherits the exclusion.
  assert.deepEqual(textsOf(started.units), ["Bare", "Empty", "Outer"]);

  const bare = started.units.filter(function (unit) {
    return unit.text === "Bare";
  })[0];
  assert.equal(answer(page, bare, "Nur"), 1);
  assert.equal(page.doc.getElementById("bare").textContent, "Nur");
});

test("a plain answer is not written when one of its source nodes was removed", function () {
  const page = setup("<p id=\"p\"></p>");
  const paragraph = page.doc.getElementById("p");
  const hello = page.doc.createTextNode("Hello ");
  const world = page.doc.createTextNode("world");
  paragraph.appendChild(hello);
  paragraph.appendChild(world);

  const started = start(page);
  assert.equal(started.units.length, 1);
  assert.equal(started.units[0].text, "Hello world");

  // Both values still match the snapshot, but the first node is gone.
  hello.remove();
  assert.equal(answer(page, started.units[0], "Hallo Welt"), 0);
  assert.equal(world.nodeValue, "world");
  assert.equal(paragraph.textContent, "world");
});

test("a pending answer is not written into a node that became an editor", function () {
  const page = setup("<p id=\"p\">Hello <a href=\"#\">link</a> tail</p>");
  const paragraph = page.doc.getElementById("p");
  const started = start(page);
  assert.equal(started.units.length, 1);

  paragraph.setAttribute("contenteditable", "true");
  assert.equal(
    answer(page, started.units[0], 'Hallo <span id="m1">Link</span> Ende'),
    0
  );
  assert.equal(paragraph.textContent, "Hello link tail");
});

test("a plain answer is still written while the paragraph stays non-editable", function () {
  const page = setup("<p id=\"p\">Hello</p>");
  const started = start(page);
  assert.equal(answer(page, started.units[0], "Hallo"), 1);
  assert.equal(page.doc.getElementById("p").textContent, "Hallo");
});

test("a pending block is not written when one of its inline elements became an editor", function () {
  const page = setup(
    "<p id=\"one\">Hello <a href=\"#\">link</a> tail</p>" +
      "<p id=\"two\">Read <b>bold</b> here</p>"
  );
  const started = start(page);
  assert.equal(started.units.length, 2);

  // The page turns the link and the bold word into editors while the answers
  // are still on their way: rebuilding the markers would overwrite them.
  page.doc.querySelector("a").setAttribute("contenteditable", "true");
  page.doc.querySelector("b").setAttribute("contenteditable", "true");

  assert.equal(translate(page, started.units, shout), 0);
  assert.equal(page.doc.getElementById("one").textContent, "Hello link tail");
  assert.equal(page.doc.getElementById("two").textContent, "Read bold here");
});

test("a pending run is not written when the page moved one of its inline elements", function () {
  const page = setup("<p id=\"p\">1 &lt; 2 Hello <b>big</b> world</p>");
  const paragraph = page.doc.getElementById("p");
  const bold = paragraph.querySelector("b");
  const started = start(page);
  // The angle bracket sends the block out as runs, so one unit holds text
  // nodes under two parents.
  assert.equal(started.units.length, 1);
  assert.equal(started.units[0].text, "1 < 2 Hello big world");

  // The page puts the bold word in front of the sentence while the answer is
  // on its way: the run's nodes are in another order now.
  paragraph.insertBefore(bold, paragraph.firstChild);
  assert.equal(answer(page, started.units[0], "Hallo Welt"), 0);
  assert.equal(paragraph.textContent, "big1 < 2 Hello  world");
});

test("fallback runs stay runs when an unrelated change rescans them", async function () {
  const page = setup('<p id="p">Read <a href="#">more</a> here</p>');
  const started = start(page);
  assert.equal(answer(page, started.units[0], "Lies hier"), 0);
  const runs = messagesOf(page.posted, "units")[0].units;
  assert.deepEqual(textsOf(runs), ["Read", "more", "here"]);

  // The three pieces are translated and written.
  assert.equal(translate(page, runs, function (text) {
    return text.toUpperCase();
  }), 3);

  // A change elsewhere rescans the paragraph: its source is the same one that
  // fell back, so its pieces stay pieces instead of becoming marked requests.
  const other = page.doc.createElement("p");
  other.textContent = "Elsewhere";
  page.doc.body.appendChild(other);
  await delay(500);

  const again = messagesOf(page.posted, "units");
  assert.equal(again.length, 2);
  assert.deepEqual(textsOf(again[1].units), ["Elsewhere"]);
});

test("a pending run is not written when the page wraps one of its nodes in a block", function () {
  const page = setup('<p id="p"><b>a &lt; b</b><i> words</i></p>');
  const doc = page.doc;
  const paragraph = doc.getElementById("p");
  const unit = start(page).units[0];
  assert.equal(unit.text, "a < b words");

  // The page puts a block around one end of the run. Both text nodes keep
  // their parents and their order, but the run is split now, and writing the
  // whole answer into the first node would empty the text after the boundary.
  const wrapper = doc.createElement("div");
  paragraph.insertBefore(wrapper, doc.querySelector("b"));
  wrapper.appendChild(doc.querySelector("b"));

  assert.equal(answer(page, unit, "x y z"), 0);
  assert.equal(paragraph.textContent, "a < b words");
});

test("a translated range whose marker lost its letters keeps its saved tree", async function () {
  const page = setup('<p id="p">Old <a href="#">one</a> tail</p>');
  const doc = page.doc;
  const paragraph = doc.getElementById("p");
  const started = start(page);
  assert.equal(
    answer(page, started.units[0], 'Neu <span id="m1">1</span> Ende'),
    1
  );
  assert.equal(paragraph.innerHTML, 'Neu <a href="#">1</a> Ende');

  // A change elsewhere makes the next scan look at this paragraph again. Its
  // link has no letters now, but it is still part of what this script wrote.
  const extra = doc.createElement("p");
  extra.textContent = "Other";
  doc.body.appendChild(extra);
  await delay(500);

  // The written range was neither re-emitted nor rebuilt...
  const texts = [];
  messagesOf(page.posted, "units").forEach(function (message) {
    message.units.forEach(function (unit) {
      texts.push(unit.text);
    });
  });
  assert.deepEqual(texts, ["Other"]);

  // ...so Show original still has the page's own paragraph to put back.
  page.api.restore();
  assert.equal(
    doc.body.innerHTML,
    '<p id="p">Old <a href="#">one</a> tail</p><p>Other</p>'
  );
});

test("a translated link that becomes excluded keeps its saved original", async function () {
  const page = setup('<p id="p">Old <a href="#">link</a> tail</p>');
  const doc = page.doc;
  const paragraph = doc.getElementById("p");
  const started = start(page);
  assert.equal(
    answer(page, started.units[0], 'Neu <span id="m1">Link</span> Ende'),
    1
  );
  assert.equal(paragraph.textContent, "Neu Link Ende");

  // The link is excluded from new translation now, without its text changing.
  // The next scan splits the paragraph around it, but the written range is
  // still exactly what this script put there.
  doc.querySelector("a").classList.add("notranslate");
  await delay(500);

  // Nothing of it is offered again, and the saved tree is still there.
  assert.deepEqual(messagesOf(page.posted, "units"), []);
  assert.equal(paragraph.textContent, "Neu Link Ende");

  page.api.restore();
  assert.equal(paragraph.textContent, "Old link tail");
});

test("a pending fallback run is not written when the page adds a boundary", function () {
  const page = setup('<p id="p">1 &lt; 2 Hello <b>big</b> world</p>');
  const doc = page.doc;
  const paragraph = doc.getElementById("p");
  const unit = start(page).units[0];
  assert.equal(unit.text, "1 < 2 Hello big world");

  // A break before the link splits the sentence the answer was made from:
  // writing it would put the whole translation before the break and empty the
  // text on the far side of it.
  paragraph.insertBefore(doc.createElement("br"), doc.querySelector("b"));
  assert.equal(answer(page, unit, "Eins zwei Hallo gross Welt"), 0);
  assert.equal(paragraph.textContent, "1 < 2 Hello big world");
});

test("a run still accepts its answer when an empty inline element is added", function () {
  const page = setup('<p id="p">1 &lt; 2 Hello <b>big</b> world</p>');
  const doc = page.doc;
  const paragraph = doc.getElementById("p");
  const unit = start(page).units[0];

  // An inline element with no text is crossed and adds nothing: the sentence
  // is still the one the answer was made from.
  paragraph.insertBefore(doc.createElement("span"), doc.querySelector("b"));
  assert.equal(answer(page, unit, "Uebersetzt"), 1);
  assert.equal(paragraph.textContent, "Uebersetzt");
});

test("a pending run is not written into an inline element that became an editor", function () {
  const page = setup('<p id="p">1 &lt; 2 Hello <b>big</b> world</p>');
  const doc = page.doc;
  const paragraph = doc.getElementById("p");
  const unit = start(page).units[0];
  const bold = doc.querySelector("b");

  bold.setAttribute("contenteditable", "true");

  assert.equal(answer(page, unit, "Uebersetzt"), 0);
  assert.equal(bold.textContent, "big");
  assert.equal(paragraph.firstChild.nodeValue, "1 < 2 Hello ");
});

test("a title the page replaced after a write is not put back over it", async function () {
  const page = setup("<p>Hello</p>", { title: "Ready" });
  const started = start(page);
  const title = started.units.filter(function (unit) {
    return unit.text === "Ready";
  })[0];
  assert.equal(answer(page, title, "Bereit"), 1);
  assert.equal(page.doc.title, "Bereit");

  // The page takes the title over, and then writes the value this script wrote
  // before, by itself.
  page.doc.title = "Loading";
  await delay(500);
  page.doc.title = "Bereit";
  await delay(500);

  // The title is the page's now: Show original leaves it alone.
  page.api.restore();
  assert.equal(page.doc.title, "Bereit");
});

test("an attribute the page replaced after a write is not put back over it", async function () {
  const page = setup('<p><img id="i" alt="Ready"></p>');
  const image = page.doc.getElementById("i");
  const started = start(page);
  assert.equal(started.units[0].text, "Ready");
  assert.equal(answer(page, started.units[0], "Bereit"), 1);
  assert.equal(image.getAttribute("alt"), "Bereit");

  image.setAttribute("alt", "Loading");
  await delay(500);
  image.setAttribute("alt", "Bereit");
  await delay(500);

  page.api.restore();
  assert.equal(image.getAttribute("alt"), "Bereit");
});

test("text the page replaced after a write is not put back over it", async function () {
  const page = setup("<p>Ready</p>");
  const paragraph = page.doc.querySelector("p");
  const started = start(page);
  assert.equal(answer(page, started.units[0], "Bereit"), 1);

  paragraph.firstChild.nodeValue = "Loading";
  await delay(500);
  paragraph.firstChild.nodeValue = "Bereit";
  await delay(500);

  page.api.restore();
  assert.equal(paragraph.textContent, "Bereit");
});

test("the page putting the original text back offers the unit again", async function () {
  const page = setup("<p>Hello</p>");
  const paragraph = page.doc.querySelector("p");
  const started = start(page);
  assert.equal(answer(page, started.units[0], "Hallo"), 1);

  // The page restores the same text this script last asked to translate: the
  // unit is still the page's now and has to be offered once more.
  paragraph.firstChild.nodeValue = "Hello";
  await delay(500);

  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.equal(units[0].units[0].text, "Hello");
});

test("an ineligible revision is not requested", async function () {
  let body = "";
  for (let i = 0; i < 10; i++) {
    body += '<img id="i' + i + '" alt="W' + i + '">';
  }
  const page = setup(body);
  for (let i = 0; i < 10; i++) {
    setRect(page.doc.getElementById("i" + i), 20000 + i * 1000);
  }

  start(page, { maxInFlight: 2, keep: true });
  assert.equal(page.api.eager(), 1);
  assert.deepEqual(requestsOf(page)[0].texts, [
    "W0",
    "W1",
    "W2",
    "W3",
    "W4",
    "W5",
    "W6",
    "W7"
  ]);

  // The alt becomes far too long while the unit waits in the background.
  const image = page.doc.getElementById("i6");
  image.setAttribute("alt", longText(5001, "w"));
  await delay(500);
  failAll(page, requestsOf(page)[0]);
  assert.deepEqual(requestsOf(page)[1].texts, ["W8", "W9"]);

  // Valid text that returns is offered again once the background slot is free.
  image.setAttribute("alt", "W6");
  await delay(500);
  failAll(page, requestsOf(page)[1]);
  assert.deepEqual(requestsOf(page)[2].texts, ["W6"]);
});

test("a subtree switched on by translate is collected without a text change", async function () {
  const page = setup('<p id="p" translate="no">Hello</p>');
  assert.deepEqual(messagesOf(page.posted, "units"), []);
  start(page);
  assert.deepEqual(messagesOf(page.posted, "units"), []);

  page.doc.getElementById("p").setAttribute("translate", "yes");
  await delay(500);

  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.equal(units[0].units[0].text, "Hello");
});

test("an ancestor that gains notranslate rejects a pending attribute answer", async function () {
  const page = setup('<div id="wrap"><input id="field" placeholder="Name"></div>');
  const wrap = page.doc.getElementById("wrap");
  const field = page.doc.getElementById("field");
  const placeholder = start(page).units.filter(function (unit) {
    return unit.text === "Name";
  })[0];
  assert.ok(placeholder);

  wrap.classList.add("notranslate");
  assert.equal(answer(page, placeholder, "Name eintragen"), 0);
  assert.equal(field.getAttribute("placeholder"), "Name");

  // The same input under a normal ancestor stays translatable, and the offer
  // comes again once the exclusion is gone.
  wrap.classList.remove("notranslate");
  await delay(500);
  const again = messagesOf(page.posted, "units");
  assert.equal(again.length, 1);
  assert.equal(answer(page, again[0].units[0], "Name eintragen"), 1);
  assert.equal(field.getAttribute("placeholder"), "Name eintragen");
});

test("an alt excluded while pending is offered again when the exclusion lifts", async function () {
  const page = setup('<div id="w"><img alt="Words"></div>');
  const wrap = page.doc.getElementById("w");
  const started = start(page);
  const unit = started.units.filter(function (entry) {
    return entry.text === "Words";
  })[0];
  assert.ok(unit);

  // The exclusion holds while the answer is pending: it is not written.
  wrap.classList.add("notranslate");
  await delay(500);
  assert.equal(answer(page, unit, "Woerter"), 0);
  const before = messagesOf(page.posted, "units").length;

  // The exclusion goes: the unchanged alt is offered again.
  wrap.classList.remove("notranslate");
  await delay(500);

  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, before + 1);
  assert.equal(units[units.length - 1].units[0].text, "Words");
});

test("a title excluded while pending is offered again when the exclusion lifts", async function () {
  const page = setup("<p>Hello</p>", { title: "Ready" });
  const started = start(page, { maxInFlight: 2 });
  const unit = started.units.filter(function (entry) {
    return entry.text === "Ready";
  })[0];
  assert.ok(unit);

  // The whole document turns translation off while the title is pending.
  page.doc.documentElement.setAttribute("translate", "no");
  await delay(500);
  const before = messagesOf(page.posted, "units").length;

  // The exclusion goes: the unchanged title is offered again.
  page.doc.documentElement.removeAttribute("translate");
  await delay(500);

  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, before + 1);
  assert.equal(units[units.length - 1].units[0].text, "Ready");
});

test("Show original leaves a range alone when the page reused a saved node", function () {
  const page = setup('<p id="p">Hello <a href="#">link</a></p><div id="host"></div>');
  const doc = page.doc;
  const paragraph = doc.getElementById("p");
  const saved = paragraph.firstChild;
  const started = start(page);
  assert.equal(
    answer(page, started.units[0], 'Hallo <span id="m1">Link</span>'),
    1
  );

  // A page script kept the text node and puts it back somewhere else.
  doc.getElementById("host").appendChild(saved);
  page.api.restore();

  assert.equal(saved.parentNode, doc.getElementById("host"));
  assert.equal(paragraph.textContent, "Hallo Link");
});

test("an excluded unit stops being watched", async function () {
  const page = setup('<div id="w"><img id="img" alt="Words"></div>');
  const wrap = page.doc.getElementById("w");
  const img = page.doc.getElementById("img");
  setRect(img, 7000);
  start(page, { maxInFlight: 2 });
  assert.equal(page.observers[0].elements.has(img), true);

  // The exclusion takes the pending offer back and stops watching the anchor.
  wrap.classList.add("notranslate");
  await delay(500);
  assert.equal(page.observers[0].elements.has(img), false);
  const before = messagesOf(page.posted, "units").length;

  // The image comes near while the exclusion still holds: nothing is posted.
  setRect(img, 100);
  page.observers[0].trigger([img]);
  assert.equal(messagesOf(page.posted, "units").length, before);

  // Lifting the exclusion makes the scan classify and track it again.
  wrap.classList.remove("notranslate");
  await delay(500);
  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, before + 1);
  assert.equal(units[units.length - 1].units[0].text, "Words");
});

test("a title write with collapsed whitespace is still ours to restore", async function () {
  const page = setup("<p>Hello</p>", { title: "Order" });
  const started = start(page);
  const unit = started.units.filter(function (entry) {
    return entry.text === "Order";
  })[0];
  assert.ok(unit);

  assert.equal(answer(page, unit, "Order  ready"), 1);
  // The document.title getter collapses the double space, but the raw title
  // still holds this script's write.
  assert.equal(page.doc.title, "Order ready");
  const before = messagesOf(page.posted, "units").length;

  // A scan must not take our own write for a page edit.
  await delay(500);
  assert.equal(messagesOf(page.posted, "units").length, before);

  page.api.restore();
  assert.equal(page.doc.title, "Order");
});

test("a pending paragraph that becomes blank is offered again when its text returns", async function () {
  const page = setup('<p id="p">Ready</p>');
  const node = page.doc.getElementById("p").firstChild;
  const unit = start(page).units[0];
  assert.equal(unit.text, "Ready");

  node.nodeValue = "";
  await delay(500);
  assert.equal(answer(page, unit, "Bereit"), 0);
  const before = messagesOf(page.posted, "units").length;

  node.nodeValue = "Ready";
  await delay(500);
  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, before + 1);
  assert.equal(units[units.length - 1].units[0].text, "Ready");
});

test("a pending paragraph that becomes digits-only is offered again when its text returns", async function () {
  let body = "";
  for (let i = 0; i < 12; i++) {
    body += '<p id="p' + i + '">W' + i + "</p>";
  }
  const page = setup(body);
  const doc = page.doc;
  // Everything off screen, nearest first: W11 is closest, W0 the farthest.
  for (let i = 0; i < 12; i++) {
    setRect(doc.getElementById("p" + i), 12000 + (11 - i) * 1000);
  }

  const started = start(page, { maxInFlight: 2, keep: true });
  assert.equal(page.api.eager(), 1);
  assert.deepEqual(requestsOf(page)[0].texts, [
    "W11",
    "W10",
    "W9",
    "W8",
    "W7",
    "W6",
    "W5",
    "W4"
  ]);
  assert.equal(requestsOf(page).length, 1);

  // W3..W0 wait behind the background request. W0 turns into digits only, so
  // the background read skips its order entry and moves the cursor past it.
  doc.getElementById("p0").firstChild.nodeValue = "123";
  await delay(500);
  failAll(page, requestsOf(page)[0]);
  assert.deepEqual(requestsOf(page)[1].texts, ["W3", "W2", "W1"]);

  // The text comes back: it is pending work again even though its text, anchor
  // and order entry did not change. The cached background order is invalidated,
  // so it goes out as soon as the far slot is free.
  doc.getElementById("p0").firstChild.nodeValue = "W0";
  await delay(500);
  failAll(page, requestsOf(page)[1]);
  const requests = requestsOf(page);
  assert.equal(requests.length, 3);
  assert.deepEqual(requests[2].texts, ["W0"]);
});

test("a block that falls back to runs gives its slot back once", function () {
  // The cap is 20000 units. 19997 fillers plus this block are 19998; the block
  // gives its slot back when it falls back to three runs, so the runs bring the
  // page to exactly 20000. A slot given back twice would admit one unit more.
  let body = '<p id="p">Read <a href="/more">more</a> here</p>';
  for (let i = 0; i < 19997; i++) {
    body += "<p>W" + i + "</p>";
  }
  const page = setup(body);
  const started = start(page, { maxInFlight: 4 });
  assert.equal(started.units[0].text, 'Read <span id="m1">more</span> here');

  // An answer without markers sends the block out as three runs. The block is
  // dropped by syncRun() while the first run adopts its node, and again by
  // fallbackBlock().
  assert.equal(answer(page, started.units[0], "Lies hier"), 0);
  assert.equal(page.api.prepare().count, 20000);

  // The cap still holds: a paragraph added now is not admitted.
  const extra = page.doc.createElement("p");
  extra.textContent = "Extra";
  page.doc.body.appendChild(extra);
  assert.equal(page.api.prepare().count, 20000);
});

test("begin frees the slots of paragraphs the page removed since prepare", function () {
  let body = "";
  for (let i = 0; i < 20000; i++) {
    body += "<p>W" + i + "</p>";
  }
  const page = setup(body);
  const doc = page.doc;
  // The cap is full before the run starts.
  assert.equal(page.api.prepare().count, 20000);

  // The fillers are off screen; the page replaces the first one between
  // prepare() and begin(). Its unit is gone from the document but still holds
  // its slot until the run prunes it.
  page.window.Element.prototype.getBoundingClientRect = function () {
    return { top: 9000, left: 0, width: 300, height: 20, right: 300, bottom: 9020 };
  };
  doc.body.children[0].remove();
  const fresh = doc.createElement("p");
  fresh.textContent = "Fresh";
  setRect(fresh, 0);
  doc.body.appendChild(fresh);

  const began = page.api.begin({ run: 1, maxInFlight: 1 });
  // The freed slot admits the new paragraph, which is the only visible work.
  assert.equal(began.visible, 1);
  assert.deepEqual(textsOf(unitsOf(page)), ["Fresh"]);
});

test("finished units do not change the next request", async function () {
  let body = "";
  for (let i = 0; i < 8; i++) {
    body += "<p>W" + i + "</p>";
  }
  const page = setup(body);
  const started = start(page, { maxInFlight: 1 });
  assert.equal(started.units.length, 8);

  // A screenful is translated: these units are done, not pending work.
  assert.equal(
    translate(page, started.units, function (text) {
      return "T:" + text;
    }),
    8
  );
  page.posted.length = 0;

  // The paragraph the page adds is the only pending work left: a finished unit
  // that stayed in the pump's front set must not turn up in the request.
  const fresh = page.doc.createElement("p");
  fresh.textContent = "Fresh";
  page.doc.body.appendChild(fresh);
  await delay(500);

  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, 1);
  assert.deepEqual(textsOf(units[0].units), ["Fresh"]);
});

test("a tracked alt that becomes blank is offered again when its text returns", async function () {
  const page = setup('<img id="img" alt="Ready">');
  const img = page.doc.getElementById("img");
  const unit = start(page).units[0];
  assert.equal(unit.text, "Ready");

  img.setAttribute("alt", " ");
  await delay(500);
  assert.equal(answer(page, unit, "Bereit"), 0);
  const before = messagesOf(page.posted, "units").length;

  img.setAttribute("alt", "Ready");
  await delay(500);
  const units = messagesOf(page.posted, "units");
  assert.equal(units.length, before + 1);
  assert.equal(units[units.length - 1].units[0].text, "Ready");
});
