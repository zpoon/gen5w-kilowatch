// Kilowatch's setup file, as the app reads and writes it: a backup (core/Backup) with places and presets
// (core/ChargePlan, TimeOfUse, Winter, Holidays). Keep it the same as those: tests/test_setup.sh compares them.
// No libraries, nothing from the network.
(function (root) {
  'use strict';

  var MAX_OWN = 7, MAX_TIMES = 6, CANADA = 1 << 12;
  var DAYS = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'];
  var MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
  var LONG = [31, 29, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31];
  var US = ["New Year's Day", 'MLK Day', "Presidents' Day", 'Memorial Day', 'Juneteenth', 'July 4th', 'Labor Day', 'Columbus Day',
    'Veterans Day', 'Thanksgiving', 'Day after Thanksgiving', 'Christmas'];
  var CA = ["New Year's Day", 'Family Day', 'Good Friday', 'Victoria Day', 'Canada Day', 'Civic Holiday', 'Labour Day',
    'Truth and Reconciliation', 'Thanksgiving', 'Remembrance Day', 'Christmas', 'Boxing Day'];
  var US_USUAL = 1 | 1 << 2 | 1 << 3 | 1 << 5 | 1 << 6 | 1 << 8 | 1 << 9 | 1 << 11;
  var CA_USUAL = CANADA | 0xFFF & ~(1 << 7 | 1 << 9);

  // ---------------------------------------------------------------- a place's prices

  function every() { return [true, true, true, true, true, true, true]; }
  function bits(days) { return days.reduce(function (b, d, i) { return d ? b | 1 << i : b; }, 0); }
  function daysOf(b) { return DAYS.map(function (d, i) { return (b >> i & 1) === 1; }); }
  function time(start, end, rate, days) { return { start: start, end: end, rate: rate, days: days || every() }; }

  /** hours with other prices: on, holidays, and the times (the first one counts where two overlap) */
  function hours() { return { on: false, holidays: 0, times: [time(540, 1020, 0)] }; }

  function encodeHours(h) {
    return h.times.map(function (t, i) {
      return [h.on || i > 0 ? 1 : 0, t.start, t.end, bits(t.days), t.rate].join(',') + (i === 0 && h.holidays ? ',' + h.holidays : '');
    }).join(';');
  }

  function minutes(v) { return ((int(v) % 1440) + 1440) % 1440; }
  function int(v) { if (!/^[-+]?\d+$/.test(v)) throw new Error('not a number'); return parseInt(v, 10); }

  function decodeHours(s) {
    var h = hours(), times = [];
    if (!s) return h;
    s.split(';').forEach(function (w, i) {
      var p = w.split(',');
      if (p.length < 5 || times.length >= MAX_TIMES) return;
      try {
        var r = Number(p[4]);
        var t = time(minutes(p[1]), minutes(p[2]), r >= 0 && r < 100 ? r : 0, daysOf(int(p[3])));
        if (i === 0) { h.on = p[0] === '1'; h.holidays = p.length > 5 ? int(p[5]) & 0x1FFF : 0; }
        times.push(t);
      } catch (e) { if (i === 0) times = null; }
      if (!times) times = [];
    });
    if (!times.length) return hours();
    h.times = times;
    return h;
  }

  function covers(t, d, before, m) {
    if (t.start === t.end) return t.days[d];
    if (t.start < t.end) return m >= t.start && m < t.end && t.days[d];
    return m >= t.start ? t.days[d] : m < t.end && t.days[before];
  }

  /** the price at a minute of a weekday (0 Monday): base outside the times */
  function priceAt(h, base, d, m) {
    if (h.on) for (var i = 0; i < h.times.length; i++) if (covers(h.times[i], d, (d + 6) % 7, m)) return h.times[i].rate;
    return base;
  }

  /** the cheapest stretch of a weekday (Wednesday) and a weekend day (Sunday): [[start, end], [start, end]] or null; TimeOfUse.cheapest */
  function cheapest(h, base) {
    if (!h.on) return null;
    var wd = stretch(h, base, 2), we = stretch(h, base, 6);
    return wd || we ? [wd || we, we || wd] : null;
  }

  function stretch(h, base, d) {
    var v = [], n = 48, i;
    for (i = 0; i < n; i++) v.push(Math.fround(priceAt(h, base, d, i * 30)));
    var low = Math.min.apply(null, v);
    if (!(Math.max.apply(null, v) > low)) return null;
    var at = -1, most = 0;
    for (i = 0; i < n; i++) {
      if (v[i] !== low || v[(i + n - 1) % n] === low) continue;
      var k = 0;
      while (v[(i + k) % n] === low) k++;
      if (k > most) { most = k; at = i; }
    }
    return [at * 30, (at + most) % n * 30];
  }

  // ---------------------------------------------------------------- a place or a preset

  function departure() { return { set: false, minutes: -1, days: daysOf(0), on: false, climate: false, defrost: false, temp: -1 }; }

  function plan(name, ac, dc, current) {
    return { name: name, ac: ac, dc: dc, current: current, weekday: null, weekend: null, mode: -1, deps: [departure(), departure()],
      lat: '', lon: '', radius: 150, rate: null, hours: hours(), winter: { on: false, summer: 601, winter: 1001, rate: null, hours: hours() }, rest: [] };
  }

  function window(w) { return w ? w[0] + ',' + w[1] : ''; }
  function num(r) { return r === null ? '' : String(r); }
  function clean(name) { return name.replace(/[\r\n]+/g, ' ').replace(/\|/g, '/').trim(); }

  function encodePlan(p) {
    var f = [clean(p.name), p.ac, p.dc, p.current, window(p.weekday), window(p.weekend)];
    p.deps.forEach(function (d) {
      f.push([d.set ? 1 : 0, d.minutes, bits(d.days), d.on ? 1 : 0, d.climate ? 1 : 0, d.defrost ? 1 : 0, d.temp].join(','));
    });
    f.push([p.lat, p.lon, p.radius].join(','), num(p.rate), encodeHours(p.hours), p.mode);
    var w = p.winter;
    if (w.on) f.push(w.summer + ',' + w.winter + ',' + num(w.rate) + ':' + encodeHours(w.hours));
    // whatever a newer version put after these goes back as it was
    if (p.rest.length) { if (!w.on) f.push(''); f = f.concat(p.rest); }
    return f.join('|');
  }

  function price(s) { var r = s === '' ? NaN : Number(s); return r >= 0 && r < 100 ? r : null; }
  function good(day) { var m = Math.floor(day / 100), d = day % 100; return m >= 1 && m <= 12 && d >= 1 && d <= LONG[m - 1]; }

  function decodePlan(line) {
    try {
      var f = line.split('|'), p = plan(f[0], int(f[1]), int(f[2]), int(f[3]));
      function win(s) { if (!s) return null; var x = s.split(','); return [int(x[0]), int(x[1])]; }
      p.weekday = win(f[4]); p.weekend = win(f[5]);
      for (var k = 0; k < 2 && 6 + k < f.length; k++) {
        var x = f[6 + k].split(','), d = p.deps[k];
        d.set = x[0] === '1'; d.minutes = int(x[1]); d.days = daysOf(int(x[2]));
        d.on = x[3] === '1'; d.climate = x[4] === '1'; d.defrost = x[5] === '1';
        if (x.length > 6) { var t = int(x[6]); d.temp = t >= 2 && t <= 36 ? t : -1; }
      }
      if (f.length > 8) { var g = f[8].split(','); p.lat = g[0]; p.lon = g[1]; p.radius = int(g[2]); }   // the position as it's written, never read
      if (f.length > 9) p.rate = price(f[9]);
      if (f.length > 10) p.hours = decodeHours(f[10]);
      if (f.length > 11 && f[11]) { var m = int(f[11]); p.mode = m === 2 || m === 3 ? m : -1; }
      if (f.length > 12) {
        var c = f[12].indexOf(':'), w = c < 0 ? [] : f[12].slice(0, c).split(',');
        if (w.length > 2 && good(Number(w[0])) && good(Number(w[1])) && w[0] !== w[1])
          p.winter = { on: true, summer: int(w[0]), winter: int(w[1]), rate: price(w[2]), hours: decodeHours(f[12].slice(c + 1)) };
      }
      p.rest = f.slice(13);
      return p;
    } catch (e) { return null; }
  }

  function preset(i) {
    return [plan('Daily', 80, 100, 0), plan('Road trip', 100, 100, 0), plan('Battery care', 60, 80, 1), plan('Quiet', 80, 100, 2)][i];
  }
  function place(i) { return plan(i === 0 ? 'Home' : i === 1 ? 'Work' : 'Place ' + (i + 1), i === 1 ? 70 : 80, 100, 0); }
  function elsewhere() { return plan('Anywhere else', 80, 100, 0); }

  // ---------------------------------------------------------------- the whole setup

  /** to start with: what Kilowatch comes with */
  function fresh() {
    return { places: [place(0), place(1)], elsewhere: elsewhere(), presets: [preset(0), null, preset(2), preset(3)], publicRate: null,
      settings: {}, other: [], files: [], from: null, version: '' };
  }

  // the app's settings this page shows, with their types in the file and what the app goes by until they're set;
  // one that isn't in the file stays as the car has it
  var SETTINGS = {
    smartOn: ['B', false], smartFloor: ['I', 30], smartEnough: ['B', false], smartExtra: ['I', 20], smartWarm: ['B', false], smartWarmBelow: ['I', 10], smartWarmTemp: ['I', -1], smartKw: ['F', null],
    chargeEndPopup: ['B', true], plugReminder: ['B', false], plugBelow: ['I', 50], openAtHome: ['B', false], openOnPlug: ['B', false], costAsk: ['B', true],
    keepConditioning: ['B', false], packOwn: ['F', null], driveLog: ['B', true],
    mqttHost: ['S', ''], mqttPort: ['I', 1883], mqttUser: ['S', ''], mqttTopic: ['S', 'kilowatch'], mqttEvery: ['I', 60]
  };

  function setting(s, k) { return s.settings.hasOwnProperty(k) ? s.settings[k] : SETTINGS[k][1]; }

  function readSetting(type, v) {
    if (type === 'B') return v === 'true';
    if (type === 'S') return plain(v);
    var n = Number(v);
    return v.trim() !== '' && isFinite(n) ? n : undefined;
  }

  function plain(v) { return v.replace(/\\([\s\S])/g, function (a, c) { return c === 'n' ? '\n' : c; }); }
  function written(v) { return String(v).replace(/\\/g, '\\\\').replace(/\n/g, '\\n'); }

  /** a backup's files (name -> bytes) as a setup; everything this page doesn't show is kept for writing back */
  function read(files) {
    var dec = new TextDecoder(), info = null, settings = null, s = fresh();
    files.forEach(function (f) {
      if (f[0] === 'info.txt') info = dec.decode(f[1]);
      else if (f[0] === 'settings.txt') settings = dec.decode(f[1]);
      else s.files.push(f);
    });
    if (info === null || info.split('\n')[0] !== 'kilowatch-backup 1') throw new Error("That isn't a Kilowatch backup, or it's from a newer version.");
    var made = /^made (\d+)/m.exec(info), by = /^version (\d.*)$/m.exec(info);
    s.from = made ? Number(made[1]) : 0;
    s.version = by ? by[1].trim() : '';
    var plans = {}, count = 2;
    (settings || '').split('\n').forEach(function (l) {
      var m = /^([^|]*)\|(.)\|([^|]*)\|([\s\S]*)$/.exec(l);
      if (!m) return;
      if (m[1] === 'plans' && m[3] === 'placeCount') count = parseInt(m[4], 10);
      else if (m[1] === 'plans') plans[m[3]] = decodePlan(plain(m[4]));
      else if (m[1] === 'settings' && m[3] === 'publicRate') s.publicRate = price(m[4]);
      else {
        var t = m[1] === 'settings' && SETTINGS.hasOwnProperty(m[3]) ? SETTINGS[m[3]] : null, v = t && t[0] === m[2] ? readSetting(m[2], m[4]) : undefined;
        if (v === undefined) s.other.push(l); else s.settings[m[3]] = v;
      }
    });
    s.places = [];
    for (var i = 0; i < Math.max(0, Math.min(MAX_OWN, count || 0)); i++) s.places.push(plans['place' + i] || place(i));
    s.elsewhere = plans.placeElse || elsewhere();
    for (i = 0; i < 4; i++) s.presets[i] = plans['preset' + i] || (i === 1 ? null : preset(i));
    s.had = [0, 1, 2, 3].map(function (k) { return !!plans['preset' + k]; });
    return s;
  }

  /** another place as Home: the first one, as in the app (Plans.makeHome) */
  function makeHome(s, i) {
    s.places.unshift(s.places.splice(i, 1)[0]);
  }

  /** the setup as a backup's files: [[name, bytes]] */
  function write(s, now) {
    var enc = new TextEncoder(), home = s.places[0], l = [];
    function put(prefs, type, key, v) { l.push(prefs + '|' + type + '|' + key + '|' + written(v)); }
    s.other.forEach(function (x) { if (!(home && home.rate !== null && /^settings\|F\|homeRate\|/.test(x))) l.push(x); });
    if (home && home.rate !== null) put('settings', 'F', 'homeRate', home.rate);   // versions before 0.2.3 go by it
    if (s.publicRate !== null) put('settings', 'F', 'publicRate', s.publicRate);
    Object.keys(SETTINGS).forEach(function (k) { if (s.settings.hasOwnProperty(k) && s.settings[k] !== null) put('settings', SETTINGS[k][0], k, s.settings[k]); });
    put('plans', 'I', 'placeCount', s.places.length);
    s.places.forEach(function (p, i) { put('plans', 'S', 'place' + i, encodePlan(p)); });
    put('plans', 'S', 'placeElse', encodePlan(s.elsewhere));
    s.presets.forEach(function (p, i) {   // as they came: not written, so the app's own go on
      if (p && (s.had && s.had[i] || encodePlan(p) !== encodePlan(preset(i)))) put('plans', 'S', 'preset' + i, encodePlan(p));
    });
    return [['info.txt', enc.encode('kilowatch-backup 1\nmade ' + now.getTime() + '\nversion ' + (s.version || 'setup page') + '\nneeds ' + needs(s).version + '\n')],
      ['settings.txt', enc.encode(l.join('\n') + '\n')]].concat(s.files);
  }

  /** the oldest Kilowatch that knows everything in it, and what an older one would leave out */
  function needs(s) {
    var what = [], all = s.places.concat([s.elsewhere]);
    if (all.some(function (p) { return p.winter.on; })) what.push('winter prices');
    if (all.some(function (p) { return p.hours.on && p.hours.holidays || p.winter.on && p.winter.hours.on && p.winter.hours.holidays; })) what.push('holidays');
    if (setting(s, 'openAtHome')) what.push('opening at home');
    if (setting(s, 'keepConditioning')) what.push('keeping Battery Conditioning on');
    if (s.settings.costAsk === false) what.push('not asking what a charge costs');
    return { version: what.length ? '0.2.3' : '0.2.0', what: what };
  }

  /** is version a older than b; a beta counts as its release, as it has what the release has */
  function older(a, b) {
    a = a.split('-')[0].split('.').map(Number); b = b.split('-')[0].split('.').map(Number);
    for (var i = 0; i < 3; i++) if ((a[i] || 0) !== (b[i] || 0)) return (a[i] || 0) < (b[i] || 0);
    return false;
  }

  // ---------------------------------------------------------------- positions

  /** a position from what people have at hand: "40.7128, -74.0060", or a link from Google Maps, Apple Maps or OpenStreetMap; null when there's none in it */
  function point(text) {
    var n = '(-?\\d{1,3}(?:\\.\\d+)?)', t = text.trim(), m;
    try { t = decodeURIComponent(t); } catch (e) { /* as it is */ }
    // a link to a place has the place's own position (!3d !4d) besides the middle of the map (@)
    m = /^https?:/.test(t) ? new RegExp('!3d' + n + '!4d' + n).exec(t) || new RegExp('[?&](?:q|ll|query|destination|coordinate)=(?:loc:)?' + n + ',\\+?\\s*' + n).exec(t)
        || new RegExp('mlat=' + n + '&mlon=' + n).exec(t) || new RegExp('@' + n + ',' + n).exec(t) || new RegExp('#map=\\d+(?:\\.\\d+)?/' + n + '/' + n).exec(t)
      : new RegExp('^\\(?' + n + '\\s*[, ]\\s*' + n + '\\)?$').exec(t);
    if (!m) return null;
    var lat = Number(m[1]), lon = Number(m[2]);
    return Math.abs(lat) <= 90 && Math.abs(lon) <= 180 && (lat || lon) ? { lat: lat, lon: lon } : null;
  }

  function hasSpot(p) { return p.lat !== '' && p.lon !== ''; }

  /** metres between two points, as core/Geofence */
  function meters(a, b) {
    var k = Math.PI / 180, dp = (b.lat - a.lat) * k, dl = (b.lon - a.lon) * k;
    var h = Math.pow(Math.sin(dp / 2), 2) + Math.cos(a.lat * k) * Math.cos(b.lat * k) * Math.pow(Math.sin(dl / 2), 2);
    return 2 * 6371008.8 * Math.asin(Math.min(1, Math.sqrt(h)));
  }

  /** the other places whose area reaches into this one's */
  function overlaps(s, p) {
    return !hasSpot(p) ? [] : s.places.filter(function (x) { return x !== p && hasSpot(x) && meters({ lat: +x.lat, lon: +x.lon }, { lat: +p.lat, lon: +p.lon }) < x.radius + p.radius; });
  }

  /** the name the app looks for: it takes the newest by the date in it */
  function fileName(now) {
    function two(n) { return (n < 10 ? '0' : '') + n; }
    return 'kilowatch-' + now.getFullYear() + two(now.getMonth() + 1) + two(now.getDate()) + '-' + two(now.getHours()) + two(now.getMinutes()) + two(now.getSeconds()) + '.zip';
  }

  // ---------------------------------------------------------------- zip

  var table = null;
  function crc32(b) {
    if (!table) {
      table = new Uint32Array(256);
      for (var n = 0; n < 256; n++) { var c = n; for (var k = 0; k < 8; k++) c = c & 1 ? 0xEDB88320 ^ (c >>> 1) : c >>> 1; table[n] = c >>> 0; }
    }
    var crc = 0xFFFFFFFF;
    for (var i = 0; i < b.length; i++) crc = table[(crc ^ b[i]) & 255] ^ (crc >>> 8);
    return (crc ^ 0xFFFFFFFF) >>> 0;
  }

  function inflate(b) {
    var s = new Blob([b]).stream().pipeThrough(new DecompressionStream('deflate-raw'));
    return new Response(s).arrayBuffer().then(function (a) { return new Uint8Array(a); });
  }

  /** [[name, bytes]] of a zip, each checked against its sum */
  function unzip(b) {
    var bad = new Error("The file is damaged or isn't a zip.");
    var v = new DataView(b.buffer, b.byteOffset, b.byteLength), e = b.length - 22, dec = new TextDecoder();
    while (e >= 0 && v.getUint32(e, true) !== 0x06054b50) e--;
    if (e < 0) return Promise.reject(bad);
    var n = v.getUint16(e + 10, true), at = v.getUint32(e + 16, true), all = [], total = 0;
    if (n > 200) return Promise.reject(bad);
    try {
      for (var i = 0; i < n; i++) {
        if (v.getUint32(at, true) !== 0x02014b50) throw bad;
        var how = v.getUint16(at + 10, true), sum = v.getUint32(at + 16, true), size = v.getUint32(at + 20, true), full = v.getUint32(at + 24, true);
        var nl = v.getUint16(at + 28, true), l = v.getUint32(at + 42, true), name = dec.decode(b.subarray(at + 46, at + 46 + nl));
        var from = l + 30 + v.getUint16(l + 26, true) + v.getUint16(l + 28, true);
        if (how !== 0 && how !== 8 || (total += full) > 40 << 20 || from + size > b.length) throw bad;
        all.push(one(name, b.slice(from, from + size), how, sum));
        at += 46 + nl + v.getUint16(at + 30, true) + v.getUint16(at + 32, true);
      }
    } catch (x) { return Promise.reject(bad); }
    function one(name, data, how, sum) {
      return Promise.resolve(how ? inflate(data) : data).then(function (d) { if (crc32(d) !== sum) throw bad; return [name, d]; }, function () { throw bad; });
    }
    return Promise.all(all);
  }

  /** a zip of [[name, bytes]], stored */
  function zip(files, d) {
    var enc = new TextEncoder(), parts = [], central = [], at = 0;
    var t = d.getHours() << 11 | d.getMinutes() << 5 | d.getSeconds() >> 1, day = Math.max(0, d.getFullYear() - 1980) << 9 | (d.getMonth() + 1) << 5 | d.getDate();
    function head(n) { return new DataView(new ArrayBuffer(n)); }
    files.forEach(function (f) {
      var name = enc.encode(f[0]), data = f[1], crc = crc32(data), l = head(30), c = head(46);
      l.setUint32(0, 0x04034b50, true); l.setUint16(4, 20, true);
      c.setUint32(0, 0x02014b50, true); c.setUint16(4, 20, true); c.setUint16(6, 20, true);
      [[l, 10], [c, 12]].forEach(function (x) {
        var v = x[0], o = x[1];
        v.setUint16(o, t, true); v.setUint16(o + 2, day, true); v.setUint32(o + 4, crc, true);
        v.setUint32(o + 8, data.length, true); v.setUint32(o + 12, data.length, true); v.setUint16(o + 16, name.length, true);
      });
      c.setUint32(42, at, true);
      parts.push(new Uint8Array(l.buffer), name, data);
      central.push(new Uint8Array(c.buffer), name);
      at += 30 + name.length + data.length;
    });
    var size = central.reduce(function (n, b) { return n + b.length; }, 0), e = head(22);
    e.setUint32(0, 0x06054b50, true); e.setUint16(8, files.length, true); e.setUint16(10, files.length, true);
    e.setUint32(12, size, true); e.setUint32(16, at, true);
    return parts.concat(central, [new Uint8Array(e.buffer)]);
  }

  // ---------------------------------------------------------------- words

  function clock(m) { var h = Math.floor(m / 60) % 24, x = m % 60; return (h % 12 || 12) + ':' + (x < 10 ? '0' : '') + x + (h < 12 ? ' AM' : ' PM'); }

  /** a price as typed, in dollars: 2 and up is cents, as in the app (TimeOfUse.typedRate); null when it isn't one */
  function typed(v) {
    v = v.trim().replace(/^\$/, '').replace(',', '.');
    if (!/^(\d+\.?\d*|\.\d+)$/.test(v)) return null;
    var r = Number(v);
    if (r >= 2) r = Math.round(r * 1000) / 100000;
    return r < 2 ? r : null;
  }

  function money(r) { return r <= 0 ? 'Free' : '$' + r.toFixed(Math.round(r * 1000) % 10 === 0 ? 2 : 3); }

  root.Setup = { MAX_OWN: MAX_OWN, MAX_TIMES: MAX_TIMES, CANADA: CANADA, DAYS: DAYS, MONTHS: MONTHS, LONG: LONG, US: US, CA: CA, US_USUAL: US_USUAL, CA_USUAL: CA_USUAL,
    fresh: fresh, plan: plan, place: place, preset: preset, departure: departure, time: time, hours: hours, priceAt: priceAt, cheapest: cheapest,
    SETTINGS: SETTINGS, setting: setting, needs: needs, makeHome: makeHome, older: older, point: point, hasSpot: hasSpot, meters: meters, overlaps: overlaps,
    encodePlan: encodePlan, decodePlan: decodePlan, read: read, write: write, zip: zip, unzip: unzip, fileName: fileName, clock: clock, typed: typed, money: money };
})(typeof module === 'object' && module.exports ? module.exports : window);
