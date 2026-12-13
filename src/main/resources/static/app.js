(function () {
  'use strict';

  var $ = function (id) { return document.getElementById(id); };
  var RECENT_KEY = 'tl-recent';
  var THEME_KEY = 'tl-theme';

  // ---------------------------------------------------------------- storage helpers (may be unavailable)
  function readStore(key) {
    try { return localStorage.getItem(key); } catch (e) { return null; }
  }
  function writeStore(key, value) {
    try { localStorage.setItem(key, value); } catch (e) { /* ignore */ }
  }

  // ---------------------------------------------------------------- theme
  function currentTheme() {
    var attr = document.documentElement.getAttribute('data-theme');
    if (attr === 'light' || attr === 'dark') return attr;
    return window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
  }
  function renderThemeButton() {
    $('theme-label').textContent = currentTheme() === 'dark' ? 'Light mode' : 'Dark mode';
  }
  $('theme-toggle').addEventListener('click', function () {
    var next = currentTheme() === 'dark' ? 'light' : 'dark';
    document.documentElement.setAttribute('data-theme', next);
    writeStore(THEME_KEY, next);
    renderThemeButton();
  });
  renderThemeButton();

  // ---------------------------------------------------------------- API helpers
  function describeError(response, body) {
    if (response.status === 429) {
      var wait = response.headers.get('Retry-After') || (body && body.retryAfterSeconds) || '?';
      return 'Too many requests. Please try again in ' + wait + ' second(s).';
    }
    if (body && body.message) return body.message;
    return 'Request failed (HTTP ' + response.status + ').';
  }

  function request(url, options) {
    return fetch(url, options).then(function (response) {
      return response.text().then(function (text) {
        var body = null;
        try { body = text ? JSON.parse(text) : null; } catch (e) { /* not JSON */ }
        if (!response.ok) throw new Error(describeError(response, body));
        return body;
      });
    });
  }

  function show(el, text) {
    el.textContent = text;
    el.hidden = !text;
  }

  function formatDate(iso) {
    if (!iso) return 'Never';
    var d = new Date(iso);
    return isNaN(d.getTime()) ? iso : d.toLocaleString();
  }

  function codeFrom(input) {
    var value = input.trim();
    if (!value) return '';
    try {
      var u = new URL(value);
      value = u.pathname.replace(/^\/+|\/+$/g, '');
    } catch (e) { /* not a URL: treat as a bare code */ }
    return value;
  }

  // ---------------------------------------------------------------- recent links
  function loadRecent() {
    try { return JSON.parse(readStore(RECENT_KEY) || '[]'); } catch (e) { return []; }
  }
  function saveRecent(entry) {
    var list = loadRecent().filter(function (x) { return x.code !== entry.code; });
    list.unshift(entry);
    writeStore(RECENT_KEY, JSON.stringify(list.slice(0, 8)));
    renderRecent();
  }
  function renderRecent() {
    var list = loadRecent();
    var ul = $('recent');
    ul.textContent = '';
    $('recent-section').hidden = list.length === 0;
    list.forEach(function (item) {
      var li = document.createElement('li');
      var a = document.createElement('a');
      a.href = item.shortUrl;
      a.target = '_blank';
      a.rel = 'noopener noreferrer';
      a.textContent = item.shortUrl;
      var btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'link';
      btn.textContent = 'Stats';
      btn.addEventListener('click', function () { openStats(item.code); });
      var target = document.createElement('span');
      target.className = 'target';
      target.textContent = item.originalUrl;
      li.appendChild(a);
      li.appendChild(btn);
      li.appendChild(target);
      ul.appendChild(li);
    });
  }

  // ---------------------------------------------------------------- shorten
  var lastCode = null;

  $('shorten-form').addEventListener('submit', function (event) {
    event.preventDefault();
    show($('shorten-error'), '');
    $('result').hidden = true;

    var payload = { url: $('url').value.trim() };
    var alias = $('alias').value.trim();
    var expiry = $('expiry').value;
    if (alias) payload.customAlias = alias;
    if (expiry) payload.expiresInSeconds = Number(expiry);
    if (!payload.url) { show($('shorten-error'), 'Please enter a URL.'); return; }

    $('submit').disabled = true;
    request('/api/shorten', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(payload)
    }).then(function (data) {
      lastCode = data.code;
      $('short-url').value = data.shortUrl;
      $('result-expiry').textContent = data.expiresAt ? 'Expires ' + formatDate(data.expiresAt) + '. ' : 'Never expires. ';
      $('result').hidden = false;
      $('copy').textContent = 'Copy';
      saveRecent({ code: data.code, shortUrl: data.shortUrl, originalUrl: data.originalUrl });
    }).catch(function (err) {
      show($('shorten-error'), err.message || 'Something went wrong.');
    }).then(function () {
      $('submit').disabled = false;
    });
  });

  $('copy').addEventListener('click', function () {
    var input = $('short-url');
    var done = function () {
      $('copy').textContent = 'Copied!';
      setTimeout(function () { $('copy').textContent = 'Copy'; }, 1600);
    };
    if (navigator.clipboard && window.isSecureContext) {
      navigator.clipboard.writeText(input.value).then(done, function () { fallbackCopy(input, done); });
    } else {
      fallbackCopy(input, done);
    }
  });

  function fallbackCopy(input, done) {
    input.focus();
    input.select();
    try { if (document.execCommand('copy')) done(); } catch (e) { /* ignore */ }
  }

  $('result-stats').addEventListener('click', function () {
    if (lastCode) openStats(lastCode);
  });

  // ---------------------------------------------------------------- stats
  function openStats(code) {
    $('stats-code').value = code;
    loadStats(code);
    $('stats-title').scrollIntoView({ behavior: 'smooth', block: 'start' });
  }

  $('stats-form').addEventListener('submit', function (event) {
    event.preventDefault();
    loadStats(codeFrom($('stats-code').value));
  });

  function loadStats(code) {
    show($('stats-error'), '');
    $('stats').hidden = true;
    if (!code) { show($('stats-error'), 'Enter a short code or short URL.'); return; }

    request('/api/stats/' + encodeURIComponent(code)).then(function (s) {
      $('stat-total').textContent = String(s.totalClicks);
      $('stat-created').textContent = formatDate(s.createdAt);
      $('stat-expires').textContent = s.expiresAt ? formatDate(s.expiresAt) + (s.expired ? ' (expired)' : '') : 'Never';
      $('stat-target').textContent = 'Points to ' + s.url;

      var ul = $('stat-days');
      ul.textContent = '';
      var max = s.clicksPerDay.reduce(function (m, d) { return Math.max(m, d.clicks); }, 0);
      s.clicksPerDay.forEach(function (d) {
        var li = document.createElement('li');
        var date = document.createElement('span');
        date.textContent = d.date;
        var track = document.createElement('span');
        track.className = 'track';
        var fill = document.createElement('span');
        fill.className = 'fill';
        fill.style.display = 'block';
        fill.style.width = (max ? Math.max(2, Math.round(d.clicks / max * 100)) : 0) + '%';
        track.appendChild(fill);
        var count = document.createElement('span');
        count.className = 'count';
        count.textContent = String(d.clicks);
        li.appendChild(date);
        li.appendChild(track);
        li.appendChild(count);
        ul.appendChild(li);
      });
      $('stat-empty').hidden = s.clicksPerDay.length > 0;
      $('stats').hidden = false;
    }).catch(function (err) {
      show($('stats-error'), err.message || 'Something went wrong.');
    });
  }

  renderRecent();
})();
