// node side of tests/test_setup.sh: makes setup files with the page's own code, and reads the app's
const fs = require('fs'), path = require('path');
const { Setup: S } = require('../../setup/setup.js');
const [, , what, dir] = process.argv;
let seed = 20261230;
const rnd = n => { seed = (seed * 1103515245 + 12345) % 2147483648; return Math.floor(seed / 65536) % n; };
const flat = parts => Buffer.concat(parts.map(p => Buffer.from(p)));
const days = () => S.DAYS.map(() => rnd(2) === 1);
const rate = () => rnd(5) === 0 ? 0 : rnd(900) / 1000;
function hours() {
  const h = S.hours();
  h.on = rnd(4) > 0; h.holidays = rnd(3) ? 0 : rnd(2) ? S.US_USUAL : S.CA_USUAL; h.times = [];
  for (let i = 0, n = 1 + rnd(S.MAX_TIMES); i < n; i++) h.times.push(S.time(rnd(48) * 30, rnd(48) * 30, rate(), days()));
  return h;
}
function plan(name) {
  const p = S.plan(name, 50 + rnd(51), 50 + rnd(51), rnd(3));
  if (rnd(2)) { p.weekday = [rnd(48) * 30, rnd(48) * 30]; p.weekend = [rnd(48) * 30, rnd(48) * 30]; p.mode = [-1, 2, 3][rnd(3)]; }
  if (rnd(2)) p.deps = [0, 1].map(() => ({ set: true, minutes: rnd(144) * 10, days: days(), on: rnd(2) === 1, climate: rnd(2) === 1, defrost: rnd(2) === 1, temp: rnd(2) ? -1 : 2 + rnd(35) }));
  if (rnd(3)) p.rate = rate();
  if (rnd(3)) p.hours = hours();
  if (rnd(3) === 0) p.winter = { on: true, summer: 501, winter: 1101, rate: rnd(2) ? null : rate(), hours: hours() };
  return p;
}
(async () => {
  if (what === 'make') {
    // <n>.zip, and <n>.txt with what the app should find in it: key, line, the cheapest hours
    for (let n = 0; n < 300; n++) {
      const s = S.fresh();
      if (n) {
        s.places = Array.from({ length: rnd(S.MAX_OWN + 1) }, (_, i) => plan(['Home', 'Mom\u2019s | caf\u00e9', 'Work\\n', 'Gym'][i] || 'Place ' + (i + 1)));
        s.places.forEach(p => { if (rnd(2)) { p.lat = (rnd(180) - 90 + 0.123456).toFixed(6); p.lon = (rnd(360) - 180 + 0.654321).toFixed(6); p.radius = 50 + 50 * rnd(20); } });
        s.elsewhere = plan('Anywhere else'); s.publicRate = 0.56; s.presets[2].ac = 70;
        s.settings = { smartOn: true, smartFloor: 45, smartKw: 9.6, mqttHost: 'home|x', mqttPort: 1883, costAsk: false, keepConditioning: true };
      }
      const now = new Date(2026, 11, 30, 9, 0, 0), files = S.write(s, now);
      fs.writeFileSync(path.join(dir, n + '.zip'), flat(S.zip(files, now)));
      const all = s.places.map((p, i) => ['place' + i, p]).concat([['placeElse', s.elsewhere]]);
      fs.writeFileSync(path.join(dir, n + '.txt'), s.places.length + '\n' + all.map(([k, p]) =>
        k + '\t' + S.encodePlan(p) + '\t' + JSON.stringify(S.cheapest(p.hours, p.rate === null ? 0.17 : p.rate))).join('\n') + '\n');
    }
  } else {
    // the app's own backups, read and written again without a change
    for (const f of fs.readdirSync(dir).filter(x => x.endsWith('.zip'))) {
      const s = S.read(await S.unzip(new Uint8Array(fs.readFileSync(path.join(dir, f)))));
      fs.writeFileSync(path.join(dir, f + '.again'), flat(S.zip(S.write(s, new Date()), new Date())));
    }
    for (const b of [Buffer.from('nonsense'), flat(S.zip([['x.txt', Buffer.from('y')]], new Date()))]) {
      let no = false; try { S.read(await S.unzip(new Uint8Array(b))); } catch (e) { no = true; }
      if (!no) { console.log('FAIL the page takes a file that is no backup'); process.exit(1); }
    }
    for (const [v, r] of [['0.14', 0.14], ['14', 0.14], ['$0.142', 0.142], ['31,5', 0.315], ['0', 0], ['', null], ['abc', null], ['-1', null], ['.09', 0.09]])
      if (S.typed(v) !== r) { console.log('FAIL typed price', v, S.typed(v)); process.exit(1); }
    const P = [['40.7128, -74.0060', 40.7128, -74.006], ['(40.7128 -74.0060)', 40.7128, -74.006], ['https://www.google.com/maps/place/X/@40.1,-74.2,17z/data=!3m1!4b1!4m6!3m5!1s0x0:0x0!8m2!3d40.7128!4d-74.006', 40.7128, -74.006],
      ['https://www.google.com/maps/@40.7128,-74.006,15z', 40.7128, -74.006], ['https://maps.google.com/?q=40.7128,-74.006', 40.7128, -74.006], ['https://www.google.com/maps/search/?api=1&query=40.7128%2C-74.006', 40.7128, -74.006],
      ['https://maps.apple.com/?ll=40.7128,-74.006&q=Home', 40.7128, -74.006], ['https://www.openstreetmap.org/?mlat=40.7128&mlon=-74.006#map=17/1/1', 40.7128, -74.006], ['https://www.openstreetmap.org/#map=17/40.7128/-74.006', 40.7128, -74.006],
      ['https://maps.app.goo.gl/abc123', null], ['12 Main St', null], ['95, 10', null], ['40, 200', null], ['0,0', null]];
    for (const [t, a, o] of P) { const p = S.point(t); if (a === null ? p !== null : !p || p.lat !== a || p.lon !== o) { console.log('FAIL position', t, p); process.exit(1); } }
    const one = Object.assign(S.place(0), { lat: '40.712800', lon: '-74.006000', radius: 150 }), two = Object.assign(S.place(1), { lat: '40.715500', lon: '-74.006000', radius: 150 });
    const both = Object.assign(S.fresh(), { places: [one, two] });
    if (Math.abs(S.meters({ lat: 40.7128, lon: -74.006 }, { lat: 40.7155, lon: -74.006 }) - 300.2) > 1 || S.overlaps(both, one).length) { console.log('FAIL 300 m apart'); process.exit(1); }
    two.radius = 200; if (S.overlaps(both, one)[0] !== two) { console.log('FAIL overlapping places'); process.exit(1); }
    const h = S.fresh(); h.places.push(S.place(2));
    S.makeHome(h, 2);
    if (h.places.map(p => p.name).join() !== 'Place 3,Home,Work') { console.log('FAIL set as home'); process.exit(1); }
    if (S.needs(S.fresh()).version !== '0.2.0' || S.older('0.2.3-beta.9', '0.2.3') || !S.older('0.2.2', '0.2.3') || S.older('0.10.0', '0.2.3')) { console.log('FAIL versions'); process.exit(1); }
    console.log('ok   positions from coordinates and map links, overlaps and versions');
    console.log('ok   the page refuses other files, and reads prices as the app does');
  }
})().catch(e => { console.log('FAIL', e); process.exit(1); });
