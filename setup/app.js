// The page: what's shown is made new from the setup after each change (S.fresh / S.read). Names are only ever set as text.
(function () {
  'use strict';
  var S = window.Setup, $ = function (id) { return document.getElementById(id); };
  var s = null, at = { kind: 'place', i: 0 }, season = 0, changed = false, saved = '', map = null;

  function el(tag, props, kids) {
    var e = document.createElement(tag);
    Object.keys(props || {}).forEach(function (k) {
      var v = props[k];
      if (k === 'text') e.textContent = v;
      else if (k.slice(0, 2) === 'on') e.addEventListener(k.slice(2), v);
      else if (v === true) e.setAttribute(k, '');
      else if (v !== false && v !== null && v !== undefined) e.setAttribute(k, v);
    });
    (kids || []).forEach(function (x) { if (x) e.appendChild(typeof x === 'string' ? document.createTextNode(x) : x); });
    return e;
  }

  // ---------------------------------------------------------------- small controls

  /** a change: the page again, with the focus where it was */
  function touch(quiet) {
    changed = true;
    if (!quiet) draw(); else status();
  }

  function button(text, on, cls, more) {
    var p = { type: 'button', text: text, 'class': cls || null, onclick: on };
    Object.keys(more || {}).forEach(function (k) { p[k] = more[k]; });
    return el('button', p);
  }

  function seg(name, words, now, pick) {
    return el('div', { 'class': 'seg', role: 'group', 'aria-label': name }, words.map(function (w, i) {
      return button(w, function () { pick(i); touch(); }, null, { 'aria-pressed': String(i === now), id: 'k-' + name + i });
    }));
  }

  function tick(text, on, set, id) {
    return el('label', { 'class': 'tick' }, [el('input', { type: 'checkbox', id: id, checked: on, onchange: function (e) { set(e.target.checked); touch(); } }), el('span', { text: text })]);
  }

  /** a time of day: every step minutes, and the one it has if that's between two */
  function clock(name, now, step, set, id) {
    var o = [];
    for (var m = 0; m < 1440; m += step) o.push(m);
    if (o.indexOf(now) < 0) { o.push(now); o.sort(function (a, b) { return a - b; }); }
    return pick(name, o.map(function (m) { return [m, S.clock(m)]; }), now, set, id);
  }

  function pick(name, list, now, set, id) {
    var b = el('select', { 'aria-label': name, id: id, onchange: function (e) { set(Number(e.target.value)); touch(); } }, list.map(function (x) {
      return el('option', { value: x[0], text: x[1] });
    }));
    b.value = String(now);
    return b;
  }

  function days(name, list, id) {
    return el('div', { 'class': 'days', role: 'group', 'aria-label': name }, S.DAYS.map(function (d, i) {
      return button(d, function () { list[i] = !list[i]; touch(); }, null, { 'aria-pressed': String(list[i]), id: id + i });
    }));
  }

  /** a price in dollars; empty is null, for "none" */
  function price(name, now, empty, set, id) {
    return el('input', { type: 'text', inputmode: 'decimal', 'class': 'price', 'aria-label': name, id: id, placeholder: empty, value: now === null ? '' : now.toFixed(Math.round(now * 1000) % 10 ? 3 : 2),
      oninput: function (e) {
        var v = e.target.value, r = S.typed(v), none = !v.trim() && empty !== null;
        e.target.classList.toggle('bad', r === null && !none);
        if (r !== null || none) { set(none ? null : r); changed = true; } 
        status();
      },
      onchange: function () { if (!this.classList.contains('bad')) draw(); } });
  }

  function limit(name, p, k, id) {
    var out = el('output', { text: p[k] + '%' });
    return el('label', { 'class': 'limit' }, [el('span', { text: name }), el('input', { type: 'range', min: 50, max: 100, step: 1, value: p[k], id: id, 'aria-label': name,
      oninput: function (e) { p[k] = Number(e.target.value); out.textContent = p[k] + '%'; touch(true); } }), out]);
  }

  function part(title, right, kids) { return el('section', { 'class': 'part' }, [el('header', {}, [el('h2', { text: title }), right])].concat(kids)); }
  function field(name, x) { return el('div', { 'class': 'field' }, [el('span', { 'class': 'label', text: name }), x]); }
  function note(t) { return el('p', { 'class': 'note', text: t }); }

  // ---------------------------------------------------------------- a place

  function charging(p) {
    return part('Charging', null, [limit('AC limit', p, 'ac', 'ac'), limit('Fast charging limit', p, 'dc', 'dc'),
      field('AC charging current', seg('current', ['100%', '90%', '60%'], p.current, function (i) { p.current = i; }))]);
  }

  /** the week as bars, each colored by its price and saying it */
  function week(h, base) {
    var rows = S.DAYS.map(function (d, i) {
      var runs = [];
      for (var m = 0; m < 1440; m += 30) {
        var r = S.priceAt(h, base, i, m), l = runs[runs.length - 1];
        if (l && l.r === r) l.n++; else runs.push({ r: r, n: 1, m: m });
      }
      return runs;
    });
    var all = [];
    rows.forEach(function (r) { r.forEach(function (x) { if (all.indexOf(x.r) < 0) all.push(x.r); }); });
    all.sort(function (a, b) { return a - b; });
    var color = function (r) { return 'c' + (all.length < 2 ? 2 : Math.round(all.indexOf(r) * 4 / (all.length - 1))); };
    var kids = [];
    rows.forEach(function (runs, i) {
      kids.push(el('span', { text: S.DAYS[i] }));
      kids.push(el('div', { 'class': 'bar', role: 'img', 'aria-label': S.DAYS[i] + ': ' + runs.map(function (x) { return S.money(x.r) + ' from ' + S.clock(x.m); }).join(', ') }, runs.map(function (x) {
        return el('span', { 'class': color(x.r), style: 'width:' + x.n / 0.48 + '%', title: S.clock(x.m) + ' to ' + S.clock((x.m + x.n * 30) % 1440) + ': ' + S.money(x.r), text: x.n >= 4 ? S.money(x.r) : '' });
      })));
    });
    kids.push(el('div', { 'class': 'hours', 'aria-hidden': 'true' }, ['12 AM', '6 AM', '12 PM', '6 PM', '12 AM'].map(function (t) { return el('span', { text: t }); })));
    return el('div', { 'class': 'week' }, kids);
  }

  function holidays(p) {
    var h = p.hours, set = h.holidays, ca = (set & S.CANADA) !== 0;
    function put(v) { p.hours.holidays = p.winter.hours.holidays = v; }   // the same ones all year, as in the app
    var kids = [tick('Holidays have Sunday\u2019s prices', set !== 0, function (on) { put(on ? S.US_USUAL : 0); }, 'holidays')];
    if (set) {
      kids.push(seg('Country', ['US', 'Canada'], ca ? 1 : 0, function (i) { put(i ? S.CA_USUAL : S.US_USUAL); }));
      kids.push(el('div', { 'class': 'holidays' }, (ca ? S.CA : S.US).map(function (n, i) { return tick(n, (set >> i & 1) === 1, function (on) { put(on ? p.hours.holidays | 1 << i : p.hours.holidays & ~(1 << i)); }, 'holiday' + i); })));
    }
    return el('div', { 'class': 'group' }, kids);
  }

  function day(name, w, k, id) {
    var m = Math.floor(w[k] / 100), d = w[k] % 100, list = [];
    for (var i = 1; i <= S.LONG[m - 1]; i++) list.push([i, String(i)]);
    return field(name, el('span', { 'class': 'field' }, [
      pick(name + ', month', S.MONTHS.map(function (t, i) { return [i + 1, t]; }), m, function (v) { w[k] = v * 100 + Math.min(d, S.LONG[v - 1]); }, id + 'm'),
      pick(name + ', day', list, d, function (v) { w[k] = m * 100 + v; }, id + 'd')]));
  }

  function cost(p, home) {
    var w = p.winter, cold = w.on && season === 1, own = cold ? w : p, h = own.hours, usual = own.rate === null ? 0.17 : own.rate;
    var kids = [];
    if (w.on) {
      kids.push(el('div', { 'class': 'row' }, [day('Summer from', w, 'summer', 'su'), day('Winter from', w, 'winter', 'wi')]));
      if (w.summer === w.winter) kids.push(el('p', { 'class': 'said', text: 'Summer and winter need different first days.' }));
      kids.push(seg('Prices for', ['Summer', 'Winter'], season, function (i) { season = i; }));
    }
    kids.push(el('div', { 'class': 'row' }, [field(h.on ? 'Usual price, $ per kWh' : 'Price, $ per kWh', price('Usual price, dollars per kWh', own.rate, home ? '0.17' : 'as Home', function (r) { own.rate = r; }, 'rate')), note('0 is free')]));
    kids.push(tick('Other prices at certain hours', h.on, function (on) { h.on = on; }, 'tou'));
    if (h.on) {
      kids.push(el('div', { 'class': 'times' }, h.times.map(function (t, i) {
        return el('div', { 'class': 'time' }, [
          clock('From', t.start, 30, function (m) { t.start = m; }, 'from' + i), el('span', { text: 'to' }), clock('To', t.end, 30, function (m) { t.end = m; }, 'to' + i),
          el('span', { 'class': 'cost' }, [el('span', { text: '$' }), price('Price in these hours, dollars per kWh', t.rate, null, function (r) { t.rate = r; }, 'cost' + i)]),
          days('Days', t.days, 'day' + i + '-'),
          h.times.length > 1 ? button('Remove', function () { h.times.splice(i, 1); touch(); }, 'plain', { 'aria-label': 'Remove ' + S.clock(t.start) + ' to ' + S.clock(t.end) }) : null]);
      })));
      if (h.times.length < S.MAX_TIMES) kids.push(el('div', {}, [button('+ Add hours', function () {
        var l = h.times[h.times.length - 1];
        h.times.push(S.time(l.end, (l.end + 180) % 1440, l.rate, l.days.slice()));
        touch();
      }, null, { id: 'add-time' })]));
      kids.push(week(h, usual));
      kids.push(note('Everything outside those hours is the usual price. Where two overlap, the first one counts. The same start and end is the whole day.'));
      kids.push(holidays(p));
    }
    var right = button(w.on ? 'Same all year' : 'Different in winter', function () {
      if (w.on) { if (season === 1) { p.rate = w.rate; p.hours = w.hours; } w.on = false; season = 0; }
      else { w.on = true; w.rate = p.rate; w.hours = JSON.parse(JSON.stringify(p.hours)); season = 0; }
      touch();
    }, null, { id: 'winter' });
    return part('Cost', right, kids);
  }

  function offPeak(p, elsewhere) {
    var on = p.weekday !== null, now = p.winter.on && season === 1 ? p.winter : p;
    var cheap = elsewhere ? null : S.cheapest(now.hours, now.rate === null ? 0.17 : now.rate);
    var kids = [tick('Set them here', on, function (v) {
      if (!v) { p.weekday = p.weekend = null; p.mode = -1; return; }
      p.weekday = cheap ? cheap[0].slice() : [1380, 420]; p.weekend = cheap ? cheap[1].slice() : [1380, 420];
    }, 'off-peak')];
    if (!on) kids.push(note('The car keeps the hours it has.'));
    else {
      [['Weekdays', p.weekday], ['Weekends', p.weekend]].forEach(function (x, k) {
        kids.push(field(x[0], el('span', { 'class': 'field' }, [clock(x[0] + ' from', x[1][0], 30, function (m) { x[1][0] = m; }, 'op' + k + 'a'), el('span', { text: 'to' }), clock(x[0] + ' to', x[1][1], 30, function (m) { x[1][1] = m; }, 'op' + k + 'b')])));
      });
      if (cheap && (String(cheap[0]) !== String(p.weekday) || String(cheap[1]) !== String(p.weekend)))
        kids.push(el('div', {}, [button('Use the cheapest hours', function () { p.weekday = cheap[0].slice(); p.weekend = cheap[1].slice(); touch(); }, null, { id: 'cheapest' })]));
      kids.push(field('Option', seg('Option', ['As the car has it', 'Prioritize off-peak', 'Off-peak only'], p.mode < 0 ? 0 : p.mode - 1, function (i) { p.mode = i ? i + 1 : -1; })));
      kids.push(note('Off-peak charging has to be on in the car\u2019s own settings. The car has one stretch for weekdays and one for weekends.'));
    }
    return part('Off-peak charging', null, kids);
  }

  function departures(p) {
    var on = p.deps[0].set, temps = [[-1, 'The car\u2019s']];
    for (var t = 2; t <= 36; t++) temps.push([t, (t + 56) + '\u00b0F / ' + ((30 + t - 2) / 2) + '\u00b0C']);
    var kids = [tick('Set them here', on, function (v) {
      p.deps = [0, 1].map(function (k) { var d = S.departure(); if (v) { d.set = true; d.minutes = 450; d.on = k === 0; if (k === 0) d.days = [true, true, true, true, true, false, false]; } return d; });
    }, 'dep')];
    if (!on) kids.push(note('The car keeps the departures it has.'));
    else p.deps.forEach(function (d, k) {
      kids.push(tick('Departure ' + (k + 1), d.on, function (v) { d.on = v; if (d.minutes < 0) d.minutes = 450; }, 'dep' + k));
      if (!d.on) return;
      kids.push(el('div', { 'class': 'time' }, [clock('Leave at', d.minutes < 0 ? 450 : d.minutes, 10, function (m) { d.minutes = m; }, 'at' + k), days('Days', d.days, 'dd' + k + '-'),
        tick('Climate', d.climate, function (v) { d.climate = v; }, 'cl' + k), d.climate ? pick('Climate temperature', temps, d.temp, function (v) { d.temp = v; }, 'te' + k) : null,
        tick('Defrost', d.defrost, function (v) { d.defrost = v; }, 'df' + k)]));
    });
    return part('Departures', null, kids);
  }

  // ---------------------------------------------------------------- where a place is

  function put(p, at) { p.lat = at.lat.toFixed(6); p.lon = at.lon.toFixed(6); }

  function spot(p) {
    var has = S.hasSpot(p), kids = [];
    kids.push(note(has ? 'Kilowatch sends this place\u2019s settings when you arrive inside this circle.'
      : 'Choose it here, or in the car: park there and tap Save this spot (Plan > Edit). A location the car already has for a place with this name is kept.'));
    var box = el('input', { type: 'text', id: 'where', value: has ? p.lat + ', ' + p.lon : '', placeholder: '40.12345, -74.12345', 'aria-label': 'Location: coordinates or a map link', autocomplete: 'off', spellcheck: 'false',
      onchange: function () {
        var t = this.value.trim(), x = S.point(t);
        if (!t) { p.lat = p.lon = ''; touch(); }
        else if (x) { put(p, x); touch(); if (map) map.show(p, true); }
        else { this.classList.add('bad'); $('where-said').textContent = /goo\.gl|maps\.app/.test(t) ? 'A short link doesn\u2019t say where it is. Open it, and copy the long address from the browser.' : 'No position in that. In Google Maps on a computer, right-click the place and click the numbers to copy them.'; status(); }
      } });
    kids.push(el('div', { 'class': 'row' }, [field('Coordinates or map link', box), has ? button('Clear', function () { p.lat = p.lon = ''; touch(); }, 'plain', { id: 'where-clear' }) : null]));
    kids.push(el('p', { 'class': 'said', id: 'where-said', role: 'status' }));
    if (has) {
      var out = el('output', { text: p.radius + ' m' }), feet = function () { return p.radius + ' m \u00b7 ' + Math.round(p.radius * 3.281 / 10) * 10 + ' ft'; };
      out.textContent = feet();
      kids.push(el('label', { 'class': 'limit wide' }, [el('span', { text: 'Radius' }), el('input', { type: 'range', min: 50, max: 1000, step: 50, value: p.radius, id: 'radius', 'aria-label': 'Radius in metres',
        oninput: function (e) { p.radius = Number(e.target.value); out.textContent = feet(); if (map) map.show(p); touch(true); }, onchange: function () { draw(); } }), out]));
      if (p.radius < 100) kids.push(note('Under 100 m, arrivals can be missed where the GPS signal is weak.'));
      var near = S.overlaps(s, p);
      if (near.length) kids.push(el('p', { 'class': 'said', text: 'Overlaps ' + near.map(function (x) { return x.name; }).join(', ') + ': the car goes by the one it reaches first. Make the circles smaller.' }));
    }
    if (map) kids.push(map.box);
    else kids.push(el('div', { 'class': 'row' }, [button(has ? 'Show on a map' : 'Choose on a map', function () { map = theMap(); draw(); }, null, { id: 'map' }),
      el('span', { 'class': 'note', text: 'The map comes from OpenStreetMap, which sees the area you look at. Without it, nothing leaves this page.' })]));
    return part('Location', null, kids);
  }

  /** one map for all places, made the first time it's asked for: nothing is fetched before that */
  function theMap() {
    var L = window.L, view = el('div', { 'class': 'map', id: 'view' }), said = el('p', { 'class': 'said', role: 'status' }), list = el('div', { 'class': 'found' }), found = {}, last = 0, now = null;
    var q = el('input', { type: 'text', id: 'search', placeholder: 'Town, street or business', 'aria-label': 'Find a town, street or business on the map', onkeydown: function (e) { if (e.key === 'Enter') find(); } });
    var box = el('div', { 'class': 'group' }, [el('div', { 'class': 'field' }, [q, button('Find', find)]), list, said, view,
      note('Click where the car parks, or drag the marker. For your home, search for the street and click your house: OpenStreetMap asks not to be sent private details.')]);
    var m = L.map(view, { center: [39.5, -96], zoom: 4 }), dot = null, circle = null, others = L.layerGroup().addTo(m), failed = 0, ok = false;
    m.attributionControl.setPrefix('<a href="https://leafletjs.com">Leaflet</a>');
    L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', { maxZoom: 19, attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors' })
      .on('tileload', function () { ok = true; if (failed) { failed = 0; said.textContent = ''; } })
      .on('tileerror', function () { if (!ok && ++failed === 3) said.textContent = 'The map didn\u2019t load. Check your internet connection, or type the coordinates above.'
        + (location.protocol === 'file:' ? ' It doesn\u2019t work in a copy of this page opened from your computer.' : ''); }).addTo(m);
    m.on('click', function (e) { if (now) { put(now, S.point(e.latlng.wrap().lat.toFixed(6) + ',' + e.latlng.wrap().lng.toFixed(6))); touch(); } });

    function find() {
      var t = q.value.trim(), key = t.toLowerCase();
      list.replaceChildren(); said.textContent = '';
      if (!t) return;
      var x = S.point(t);
      if (x) { m.setView([x.lat, x.lon], 17); return; }
      if (found[key]) { choose(found[key]); return; }
      if (Date.now() - last < 1100) { setTimeout(find, 1100); return; }   // one a second at most, by its rules
      last = Date.now();
      fetch('https://nominatim.openstreetmap.org/search?format=jsonv2&limit=5&q=' + encodeURIComponent(t)).then(function (r) { if (!r.ok) throw new Error(); return r.json(); })
        .then(function (r) { found[key] = r; choose(r); }).catch(function () { said.textContent = 'The search didn\u2019t work. Move the map by hand, or type the coordinates above.'; });
    }
    function choose(r) {
      if (!r.length) { said.textContent = 'Nothing found. Try the street and town.'; return; }
      var go = function (x) { var b = (x.boundingbox || []).map(Number); if (b.length === 4 && b.every(isFinite)) m.fitBounds([[b[0], b[2]], [b[1], b[3]]], { maxZoom: 17 }); else m.setView([+x.lat, +x.lon], 16); };
      go(r[0]);
      if (r.length > 1) list.replaceChildren.apply(list, r.map(function (x) { return button(String(x.display_name), function () { go(x); }, 'plain'); }));
    }
    return { box: box, show: function (p, move) {
      var other = now !== p;
      now = p;
      m.invalidateSize({ animate: false });
      if (other) { list.replaceChildren(); q.value = ''; }
      others.clearLayers();
      s.places.forEach(function (x) { if (x !== p && S.hasSpot(x)) L.circle([+x.lat, +x.lon], { radius: x.radius, color: '#667788', weight: 2, interactive: false }).addTo(others); });
      if (dot) { dot.remove(); circle.remove(); dot = circle = null; }
      if (!S.hasSpot(p)) {
        var near = s.places.filter(S.hasSpot)[0];
        if (other && near) m.setView([+near.lat, +near.lon], 12);
        return;
      }
      var c = [+p.lat, +p.lon];
      circle = L.circle(c, { radius: p.radius, color: '#0a7ea4', weight: 3, fillOpacity: 0.18, interactive: false }).addTo(m);
      dot = L.marker(c, { draggable: true, keyboard: true, title: p.name, alt: 'Location of ' + p.name, icon: L.divIcon({ className: 'dot', iconSize: [26, 26] }) }).addTo(m);
      dot.on('drag', function () { circle.setLatLng(dot.getLatLng()); }).on('dragend', function () { var l = dot.getLatLng().wrap(); put(p, { lat: l.lat, lon: l.lng }); touch(); });
      if (other || move) m.fitBounds(circle.getBounds(), { maxZoom: 17, padding: [40, 40], animate: false });
    } };
  }

  function name(p, what) {
    return el('input', { type: 'text', value: p.name, maxlength: 30, id: 'called', 'aria-label': what, oninput: function (e) { p.name = e.target.value; changed = true; list(); status(); } });
  }

  function placePage(p, i) {
    var other = i < 0;
    var head = el('div', { 'class': 'head' }, other ? [el('h2', { text: p.name })] : [name(p, 'Name of this place'), i === 0 ? el('span', { 'class': 'note', text: 'Your home' }) : button('Set as home', function () {
      S.makeHome(s, i); at = { kind: 'place', i: 0 }; touch();
      if (s.settings.smartKw) window.alert('Your home charger is set to ' + s.settings.smartKw + ' kW. If the one at ' + p.name + ' is different, change it under Settings.');
    }, 'plain', { id: 'home' }), i === 0 ? null : button('Delete', function () {
      if (!window.confirm('Delete ' + (p.name || 'this place') + '?')) return;
      s.places.splice(i, 1);
      at = s.places.length ? { kind: 'place', i: Math.max(0, i - 1) } : { kind: 'else' };
      touch();
    }, 'plain')]);
    return [head, other ? el('p', { 'class': 'note', style: 'margin-bottom:18px', text: 'Used when you plug in away from your places.' }) : null, other ? null : spot(p), charging(p), other ? null : cost(p, i === 0), offPeak(p, other), departures(p)];
  }

  // ---------------------------------------------------------------- presets and prices

  function presetsPage() {
    var kids = [el('div', { 'class': 'head' }, [el('h2', { text: 'Presets' })]), el('p', { 'class': 'note', style: 'margin-bottom:18px', text: 'The buttons on the Plan page: limits and current with one tap.' })];
    s.presets.forEach(function (p, i) {
      if (!p) return;
      var first = S.preset(i);
      kids.push(el('section', { 'class': 'part' }, [el('header', {}, [el('input', { type: 'text', value: p.name, maxlength: 30, 'aria-label': 'Name of preset ' + (i + 1), id: 'pn' + i, oninput: function (e) { p.name = e.target.value; touch(true); } }),
        S.encodePlan(p) !== S.encodePlan(first) ? button('Reset', function () { s.presets[i] = first; touch(); }, 'plain', { 'aria-label': 'Reset ' + first.name }) : null]),
        limit('AC limit', p, 'ac', 'pa' + i), limit('Fast charging limit', p, 'dc', 'pd' + i), field('AC charging current', seg('current of ' + first.name, ['100%', '90%', '60%'], p.current, function (v) { p.current = v; }))]));
    });
    return kids;
  }

  // ---------------------------------------------------------------- the app's settings

  function flip(text, k) { return tick(text, S.setting(s, k), function (on) { s.settings[k] = on; }, 'set-' + k); }

  /** a number or some words; empty: taken out of the file, so the app goes by its own */
  function typed(name, k, hint, read) {
    var v = s.settings[k];
    return field(name, el('input', { type: 'text', id: 'set-' + k, 'class': SHORT[k] ? 'price' : null, 'aria-label': name, placeholder: hint, value: v === undefined || v === null ? '' : String(v), autocomplete: 'off', spellcheck: 'false',
      oninput: function (e) {
        var t = e.target.value.trim(), r = t ? read(t) : null;
        e.target.classList.toggle('bad', !!t && r === null);
        if (!t) delete s.settings[k]; else if (r !== null) s.settings[k] = r;
        changed = true; status();
      } }));
  }
  var SHORT = { smartKw: 1, packOwn: 1, mqttPort: 1, mqttEvery: 1 };
  function between(a, b, whole) { return function (t) { var n = Number(t.replace(',', '.').replace(/ *kwh?$/i, '')); return n >= a && n <= b && (!whole || n === Math.floor(n)) ? n : null; }; }
  function words(t) { return t; }

  function percent(name, k, min, max, id) {
    var out = el('output', { text: S.setting(s, k) + '%' });
    return el('label', { 'class': 'limit' }, [el('span', { text: name }), el('input', { type: 'range', min: min, max: max, step: 5, value: S.setting(s, k), id: 'set-' + k, 'aria-label': name,
      oninput: function (e) { s.settings[k] = Number(e.target.value); out.textContent = s.settings[k] + '%'; touch(true); } }), out]);
  }

  function settingsPage() {
    var g = function (k) { return S.setting(s, k); }, extras = [20, 30, 40], cold = [10, 0, 99], temps = [[-1, 'The car\u2019s']];
    for (var t = 2; t <= 36; t++) temps.push([t, (t + 56) + '\u00b0F / ' + ((30 + t - 2) / 2) + '\u00b0C']);
    return [el('div', { 'class': 'head' }, [el('h2', { text: 'Settings' })]), el('p', { 'class': 'note', style: 'margin-bottom:18px', text: 'What you leave alone here stays as it is in the car.' }),
      part('Battery Conditioning', null, [flip('Keep the car\u2019s Battery Conditioning setting on', 'keepConditioning'), note('Bluelink or Kia Connect may turn it off. Kilowatch turns it back on at the next drive.')]),
      part('Smart charging', null, [
        flip('Ready just in time: finish shortly before you usually leave Home', 'smartOn'), g('smartOn') ? percent('Don\u2019t hold back below', 'smartFloor', 30, 80) : null,
        flip('Just enough for tomorrow: charge what that day usually takes, plus some spare', 'smartEnough'),
        g('smartEnough') ? field('Spare', seg('Spare', ['+20%', '+30%', '+40%'], extras.indexOf(g('smartExtra')), function (i) { s.settings.smartExtra = extras[i]; })) : null,
        flip('Warm the car before I leave', 'smartWarm'),
        g('smartWarm') ? field('When it\u2019s this cold', seg('When it is this cold', ['Below 50\u00b0F / 10\u00b0C', 'Below 32\u00b0F / 0\u00b0C', 'Always'], cold.indexOf(g('smartWarmBelow')), function (i) { s.settings.smartWarmBelow = cold[i]; })) : null,
        g('smartWarm') ? field('Warm to', pick('Warm to', temps, g('smartWarmTemp'), function (v) { s.settings.smartWarmTemp = v; }, 'warm-to')) : null,
        g('smartOn') || g('smartEnough') ? typed('Home charger, kW', 'smartKw', 'learned', between(1, 22)) : null,
        note('It learns from your charges for a week or two first, and needs Home\u2019s location.')].filter(Boolean)),
      part('Pop-ups and opening', null, [flip('Say when a charge ends', 'chargeEndPopup'), flip('Remind me to plug in when I arrive', 'plugReminder'), g('plugReminder') ? percent('Below', 'plugBelow', 10, 100) : null,
        flip('Open Kilowatch when I park at home', 'openAtHome'), flip('Open Kilowatch when I plug in', 'openOnPlug'), flip('Ask what a charge costs away from my places', 'costAsk')].filter(Boolean)),
      part('Battery and history', null, [typed('Battery size, kWh', 'packOwn', 'the car\u2019s', between(20, 130)), flip('Keep a drive log', 'driveLog')]),
      part('Home Assistant', null, [typed('Broker', 'mqttHost', 'homeassistant.local', words), typed('Port', 'mqttPort', '1883', between(1, 65535, true)), typed('User name', 'mqttUser', '', words), typed('Topic', 'mqttTopic', 'kilowatch', words),
        typed('Send every, seconds', 'mqttEvery', '60', between(10, 86400, true)), note('Type the password and switch it on in the car (Settings > Remote access): passwords never go in this file.')])];
  }

  function pricesPage() {
    return [el('div', { 'class': 'head' }, [el('h2', { text: 'Fast charging price' })]),
      part('Public fast chargers', null, [field('$ per kWh', price('Fast charging price, dollars per kWh', s.publicRate, '0.48', function (r) { s.publicRate = r; }, 'dcrate')),
        note('What a fast charge is priced at until you give that charger its own price in the car. AC charging without a price goes by Home.')])];
  }

  // ---------------------------------------------------------------- the frame

  function list() {
    var n = $('list'), item = function (text, to) {
      var here = at.kind === to.kind && at.i === to.i;
      return button(text, function () { at = to; season = 0; draw(); window.scrollTo(0, 0); }, null, { 'aria-current': here ? 'page' : null, id: 'go-' + to.kind + (to.i === undefined ? '' : to.i) });
    };
    n.replaceChildren.apply(n, s.places.map(function (p, i) { return item((p.name || 'No name') + (i === 0 && p.name.trim() !== 'Home' ? ' (home)' : ''), { kind: 'place', i: i }); }).concat([item('Anywhere else', { kind: 'else' }),
      s.places.length < S.MAX_OWN ? button('+ Add place', function () {
        var p = S.place(s.places.length);
        if (s.places.length < 2) p.name = 'Place ' + (s.places.length + 1);
        p.ac = 80;
        s.places.push(p); at = { kind: 'place', i: s.places.length - 1 }; season = 0;
        touch(); $('called').select();
      }, 'add') : null, el('hr'), item('Presets', { kind: 'presets' }), item('Fast charging price', { kind: 'prices' }), item('Settings', { kind: 'settings' })].filter(Boolean)));
  }

  function draw() {
    var on = document.activeElement && document.activeElement.id, page = $('page');
    list();
    var kids = at.kind === 'place' ? placePage(s.places[at.i], at.i) : at.kind === 'else' ? placePage(s.elsewhere, -1) : at.kind === 'presets' ? presetsPage() : at.kind === 'settings' ? settingsPage() : pricesPage();
    page.replaceChildren.apply(page, kids.filter(Boolean));
    if (map && at.kind === 'place') map.show(s.places[at.i]);
    if (on && $(on)) $(on).focus({ preventScroll: true });
    status();
  }

  /** what's wrong, in words; '' when it can be saved */
  function wrong() {
    var names = {}, w = '';
    s.places.forEach(function (p) {
      var n = p.name.trim();
      if (!n) w = w || 'A place needs a name.';
      else if (names[n.toLowerCase()]) w = w || 'Two places are called ' + n + '.';
      names[n.toLowerCase()] = 1;
      if (p.winter.on && p.winter.summer === p.winter.winter) w = w || n + ': summer and winter need different first days.';
    });
    s.presets.forEach(function (p) { if (p && !p.name.trim()) w = w || 'A preset needs a name.'; });
    if (!w && document.querySelector('#page .bad')) w = at.kind === 'settings' ? 'Check the marked box.' : $('where') && $('where').classList.contains('bad') ? 'Check the location.' : 'Prices are dollars per kWh, such as 0.14.';
    return w;
  }

  function status() {
    var w = wrong(), n = S.needs(s), old = s.version && S.older(s.version, n.version) ? 'Update Kilowatch to ' + n.version + ' first: yours (' + s.version + ') doesn\u2019t know ' + n.what.join(', ') + '.' : '';
    $('state').textContent = w || old || (saved && !changed ? 'Saved: ' + saved : changed ? 'Not saved yet' : 'Nothing changed yet');
    $('state').className = w || old ? 'bad' : '';
    $('go').disabled = !!w;
  }

  function begin(setup, words) {
    s = setup; at = s.places.length ? { kind: 'place', i: 0 } : { kind: 'else' }; season = 0; changed = false; saved = '';
    $('start').hidden = true; $('edit').hidden = false; $('save').hidden = false;
    draw();
    if (words) $('state').textContent = words;
  }

  function take(file) {
    $('said').textContent = '';
    if (!file) return;
    if (file.size > 40 << 20) { $('said').textContent = "That file is too large for a Kilowatch backup."; return; }
    file.arrayBuffer().then(function (b) { return S.unzip(new Uint8Array(b)); }).then(function (f) {
      var x = S.read(f);
      begin(x, 'Opened the backup' + (x.from ? ' from ' + new Date(x.from).toLocaleString() : ''));
    }).catch(function (e) { $('said').textContent = e.message || "That file couldn't be read."; });
  }

  function save() {
    if (wrong()) { status(); return; }
    var now = new Date(), file = S.fileName(now), blob = new Blob(S.zip(S.write(s, now), now), { type: 'application/zip' });
    function done() {
      changed = false; saved = file; status();
      var free = s.places.filter(function (p) { return !S.hasSpot(p); }).map(function (p) { return p.name.trim(); }), n = S.needs(s);
      $('name').textContent = file;
      $('spots').textContent = free.length ? 'At ' + free.join(', ') + ': park there once and tap Save this spot (Plan > Edit), unless the car already has it.' : '';
      $('spots').hidden = !free.length;
      $('needs').textContent = n.what.length ? 'Your Kilowatch has to be ' + n.version + ' or newer: older ones leave out ' + n.what.join(', ') + '.' : '';
      $('needs').hidden = !n.what.length;
      $('done').showModal();
    }
    if (window.showSaveFilePicker) {   // straight onto the drive, where the browser can
      window.showSaveFilePicker({ suggestedName: file, types: [{ description: 'Kilowatch backup', accept: { 'application/zip': ['.zip'] } }] })
        .then(function (h) { file = h.name; return h.createWritable(); }).then(function (o) { return o.write(blob).then(function () { return o.close(); }); })
        .then(done, function (e) { if (e.name !== 'AbortError') download(); });
    } else download();
    function download() {
      var a = el('a', { href: URL.createObjectURL(blob), download: file });
      document.body.appendChild(a); a.click(); a.remove();
      setTimeout(function () { URL.revokeObjectURL(a.href); }, 60000);
      done();
    }
  }

  $('open').addEventListener('click', function () { $('file').click(); });
  $('file').addEventListener('change', function (e) { take(e.target.files[0]); e.target.value = ''; });
  $('fresh').addEventListener('click', function () { begin(S.fresh()); });
  $('go').addEventListener('click', save);
  ['dragover', 'dragleave', 'drop'].forEach(function (k) {
    document.addEventListener(k, function (e) {
      e.preventDefault();
      $('drop').classList.toggle('over', k === 'dragover');
      if (k === 'drop' && !s) take(e.dataTransfer.files[0]);
    });
  });
  window.addEventListener('beforeunload', function (e) { if (changed) { e.preventDefault(); e.returnValue = ''; } });
})();
