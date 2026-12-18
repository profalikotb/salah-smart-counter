// Accuracy harness: node tools/run_tests.cjs [--seeds 40] [--fixtures]
'use strict';
const fs = require('fs');
const path = require('path');
const { SalahEngine } = require('../web-prototype/engine.js');
const { generate } = require('./synth.cjs');

const args = process.argv.slice(2);
const SEEDS = +(args[args.indexOf('--seeds') + 1] || 40) || 40;
const WRITE_FIX = args.includes('--fixtures');

const SCENARIOS = [
  { name: 'Fajr 2 — thigh', rakahs: 2, kind: 'thigh', profile: 'rightThigh' },
  { name: 'Maghrib 3 — thigh', rakahs: 3, kind: 'thigh', profile: 'rightThigh' },
  { name: 'Dhuhr 4 — thigh', rakahs: 4, kind: 'thigh', profile: 'leftThigh' },
  { name: 'Witr 1 — thigh', rakahs: 1, kind: 'thigh', profile: 'rightThigh' },
  { name: 'Isha 4 — thigh, walk+fidget', rakahs: 4, kind: 'thigh', profile: 'rightThigh', walk: true, fidget: true },
  { name: 'Asr 4 — thigh, fast prayer', rakahs: 4, kind: 'thigh', profile: 'rightThigh', speed: 0.6 },
  { name: 'Dhuhr 4 — thigh + sujood as-sahw', rakahs: 4, kind: 'thigh', profile: 'rightThigh', sahw: true },
  { name: 'Fajr 2 — thigh + sujood at-tilawah', rakahs: 2, kind: 'thigh', profile: 'rightThigh', tilawah: true },
  { name: 'Maghrib 3 — thigh, weak sujood tilt (7°)', rakahs: 3, kind: 'thighWeak', profile: 'rightThigh' },
  { name: 'Isha 4 — anchor taken in hand, then pocketed', rakahs: 4, kind: 'thigh', profile: 'rightThigh', hand: true },
  { name: 'Dhuhr 4 — anchor in hand + sahw', rakahs: 4, kind: 'thigh', profile: 'rightThigh', hand: true, sahw: true },
  { name: 'Isha 4 — shirt pocket', rakahs: 4, kind: 'shirt', profile: 'shirt' },
  { name: 'Maghrib 3 — shirt + sahw', rakahs: 3, kind: 'shirt', profile: 'shirt', sahw: true }
];

function run(sc, seed, calibrated) {
  const tr = generate(sc, seed);
  const eng = new SalahEngine({ profile: sc.profile, targetRakahs: sc.rakahs, calibration: calibrated ? tr.calibration : null });
  for (const s of tr.samples) eng.push(s[0], s[1], s[2], s[3], s[4]);
  const res = eng.finish();
  return { res, tr };
}

const rows = [];
let total = 0, okR = 0, okS = 0;
for (const sc of SCENARIOS) {
  for (const calibrated of [false, true]) {
    let r = 0, s = 0, rel = 0, extra = 0, fails = [];
    for (let k = 0; k < SEEDS; k++) {
      const { res, tr } = run(sc, 1000 + k, calibrated);
      const e = tr.expected;
      const rOk = res.rakah === e.rakah, sOk = res.sujood === e.sujood && res.sahw === e.sahw && res.tilawah === e.tilawah;
      r += rOk; s += sOk; rel += res.reliability;
      if (!rOk || !sOk) fails.push(`seed ${1000 + k}: R${res.rakah}/${e.rakah} S${res.sujood}/${e.sujood} sahw${res.sahw} til${res.tilawah}`);
    }
    total += SEEDS; okR += r; okS += s;
    rows.push({ scenario: sc.name, mode: calibrated ? 'calibrated' : 'bands', rakahExact: (100 * r / SEEDS).toFixed(1) + '%', sujoodExact: (100 * s / SEEDS).toFixed(1) + '%', meanReliability: (rel / SEEDS).toFixed(2), sampleFail: fails[0] || '' });
  }
}
console.table(rows);
console.log(`OVERALL  rak'ah exact ${(100 * okR / total).toFixed(1)}%   sujood/sahw/tilawah exact ${(100 * okS / total).toFixed(1)}%   (${total} synthetic prayers)`);

const mdIdx = args.indexOf('--md');
if (mdIdx >= 0) {
  const out = args[mdIdx + 1];
  let md = `| Scenario | Mode | Rak'ah exact | Sujood/sahw/tilawah exact | Mean reliability |\n|---|---|---|---|---|\n`;
  for (const r of rows) md += `| ${r.scenario} | ${r.mode} | ${r.rakahExact} | ${r.sujoodExact} | ${r.meanReliability} |\n`;
  md += `\n**Overall:** rak'ah exact ${(100 * okR / total).toFixed(1)}% · sujood/sahw/tilawah exact ${(100 * okS / total).toFixed(1)}% · ${total} synthetic prayers (${SEEDS} seeds × ${SCENARIOS.length} scenarios × 2 modes)\n`;
  fs.writeFileSync(out, md);
  console.log('Markdown written to', out);
}

if (WRITE_FIX) {
  const dir = path.join(__dirname, '..', 'shared', 'fixtures');
  fs.mkdirSync(dir, { recursive: true });
  const picks = [
    { file: 'maghrib_thigh_bands.csv', sc: SCENARIOS.find(x => x.name.startsWith('Maghrib 3 — thigh') && !x.kind.includes('Weak')), seed: 1001, calibrated: false },
    { file: 'dhuhr_thigh_sahw_calibrated.csv', sc: SCENARIOS.find(x => x.name.includes('as-sahw')), seed: 1002, calibrated: true },
    { file: 'maghrib_thigh_weak_bands.csv', sc: SCENARIOS.find(x => x.kind === 'thighWeak'), seed: 1003, calibrated: false },
    { file: 'isha_shirt_bands.csv', sc: SCENARIOS.find(x => x.name.startsWith('Isha 4 — shirt')), seed: 1004, calibrated: false },
    { file: 'isha_anchor_in_hand_bands.csv', sc: SCENARIOS.find(x => x.hand && !x.sahw), seed: 1007, calibrated: false },
    { file: 'dhuhr_anchor_in_hand_sahw_calibrated.csv', sc: SCENARIOS.find(x => x.hand && x.sahw), seed: 1005, calibrated: true }
  ];
  const manifest = [];
  for (const p of picks) {
    const { res, tr } = run(p.sc, p.seed, p.calibrated);
    const csv = 't,gx,gy,gz,lin\n' + tr.samples.map(s => s.map((v, i) => i === 0 ? v.toFixed(3) : v.toFixed(5)).join(',')).join('\n') + '\n';
    fs.writeFileSync(path.join(dir, p.file), csv);
    manifest.push({ file: p.file, profile: p.sc.profile, targetRakahs: p.sc.rakahs, calibration: p.calibrated ? tr.calibration : null,
      expected: { rakah: res.rakah, sujood: res.sujood, sahw: res.sahw, tilawah: res.tilawah }, groundTruth: tr.expected });
  }
  fs.writeFileSync(path.join(dir, 'fixtures.json'), JSON.stringify(manifest, null, 2));
  console.log('Fixtures written to', dir);
}
