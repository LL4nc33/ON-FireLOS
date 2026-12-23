// ON-FireLOS: the page side of the assistant's browser control
// (control/Commands.java, protocol in BrowserControl.java).
//
// Evaluated on demand in the main frame, never injected ahead of the page,
// as one call: (this function)(args, Readability or null). It numbers the
// interactive elements, reads the page's text and acts on numbered elements.
//
// Numbered elements carry data-onf="<token>:<n>". A fresh read makes a new
// token and keeps it on the window (__onfGen); the browser remembers it per
// tab. A number from an older read, or from a document since replaced, does
// not match and is refused with "page changed, read again".
//
// The page's own scripts ran first and may have replaced any builtin. What
// is used here is taken from the prototypes, not from the objects, and
// called through an uncurried Function.prototype.call: a site that overrides
// el.click, el.value or Array.prototype.forEach neither sees nor steers us.
// Elements of same-origin frames come from other realms, so kinds are told by
// tag name, never by instanceof. Password values are never read.
(function (a, Readability) {
  'use strict';
  var W = window, D = document;
  var FP = Function.prototype;
  var uncurry = FP.bind.bind(FP.call);
  var getOwn = Object.getOwnPropertyDescriptor, getProto = Object.getPrototypeOf;
  var defProp = Object.defineProperty;
  var mRound = Math.round, mMin = Math.min, mMax = Math.max, mRandom = Math.random;
  var STALE = 'page changed, read again';

  function desc(proto, name) {
    for (var p = proto; p; p = getProto(p)) {
      var d = getOwn(p, name);
      if (d) return d;
    }
    return null;
  }
  function method(proto, name) {
    var d = desc(proto, name);
    return d && typeof d.value === 'function' ? uncurry(d.value) : null;
  }
  function getter(proto, name) {
    var d = desc(proto, name);
    return d && d.get ? uncurry(d.get) : null;
  }
  function setter(proto, name) {
    var d = desc(proto, name);
    return d && d.set ? uncurry(d.set) : null;
  }

  var EP = Element.prototype, HP = HTMLElement.prototype, NP = Node.prototype;
  var DP = Document.prototype, IP = HTMLInputElement.prototype;
  var TP = HTMLTextAreaElement.prototype, SP = HTMLSelectElement.prototype;
  var MP = HTMLMediaElement.prototype;
  var qsa = method(EP, 'querySelectorAll'), dqsa = method(DP, 'querySelectorAll');
  var getAttr = method(EP, 'getAttribute'), setAttr = method(EP, 'setAttribute');
  var remAttr = method(EP, 'removeAttribute'), hasAttr = method(EP, 'hasAttribute');
  var closest = method(EP, 'closest'), matches = method(EP, 'matches');
  var rectOf = method(EP, 'getBoundingClientRect'), rectsOf = method(EP, 'getClientRects');
  var intoView = method(EP, 'scrollIntoView');
  var localNameOf = getter(EP, 'localName');
  var innerTextOf = getter(HP, 'innerText'), editableOf = getter(HP, 'isContentEditable');
  var textOf = getter(NP, 'textContent'), setText = setter(NP, 'textContent');
  var kidsOf = getter(NP, 'childNodes'), nodeTypeOf = getter(NP, 'nodeType');
  var parentOf = getter(NP, 'parentElement'), docOf = getter(NP, 'ownerDocument');
  var connectedOf = getter(NP, 'isConnected'), contains = method(NP, 'contains');
  var comparePos = method(NP, 'compareDocumentPosition');
  var cloneNode = method(NP, 'cloneNode');
  var dispatch = method(EventTarget.prototype, 'dispatchEvent');
  var clickEl = method(HP, 'click'), focusEl = method(HP, 'focus');
  var fromPoint = method(DP, 'elementFromPoint'), byId = method(DP, 'getElementById');
  var activeOf = getter(DP, 'activeElement'), bodyOf = getter(DP, 'body');
  var viewOf = getter(DP, 'defaultView'), scrollingOf = getter(DP, 'scrollingElement');
  var createWalker = method(DP, 'createTreeWalker'), nextNode = method(TreeWalker.prototype, 'nextNode');
  var computed = uncurry(W.getComputedStyle);
  var inputType = getter(IP, 'type'), inputValue = getter(IP, 'value');
  var setInputValue = setter(IP, 'value'), checkedOf = getter(IP, 'checked');
  var areaValue = getter(TP, 'value'), setAreaValue = setter(TP, 'value');
  var selIndex = getter(SP, 'selectedIndex'), setSelIndex = setter(SP, 'selectedIndex');
  var optionsOf = getter(SP, 'options'), optionText = getter(HTMLOptionElement.prototype, 'text');
  var optionValue = getter(HTMLOptionElement.prototype, 'value');
  var playMedia = method(MP, 'play'), pauseMedia = method(MP, 'pause');
  var pausedOf = getter(MP, 'paused'), endedOf = getter(MP, 'ended');
  var timeOf = getter(MP, 'currentTime'), setTime = setter(MP, 'currentTime');
  var durationOf = getter(MP, 'duration');
  var thenOf = method(Promise.prototype, 'then');
  var requestSubmit = method(HTMLFormElement.prototype, 'requestSubmit');
  var submitForm = method(HTMLFormElement.prototype, 'submit');
  var SPr = String.prototype;
  var sLower = uncurry(SPr.toLowerCase), sIndexOf = uncurry(SPr.indexOf);
  var sSlice = uncurry(SPr.slice), sReplace = uncurry(SPr.replace), sSplit = uncurry(SPr.split);

  // Strings

  function clean(s) {
    s = s == null ? '' : '' + s;
    return sReplace(sReplace(s, /\s+/g, ' '), /^ | $/g, '');
  }
  function cut(s, n) {
    return s.length > n ? sSlice(s, 0, n - 1) + '…' : s;
  }
  function setWin(name, value) {
    defProp(W, name, { value: value, writable: true, configurable: true, enumerable: false });
  }

  // Documents: the main one and every same-origin frame inside it

  function frameDoc(frame) {
    try {
      var d = frame.contentDocument;
      return d && d.documentElement ? d : null;
    } catch (e) {
      return null; // Cross-origin.
    }
  }
  function frameInset(frame) {
    var r = rectOf(frame), cs = computed(W, frame);
    return {
      x: r.left + frame.clientLeft + (parseFloat(cs.paddingLeft) || 0),
      y: r.top + frame.clientTop + (parseFloat(cs.paddingTop) || 0)
    };
  }
  function eachDoc(doc, fn) {
    fn(doc);
    var frames = dqsa(doc, 'iframe,frame');
    for (var i = 0; i < frames.length; i++) {
      var fd = frameDoc(frames[i]);
      if (fd) eachDoc(fd, fn);
    }
  }
  // The element's rectangle in the main frame's viewport (CSS pixels).
  function topRect(el) {
    var r = rectOf(el), x = r.left, y = r.top;
    var win = viewOf(docOf(el));
    while (win && win !== W) {
      var fe = null;
      try { fe = win.frameElement; } catch (e) { fe = null; }
      if (!fe) break;
      var inset = frameInset(fe);
      x += inset.x;
      y += inset.y;
      win = viewOf(docOf(fe));
    }
    return { left: x, top: y, width: r.width, height: r.height };
  }
  // The element under a point of the main viewport, looking into frames.
  function hitAt(x, y) {
    var el = fromPoint(D, x, y);
    while (el) {
      var ln = localNameOf(el);
      if (ln !== 'iframe' && ln !== 'frame') break;
      var fd = frameDoc(el);
      if (!fd) break;
      var inset = frameInset(el);
      x -= inset.x;
      y -= inset.y;
      var inner = fromPoint(fd, x, y);
      if (!inner) break;
      el = inner;
    }
    return el;
  }

  // Elements

  var INTERACTIVE = 'a[href],area[href],button,input:not([type=hidden]),textarea,select,'
      + 'summary,[contenteditable]:not([contenteditable=false]),[onclick],'
      + '[role=button],[role=link],[role=tab],[role=menuitem],[role=checkbox],[role=switch],'
      + '[role=option],[role=combobox],[role=radio],[role=textbox],[role=searchbox]';

  // Every interactive element in document order, frames at their place.
  function eachInteractive(doc, fn) {
    var list = dqsa(doc, INTERACTIVE + ',iframe,frame');
    for (var i = 0; i < list.length; i++) {
      var el = list[i], ln = localNameOf(el);
      if (ln === 'iframe' || ln === 'frame') {
        var fd = frameDoc(el);
        if (fd) eachInteractive(fd, fn);
      } else {
        fn(el);
      }
    }
  }
  function typeOfInput(el) {
    return localNameOf(el) === 'input' ? inputType(el) : '';
  }
  function autocomplete(el) {
    return sLower(getAttr(el, 'autocomplete') || '');
  }
  function isPassword(el) {
    return localNameOf(el) === 'input'
        && (inputType(el) === 'password' || sIndexOf(autocomplete(el), 'password') >= 0);
  }
  // Values that stay in the browser besides passwords: card numbers and one-time codes.
  function isSecret(el) {
    if (isPassword(el)) return true;
    var ac = autocomplete(el);
    return sIndexOf(ac, 'cc-number') >= 0 || sIndexOf(ac, 'cc-csc') >= 0
        || sIndexOf(ac, 'one-time-code') >= 0;
  }
  function kindOf(el) {
    var ln = localNameOf(el), role = sLower(getAttr(el, 'role') || '');
    if (ln === 'input') {
      if (isPassword(el)) return 'password';
      var t = inputType(el);
      if (t === 'checkbox' || t === 'radio') return t;
      if (t === 'button' || t === 'submit' || t === 'reset' || t === 'image') return 'button';
      if (t === 'file') return 'other';
      return 'field';
    }
    if (ln === 'textarea') return 'textarea';
    if (ln === 'select') return 'select';
    if (role === 'checkbox' || role === 'switch') return 'checkbox';
    if (role === 'radio') return 'radio';
    if (role === 'textbox' || role === 'searchbox') {
      return getAttr(el, 'aria-multiline') === 'true' ? 'textarea' : 'field';
    }
    if (role === 'button' || role === 'tab' || role === 'menuitem') return 'button';
    if (role === 'link') return 'link';
    if (ln === 'button' || ln === 'summary') return 'button';
    if ((ln === 'a' || ln === 'area') && hasAttr(el, 'href')) return 'link';
    if (editableOf(el)) return 'textarea';
    return 'other';
  }
  // The element's own box; for a checkbox or radio hidden behind a styled
  // label, the label's - that is what a user would tap.
  function box(el) {
    var r = rectOf(el);
    if (r.width >= 1 && r.height >= 1) return el;
    var t = typeOfInput(el);
    if (t === 'checkbox' || t === 'radio') {
      var ls = el.labels;
      for (var i = 0; ls && i < ls.length; i++) {
        var lr = rectOf(ls[i]);
        if (lr.width >= 1 && lr.height >= 1) return ls[i];
      }
    }
    return null;
  }
  function shown(el) {
    if (closest(el, '[aria-hidden="true"]')) return false;
    var b = box(el);
    if (!b) return false;
    var v = computed(W, b).visibility;
    return v !== 'hidden' && v !== 'collapse';
  }
  function inViewport(el) {
    var b = box(el);
    if (!b) return false;
    var r = topRect(b);
    return r.top < W.innerHeight && r.top + r.height > 0
        && r.left < W.innerWidth && r.left + r.width > 0;
  }
  function textIn(el) {
    var t = innerTextOf(el);
    return t != null ? t : textOf(el);
  }
  function nameOf(el, kind) {
    var ln = localNameOf(el);
    var s = clean(getAttr(el, 'aria-label'));
    if (!s) {
      var ids = getAttr(el, 'aria-labelledby');
      if (ids) {
        var parts = sSplit(clean(ids), ' '), doc = docOf(el);
        for (var i = 0; i < parts.length; i++) {
          var t = parts[i] ? byId(doc, parts[i]) : null;
          if (t) s += ' ' + textIn(t);
        }
        s = clean(s);
      }
    }
    // A name given only to assistive tools can differ from what the button shows
    // ("Download the app" on a button that says "Installieren"): the shown text goes
    // with it, so the model and the safety check see what the user sees.
    if (s && kind !== 'field' && kind !== 'textarea' && kind !== 'password'
        && kind !== 'select' && ln !== 'input') {
      var shown = clean(textIn(el));
      if (shown && sIndexOf(sLower(s), sLower(shown)) < 0) {
        // Long shown text: its start and its end, where a banner's button word sits
        // ("Die meisten … Installieren"), within the label's 80 characters.
        var room = 76 - s.length;
        if (shown.length > room) {
          var half = ((room - 3) / 2) | 0;
          shown = half > 6 ? sSlice(shown, 0, half) + ' … ' + sSlice(shown, shown.length - half)
              : sSlice(shown, shown.length - (room > 8 ? room : 8));
        }
        s = s + ' (' + shown + ')';
      }
    }
    if (!s && el.labels && el.labels.length) s = clean(textIn(el.labels[0]));
    // The text of a field, a text area or a list is its content, not its name.
    if (!s && kind !== 'field' && kind !== 'textarea' && kind !== 'password'
        && kind !== 'select' && ln !== 'input') {
      s = clean(textIn(el));
    }
    if (!s && ln === 'input' && kind === 'button') s = clean(inputValue(el));
    if (!s) s = clean(getAttr(el, 'placeholder') || getAttr(el, 'aria-placeholder'));
    if (!s) s = clean(getAttr(el, 'title'));
    if (!s) s = clean(getAttr(el, 'alt'));
    if (!s) s = clean(getAttr(el, 'name'));
    if (!s) {
      // An icon button: the name of the picture inside.
      var inner = qsa(el, '[aria-label],img[alt],[title],svg title')[0];
      if (inner) {
        s = clean(getAttr(inner, 'aria-label') || getAttr(inner, 'alt')
            || getAttr(inner, 'title') || textOf(inner));
      }
    }
    return cut(s, 80);
  }
  function valueOf(el, kind) {
    var ln = localNameOf(el);
    if (kind === 'field' || kind === 'textarea') {
      if (isSecret(el)) return undefined;
      var v = ln === 'input' ? inputValue(el) : ln === 'textarea' ? areaValue(el) : textIn(el);
      return cut(clean(v), 200);
    }
    if (kind === 'select' && ln === 'select') {
      var i = selIndex(el), opts = optionsOf(el);
      return i >= 0 && i < opts.length ? cut(clean(optionText(opts[i])), 80) : '';
    }
    return undefined;
  }
  function isChecked(el) {
    if (localNameOf(el) === 'input') return !!checkedOf(el);
    return getAttr(el, 'aria-checked') === 'true';
  }
  function isDisabled(el) {
    try {
      if (matches(el, ':disabled')) return true;
    } catch (e) {
      // Not a form control.
    }
    return !!closest(el, '[aria-disabled="true"]');
  }
  function hrefOf(el) {
    var ln = localNameOf(el);
    if ((ln !== 'a' && ln !== 'area') || !hasAttr(el, 'href')) return '';
    var p = el.protocol || '';
    if (p === 'javascript:') return 'javascript:';
    var h = el.host ? p + '//' + el.host + (el.pathname || '') : p + (el.pathname || '');
    return cut(h, 80);
  }
  function optionsList(el) {
    var opts = optionsOf(el), out = [];
    for (var i = 0; i < opts.length && i < 20; i++) out[out.length] = cut(clean(optionText(opts[i])), 80);
    return out;
  }
  function describe(el, n) {
    var kind = kindOf(el);
    var o = { n: n, kind: kind, label: nameOf(el, kind) };
    var v = valueOf(el, kind);
    if (v !== undefined) o.value = v;
    if (kind === 'checkbox' || kind === 'radio') o.checked = isChecked(el);
    if (localNameOf(el) === 'select') o.options = optionsList(el);
    var h = hrefOf(el);
    if (h) o.href = h;
    o.visible = inViewport(el);
    if (isDisabled(el)) o.disabled = true;
    return o;
  }

  // Marks

  function freshToken() {
    var seq = (W.__onfSeq | 0) + 1;
    setWin('__onfSeq', seq);
    var token = 'g' + seq + '.' + sSlice('' + mRound(mRandom() * 1e9), 0, 9);
    setWin('__onfGen', token);
    return token;
  }
  function byNumber(n) {
    var tok = a.token;
    if (!tok || W.__onfGen !== tok || !(n >= 1)) return null;
    var sel = '[data-onf="' + tok + ':' + (n | 0) + '"]', found = null;
    eachDoc(D, function (doc) {
      if (!found) {
        var l = dqsa(doc, sel);
        if (l.length && connectedOf(l[0])) found = l[0];
      }
    });
    return found;
  }

  // Text

  var SKIP = { script: 1, style: 1, noscript: 1, template: 1, svg: 1, canvas: 1, iframe: 1,
    frame: 1, object: 1, embed: 1, head: 1, select: 1, option: 1, textarea: 1, input: 1,
    datalist: 1, math: 1 };
  var BLOCK = { address: 1, article: 1, aside: 1, blockquote: 1, dd: 1, details: 1, dialog: 1,
    div: 1, dl: 1, dt: 1, fieldset: 1, figcaption: 1, figure: 1, footer: 1, form: 1,
    header: 1, hr: 1, li: 1, main: 1, nav: 1, ol: 1, p: 1, pre: 1, section: 1, summary: 1,
    table: 1, tbody: 1, thead: 1, tfoot: 1, tr: 1, ul: 1, caption: 1, legend: 1 };
  var HEADING = { h1: '#', h2: '##', h3: '###', h4: '####', h5: '#####', h6: '######' };

  // The text under root, a line per block, headings marked with #. live:
  // root is in the shown page, and what is not shown is left out.
  function pageText(root, live, max) {
    var out = '', line = '', full = false;
    function flush() {
      var l = clean(line);
      line = '';
      if (l && l !== '-') out += (out ? '\n' : '') + l;
      if (out.length > max) full = true;
    }
    // seen: text directly in node is visible (visibility can come back further down).
    function walk(node, seen) {
      var kids = kidsOf(node);
      for (var i = 0; i < kids.length && !full; i++) {
        var k = kids[i], t = nodeTypeOf(k);
        if (t === 3) {
          if (seen) line += textOf(k);
          continue;
        }
        if (t !== 1) continue;
        var ln = localNameOf(k);
        if (SKIP[ln]) continue;
        var kSeen = seen;
        if (live) {
          if (getAttr(k, 'aria-hidden') === 'true') continue;
          var cs = computed(W, k);
          if (!rectsOf(k).length && cs.display !== 'contents') continue;
          kSeen = cs.visibility === 'visible';
        }
        if (ln === 'br') {
          flush();
        } else if (HEADING[ln]) {
          flush();
          var h = clean(live ? textIn(k) : textOf(k));
          if (h) out += (out ? '\n\n' : '') + HEADING[ln] + ' ' + h;
          if (out.length > max) full = true;
        } else if (BLOCK[ln]) {
          flush();
          if (ln === 'li') line = '- ';
          walk(k, kSeen);
          flush();
        } else if (ln === 'td' || ln === 'th') {
          line += ' ';
          walk(k, kSeen);
          line += ' ';
        } else {
          walk(k, kSeen);
        }
      }
    }
    walk(root, true);
    flush();
    if (out.length > max) {
      out = sSlice(out, 0, max);
      full = true;
    }
    return { text: out, more: full };
  }
  // The article as reader view sees it, or null where that does not work.
  function readerText(max) {
    if (!Readability) return null;
    try {
      var art = new Readability(cloneNode(D, true), {
        serializer: function (el) { return el; }
      }).parse();
      if (!art || !art.content || clean(art.textContent).length < 200) return null;
      var title = clean(art.title || D.title);
      var head = title ? '# ' + title + '\n\n' : '';
      var body = pageText(art.content, false, mMax(0, max - head.length));
      return { text: head + body.text, more: body.more };
    } catch (e) {
      return null;
    }
  }

  // Events

  function fire(el, type) {
    var e = type === 'input'
        ? new InputEvent('input', { bubbles: true, composed: true, inputType: 'insertText' })
        : new Event(type, { bubbles: true });
    dispatch(el, e);
  }
  function press(el) {
    try {
      clickEl(el);
    } catch (e) {
      // Not an HTML element (SVG): a plain click event.
      dispatch(el, new MouseEvent('click', { bubbles: true, cancelable: true, view: W }));
    }
  }
  var KEYS = { Enter: 13, Escape: 27, Tab: 9, PageDown: 34, PageUp: 33, Home: 36, End: 35 };

  function keyEvent(type, key) {
    var code = KEYS[key];
    var e = new KeyboardEvent(type, { key: key, code: key, keyCode: code, which: code,
      bubbles: true, cancelable: true, composed: true, view: W });
    if (e.keyCode !== code) {
      try {
        defProp(e, 'keyCode', { get: function () { return code; } });
        defProp(e, 'which', { get: function () { return code; } });
      } catch (x) {
        // Left as it is.
      }
    }
    return e;
  }
  function focused() {
    var doc = D, el = activeOf(doc);
    while (el) {
      var ln = localNameOf(el);
      if (ln !== 'iframe' && ln !== 'frame') break;
      var fd = frameDoc(el);
      var inner = fd ? activeOf(fd) : null;
      if (!inner) break;
      el = inner;
    }
    return el || bodyOf(D) || D.documentElement;
  }
  function isTextual(el) {
    var ln = localNameOf(el);
    return ln === 'textarea' || editableOf(el) || (ln === 'input' && kindOf(el) !== 'button'
        && kindOf(el) !== 'checkbox' && kindOf(el) !== 'radio');
  }
  function canScroll(el) {
    if (el.scrollHeight <= el.clientHeight + 1) return false;
    var o = computed(W, el).overflowY;
    return o === 'auto' || o === 'scroll' || o === 'overlay';
  }
  // What a swipe at el (or the middle of the screen) would scroll.
  function scroller(el) {
    if (!el) el = hitAt(W.innerWidth / 2, W.innerHeight / 2);
    for (var p = el; p; p = parentOf(p)) {
      if (p === D.documentElement || p === bodyOf(D)) break;
      if (canScroll(p)) return p;
    }
    return scrollingOf(D) || D.documentElement;
  }
  function scrollPage(s, dy, to) {
    var root = s === scrollingOf(D);
    var before = root ? W.scrollY : s.scrollTop;
    if (root) {
      if (to !== undefined) W.scrollTo({ top: to, behavior: 'instant' });
      else W.scrollBy({ top: dy, behavior: 'instant' });
    } else if (to !== undefined) {
      s.scrollTo({ top: to, behavior: 'instant' });
    } else {
      s.scrollBy({ top: dy, behavior: 'instant' });
    }
    return (root ? W.scrollY : s.scrollTop) !== before;
  }
  function screenOf(s) {
    return s === scrollingOf(D) ? W.innerHeight : s.clientHeight;
  }
  // The next element Tab would go to: the first usable one after from in
  // document order, else the first of the page. Positive tabindex order is
  // not followed.
  function nextFocusable(from) {
    var list = dqsa(docOf(from) || D, 'a[href],button,input:not([type=hidden]),select,'
        + 'textarea,[tabindex],[contenteditable]:not([contenteditable=false])');
    var first = null;
    for (var i = 0; i < list.length; i++) {
      var el = list[i];
      if (el === from) continue;
      var ti = getAttr(el, 'tabindex');
      if ((ti !== null && +ti < 0) || isDisabled(el) || !shown(el)) continue;
      if (!first) first = el;
      // 4: DOCUMENT_POSITION_FOLLOWING; 16: contained in from.
      var pos = comparePos(from, el);
      if ((pos & 4) && !(pos & 16)) return el;
    }
    return first;
  }
  // What the browser itself does for a key nobody cancelled.
  function keyDefault(el, key) {
    var ln = localNameOf(el);
    if (key === 'Enter') {
      if (ln === 'input' && el.form && kindOf(el) !== 'checkbox' && kindOf(el) !== 'radio') {
        var form = el.form;
        var btn = qsa(form, 'button[type=submit],button:not([type]),input[type=submit],'
            + 'input[type=image]')[0];
        if (btn && !isDisabled(btn)) press(btn);
        else if (requestSubmit) requestSubmit(form);
        else submitForm(form);
        return true;
      }
      if (ln === 'a' || ln === 'button' || ln === 'summary' || kindOf(el) === 'button'
          || kindOf(el) === 'link') {
        press(el);
        return true;
      }
      return false;
    }
    if (key === 'Tab') {
      var next = nextFocusable(el);
      if (!next) return false;
      try { focusEl(next); } catch (e) { return false; }
      return true;
    }
    if (key === 'Escape') return false;
    if ((key === 'Home' || key === 'End') && isTextual(el)) return false;
    var s = scroller(el === bodyOf(D) ? null : el);
    if (key === 'PageDown' || key === 'PageUp') {
      return scrollPage(s, (key === 'PageDown' ? 0.9 : -0.9) * screenOf(s));
    }
    return scrollPage(s, 0, key === 'Home' ? 0 : s.scrollHeight);
  }
  function sendKey(el, key) {
    var go = dispatch(el, keyEvent('keydown', key));
    if (go && key === 'Enter') go = dispatch(el, keyEvent('keypress', key));
    var did = go ? keyDefault(el, key) : true;
    dispatch(el, keyEvent('keyup', key));
    return did;
  }

  // Media

  function pickMedia() {
    var best = null, area = -1, playing = null, pArea = -1;
    eachDoc(D, function (doc) {
      var l = dqsa(doc, 'video,audio');
      for (var i = 0; i < l.length; i++) {
        var m = l[i], r = rectOf(m), ar = r.width * r.height;
        if (!pausedOf(m) && !endedOf(m) && ar > pArea) {
          playing = m;
          pArea = ar;
        }
        if (ar > area) {
          best = m;
          area = ar;
        }
      }
    });
    return playing || best;
  }
  function mediaState(m) {
    var d = durationOf(m);
    return { done: true, playing: !pausedOf(m) && !endedOf(m),
      position: mRound(timeOf(m) * 10) / 10,
      duration: isFinite(d) ? mRound(d * 10) / 10 : null,
      blocked: W.__onfPlayErr === 'NotAllowedError' };
  }

  // Operations

  function read() {
    var res = {};
    if (a.elements) {
      var list = [], from = mMax(1, a.from | 0), limit = a.limit | 0 || 150, total = 0;
      if (from > 1) {
        // Paging on: the numbers of the last read stay.
        if (!a.token || W.__onfGen !== a.token) return { error: STALE };
        var tok = a.token, prefix = tok + ':', byN = [];
        eachDoc(D, function (doc) {
          var l = dqsa(doc, '[data-onf^="' + prefix + '"]');
          for (var i = 0; i < l.length; i++) {
            var n = +sSlice(getAttr(l[i], 'data-onf'), prefix.length);
            if (n >= 1) byN[n] = l[i];
          }
        });
        total = byN.length - 1;
        for (var n = from; n < byN.length && list.length < limit; n++) {
          if (byN[n] && shown(byN[n])) list[list.length] = describe(byN[n], n);
        }
        res.token = tok;
      } else {
        var token = freshToken(), count = 0;
        eachDoc(D, function (doc) {
          var old = dqsa(doc, '[data-onf]');
          for (var i = 0; i < old.length; i++) remAttr(old[i], 'data-onf');
        });
        eachInteractive(D, function (el) {
          if (!shown(el)) return;
          count++;
          setAttr(el, 'data-onf', token + ':' + count);
          if (list.length < limit) list[list.length] = describe(el, count);
        });
        total = count;
        res.token = token;
      }
      var last = list.length ? list[list.length - 1].n : from - 1;
      res.elements = list;
      res.elementsMore = total > last;
      if (res.elementsMore) res.next = last + 1;
    }
    if (a.text) {
      var max = a.max | 0 || 6000;
      var t = readerText(max);
      if (!t) {
        var body = bodyOf(D);
        t = body ? pageText(body, true, max) : { text: '', more: false };
      }
      res.text = t.text;
      res.textMore = t.more;
    }
    return res;
  }

  // Scrolls n into view; where its middle is on the screen in device pixels
  // of the WebView, and whether a tap there would reach it.
  function locate() {
    var el = byNumber(a.n);
    if (!el) return { error: STALE };
    var b = box(el);
    if (!b) return { hit: false };
    intoView(b, { block: 'center', inline: 'center', behavior: 'instant' });
    var r = topRect(b), cx = r.left + r.width / 2, cy = r.top + r.height / 2;
    var h = hitAt(cx, cy);
    var ok = !!h && (h === b || contains(b, h));
    var vv = W.visualViewport;
    var sc = vv ? vv.scale : 1, ox = vv ? vv.offsetLeft : 0, oy = vv ? vv.offsetTop : 0;
    var vw = vv ? vv.width : W.innerWidth, vh = vv ? vv.height : W.innerHeight;
    var inside = cx - ox >= 0 && cy - oy >= 0 && cx - ox < vw && cy - oy < vh;
    var dpr = W.devicePixelRatio || 1;
    return { hit: ok && inside, x: (cx - ox) * sc * dpr, y: (cy - oy) * sc * dpr };
  }
  function click() {
    var el = byNumber(a.n);
    if (!el) return { error: STALE };
    press(el);
    return { done: true };
  }
  function type() {
    var el = byNumber(a.n);
    if (!el) return { error: STALE };
    if (isPassword(el)) return { error: 'password field: the user types it' };
    var kind = kindOf(el), ln = localNameOf(el);
    if (kind !== 'field' && kind !== 'textarea') return { error: 'not a text field' };
    var text = a.text == null ? '' : '' + a.text;
    intoView(el, { block: 'center', behavior: 'instant' });
    try { focusEl(el); } catch (e) { /* Not focusable. */ }
    if (ln === 'input' || ln === 'textarea') {
      // The prototype's setter: React and Vue keep their own on the element
      // and only notice a change made past it.
      if (ln === 'input') setInputValue(el, text);
      else setAreaValue(el, text);
      fire(el, 'input');
      fire(el, 'change');
    } else if (editableOf(el)) {
      // An editor: select all and type over it, through its own input handling.
      var doc = docOf(el), sel = doc.getSelection(), range = doc.createRange();
      range.selectNodeContents(el);
      sel.removeAllRanges();
      sel.addRange(range);
      var ok = false;
      try { ok = doc.execCommand('insertText', false, text); } catch (e) { ok = false; }
      if (!ok) {
        setText(el, text);
        fire(el, 'input');
      }
    } else {
      return { error: 'not a text field' };
    }
    if (a.submit) {
      sendKey(el, 'Enter');
      return { done: true, nav: true };
    }
    return { done: true };
  }
  function select() {
    var el = byNumber(a.n);
    if (!el) return { error: STALE };
    if (localNameOf(el) !== 'select') return { error: 'not a select list' };
    var want = sLower(clean(a.text));
    if (!want) return { error: 'text missing' };
    var opts = optionsOf(el), pick = -1;
    // An exact match first, then the first that contains the text.
    for (var pass = 0; pass < 2 && pick < 0; pass++) {
      for (var i = 0; i < opts.length; i++) {
        if (isDisabled(opts[i])) continue;
        var t = sLower(clean(optionText(opts[i])));
        var hit = pass === 0 ? t === want || sLower(optionValue(opts[i])) === want
            : sIndexOf(t, want) >= 0;
        if (hit) {
          pick = i;
          break;
        }
      }
    }
    if (pick < 0) return { error: 'no such option' };
    try { focusEl(el); } catch (e) { /* Not focusable. */ }
    setSelIndex(el, pick);
    fire(el, 'input');
    fire(el, 'change');
    return { done: true, note: cut(clean(optionText(opts[pick])), 120) };
  }
  function check() {
    var el = byNumber(a.n);
    if (!el) return { error: STALE };
    var want = a.text === 'on' ? true : a.text === 'off' ? false : null;
    if (want === null) return { error: 'text must be on or off' };
    var kind = kindOf(el);
    if (kind !== 'checkbox' && kind !== 'radio') return { error: 'not a checkbox' };
    if (isChecked(el) === want) return { done: true, note: want ? 'already on' : 'already off' };
    if (kind === 'radio' && !want) {
      return { error: 'a radio button cannot be switched off; pick another one' };
    }
    var b = box(el);
    if (b) intoView(b, { block: 'center', behavior: 'instant' });
    press(el);
    return { done: isChecked(el) === want };
  }
  function key() {
    if (!KEYS[a.key]) return { error: 'unknown key' };
    sendKey(focused(), a.key);
    return { done: true, nav: a.key === 'Enter' };
  }
  function scroll() {
    if (a.n) {
      var el = byNumber(a.n);
      if (!el) return { error: STALE };
      var b = box(el) || el;
      intoView(b, { block: 'center', behavior: 'instant' });
      return { done: true };
    }
    if (a.direction !== 'down' && a.direction !== 'up') {
      return { error: 'direction must be down or up' };
    }
    var s = scroller(null);
    var moved = scrollPage(s, (a.direction === 'down' ? 0.9 : -0.9) * screenOf(s));
    if (!moved) return { done: false, note: a.direction === 'down' ? 'at the bottom' : 'at the top' };
    return { done: true };
  }
  function find() {
    var want = sLower(clean(a.text));
    if (!want) return { error: 'text missing' };
    var hit = null, line = '';
    eachDoc(D, function (doc) {
      var body = bodyOf(doc);
      if (hit || !body) return;
      var tw = createWalker(doc, body, 4 /* NodeFilter.SHOW_TEXT */);
      for (var node = nextNode(tw); node && !hit; node = nextNode(tw)) {
        var c = clean(textOf(node));
        if (sIndexOf(sLower(c), want) < 0) continue;
        var p = parentOf(node);
        if (p && !SKIP[localNameOf(p)] && !closest(p, 'script,style,noscript,template')
            && shown(p)) {
          hit = p;
          line = c;
        }
      }
    });
    if (!hit) {
      // Spread over several nodes ("a <b>bold</b> word"): the innermost
      // element whose text holds it all.
      var el = bodyOf(D);
      if (el && sIndexOf(sLower(clean(textIn(el))), want) >= 0) {
        for (var descended = true; descended;) {
          descended = false;
          var kids = el.children;
          for (var i = 0; i < kids.length; i++) {
            if (!SKIP[localNameOf(kids[i])] && sIndexOf(sLower(clean(textIn(kids[i]))), want) >= 0) {
              el = kids[i];
              descended = true;
              break;
            }
          }
        }
        hit = el;
        line = clean(textIn(el));
      }
    }
    if (!hit) return { done: false, note: 'not found' };
    intoView(hit, { block: 'center', behavior: 'instant' });
    var at = sIndexOf(sLower(line), want);
    var start = mMax(0, at - mMax(0, (120 - want.length) >> 1));
    var note = sSlice(line, start, start + 120);
    if (start > 0) note = '…' + note;
    if (start + 120 < line.length) note += '…';
    return { done: true, note: note };
  }
  function media() {
    var m = pickMedia();
    if (!m) return { error: 'no video or audio on the page' };
    setWin('__onfMedia', m);
    if (a.action === 'play') {
      setWin('__onfPlayErr', '');
      var p = playMedia(m);
      if (p && thenOf) {
        thenOf(p, null, function (e) { setWin('__onfPlayErr', e && e.name || 'error'); });
      }
    } else if (a.action === 'pause') {
      pauseMedia(m);
    } else if (a.action === 'seek') {
      var s = +a.seconds;
      if (!(s >= 0)) return { error: 'seconds missing' };
      var d = durationOf(m);
      setTime(m, isFinite(d) ? mMin(s, d) : s);
    } else {
      return { error: 'unknown action' };
    }
    return mediaState(m);
  }
  function mstate() {
    var m = W.__onfMedia;
    if (!m || !connectedOf(m)) m = pickMedia();
    if (!m) return { error: 'no video or audio on the page' };
    return mediaState(m);
  }

  var OPS = { read: read, locate: locate, click: click, type: type, select: select,
    check: check, key: key, scroll: scroll, find: find, media: media, mstate: mstate };
  if (!a || typeof OPS[a.op] !== 'function' || !getOwn(OPS, a.op)) return { error: 'unknown op' };
  try {
    return OPS[a.op]();
  } catch (e) {
    return { error: 'page error: ' + (e && e.name || 'unknown') };
  }
})
