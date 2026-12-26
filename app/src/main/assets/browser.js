// Buddy's background browser: run in the page by Browser.java (Runtime.evaluate, in an isolated world the page's own
// scripts can't reach) for the agents' browser tools.
// It reads the whole page as text with numbered items ([12]), and finds an item again by its number. The numbers
// are kept on the elements (data-buddy-ref), so they stay valid until the page changes.
(function () {
  if (window.__buddy) return;
  var B = window.__buddy = {seq: 0};
  // a new world on a page Buddy already numbered: go on from its numbers, so none is given twice
  document.querySelectorAll('[data-buddy-ref]').forEach(function (el) {
    B.seq = Math.max(B.seq, +el.getAttribute('data-buddy-ref') || 0);
  });
  var SKIP = {SCRIPT: 1, STYLE: 1, NOSCRIPT: 1, TEMPLATE: 1, HEAD: 1, META: 1, LINK: 1, SVG: 1, CANVAS: 1};
  var BLOCK = /^(block|flex|grid|list-item|table|table-row|table-caption|flow-root)$/;
  var ROLES = /^(button|link|checkbox|radio|tab|menuitem|menuitemcheckbox|menuitemradio|switch|option|combobox|textbox|searchbox|slider|spinbutton)$/;

  function clean(s, n) {
    s = (s || '').replace(/\s+/g, ' ').trim();
    return n && s.length > n ? s.slice(0, n - 1) + '…' : s;
  }

  // A name as it is seen, as SeenText.label does it: without what has no width or turns the letters round
  function seen(s) {
    return s.replace(/[\u00ad\u034f\u061c\u180e\u200b\u200e\u200f\u202a-\u202e\u2060-\u2064\u2066-\u206f\ufeff]/g, '')
      .replace(/([\u0000-\u024f])[\u200c\u200d]+(?=[\u0000-\u024f]|$)/g, '$1');
  }

  function shown(el) {
    var s = getComputedStyle(el);
    if (s.display === 'none' || s.visibility === 'hidden' || s.visibility === 'collapse') return false;
    if (parseFloat(s.opacity) === 0 && !el.matches('input,select,textarea')) return false;
    return true;
  }

  function role(el) {
    var r = (el.getAttribute('role') || '').toLowerCase(), t = el.tagName;
    if (ROLES.test(r)) return r;
    if (t === 'A' && el.hasAttribute('href')) return 'link';
    if (t === 'BUTTON' || t === 'SUMMARY') return 'button';
    if (t === 'SELECT') return 'select';
    if (t === 'TEXTAREA') return 'textbox';
    if (t === 'INPUT') {
      var ty = (el.type || 'text').toLowerCase();
      if (ty === 'hidden') return null;
      if (ty === 'submit' || ty === 'button' || ty === 'reset' || ty === 'image') return 'button';
      if (ty === 'checkbox' || ty === 'radio') return ty;
      if (ty === 'range') return 'slider';
      if (ty === 'file') return 'file';
      return ty === 'search' ? 'searchbox' : 'textbox';
    }
    if (el.isContentEditable && !(el.parentElement && el.parentElement.isContentEditable)) return 'textbox';
    if (el.hasAttribute('onclick') || (el.tabIndex >= 0 && hand(el) && t !== 'BODY')) return 'button';
    if (iconButton(el)) return 'button';
    return null;
  }

  // The pointer of a thing that's clicked, or of one the page switched off for now ('' for any other)
  function hand(el) {
    var c = getComputedStyle(el).cursor;
    return c === 'pointer' || c === 'not-allowed' ? c : '';
  }

  // Switched off by the page: many sites draw their buttons themselves and say so only with the pointer
  function disabled(el) {
    return !!(el.disabled || el.getAttribute('aria-disabled') === 'true' || hand(el) === 'not-allowed');
  }

  // A small thing that's clicked but can't be focused (a banner's ✕, an icon with a click handler): it shows the
  // hand pointer (or the "not allowed" one while it's switched off), its parent doesn't (or it's just a part of a
  // bigger clickable thing), it has few words and nothing usable inside
  function iconButton(el) {
    var c = el === document.body || el === document.documentElement ? '' : hand(el);
    if (!c) return false;
    var p = el.parentElement || (el.parentNode && el.parentNode.host);
    if (p && getComputedStyle(p).cursor === c) return false;
    if (clean(el.innerText || el.textContent).length > 30) return false;
    if (el.querySelector('a[href],button,input,select,textarea,[onclick],[tabindex]:not([tabindex="-1"]),'
      + '[role=button],[role=link],[role=checkbox],[role=menuitem],[role=tab],[role=switch]')) return false;
    var r = el.getBoundingClientRect();
    return r.width >= 4 && r.height >= 4 && r.width <= 480 && r.height <= 160;
  }

  // What an icon with no words is, from its class, id or icon name ("icon-close", <use href="#trash">, CloseIcon)
  var HINTS = [['close', 'close|dismiss|cancel|x-?(?:btn|button|icon)'], ['delete', 'delete|trash|bin|remove'], ['send', 'send'],
    ['menu', 'menu|hamburger|burger'], ['search', 'search|magnif\\w*'], ['more options', 'more|kebab|ellipsis|overflow|dots'],
    ['back', 'back|prev|previous|arrow-left|chevron-left'], ['next', 'next|forward|arrow-right|chevron-right'],
    ['share', 'share'], ['settings', 'settings|gear|cog'], ['play', 'play'], ['pause', 'pause'],
    ['expand', 'expand|chevron-down|caret-down'], ['collapse', 'collapse|chevron-up|caret-up'], ['like', 'like|heart|thumbs?-?up'],
    ['copy', 'copy'], ['edit', 'edit|pencil'], ['add', 'add|plus']].map(function (h) {
    return [h[0], new RegExp('(?:^|[^a-z])(?:' + h[1] + ')(?:[^a-z]|$)')];
  });

  function hint(el) {
    var parts = [el].concat(Array.prototype.slice.call(el.querySelectorAll('svg,use,i,span,img'), 0, 6)), w = [];
    parts.forEach(function (e) {
      ['id', 'class', 'data-testid', 'data-icon', 'icon', 'icon-name', 'name', 'href', 'xlink:href', 'src'].forEach(function (a) {
        var v = e.getAttribute(a);
        if (v) w.push(v);
      });
    });
    var words = w.join(' ').replace(/([a-z])([A-Z])/g, '$1-$2').toLowerCase();
    for (var i = 0; i < HINTS.length; i++) if (HINTS[i][1].test(words)) return HINTS[i][0] + ' (icon)';
    return '';
  }

  function labelled(el) {
    var ids = el.getAttribute('aria-labelledby');
    if (!ids) return '';
    return ids.split(/\s+/).map(function (id) {
      var e = document.getElementById(id);
      return e ? e.innerText || e.textContent : '';
    }).join(' ');
  }

  // what the item says: its own words first, then what describes it
  function label(el) {
    var l = el.getAttribute('aria-label') || labelled(el);
    if (!l && el.labels && el.labels.length) l = el.labels[0].innerText;
    if (!l && el.tagName === 'INPUT' && /^(submit|button|reset)$/i.test(el.type)) l = el.value;
    if (!l && el.tagName !== 'INPUT' && el.tagName !== 'TEXTAREA' && el.tagName !== 'SELECT') l = el.innerText;
    if (!l) l = el.getAttribute('placeholder') || el.getAttribute('title') || el.getAttribute('alt');
    if (!l) {
      var img = el.querySelector && el.querySelector('img[alt],[aria-label],svg title');
      if (img) l = img.getAttribute('alt') || img.getAttribute('aria-label') || img.textContent;
    }
    if (!l && el.tagName === 'INPUT' && el.type === 'image') l = el.alt;
    if ((!l || /^[×✕✖⨯]$/.test(clean(l))) && !/^(INPUT|TEXTAREA|SELECT)$/.test(el.tagName)) l = hint(el) || (l ? 'close' : '');
    if (!l) l = el.getAttribute('name') || el.id || '';
    return clean(seen(l), 80);
  }

  function refOf(el) {
    var r = el.getAttribute('data-buddy-ref');
    if (!r) {
      r = String(++B.seq);
      el.setAttribute('data-buddy-ref', r);
    }
    return r;
  }

  // read() numbers items inside shadow roots too (web components, e.g. Reddit's forms): look there as well
  B.find = function (ref) {
    var sel = '[data-buddy-ref="' + String(ref).replace(/[^0-9]/g, '') + '"]';
    return (function deep(root) {
      var el = root.querySelector(sel);
      if (el) return el;
      var all = root.querySelectorAll('*');
      for (var i = 0; i < all.length; i++) {
        if (all[i].shadowRoot && (el = deep(all[i].shadowRoot))) return el;
      }
      return null;
    })(document);
  };

  // Where items are on screen (CSS pixels of the viewport), for the marks the user sees; the first scrolled into view
  B.boxes = function (refs, reveal) {
    return refs.map(function (r, i) {
      var el = B.find(r);
      if (!el) return null;
      if (reveal && i === 0) el.scrollIntoView({block: 'center', behavior: 'instant'});
      var b = el.getBoundingClientRect();
      return {x: b.left, y: b.top, w: b.width, h: b.height};
    });
  };

  // Fields Buddy never types into: passwords, one-time codes, payment details (the user does those)
  var SENSITIVE = /passw|passcode|kennwort|contrase|senha|пароль|mot de passe|one.?time|\botp\b|2fa|two.?factor|verification code|security code|confirmation code|sms code|login code|cvv|cvc|csc|card.?number|cardnum|cc.?num|credit.?card|expir|iban|routing number|sort code|kartennummer|numéro de carte|número de tarjeta|\bpin\b/i;
  B.sensitive = function (el) {
    if (el.tagName === 'INPUT' && (el.type || '').toLowerCase() === 'password') return 'password';
    var ac = (el.getAttribute('autocomplete') || '').toLowerCase();
    if (/current-password|new-password/.test(ac)) return 'password';
    if (/one-time-code/.test(ac)) return 'one-time code';
    if (/cc-|transaction/.test(ac)) return 'payment';
    var words = [el.name, el.id, el.getAttribute('aria-label'), el.getAttribute('placeholder'), el.labels && el.labels.length ? el.labels[0].innerText : '', labelled(el)].join(' ');
    var m = SENSITIVE.exec(words);
    if (!m) return null;
    return /passw|passcode|kennwort|contrase|senha|пароль|mot de passe|\bpin\b/i.test(m[0]) ? 'password'
      : /cvv|cvc|csc|card|cc.?num|expir|iban|routing|sort code|carte|tarjeta/i.test(m[0]) ? 'payment' : 'one-time code';
  };

  // What a field says of itself, for SecretField.kind, which knows more words and languages than SENSITIVE
  function says(el) {
    return {multiline: el.tagName === 'TEXTAREA' || el.isContentEditable === true, autocomplete: el.getAttribute('autocomplete') || '',
      ids: [el.id || '', el.getAttribute('name') || ''], labels: [el.getAttribute('aria-label') || '', el.getAttribute('placeholder') || '',
        el.getAttribute('title') || '', el.labels && el.labels.length ? el.labels[0].innerText : '', labelled(el)]};
  }

  function describe(el, r) {
    var ref = refOf(el), out = '[' + ref + '] ' + r, l = label(el);
    if (l) out += ' "' + l.replace(/"/g, "'") + '"';
    var t = el.tagName;
    if (r === 'textbox' || r === 'searchbox') {
      var kind = B.sensitive(el);
      if (kind) out += ' (' + kind + ' field: the user fills it in)';
      else {
        var v = el.isContentEditable ? el.innerText : el.value;
        if (v) out += ' value="' + clean(v, 60).replace(/"/g, "'") + '"';
      }
      if (t === 'INPUT' && el.type && !/^(text|search)$/i.test(el.type)) out += ' type=' + el.type;
    } else if (r === 'select') {
      var o = el.options[el.selectedIndex];
      if (o) out += ' selected="' + clean(o.text, 40) + '"';
      var opts = [];
      for (var i = 0; i < el.options.length && i < 25; i++) opts.push(clean(el.options[i].text, 30));
      out += ' options: ' + opts.join(' | ') + (el.options.length > 25 ? ' …' : '');
    } else if (r === 'checkbox' || r === 'radio' || r === 'switch') {
      var on = el.checked !== undefined ? el.checked : el.getAttribute('aria-checked') === 'true';
      out += on ? ' (checked)' : ' (unchecked)';
    } else if (r === 'link') {
      var h = el.getAttribute('href') || '';
      if (h && !/^(#|javascript:)/i.test(h)) out += ' -> ' + clean(h, 100);
    }
    if (disabled(el)) {
      out += ' (disabled)';
      B.off = true;
    }
    return out;
  }

  function frameHost(n) {
    var src = n.getAttribute('src') || '';
    try { return src ? new URL(src, location.href).host : ''; } catch (e) { return ''; }
  }

  // The whole page as lines of text, items as [ref] role "label"
  // images: each picture's address too (its src), for an agent that has to use the photos themselves
  B.read = function (images) {
    var lines = [], cur = '';
    B.off = false; // (whether this reading has a disabled item, for signals)
    function imgSrc(img) { // (not "src": walk's own var src, for frames, would hide it)
      var s = img.currentSrc || img.getAttribute('src') || img.getAttribute('data-src') || '';
      if (!s || /^data:/i.test(s)) return '';
      try { s = new URL(s, location.href).href; } catch (e) { return ''; }
      return s.length > 2000 ? '' : s; // (whole: a cut address doesn't load; too long to be of use, none)
    }
    function flush() {
      var s = clean(cur);
      if (s) lines.push(s);
      cur = '';
    }
    function walk(n, depth) {
      if (depth > 60) return;
      if (n.nodeType === 3) {
        cur += n.nodeValue;
        return;
      }
      if (n.nodeType !== 1) return;
      if (SKIP[n.tagName.toUpperCase()]) {
        // a bare icon that's clicked (an <svg> with a handler) is an item; other drawings say nothing
        if (n.tagName.toUpperCase() === 'SVG' && shown(n) && role(n)) cur += ' ' + describe(n, role(n)) + ' ';
        return;
      }
      if (!shown(n)) return;
      var t = n.tagName;
      if (t === 'IFRAME') {
        var host = frameHost(n);
        if (host && host !== location.host) {
          flush();
          lines.push('(embedded frame from ' + host + ': Buddy can\'t read or use it; the user can, in the live view)');
        }
        return;
      }
      var r = role(n);
      if (r) {
        cur += ' ' + describe(n, r) + ' ';
        // a link or button that wraps a whole card: its label says enough (one with links, buttons or a frame inside is walked on)
        if (r !== 'button' && r !== 'link' || !n.querySelector('a[href],button,input,select,textarea,iframe')) {
          if (images) { // a card's photos are inside its link, which isn't walked below (walked, its images list themselves)
            var imgs = n.tagName === 'IMG' ? [n] : n.querySelectorAll('img'); // (a picture that is itself the button)
            for (var k = 0; k < imgs.length && k < 3; k++) { var u = imgSrc(imgs[k]); if (u) cur += ' (image src: ' + u + ') '; }
          }
          return;
        }
      }
      var disp = getComputedStyle(n).display;
      var block = BLOCK.test(disp) || t === 'BR' || /^H[1-6]$/.test(t);
      if (block) flush();
      if (/^H[1-6]$/.test(t) && !r) cur += '#'.repeat(+t[1]) + ' ';
      else if (t === 'LI' && !r) cur += '- ';
      if (t === 'IMG' && !r) {
        var alt = clean(n.getAttribute('alt'), 80), u2 = images ? imgSrc(n) : '';
        if (alt || u2) cur += ' (image' + (alt ? ': ' + alt : '') + (u2 ? ' src: ' + u2 : '') + ') ';
      }
      if (n.shadowRoot) for (var s = n.shadowRoot.firstChild; s; s = s.nextSibling) walk(s, depth + 1);
      for (var c = n.firstChild; c; c = c.nextSibling) walk(c, depth + 1);
      if (block || disp === 'table-cell') {
        if (disp === 'table-cell') cur += ' | ';
        else flush();
      }
    }
    walk(document.body || document.documentElement, 0);
    flush();
    // the same line again and again (menus repeated for mobile and desktop) once is enough
    var out = [], prev = null;
    for (var i = 0; i < lines.length; i++) {
      if (/^[-|#\s]*$/.test(lines[i])) continue; // an empty list item or table cell
      if (lines[i] !== prev) out.push(prev = lines[i]);
    }
    return out.join('\n');
  };

  // What the page asks for: a sign-in, a bot check, or that it still waits for Cloudflare's check
  B.signals = function () {
    var pw = false, f = document.querySelectorAll('input[type=password]');
    for (var i = 0; i < f.length; i++) if (shown(f[i]) && f[i].getBoundingClientRect().width > 0) pw = true;
    // only a challenge the user can see: many sign-in pages load an invisible reCAPTCHA that never asks anything
    function visible(x) {
      var r = x.getBoundingClientRect();
      return shown(x) && r.width >= 60 && r.height >= 40;
    }
    var frames = Array.prototype.filter.call(document.querySelectorAll('iframe'), function (x) {
      return visible(x) && !/size=invisible/i.test(x.src || '');
    }).map(function (x) { return x.src || ''; }).join(' ');
    var widget = Array.prototype.some.call(document.querySelectorAll('#challenge-form,#cf-challenge-running,.g-recaptcha,.h-captcha,#px-captcha'), visible);
    var text = clean(document.body ? document.body.innerText : '', 3000);
    var bot = /recaptcha|hcaptcha|challenges\.cloudflare|turnstile|arkoselabs|funcaptcha|captcha-delivery|px-captcha|geo\.captcha/i.test(frames)
      || /^just a moment/i.test(document.title) || widget
      || /verify (that )?you are (a )?human|are you a robot|unusual traffic|pardon our interruption|press (&|and) hold|checking your browser|confirm you are not a robot|bot detection/i.test(text);
    var blocked = /^(access denied|forbidden|403)/i.test(document.title) || /you don't have permission to access|request blocked|access to this page has been denied/i.test(text.slice(0, 600));
    // Cloudflare's own check of the browser (Turnstile), not passed yet: it leaves its answer in this field. Many pages
    // have one and work all the same, so it counts only when the page also has something switched off
    var check = !!B.off && Array.prototype.some.call(document.querySelectorAll('input[name="cf-turnstile-response"]'), function (x) { return !x.value; });
    return {login: pw, bot: bot, blocked: blocked, check: check};
  };

  // An item for a tap: where it is now (scrolled into view) and what it does
  // is a inside b, counting a web component's inner elements as inside it
  function within(a, b) {
    for (var n = a; n; n = n.parentNode || n.host) if (n === b) return true;
    return false;
  }

  function submitter(el, form) {
    return el.tagName === 'BUTTON' ? (el.type || 'submit').toLowerCase() === 'submit' && !!form
      : el.tagName === 'INPUT' && /^(submit|image)$/i.test(el.type);
  }

  // What pressing a button does, for WebRisk: what it says and the form it sends. No el: Enter in a form without a button
  function pressing(el, form) {
    var pay = false;
    if (form) {
      var fs = form.querySelectorAll('input,select');
      for (var i = 0; i < fs.length; i++) if (B.sensitive(fs[i]) === 'payment') pay = true;
    }
    return {
      label: el ? label(el) : '',
      ids: el ? clean([el.id, el.getAttribute('name'), el.getAttribute('data-testid'), el.className && el.className.baseVal === undefined ? el.className : ''].join(' '), 200) : '',
      title: el ? clean(seen(el.getAttribute('title') || el.getAttribute('aria-label') || el.value || ''), 60) : '',
      submits: el ? submitter(el, form) : true, payForm: pay,
      form: form ? clean((form.getAttribute('action') || '') + ' ' + (form.id || '') + ' ' + (form.getAttribute('name') || ''), 200) : ''
    };
  }

  // The button that Enter in one of a form's fields presses, or null
  function enters(form) {
    var btn = null;
    // its buttons, then those elsewhere on the page that name it (form="…")
    var bs = Array.prototype.slice.call(form.querySelectorAll('button,input[type=submit],input[type=image],[role=button]'))
      .concat(Array.prototype.filter.call(document.querySelectorAll('button[form],input[form]'), function (b) { return b.form === form; }));
    // the first that submits; a form without any may have one the page draws itself
    for (var i = 0; i < bs.length; i++) {
      if (submitter(bs[i], form) && (bs[i].form || form) === form) return bs[i];
      if (!btn && bs[i].tagName !== 'BUTTON') btn = bs[i];
    }
    return btn;
  }

  // which page this is, for telling whether it is still the one an approval was asked on
  function place() {
    return location.origin + location.pathname;
  }

  // the element that has the focus, inside web components too
  function focused() {
    var a = document.activeElement;
    while (a && a.shadowRoot && a.shadowRoot.activeElement) a = a.shadowRoot.activeElement;
    return a;
  }

  // all that is written in a text field; '' for anything else
  function written(a) {
    if (!a || a === document.body) return '';
    return clean(a.isContentEditable ? a.innerText : /^(INPUT|TEXTAREA)$/.test(a.tagName) && !/^(submit|button|reset|image|file|checkbox|radio)$/i.test(a.type)
      && !B.sensitive(a) ? a.value : '', 1e6);
  }

  // the text of the message box a button sends: the one with the focus, the last one typed in, or the only one in its form
  function message(form) {
    var a = focused();
    if (a && (a.isContentEditable || a.tagName === 'TEXTAREA') && written(a)) return written(a);
    var last = B.last;
    if (last && last.isConnected !== false && shown(last) && written(last) && (!form || !last.closest('form') || within(last, form))) return written(last);
    var all = form ? Array.prototype.filter.call(form.querySelectorAll('textarea,[contenteditable]'), function (e) {
      return (e.tagName === 'TEXTAREA' || e.isContentEditable) && shown(e) && written(e);
    }) : [];
    return all.length === 1 ? written(all[0]) : '';
  }

  B.target = function (ref) {
    var el = B.find(ref);
    if (!el) return {missing: true};
    el.scrollIntoView({block: 'center', inline: 'center', behavior: 'instant'});
    var rs = el.getClientRects(), r = rs.length ? rs[0] : el.getBoundingClientRect();
    var x = r.left + Math.min(r.width / 2, 40 + r.width / 4), y = r.top + r.height / 2;
    if (r.width < 80) x = r.left + r.width / 2;
    // the topmost element there, inside web components too (elementFromPoint stops at their outer element)
    var hit = document.elementFromPoint(x, y), covered = null;
    while (hit && hit.shadowRoot) {
      var inner = hit.shadowRoot.elementFromPoint(x, y);
      if (!inner || inner === hit) break;
      hit = inner;
    }
    if (hit && hit !== el && /^(IFRAME|FRAME|OBJECT|EMBED)$/i.test(hit.tagName)) {
      // also one inside the item: the tap would be the frame's, which the item's name says nothing about
      covered = 'an embedded frame' + (frameHost(hit) ? ' from ' + frameHost(hit) : '') + ", which Buddy can't use (the user can, in the live view)";
    } else if (hit && hit !== el && !within(hit, el) && !within(el, hit)) {
      var h = hit;
      while (h && !role(h)) h = h.parentElement;
      covered = h ? describe(h, role(h)) : clean(hit.innerText || hit.tagName, 60);
    }
    var form = el.form || el.closest('form'), p = pressing(el, form), a = focused();
    return {
      page: place(), x: x, y: y, w: r.width, h: r.height, covered: covered, label: p.label, role: role(el) || el.tagName.toLowerCase(),
      ids: p.ids, title: p.title, submits: p.submits, payForm: p.payForm, form: p.form,
      href: el.getAttribute('href') || '',
      off: disabled(el), disabled: disabled(el) || el.getAttribute('aria-busy') === 'true',
      // what's typed in the field that has the focus (a comment about to be posted), for the approval card
      draft: a === el ? '' : written(a), message: message(form)
    };
  };

  // Did the next click reach the item? A page that re-draws under the pointer between the press and the release (a
  // text box losing its focus re-renders the form) loses the click: no click event reaches the item.
  B.armClick = function (ref) {
    var el = B.find(ref);
    if (B.clickWatch) window.removeEventListener('click', B.clickWatch, true);
    B.clickHit = false;
    B.clickWatch = function (e) {
      if (el && e.composedPath().indexOf(el) >= 0) B.clickHit = true;
    };
    window.addEventListener('click', B.clickWatch, true);
    return !!el;
  };

  // An item the page drew again (a new element, without its number): the one shown with the same role and label
  // gets the number back. False when there's none, or more than one.
  B.adopt = function (ref, r, l) {
    if (B.find(ref)) return true;
    var found = [];
    (function deep(root) {
      var all = root.querySelectorAll('*');
      for (var i = 0; i < all.length && found.length < 2; i++) {
        var e = all[i];
        if (!e.hasAttribute('data-buddy-ref') && role(e) === r && label(e) === l && shown(e) && e.getClientRects().length) found.push(e);
        if (e.shadowRoot) deep(e.shadowRoot);
      }
    })(document);
    if (found.length !== 1) return false;
    found[0].setAttribute('data-buddy-ref', String(ref));
    return true;
  };

  // true or false once armed on this page; null when it's a new page (the click went somewhere)
  B.clickReached = function () {
    if (!B.clickWatch) return null;
    window.removeEventListener('click', B.clickWatch, true);
    B.clickWatch = null;
    return B.clickHit;
  };

  // The field Enter is about to be pressed in: all its text, whether it still has the focus, and what Enter presses
  B.typed = function (ref) {
    var a = focused(), el = B.find(ref) || a;
    if (!el || el === document.body) return {missing: true, page: place()};
    var form = el.form || el.closest('form');
    return {page: place(), label: label(el), text: written(el), focused: !!a && (a === el || within(a, el)), button: form ? pressing(enters(form), form) : null};
  };

  // Ready an item for typing: focused, its text selected (to be replaced) or the cursor at its end
  B.focus = function (ref, append) {
    var el = B.find(ref);
    if (!el) return {missing: true};
    var r = role(el);
    if (r === 'select') return {select: true, says: says(el), label: label(el)};
    // a text box can carry another role (Google's search box is a textarea with role=combobox)
    var editable = el.tagName === 'TEXTAREA' || el.isContentEditable
      || (el.tagName === 'INPUT' && !/^(checkbox|radio|submit|button|file|range|image|reset|hidden)$/i.test(el.type));
    if (r !== 'textbox' && r !== 'searchbox' && !editable) {
      return {notField: true, label: label(el), role: r || el.tagName.toLowerCase()};
    }
    var kind = B.sensitive(el);
    if (kind) return {sensitive: kind, label: label(el)};
    el.scrollIntoView({block: 'center', behavior: 'instant'});
    el.focus();
    B.last = el.isContentEditable || el.tagName === 'TEXTAREA' ? el : B.last;
    if (el.isContentEditable) {
      var range = document.createRange();
      range.selectNodeContents(el);
      if (append) range.collapse(false);
      var sel = getSelection();
      sel.removeAllRanges();
      sel.addRange(range);
    } else if (append) {
      try { el.setSelectionRange(el.value.length, el.value.length); } catch (e) {}
    } else {
      try { el.select(); } catch (e) {}
    }
    var form = el.form || el.closest('form');
    var search = r === 'searchbox' || el.getAttribute('role') === 'searchbox' || /search|query|^q$|suche|recherche|buscar/i.test((el.name || '') + ' ' + (el.id || '') + ' ' + (el.getAttribute('aria-label') || '') + ' ' + (el.getAttribute('placeholder') || ''))
      || !!(form && /search/i.test(form.getAttribute('role') || form.getAttribute('action') || ''));
    return {ok: true, says: says(el), label: label(el), multiline: el.tagName === 'TEXTAREA' || el.isContentEditable, search: search,
      button: form ? pressing(enters(form), form) : null};
  };

  // Pick an option of a select by its text or value
  B.choose = function (ref, want) {
    var el = B.find(ref);
    if (!el || el.tagName !== 'SELECT') return {missing: true};
    var w = clean(want).toLowerCase(), pick = -1;
    for (var i = 0; i < el.options.length; i++) {
      var t = clean(el.options[i].text).toLowerCase();
      if (t === w || el.options[i].value.toLowerCase() === w) { pick = i; break; }
      if (pick < 0 && t.indexOf(w) >= 0) pick = i;
    }
    if (pick < 0) return {none: true};
    el.selectedIndex = pick;
    el.dispatchEvent(new Event('input', {bubbles: true}));
    el.dispatchEvent(new Event('change', {bubbles: true}));
    return {chosen: clean(el.options[pick].text, 60)};
  };
})();
