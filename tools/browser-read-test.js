// Loads the background browser's page script (app/src/main/assets/browser.js) with a small stand-in page and checks what
// an agent reads of a page whose buttons are switched off, and that Cloudflare's check is named only when it holds
// something up. Then the two limits on what the browser and Gradle keep on the phone. Run by tools/browser-read-test.sh.
'use strict';
const fs = require('fs'), path = require('path'), vm = require('vm');
const root = path.join(__dirname, '..');
const script = fs.readFileSync(path.join(root, 'app/src/main/assets/browser.js'), 'utf8');

let n = 0, failed = 0;
function check(what, ok, got) {
  n++;
  if (ok) return;
  failed++;
  console.log('FAIL ' + what + (got === undefined ? '' : ': ' + JSON.stringify(got)));
}

/** The selectors browser.js uses: a tag, #id, .class, [attribute], [attribute="value"] and :not([…]) after each other. */
function matches(el, selector) {
  return selector.split(',').some((one) => {
    const s = one.trim(), m = /^([\w-]*|\*)((?:[#.][\w-]+|\[[^\]]+\]|:not\(\[[^\]]+\]\))*)$/.exec(s);
    if (!m) throw new Error('the stand-in page has no selector ' + s);
    if (m[1] && m[1] !== '*' && m[1].toUpperCase() !== el.tagName) return false;
    return (m[2].match(/[#.][\w-]+|:not\(\[[^\]]+\]\)|\[[^\]]+\]/g) || []).every((p) => {
      if (p[0] === '#') return el.id === p.slice(1);
      if (p[0] === '.') return (el.getAttribute('class') || '').split(/\s+/).includes(p.slice(1));
      const not = p.startsWith(':not('), a = /\[([\w-]+)(?:="?([^"\]]*)"?)?\]/.exec(p);
      const has = el.hasAttribute(a[1]) && (a[2] === undefined || el.getAttribute(a[1]) === a[2]);
      return not ? !has : has;
    });
  });
}

class Text {
  constructor(value) {
    this.nodeType = 3;
    this.nodeValue = value;
  }
}

/** An element: its tag, its attributes, its style (cursor is inherited, as in a browser; w and h are its size) and what is in it. */
class El {
  constructor(tag, attributes, style, children) {
    this.nodeType = 1;
    this.tagName = tag.toUpperCase();
    this.attributes = Object.assign({}, attributes);
    this.style = style || {};
    this.childNodes = (children || []).map((c) => typeof c === 'string' ? new Text(c) : c);
    this.childNodes.forEach((c, i) => {
      c.parentNode = c.parentElement = this;
      c.nextSibling = this.childNodes[i + 1] || null;
    });
    this.value = this.attributes.value || '';
    this.disabled = 'disabled' in this.attributes;
  }
  get firstChild() { return this.childNodes[0] || null; }
  get id() { return this.attributes.id || ''; }
  get type() { return this.attributes.type || (this.tagName === 'BUTTON' ? 'submit' : 'text'); }
  get tabIndex() { return 'tabindex' in this.attributes ? +this.attributes.tabindex : /^(A|BUTTON|INPUT|SELECT|TEXTAREA)$/.test(this.tagName) ? 0 : -1; }
  get innerText() { return this.childNodes.map((c) => c.nodeType === 3 ? c.nodeValue : c.innerText).join(' '); }
  get textContent() { return this.innerText; }
  getAttribute(a) { return a in this.attributes ? String(this.attributes[a]) : null; }
  hasAttribute(a) { return a in this.attributes; }
  setAttribute(a, v) { this.attributes[a] = v; }
  matches(s) { return matches(this, s); }
  closest(s) { return this.matches(s) ? this : this.parentElement ? this.parentElement.closest(s) : null; }
  querySelectorAll(s) {
    const out = [];
    for (const c of this.childNodes) if (c.nodeType === 1) out.push(...(matches(c, s) ? [c] : []), ...c.querySelectorAll(s));
    return out;
  }
  querySelector(s) { return this.querySelectorAll(s)[0] || null; }
  getBoundingClientRect() { return {left: 10, top: 10, width: this.style.w || 120, height: this.style.h || 40}; }
  getClientRects() { return [this.getBoundingClientRect()]; }
  scrollIntoView() {}
}

function el(tag, attributes, style, ...children) {
  return new El(tag, attributes, style, children);
}

/** browser.js in a page with these in its body; what window.__buddy offers the app. */
function page(...children) {
  const body = el('body', {}, {}, ...children), html = el('html', {}, {}, body);
  const cursor = (e) => e.style.cursor || (e.parentElement ? cursor(e.parentElement) : 'auto');
  const window = {addEventListener() {}, removeEventListener() {}};
  const document = {
    body, documentElement: html, title: 'A page', activeElement: body,
    querySelectorAll: (s) => html.querySelectorAll(s), querySelector: (s) => html.querySelector(s),
    getElementById: (id) => html.querySelector('#' + id), elementFromPoint: () => null,
  };
  vm.runInNewContext(script, {
    window, document, URL, location: {href: 'https://example.com/a?b=1', host: 'example.com', origin: 'https://example.com', pathname: '/a'},
    getComputedStyle: (e) => ({display: e.style.display || 'block', visibility: 'visible', opacity: '1', cursor: cursor(e)}),
  });
  window.__buddy.document = document;
  return window.__buddy;
}

// a button the page draws itself (a <div> with a click handler), and the field Cloudflare's check leaves its answer in
const drawn = (cursor) => el('div', {class: 'sso'}, {cursor}, el('span', {}, {}, 'Google'));
const field = (value) => el('input', {type: 'hidden', name: 'cf-turnstile-response', value});

let b = page(el('h1', {}, {}, 'Log in'), drawn('not-allowed'));
let text = b.read(false);
check('a drawn button that is switched off is listed as disabled', /^\[1\] button "Google" \(disabled\)$/m.test(text), text);
check('a tap on it knows that it is off', b.target(1).off === true && b.target(1).disabled === true, b.target(1));

b = page(drawn('pointer'));
text = b.read(false);
check('the same button switched on', text === '[1] button "Google"', text);
check('a tap on it', b.target(1).off === false && b.target(1).disabled === false, b.target(1));

b = page(el('p', {}, {cursor: 'not-allowed'}, 'This part of the form opens once you have chosen a plan.'), el('div', {}, {cursor: 'not-allowed', w: 700, h: 400}, 'Preview'));
text = b.read(false);
check('a long text or a large area with that pointer is no button', !/\[\d/.test(text), text);

b = page(el('div', {}, {cursor: 'not-allowed'}, 'Plan ', el('button', {disabled: ''}, {}, 'Pro')));
text = b.read(false);
check('a switched-off box with a button inside: only the button', text === 'Plan [1] button "Pro" (disabled)', text);

b = page(el('div', {tabindex: '0'}, {cursor: 'not-allowed', w: 700, h: 400}, 'A large card that takes the keyboard and is off'));
text = b.read(false);
check('one that takes the keyboard, whatever its size', /^\[1\] button "A large card[^"]*" \(disabled\)$/.test(text), text);

b = page(el('button', {'aria-busy': 'true'}, {cursor: 'pointer'}, 'Save'));
text = b.read(false);
check('a busy button is not a disabled one', text === '[1] button "Save"', text);
check('a second tap waits for it all the same', b.target(1).off === false && b.target(1).disabled === true, b.target(1));

b = page(drawn('not-allowed'), field(''));
b.read(false);
check('the check is named: its field is empty and a button is off', b.signals().check === true, b.signals());
b = page(drawn('not-allowed'), field('0.token'));
b.read(false);
check('not once the field has its answer', b.signals().check === false, b.signals());
b = page(drawn('pointer'), field(''));
b.read(false);
check('not on a page that works all the same', b.signals().check === false, b.signals());
b = page(drawn('not-allowed'));
b.read(false);
check('not on a page without the check', b.signals().check === false, b.signals());

// one reading after the other in the same page: the button came on meanwhile
const button = drawn('not-allowed');
b = page(button, field(''));
b.read(false);
button.style.cursor = 'pointer';
b.read(false);
check('each reading counts its own disabled items', b.signals().check === false, b.signals());

// what a field says of itself goes to SecretField (tools/secret-field-test.sh), before anything is typed in it or picked
const code = new El('input', {id: 'f1', name: 'vcode', placeholder: 'Code de vérification', autocomplete: 'off'});
const month = new El('select', {name: 'month', autocomplete: 'cc-exp-month'});
code.scrollIntoView = code.focus = code.select = () => {};
month.options = [{text: '01', value: '01'}];
month.selectedIndex = 0;
b = page(code, month);
b.read(false);
const said = b.focus(code.getAttribute('data-buddy-ref'), false);
check('a text field says its name, id, hint and what fills it in', said.ok && said.says.ids.join() === 'f1,vcode'
  && said.says.labels.includes('Code de vérification') && said.says.autocomplete === 'off' && said.says.multiline === false, said);
const pick = b.focus(month.getAttribute('data-buddy-ref'), false);
check('  a list too', pick.select && pick.says.autocomplete === 'cc-exp-month', pick);

// Enter in a field: which button of the form it presses, and what a click on that button would know of it
const typed = (attributes) => {
  const e = el('input', attributes, {});
  e.focus = e.select = () => {};
  return e;
};
const about = (o) => ['label', 'title', 'ids', 'submits', 'payForm', 'form'].map((k) => o[k]).join('|');
let postcode = typed({name: 'postcode'});
let pay = el('button', {id: 'pay', title: 'Pay now'}, {}, 'Continue');
b = page(el('form', {action: '/step3', id: 'order'}, {}, el('input', {name: 'cardnumber', autocomplete: 'cc-number'}), postcode,
  el('div', {role: 'button'}, {}, 'Add a note'), el('button', {type: 'button'}, {}, 'Back'), pay));
b.read(false);
let enter = b.focus(postcode.getAttribute('data-buddy-ref'), false).button;
check('Enter knows of the button that submits what a click on it knows', enter && enter.label === 'Continue' && enter.title === 'Pay now'
  && enter.ids === 'pay' && enter.submits && enter.payForm && about(enter) === about(b.target(pay.getAttribute('data-buddy-ref'))), enter);
postcode = typed({name: 'postcode'});
b = page(el('form', {action: '/go'}, {}, postcode));
b.read(false);
enter = b.focus(postcode.getAttribute('data-buddy-ref'), false).button;
check('a form without a button is still sent by Enter', enter && enter.label === '' && enter.submits && !enter.payForm && enter.form === '/go', enter);
postcode = typed({name: 'postcode'});
const form = el('form', {action: '/go', id: 'order'}, {}, postcode);
const other = el('button', {form: 'news'}, {}, 'Subscribe');
pay = el('button', {form: 'order'}, {}, 'Place order');
pay.form = form;
b = page(other, form, pay);
b.read(false);
enter = b.focus(postcode.getAttribute('data-buddy-ref'), false).button;
check('a button outside the form that names it is the one Enter presses', enter && enter.label === 'Place order' && enter.submits, enter);
postcode = typed({name: 'postcode'});
b = page(postcode);
b.read(false);
check('a field outside a form has none', b.focus(postcode.getAttribute('data-buddy-ref'), false).button === null);

// what a button sends, for the card and for telling whether it is still the same after it
const refOf = (e) => e.getAttribute('data-buddy-ref');
const box = typed({name: 'message', w: 1});
box.tagName = 'TEXTAREA';
box.value = 'a '.repeat(400) + 'the end';
let send = el('button', {}, {}, 'Send'), title = typed({name: 'title'});
title.value = 'hi';
b = page(el('form', {action: '/post'}, {}, title, box, send));
b.read(false);
let at = b.target(refOf(send));
check('a button says which page it is on and all of the message it sends', at.page === 'https://example.com/a'
  && at.message === box.value && at.draft === '', at);
b.document.activeElement = title;
at = b.target(refOf(send));
check('  also when another field has the focus', at.message === box.value && at.draft === 'hi', at);
b.document.activeElement = box;
let now = b.typed(refOf(box));
check('Enter knows all the field holds and that it has the focus', now.text === box.value && now.focused && now.page === at.page
  && now.button.label === 'Send', now);
b.document.activeElement = title;
now = b.typed(refOf(box));
check('  and that the page moved the focus away', now.text === box.value && !now.focused, now);
const loose = typed({name: 'note'});
loose.tagName = 'TEXTAREA';
loose.value = 'typed before';
send = el('button', {}, {}, 'Post');
b = page(loose, send);
b.read(false);
check('a message outside a form is not known at first', b.target(refOf(send)).message === '');
b.focus(refOf(loose), true);
check('  but is once an agent typed there', b.target(refOf(send)).message === 'typed before', b.target(refOf(send)));
check('a click on an item that is gone is not armed', b.armClick(99) === false && b.armClick(refOf(send)) === true);

// another site's frame inside a button: the reading says so, and the button isn't tapped through it
const frame = el('iframe', {src: 'https://other.example/x'}, {});
const holder = el('div', {role: 'button', 'aria-label': 'Show results'}, {}, frame);
b = page(holder);
text = b.read(false);
check('a frame inside a button is named', /^\[1\] button "Show results"$/m.test(text) && /embedded frame from other\.example/.test(text), text);
b.document.elementFromPoint = () => frame;
at = b.target(1);
check('  and a tap that would land in it is held', /embedded frame from other\.example/.test(at.covered), at.covered);
b.document.elementFromPoint = () => holder;
check('  but not one that lands on the button', b.target(1).covered === null, b.target(1).covered);

// a button's name is what is seen of it
b = page(el('button', {title: 'P\u200bay'}, {}, '\u202eP\u00ada\u200dy\u202c now'), el('button', {}, {}, 'می\u200cخواهم 👨\u200d👩'));
text = b.read(false);
check('unseen characters are no part of a name', /button "Pay now"/.test(text) && b.target(1).title === 'Pay', text);
check('  joiners that shape it are', text.includes('می\u200cخواهم 👨\u200d👩'), text);

// what the phone keeps: Clear takes what Gradle downloads, never its folder (gradle.properties), and the browser's
// cache of web pages has a limit
const storage = fs.readFileSync(path.join(root, 'app/src/main/java/app/buddy/assistant/Storage.java'), 'utf8');
const caches = (/String\[\] CACHES = \{([^}]*)\}/.exec(storage) || ['', ''])[1].match(/"[^"]*"/g).map((s) => s.slice(1, -1));
check("Gradle's downloads are among the caches", caches.includes('root/.gradle/caches') && caches.includes('root/.gradle/wrapper/dists'), caches);
check("Gradle's own folder isn't", !caches.some((c) => /^root\/\.gradle(\/wrapper)?\/?$/.test(c)), caches);
const start = fs.readFileSync(path.join(root, 'linux/buddy-browser'), 'utf8');
check("the browser's cache has a limit", /^exec chromium [^#]*--disk-cache-size=104857600 /ms.test(start));

console.log('browser read: ' + n + ' checks, ' + failed + ' failed');
process.exit(failed ? 1 : 0);
