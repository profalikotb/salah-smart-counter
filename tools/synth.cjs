// Synthetic prayer-trace generator (physics-lite body model) — used for regression tests only.
// It is NOT a substitute for real in-pocket recordings; it encodes the posture geometry assumptions
// documented in docs/ALGORITHM.md so that every engine change can be checked deterministically.
'use strict';

function rng(seed) {
  return function () {
    seed |= 0; seed = (seed + 0x6D2B79F5) | 0;
    let t = Math.imul(seed ^ (seed >>> 15), 1 | seed);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}
function gauss(r) { let u = 0, v = 0; while (!u) u = r(); while (!v) v = r(); return Math.sqrt(-2 * Math.log(u)) * Math.cos(2 * Math.PI * v); }
function quatToMat(x, y, z, w) {
  return [[1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w)],
          [2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w)],
          [2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)]];
}
function randRot(r) {
  const u1 = r(), u2 = r(), u3 = r();
  return quatToMat(Math.sqrt(1 - u1) * Math.sin(2 * Math.PI * u2), Math.sqrt(1 - u1) * Math.cos(2 * Math.PI * u2),
                   Math.sqrt(u1) * Math.sin(2 * Math.PI * u3), Math.sqrt(u1) * Math.cos(2 * Math.PI * u3));
}
function smallRot(r, deg) {
  let a = [gauss(r), gauss(r), gauss(r)]; const n = Math.hypot(...a); a = a.map(v => v / n);
  const h = (deg * Math.PI / 180) / 2, s = Math.sin(h);
  return quatToMat(a[0] * s, a[1] * s, a[2] * s, Math.cos(h));
}
function mul(M, v) { return [M[0][0] * v[0] + M[0][1] * v[1] + M[0][2] * v[2], M[1][0] * v[0] + M[1][1] * v[1] + M[1][2] * v[2], M[2][0] * v[0] + M[2][1] * v[1] + M[2][2] * v[2]]; }
function matMul(A, B) { return A.map((row, i) => [0, 1, 2].map(j => row[0] * B[0][j] + row[1] * B[1][j] + row[2] * B[2][j])); }
// Gravity in body-segment frame for flexion phi (about lateral axis) and lateral lean psi.
function gBody(phiDeg, psiDeg) {
  const p = phiDeg * Math.PI / 180, q = (psiDeg || 0) * Math.PI / 180;
  return [Math.sin(q), -Math.cos(p) * Math.cos(q), -Math.sin(p) * Math.cos(q)];
}

const ANGLES = {
  thigh:     { QIYAM: 0, RUKU: 4,  ITIDAL: 0, SUJOOD: 22,  JALSAH: 85, TASHAHHUD: 85 },
  thighWeak: { QIYAM: 0, RUKU: 4,  ITIDAL: 0, SUJOOD: 7,   JALSAH: 85, TASHAHHUD: 85 },
  shirt:     { QIYAM: 0, RUKU: 85, ITIDAL: 0, SUJOOD: 125, JALSAH: 8,  TASHAHHUD: 8 }
};
const FLOOR = { SUJOOD: 1, JALSAH: 1, TASHAHHUD: 1 };

function buildScript(n, o, r) {
  const D = (lo, hi) => lo + (hi - lo) * r(), sp = o.speed || 1, steps = [];
  steps.push({ p: 'MOVE', d: 3 });
  if (o.hand) steps.push({ p: 'HAND', d: 5 }, { p: 'MOVE', d: 2.5 });
  if (o.walk) steps.push({ p: 'WALK', d: 8 }, { p: 'QIYAM', d: 1.0 });
  for (let k = 1; k <= n; k++) {
    steps.push({ p: 'QIYAM', d: D(8, 20) * sp });
    if (o.tilawah && k === 1) steps.push({ p: 'SUJOOD', d: D(2, 4) * sp }, { p: 'QIYAM', d: D(4, 8) * sp });
    if (o.fidget) steps.push({ p: 'FIDGET', d: 0.6 }, { p: 'QIYAM', d: D(3, 6) });
    steps.push({ p: 'RUKU', d: D(2.5, 5) * sp }, { p: 'ITIDAL', d: D(1.5, 3) * sp });
    steps.push({ p: 'SUJOOD', d: D(1.8, 4) * sp }, { p: 'JALSAH', d: D(1.2, 3) * sp }, { p: 'SUJOOD', d: D(1.8, 4) * sp });
    if (k === n) steps.push({ p: 'TASHAHHUD', d: D(15, 30) * sp });
    else if (k === 2 && n > 2) steps.push({ p: 'TASHAHHUD', d: D(7, 12) * sp });
  }
  if (o.sahw) steps.push({ p: 'SUJOOD', d: D(2, 3.5) }, { p: 'JALSAH', d: D(1.2, 2.5) }, { p: 'SUJOOD', d: D(2, 3.5) }, { p: 'TASHAHHUD', d: D(3, 5) });
  steps.push({ p: 'MOVE', d: 2 });
  return steps;
}

// Returns { samples: [[t,gx,gy,gz,lin],...], calibration, expected }
function generate(sc, seed) {
  const r = rng(seed);
  const kind = sc.kind || 'thigh';
  const base = ANGLES[kind];
  const person = {}; for (const k in base) person[k] = base[k] + (k === 'QIYAM' || k === 'ITIDAL' ? 0 : gauss(r) * 3);
  const Mcal = randRot(r);
  const M = matMul(smallRot(r, 6), Mcal); // phone re-inserted slightly differently than at calibration
  const steps = buildScript(sc.rakahs, sc, r);
  const hz = 50, dt = 1 / hz, out = [];
  let t = 0, drift = 0, phiPrev = person.QIYAM, wob = [0, 0, 0];
  const still = () => 0.006 + Math.abs(gauss(r) * 0.006);
  const emit = (phi, psi, lin, Mx) => {
    drift = 0.97 * drift + gauss(r) * 0.12;
    const g = mul(Mx || M, gBody(phi + drift, psi));
    out.push([+t.toFixed(3), g[0] + gauss(r) * 0.003, g[1] + gauss(r) * 0.003, g[2] + gauss(r) * 0.003, Math.max(0, lin)]);
    t += dt;
  };
  for (let i = 0; i < steps.length; i++) {
    const s = steps[i];
    if (s.p === 'MOVE') {
      for (let k = 0; k < s.d * hz; k++) { wob = wob.map(w => w * 0.95 + gauss(r) * 4); emit(phiPrev + wob[0] * 8, wob[1] * 8, 0.35 + Math.abs(gauss(r) * 0.15), matMul(smallRot(r, Math.abs(wob[2]) * 4), M)); }
      continue;
    }
    if (s.p === 'HAND') {  // phone still in the hand at an unrelated orientation
      const H = randRot(r);
      for (let k = 0; k < s.d * hz; k++) emit(0, 0, still(), H);
      continue;
    }
    if (s.p === 'WALK') {
      for (let k = 0; k < s.d * hz; k++) { const ph = Math.sin(2 * Math.PI * 0.9 * k * dt); emit(kind === 'shirt' ? 4 * ph : 20 * ph, 0, 0.22 + 0.15 * Math.abs(ph) + Math.abs(gauss(r) * 0.03)); }
      phiPrev = person.QIYAM; continue;
    }
    if (s.p === 'FIDGET') {
      for (let k = 0; k < s.d * hz; k++) emit(phiPrev + gauss(r) * 2, gauss(r) * 2, 0.15 + Math.abs(gauss(r) * 0.05));
      continue;
    }
    const target = person[s.p] + gauss(r) * 2;
    // transition from previous posture
    const dphi = Math.abs(target - phiPrev);
    const ground = (!!FLOOR[s.p]) !== (!!FLOOR[steps[i - 1] && steps[i - 1].p]) && i > 0 && steps[i - 1].p !== 'MOVE';
    let T = 0.6 + dphi / 90 * 0.7 + (ground ? 0.7 : 0);
    let peak = 0.10 + dphi / 90 * 0.15 + (ground ? 0.12 : 0);
    if (sc.speed && sc.speed < 1) T *= 0.8;
    const exc = ground && kind !== 'shirt' ? 35 : 0; // knee-flexion excursion while kneeling/rising
    for (let k = 0; k < T * hz; k++) {
      const u = k / (T * hz), sm = u * u * (3 - 2 * u);
      emit(phiPrev + (target - phiPrev) * sm + exc * Math.sin(Math.PI * u), gauss(r) * 3 * Math.sin(Math.PI * u), peak * Math.sin(Math.PI * u) + Math.abs(gauss(r) * 0.03));
    }
    for (let k = 0; k < s.d * hz; k++) emit(target, 0, still());
    phiPrev = target;
  }
  const calVec = p => mul(Mcal, gBody(person[p]));
  const calibration = { profile: kind === 'shirt' ? 'shirt' : 'thigh', stand: calVec('QIYAM'), ruku: calVec('RUKU'), sujood: calVec('SUJOOD'), sit: calVec('JALSAH') };
  const expected = { rakah: sc.rakahs, sujood: sc.rakahs * 2 + (sc.sahw ? 2 : 0) + (sc.tilawah ? 1 : 0), sahw: sc.sahw ? 1 : 0, tilawah: sc.tilawah ? 1 : 0 };
  return { samples: out, calibration, expected };
}

module.exports = { generate, ANGLES };
