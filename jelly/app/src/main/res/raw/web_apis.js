// ON-FireLOS: web APIs the WebView of Android 9 does not have.
// Runs before the page's own scripts in every frame. Each part only fills in
// what is missing and does nothing until a page uses it.
(function () {
  'use strict';
  var B = window.JellyBridge;
  if (!B || window.__jellyWebApis) return;
  try { Object.defineProperty(window, '__jellyWebApis', { value: true }); } catch (e) { return; }

  var isTop = window.top === window, seq = 0, cbs = {}, evh = {};
  B.addEventListener('message', function (e) {
    var d = e.data, m;
    if (typeof d !== 'string' || d.charAt(0) !== '{') return;
    try { m = JSON.parse(d); } catch (x) { return; }
    if (m.id != null) {
      var f = cbs[m.id];
      if (f) { if (m.last) delete cbs[m.id]; f(m); }
    } else if (m.ev && evh[m.ev]) {
      evh[m.ev](m);
    }
  });
  function send(o, f) { o.id = ++seq; if (f) cbs[o.id] = f; B.postMessage(JSON.stringify(o)); return o.id; }
  function gesture() { var u = navigator.userActivation; return !u || u.isActive; }
  function sticky() { var u = navigator.userActivation; return !u || u.hasBeenActive; }
  function call(h, t, e) { if (typeof h === 'function') { try { h.call(t, e); } catch (x) { setTimeout(function () { throw x; }); } } }
  function abs(u) { try { return u ? new URL(u, location.href).href : ''; } catch (e) { return ''; } }

  // Speech synthesis, spoken by Android's text-to-speech engine.
  if (!('speechSynthesis' in window)) (function () {
    var queue = [], cur = null, curId = 0, pos = 0, paused = false, voices = [], asked = false;
    function Voice(v) { this.voiceURI = v.n; this.name = v.n; this.lang = v.l; this.localService = !v.net; this.default = !!v.d; }
    class SpeechSynthesisUtterance extends EventTarget {
      constructor(text) {
        super();
        this.text = text === undefined ? '' : String(text);
        this.lang = ''; this.voice = null; this.volume = 1; this.rate = 1; this.pitch = 1;
        this.onstart = this.onend = this.onerror = this.onpause = this.onresume = this.onmark = this.onboundary = null;
      }
    }
    function fire(u, type, o) {
      var e = new Event(type);
      e.utterance = u; e.charIndex = o && o.ci || 0; e.charLength = o && o.cl || 0; e.elapsedTime = 0; e.name = o && o.name || '';
      if (type === 'error') e.error = o && o.err || 'synthesis-failed';
      u.dispatchEvent(e); call(u['on' + type], u, e);
    }
    function next() { cur = queue.shift() || null; pos = 0; if (cur !== null) say(0, true); }
    function say(from, first) {
      var u = cur, lang = u.lang || (u.voice && u.voice.lang) || document.documentElement.lang || navigator.language || '';
      var id = send({ t: 'tts.speak', text: u.text.slice(from), lang: lang, voice: u.voice ? u.voice.voiceURI : '',
        rate: +u.rate || 1, pitch: u.pitch == null ? 1 : +u.pitch, volume: u.volume == null ? 1 : +u.volume }, function (m) {
        if (id !== curId || u !== cur) return;
        if (m.ev === 'start') { if (first) { first = false; fire(u, 'start'); } }
        else if (m.ev === 'boundary') { pos = from + m.ci; fire(u, 'boundary', { ci: from + m.ci, cl: m.cl, name: 'word' }); }
        else if (m.ev === 'end') { cur = null; curId = 0; fire(u, 'end'); next(); }
        else if (m.ev === 'error') { cur = null; curId = 0; fire(u, 'error', { err: m.err }); next(); }
      });
      curId = id;
    }
    class SpeechSynthesis extends EventTarget {
      constructor() { super(); this.onvoiceschanged = null; }
      get speaking() { return cur !== null; }
      get pending() { return queue.length > 0; }
      get paused() { return paused; }
      getVoices() {
        if (!asked) {
          asked = true;
          send({ t: 'tts.voices' }, function (m) {
            voices = (m.voices || []).map(function (v) { return new Voice(v); });
            var e = new Event('voiceschanged'); ss.dispatchEvent(e); call(ss.onvoiceschanged, ss, e);
          });
        }
        return voices.slice();
      }
      speak(u) {
        if (!(u instanceof SpeechSynthesisUtterance))
          throw new TypeError("Failed to execute 'speak' on 'SpeechSynthesis': parameter 1 is not of type 'SpeechSynthesisUtterance'.");
        if (!sticky()) { setTimeout(function () { fire(u, 'error', { err: 'not-allowed' }); }); return; }
        queue.push(u);
        if (cur === null && !paused) next();
      }
      cancel() {
        queue.length = 0; paused = false;
        if (cur !== null) { var u = cur; cur = null; curId = 0; send({ t: 'tts.stop' }); fire(u, 'end'); }
      }
      pause() {
        if (paused) return;
        paused = true;
        if (cur !== null) { curId = 0; send({ t: 'tts.stop' }); fire(cur, 'pause'); }
      }
      resume() {
        if (!paused) return;
        paused = false;
        if (cur !== null) { fire(cur, 'resume'); say(pos, false); } else next();
      }
    }
    var ss = new SpeechSynthesis();
    Object.defineProperty(window, 'speechSynthesis', { get: function () { return ss; }, configurable: true, enumerable: true });
    window.SpeechSynthesis = SpeechSynthesis;
    window.SpeechSynthesisUtterance = SpeechSynthesisUtterance;
    window.addEventListener('pagehide', function () { if (cur !== null || queue.length) ss.cancel(); });
  })();

  // Notifications while the page is open (no push), asked for once per site.
  if (!('Notification' in window)) (function () {
    var perm = 'default';
    send({ t: 'nt.state' }, function (m) { perm = m.p; });
    function nfire(n, type) { var e = new Event(type); n.dispatchEvent(e); call(n['on' + type], n, e); }
    class Notification extends EventTarget {
      constructor(title, o) {
        if (arguments.length < 1)
          throw new TypeError("Failed to construct 'Notification': 1 argument required, but only 0 present.");
        super();
        o = o || {};
        this.title = String(title); this.body = o.body == null ? '' : String(o.body); this.tag = o.tag == null ? '' : String(o.tag);
        this.icon = abs(o.icon); this.badge = abs(o.badge); this.image = abs(o.image);
        this.data = o.data === undefined ? null : o.data; this.dir = o.dir || 'auto'; this.lang = o.lang || '';
        this.requireInteraction = !!o.requireInteraction; this.silent = o.silent == null ? null : !!o.silent;
        this.renotify = !!o.renotify; this.timestamp = o.timestamp == null ? Date.now() : +o.timestamp;
        this.actions = []; this.vibrate = [];
        this.onclick = this.onshow = this.onerror = this.onclose = null;
        var self = this;
        if (perm !== 'granted') { setTimeout(function () { nfire(self, 'error'); }); return; }
        this._k = send({ t: 'nt.show', title: this.title, body: this.body, tag: this.tag, silent: !!this.silent },
          function (m) { nfire(self, m.ev); });
      }
      close() { if (this._k) send({ t: 'nt.close', k: this._k }); }
      static get permission() { return perm; }
      static get maxActions() { return 0; }
      static requestPermission(cb) {
        return new Promise(function (res) {
          function done(p) { call(cb, null, p); res(p); }
          if (perm !== 'default' || !isTop || !gesture()) { done(perm); return; }
          send({ t: 'nt.ask' }, function (m) { perm = m.p; done(perm); });
        });
      }
    }
    window.Notification = Notification;
    if (window.ServiceWorkerRegistration) {
      var P = ServiceWorkerRegistration.prototype;
      P.showNotification = function (t, o) {
        if (perm !== 'granted') return Promise.reject(new TypeError(
          "Failed to execute 'showNotification' on 'ServiceWorkerRegistration': No notification permission has been granted for this origin."));
        new Notification(t, o); return Promise.resolve();
      };
      P.getNotifications = function () { return Promise.resolve([]); };
    }
    var pq = navigator.permissions && navigator.permissions.query;
    if (pq) navigator.permissions.query = function (d) {
      if (d && d.name === 'notifications') {
        var s = new EventTarget(); s.state = perm === 'default' ? 'prompt' : perm; s.onchange = null;
        return Promise.resolve(s);
      }
      return pq.apply(this, arguments);
    };
  })();

  // Web Share: the page's own share button opens Android's share sheet.
  if (!navigator.share && isTop) (function () {
    var busy = false, LIMIT = 10485760;
    function ok(d) {
      if (!d || typeof d !== 'object') return false;
      var f = d.files;
      if (f != null && (!f.length || !Array.prototype.every.call(f, function (x) { return x instanceof File; }))) return false;
      return d.url != null || d.text != null || d.title != null || (f != null && f.length > 0);
    }
    navigator.canShare = function (d) { return ok(d); };
    navigator.share = function (d) {
      return new Promise(function (res, rej) {
        if (busy) return rej(new DOMException('An earlier share has not yet completed.', 'InvalidStateError'));
        if (!gesture()) return rej(new DOMException('Must be handling a user gesture to perform a share request.', 'NotAllowedError'));
        if (!ok(d)) return rej(new TypeError("Failed to execute 'share' on 'Navigator': No known share data fields supplied."));
        var files = d.files ? Array.prototype.slice.call(d.files) : [];
        if (files.reduce(function (a, f) { return a + f.size; }, 0) > LIMIT)
          return rej(new DOMException('Permission denied', 'NotAllowedError'));
        busy = true;
        Promise.all(files.map(function (f) {
          return new Promise(function (r, j) {
            var fr = new FileReader();
            fr.onload = function () { r({ n: f.name, ty: f.type, d: fr.result }); };
            fr.onerror = function () { j(fr.error); };
            fr.readAsDataURL(f);
          });
        })).then(function (fs) {
          send({ t: 'share', title: d.title == null ? '' : String(d.title), text: d.text == null ? '' : String(d.text),
            url: d.url == null ? '' : abs(String(d.url)), files: fs }, function (m) {
            busy = false;
            if (m.ok) res(); else rej(new DOMException('Share canceled', 'AbortError'));
          });
        }, function () { busy = false; rej(new DOMException('Could not read the files.', 'DataError')); });
      });
    };
  })();

  // Downloads of files a page makes itself (blob: and data: links).
  (function () {
    var DL = /^(blob|data):/i, CHUNK = 786432;
    function save(href, name) {
      // fetch() resolves a blob: URL right away, before the page revokes it.
      fetch(href).then(function (r) { return r.blob(); }).then(function (b) {
        send({ t: 'dl.start', name: name || '', type: b.type || '', size: b.size }, function (m) {
          if (m.ev !== 'go') return;
          var k = m.k, off = 0;
          (function chunk() {
            if (off >= b.size) { send({ t: 'dl.end', k: k }); return; }
            var fr = new FileReader();
            fr.onload = function () {
              var s = fr.result; off += CHUNK;
              send({ t: 'dl.data', k: k, d: s.slice(s.indexOf(',') + 1) }, function (a) {
                if (a.ok) chunk(); else send({ t: 'dl.end', k: k, fail: 1 });
              });
            };
            fr.onerror = function () { send({ t: 'dl.end', k: k, fail: 1 }); };
            fr.readAsDataURL(b.slice(off, off + CHUNK));
          })();
        });
      }).catch(function () {});
    }
    window.addEventListener('click', function (e) {
      if (e.defaultPrevented) return;
      var a = e.target && e.target.closest ? e.target.closest('a[download]') : null;
      if (!a || !DL.test(a.href)) return;
      e.preventDefault();
      save(a.href, a.getAttribute('download'));
    });
    // Links clicked without ever being added to the document.
    var click = HTMLAnchorElement.prototype.click;
    HTMLAnchorElement.prototype.click = function () {
      if (!this.isConnected && this.hasAttribute('download') && DL.test(this.href)) {
        var page = false;
        var last = function (e) { page = e.defaultPrevented; e.preventDefault(); };
        this.addEventListener('click', last);
        this.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true }));
        this.removeEventListener('click', last);
        if (!page) save(this.href, this.getAttribute('download'));
        return;
      }
      return click.apply(this, arguments);
    };
    Object.defineProperty(window, '__jellySave', { value: save });
  })();

  // Media controls: what plays here shows up in the notification and the
  // lock screen, and headset buttons reach it.
  (function () {
    var meta = null, handlers = {}, cur = null, reported = '';
    if (!navigator.mediaSession) {
      window.MediaMetadata = function MediaMetadata(i) {
        i = i || {};
        this.title = i.title || ''; this.artist = i.artist || ''; this.album = i.album || '';
        this.artwork = (i.artwork || []).map(function (a) { return { src: abs(a.src), sizes: a.sizes || '', type: a.type || '' }; });
      };
      var ms = {
        playbackState: 'none',
        setActionHandler: function (a, h) { if (typeof h === 'function') handlers[a] = h; else delete handlers[a]; report(); },
        setPositionState: function () {}, setCameraActive: function () {}, setMicrophoneActive: function () {}
      };
      Object.defineProperty(ms, 'metadata', { get: function () { return meta; }, set: function (v) { meta = v || null; report(); } });
      try { Object.defineProperty(navigator, 'mediaSession', { value: ms, configurable: true }); } catch (e) { return; }
    } else {
      return;
    }
    function audible(m) { return !m.muted && m.volume > 0 && !(m.duration < 5); }
    function report() {
      var playing = !!(cur && !cur.paused && !cur.ended && audible(cur));
      var video = playing && cur instanceof HTMLVideoElement && cur.videoWidth > 0;
      var s = JSON.stringify([playing, video, !!cur, meta && meta.title, meta && meta.artist, Object.keys(handlers).sort()]);
      if (s === reported) return;
      reported = s;
      B.postMessage(JSON.stringify({ t: 'media', play: playing, video: video, has: !!cur,
        title: meta && meta.title || document.title || '', artist: meta && meta.artist || '', acts: Object.keys(handlers) }));
    }
    var EVENTS = ['play', 'playing', 'pause', 'ended', 'volumechange', 'emptied', 'resize'];
    function seen(e) {
      var m = e.target;
      if (!(m instanceof HTMLMediaElement)) return;
      if (e.type === 'play' || e.type === 'playing') { if (audible(m)) cur = m; else if (m !== cur) return; }
      else if (m !== cur) return;
      report();
    }
    EVENTS.forEach(function (t) { document.addEventListener(t, seen, true); });
    // new Audio() never joins the document: its events stay with it.
    var watched = new WeakSet(), play = HTMLMediaElement.prototype.play;
    HTMLMediaElement.prototype.play = function () {
      if (!this.isConnected && !watched.has(this)) {
        watched.add(this);
        var el = this;
        EVENTS.forEach(function (t) { el.addEventListener(t, seen); });
      }
      return play.apply(this, arguments);
    };
    evh.media = function (m) {
      var a = m.a, h = handlers[a];
      if (h) { try { h({ action: a }); } catch (x) {} return; }
      if (!cur) return;
      if (a === 'play') cur.play().catch(function () {});
      else if (a === 'pause' || a === 'stop') cur.pause();
      else if (a === 'seekbackward') cur.currentTime = Math.max(0, cur.currentTime - 10);
      else if (a === 'seekforward') cur.currentTime += 10;
    };
    window.addEventListener('pagehide', function () { cur = null; report(); });
  })();

  // Passkeys: navigator.credentials with publicKey, answered by Jelly's own
  // passkey store (PasskeyBroker). Other credential types keep the WebView's
  // methods. Nothing is sent before a page asks; the browser side decides
  // what is allowed (main frame, https:, rpId).
  if (window.isSecureContext && window.CredentialsContainer) (function () {
    var CC = CredentialsContainer.prototype, ocreate = CC.create, oget = CC.get;
    var toStr = Object.prototype.toString;
    var MSG = {
      NotAllowedError: 'The operation either timed out or was not allowed.',
      NotSupportedError: 'The requested operation is not supported.',
      SecurityError: 'The relying party ID is not a registrable domain suffix of, nor equal to the current domain.',
      InvalidStateError: 'The user attempted to register an authenticator that contains one of the credentials already registered with the relying party.',
      AbortError: 'The operation was aborted.'
    };
    function err(name) { return MSG[name] ? new DOMException(MSG[name], name) : err('NotAllowedError'); }

    // Stand-ins so feature detection works if the WebView has none of these.
    function standIn(name, parent) {
      if (typeof window[name] === 'function') return window[name];
      var C = function () { throw new TypeError('Illegal constructor'); };
      Object.defineProperty(C, 'name', { value: name });
      C.prototype = Object.create(parent ? parent.prototype : Object.prototype,
        { constructor: { value: C, writable: true, configurable: true } });
      Object.defineProperty(C.prototype, Symbol.toStringTag, { value: name, configurable: true });
      Object.defineProperty(window, name, { value: C, writable: true, configurable: true });
      return C;
    }
    var PKC = standIn('PublicKeyCredential', window.Credential);
    var AR = standIn('AuthenticatorResponse');
    var AAR = standIn('AuthenticatorAttestationResponse', AR);
    var ASR = standIn('AuthenticatorAssertionResponse', AR);
    function stat(name, f) { Object.defineProperty(PKC, name, { value: f, writable: true, configurable: true }); }
    stat('isUserVerifyingPlatformAuthenticatorAvailable', function () { return Promise.resolve(true); });
    stat('isConditionalMediationAvailable', function () { return Promise.resolve(false); });
    if (typeof PKC.getClientCapabilities === 'function') stat('getClientCapabilities', function () {
      return Promise.resolve({ conditionalCreate: false, conditionalGet: false, hybridTransport: false,
        passkeyPlatformAuthenticator: true, userVerifyingPlatformAuthenticator: true, relatedOrigins: false,
        signalAllAcceptedCredentials: false, signalCurrentUserDetails: false, signalUnknownCredential: false,
        'extension:credProps': true });
    });

    // BufferSource <-> base64url.
    function bytes(v, what) {
      var t = toStr.call(v);
      if (t === '[object ArrayBuffer]') return new Uint8Array(v);
      if (ArrayBuffer.isView(v) && toStr.call(v.buffer) === '[object ArrayBuffer]')
        return new Uint8Array(v.buffer, v.byteOffset, v.byteLength);
      throw new TypeError(what + " is not of type '(ArrayBuffer or ArrayBufferView)'.");
    }
    function b64u(v, what) {
      var a = bytes(v, what), s = '';
      for (var i = 0; i < a.length; i += 8192) s += String.fromCharCode.apply(null, a.subarray(i, i + 8192));
      return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
    }
    function buf(s) {
      s = String(s).replace(/-/g, '+').replace(/_/g, '/');
      var b = atob(s + '==='.slice((s.length + 3) % 4)), a = new Uint8Array(b.length);
      for (var i = 0; i < b.length; i++) a[i] = b.charCodeAt(i);
      return a.buffer;
    }
    function need(o, k, what) {
      if (o == null || o[k] === undefined) throw new TypeError(what + ": required member " + k + " is undefined.");
      return o[k];
    }
    function creds(list, what) {
      if (list == null) return [];
      if (typeof list !== 'object' || typeof list[Symbol.iterator] !== 'function')
        throw new TypeError(what + ': the provided value cannot be converted to a sequence.');
      var out = [];
      Array.from(list).forEach(function (d) {
        var ty = String(need(d, 'type', what)), id = need(d, 'id', what);
        var s = b64u(id, what + ': id');
        if (ty === 'public-key') out.push(s);
      });
      return out;
    }

    // The request: checked, sent, answered once (reply, abort or timeout).
    function ask(msg, signal, timeout, make) {
      return new Promise(function (res, rej) {
        if (signal && signal.aborted) {
          rej(signal.reason !== undefined ? signal.reason : err('AbortError'));
          return;
        }
        var done = false, timer = 0, id;
        function settle() {
          done = true;
          if (timer) clearTimeout(timer);
          if (signal) signal.removeEventListener('abort', onAbort);
        }
        function cancel(e) {
          if (done) return;
          settle();
          // pk.abort carries the request's own id, so it bypasses send().
          B.postMessage(JSON.stringify({ t: 'pk.abort', id: id }));
          rej(e);
        }
        function onAbort() { cancel(signal.reason !== undefined ? signal.reason : err('AbortError')); }
        if (signal) signal.addEventListener('abort', onAbort);
        id = send(msg, function (m) {
          if (done || !m.last) return;
          settle();
          if (m.ok && m.cred) {
            try { res(make(m.cred)); } catch (x) { rej(err('NotAllowedError')); }
          } else {
            rej(err(m.err));
          }
        });
        if (typeof timeout === 'number' && isFinite(timeout))
          timer = setTimeout(function () { cancel(err('NotAllowedError')); },
            Math.min(600000, Math.max(10000, timeout)));
      });
    }

    // Credential objects: own properties over the native prototypes, whose
    // getters only work on objects the WebView made itself.
    function def(o, props) {
      Object.keys(props).forEach(function (k) {
        Object.defineProperty(o, k, { value: props[k], enumerable: true, configurable: true });
      });
      return o;
    }
    function copy(b) { return b.slice(0); }
    function ext(e) { return JSON.parse(JSON.stringify(e || {})); }
    function credential(c, response, json) {
      var e = ext(c.ext);
      return def(Object.create(PKC.prototype), {
        id: String(c.id), rawId: buf(c.rawId), type: 'public-key', authenticatorAttachment: 'platform',
        response: response,
        getClientExtensionResults: function () { return ext(e); },
        toJSON: function () {
          return { id: String(c.id), rawId: String(c.rawId), response: json(), authenticatorAttachment: 'platform',
            clientExtensionResults: ext(e), type: 'public-key' };
        }
      });
    }
    function created(c) {
      var cd = buf(c.clientDataJSON), ao = buf(c.attestationObject), ad = buf(c.authData), pk = buf(c.publicKey);
      var tr = (c.transports || []).map(String), alg = +c.alg;
      var r = def(Object.create(AAR.prototype), {
        clientDataJSON: cd, attestationObject: ao,
        getTransports: function () { return tr.slice(); },
        getAuthenticatorData: function () { return copy(ad); },
        getPublicKey: function () { return copy(pk); },
        getPublicKeyAlgorithm: function () { return alg; }
      });
      return credential(c, r, function () {
        return { clientDataJSON: String(c.clientDataJSON), authenticatorData: String(c.authData),
          transports: tr.slice(), publicKey: String(c.publicKey), publicKeyAlgorithm: alg,
          attestationObject: String(c.attestationObject) };
      });
    }
    function asserted(c) {
      var r = def(Object.create(ASR.prototype), {
        clientDataJSON: buf(c.clientDataJSON), authenticatorData: buf(c.authenticatorData),
        signature: buf(c.signature), userHandle: c.userHandle ? buf(c.userHandle) : null
      });
      return credential(c, r, function () {
        var j = { clientDataJSON: String(c.clientDataJSON), authenticatorData: String(c.authenticatorData),
          signature: String(c.signature) };
        if (c.userHandle) j.userHandle = String(c.userHandle);
        return j;
      });
    }

    function create(o) {
      var p = o.publicKey, W = "Failed to execute 'create' on 'CredentialsContainer'";
      var rp = need(p, 'rp', W), user = need(p, 'user', W);
      need(rp, 'name', W); need(user, 'name', W); need(user, 'displayName', W);
      var uid = bytes(need(user, 'id', W), W + ': user.id');
      if (uid.length < 1 || uid.length > 64) throw new TypeError(W + ': user.id must be between 1 and 64 bytes.');
      var params = need(p, 'pubKeyCredParams', W);
      if (typeof params !== 'object' || typeof params[Symbol.iterator] !== 'function')
        throw new TypeError(W + ': pubKeyCredParams cannot be converted to a sequence.');
      params = Array.from(params);
      var algs = [];
      params.forEach(function (d) {
        var ty = String(need(d, 'type', W)), a = Number(need(d, 'alg', W));
        if (ty === 'public-key' && isFinite(a)) algs.push(a);
      });
      var msg = { t: 'pk.create', rpName: String(rp.name), userId: b64u(user.id, W),
        userName: String(user.name), displayName: String(user.displayName),
        challenge: b64u(need(p, 'challenge', W), W + ': challenge'),
        // An empty list means the default (ES256 among it); a list without any
        // public-key entry offers nothing, which the broker refuses.
        algs: params.length && !algs.length ? [0] : algs,
        exclude: creds(p.excludeCredentials, W),
        credProps: !!(p.extensions && p.extensions.credProps) };
      if (rp.id !== undefined) msg.rpId = String(rp.id);
      // A request for a security key ("cross-platform") is refused by the broker.
      var sel = p.authenticatorSelection;
      if (sel && typeof sel === 'object' && sel.authenticatorAttachment !== undefined)
        msg.attachment = String(sel.authenticatorAttachment);
      return ask(msg, o.signal, p.timeout, created);
    }
    function get(o) {
      var p = o.publicKey, W = "Failed to execute 'get' on 'CredentialsContainer'";
      var msg = { t: 'pk.get', challenge: b64u(need(p, 'challenge', W), W + ': challenge'),
        allow: creds(p.allowCredentials, W) };
      if (p.rpId !== undefined) msg.rpId = String(p.rpId);
      if (o.mediation !== undefined) msg.mediation = String(o.mediation);
      return ask(msg, o.signal, p.timeout, asserted);
    }
    function wrap(orig, mine) {
      return function (o) {
        if (!o || typeof o !== 'object' || o.publicKey == null) return orig.apply(this, arguments);
        try { return mine(o); } catch (x) { return Promise.reject(x); }
      };
    }
    Object.defineProperty(CC, 'create', { value: wrap(ocreate, create), writable: true, enumerable: true, configurable: true });
    Object.defineProperty(CC, 'get', { value: wrap(oget, get), writable: true, enumerable: true, configurable: true });
  })();
})();
