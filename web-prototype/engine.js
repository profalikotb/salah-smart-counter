/*
 * Salah Smart Counter — Motion Engine (reference implementation, v1.0)
 * ---------------------------------------------------------------
 * Identical logic is ported line-for-line to:
 *   ios/SalahCounter/Engine/SalahEngine.swift
 *   android/app/src/main/java/com/alikotb/salahcounter/engine/SalahEngine.kt
 * Golden traces in shared/fixtures are replayed by all three test suites.
 *
 * Input per sample:  t (seconds), gravity direction in DEVICE frame (any unit),
 *                    linear-acceleration magnitude in g (gravity removed).
 * The engine is orientation-agnostic: every posture is measured as the angle of
 * the current gravity vector from a "standing anchor" captured automatically
 * during the first still Qiyam. Pocket orientation (screen in/out, upside-down)
 * therefore does not matter, as long as the phone does not shift in the pocket.
 *
 * Pipeline:  gravity EMA + motion-energy EMA  ->  stillness gate (hysteresis)
 *            -> posture classifier (calibrated centroids, else profile bands)
 *            -> dwell-confirmed posture segments (merge micro-gaps)
 *            -> 1-segment look-ahead structural resolver (infers missed sujood/jalsah)
 *            -> counting FSM (rak'ah gate, sahw & tilawah detection)
 */
(function (root) {
  'use strict';

  var DEG = 180 / Math.PI;

  var DEFAULTS = {
    gravityTau: 0.20,        // s, gravity smoothing
    energyTau: 0.20,         // s, motion-energy smoothing
    stillEnter: 0.05,        // g, energy below -> still
    stillExit: 0.08,         // g, energy above -> moving
    motionTolerance: 1.0,    // user "sensitivity": >1 tolerates more body sway
    minDwell: { STAND: 1.0, RUKU: 0.6, SUJOOD: 0.6, SIT: 0.5 },
    transitionHold: 0.30,    // s of continuous motion that closes a posture segment
    mergeGap: 0.5,           // s, same-posture segments closer than this are merged (fidget rejection)
    anchorGrace: 2.0,        // s ignored after Start (phone going into pocket)
    anchorWindow: 1.5,       // s of stillness needed for the standing anchor
    anchorMaxSpread: 5,      // deg
    anchorMaxCalibDiff: 40,  // deg; larger => phone sits differently than at calibration
    inferMaxSec: 6.0,
    floorEntryPeak: 0.18,
    inferEntryPeak: 0.10,    // g; structural inference only for segments entered by a real movement (not label flicker)    // g; STAND -> floor posture requires a kneeling-size movement (rejects Ruku-as-Sujood)        // short "STAND-like" segments eligible for structural inference
    minStandForRakah: 2.0,   // s of Qiyam that opens the rak'ah gate (thigh profiles)
    maxSujoodSec: 90,
    maxCentroidDist: 30,     // deg; farther than this from every centroid => unknown
    minCentroidSep: 15,      // deg; postures closer than this to STAND become aliases of STAND
    minRukuSep: 20,
    reanchorSec: 8,          // s; before the first sujood, a still non-standing posture this long is really Qiyam
    reanchorMaxSpread: 6     // deg
  };

  // Angle bands (deg from standing anchor) used when no personal calibration exists.
  var PROFILES = {
    // Contiguous bands; confidence falls to 0.55 at a boundary and reaches max 6 deg inside it.
    thigh: { id: 'thigh', bands: [['STAND', 0, 11], ['SUJOOD', 11, 60], ['SIT', 60, 181]], motionScale: 1.0, confScale: 1.0 },
    shirt: { id: 'shirt', bands: [['STAND', 0, 45], ['RUKU', 45, 105], ['SUJOOD', 105, 181]], motionScale: 1.2, confScale: 0.9 },
    loose: { id: 'loose', bands: [['STAND', 0, 12], ['SUJOOD', 12, 60], ['SIT', 60, 181]], motionScale: 1.5, confScale: 0.75 }
  };
  var PROFILE_ALIASES = { rightThigh: 'thigh', leftThigh: 'thigh', thigh: 'thigh', shirt: 'shirt', loose: 'loose' };

  // ---------- vector helpers ----------
  function norm(a) { var n = Math.sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2]); return n > 1e-9 ? [a[0] / n, a[1] / n, a[2] / n] : null; }
  function dot(a, b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }
  function cross(a, b) { return [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]; }
  function angleDeg(a, b) { return Math.acos(Math.max(-1, Math.min(1, dot(a, b)))) * DEG; }
  function clamp(x, lo, hi) { return x < lo ? lo : (x > hi ? hi : x); }
  function meanDir(list) { var s = [0, 0, 0]; for (var i = 0; i < list.length; i++) { s[0] += list[i][0]; s[1] += list[i][1]; s[2] += list[i][2]; } return norm(s); }
  // Rotate x by the minimal rotation that carries unit vector `from` onto unit vector `to` (Rodrigues).
  function rotateMinimal(from, to, x) {
    var c = dot(from, to), k0 = cross(from, to);
    var s = Math.sqrt(k0[0] * k0[0] + k0[1] * k0[1] + k0[2] * k0[2]);
    if (s < 1e-6) return c > 0 ? x.slice() : [-x[0], -x[1], -x[2]];
    var k = [k0[0] / s, k0[1] / s, k0[2] / s], kx = cross(k, x), kd = dot(k, x);
    return [x[0] * c + kx[0] * s + k[0] * kd * (1 - c), x[1] * c + kx[1] * s + k[1] * kd * (1 - c), x[2] * c + kx[2] * s + k[2] * kd * (1 - c)];
  }

  // ---------- calibration quality ----------
  function evaluateCalibration(cal) {
    var st = norm(cal.stand), sj = norm(cal.sujood), si = cal.sit ? norm(cal.sit) : null, rk = cal.ruku ? norm(cal.ruku) : null;
    var r = {
      standSujood: angleDeg(st, sj),
      sujoodSit: si ? angleDeg(sj, si) : null,
      standSit: si ? angleDeg(st, si) : null,
      standRuku: rk ? angleDeg(st, rk) : null,
      rukuSujood: rk ? angleDeg(rk, sj) : null
    };
    // Sujood must be separable from at least one neighbour; the structural resolver covers the other.
    var key = Math.max(r.standSujood, r.sujoodSit === null ? 0 : r.sujoodSit);
    var minNeighbour = Math.min(r.standSujood, r.sujoodSit === null ? 999 : r.sujoodSit);
    r.rating = (minNeighbour >= 15) ? 'good' : (key >= 25 ? 'fair' : 'poor');
    r.rukuDetectable = r.standRuku !== null && r.standRuku >= DEFAULTS.minRukuSep;
    return r;
  }

  // ---------- engine ----------
  function SalahEngine(opts) {
    opts = opts || {};
    var cfgIn = opts.config || {};
    this.cfg = {};
    for (var k in DEFAULTS) this.cfg[k] = (k in cfgIn) ? cfgIn[k] : DEFAULTS[k];
    this.cfg.minDwell = Object.assign({}, DEFAULTS.minDwell, cfgIn.minDwell || {});
    this.profileId = PROFILE_ALIASES[opts.profile] || 'thigh';
    this.profile = PROFILES[this.profileId];
    this.target = opts.targetRakahs || 0;
    this.calibration = opts.calibration || null;
    this.onEvent = opts.onEvent || function () {};
    this._init();
  }

  SalahEngine.prototype._init = function () {
    this.t0 = null; this.lastT = null; this.g = null; this.energy = 0.2; this.moving = true;
    this.anchor = null; this.anchorStart = null; this.anchorBuf = [];
    this.centroids = null; // array of [label, vec]
    this.rukuDetectable = this.profile.bands.some(function (b) { return b[0] === 'RUKU'; });
    this.cand = null; this.candSince = 0; this.candConfSum = 0; this.candN = 0;
    this.cur = null; this.moveSince = null; this.segs = []; this.prevEff = null; this.gapPeak = 0;
    this.liveAngle = 0; this.reBuf = null; this.reSince = 0; this.reanchors = 0;
    this.st = { rakah: 0, sujood: 0, pair: 0, jalsahSeen: false, standSeen: true, rukuSeen: true,
      sahw: 0, tilawah: 0, inferred: 0, confSum: 0, confN: 0, warnings: [] };
  };

  SalahEngine.prototype.push = function (t, gx, gy, gz, lin) {
    if (this.t0 === null) { this.t0 = t; this.lastT = t; }
    var dt = t - this.lastT; this.lastT = t;
    if (!(dt > 0) || dt > 0.5) dt = 0.02;
    var gv = norm([gx, gy, gz]); if (!gv) return;
    var c = this.cfg;
    var a = 1 - Math.exp(-dt / c.gravityTau);
    this.g = this.g ? (norm([this.g[0] + (gv[0] - this.g[0]) * a, this.g[1] + (gv[1] - this.g[1]) * a, this.g[2] + (gv[2] - this.g[2]) * a]) || gv) : gv;
    var b = 1 - Math.exp(-dt / c.energyTau);
    this.energy += (Math.abs(lin) - this.energy) * b;
    var tol = c.motionTolerance * this.profile.motionScale;
    if (this.moving) { if (this.energy < c.stillEnter * tol) this.moving = false; }
    else if (this.energy > c.stillExit * tol) this.moving = true;

    if (!this.anchor) { this._anchorStep(t); return; }
    var r = this._classify(this.g);
    this.liveAngle = r.angle;
    // Early re-anchor: if the anchor was captured in the hand, or the phone settled in the pocket afterwards,
    // the long first Qiyam reads as another posture. Nothing before the first sujood lasts 8 s except Qiyam.
    if (this.st.sujood === 0 && !this.moving && r.label !== 'STAND') {
      if (this.reBuf === null) { this.reBuf = []; this.reSince = t; }
      this.reBuf.push(this.g.slice());
      if (t - this.reSince >= c.reanchorSec && this._reanchor(t)) return;
    } else this.reBuf = null;
    this._segmentStep(t, this.moving ? null : r.label, r.conf);
  };

  SalahEngine.prototype._reanchor = function (t) {
    // Use the most recent 60 % only: the start of the window still carries the settling gravity filter.
    var tail = this.reBuf.slice(Math.floor(this.reBuf.length * 0.4));
    var m = meanDir(tail), spread = 0;
    for (var i = 0; i < tail.length; i++) spread = Math.max(spread, angleDeg(tail[i], m));
    if (spread > this.cfg.reanchorMaxSpread) {          // not steady yet: slide the window, retry in half a window
      this.reBuf = tail; this.reSince = t - this.cfg.reanchorSec / 2; return false;
    }
    this.anchor = m; this.centroids = null;
    this.rukuDetectable = this.profile.bands.some(function (b) { return b[0] === 'RUKU'; });
    this.st.warnings = this.st.warnings.filter(function (w) { return w.code !== 'calibrationMismatch'; });
    this._buildCentroids();
    var n = tail.length;
    this.cur = { label: 'STAND', start: this.reSince, end: t, confSum: n * 0.8, n: n, entryPeak: 0 };
    this.cand = null; this.moveSince = null; this.gapPeak = 0;
    this.st.standSeen = true; this.st.rukuSeen = true;
    this.reBuf = null; this.reanchors++;
    this._emit('reanchored', t, {});
    return true;
  };

  SalahEngine.prototype._anchorStep = function (t) {
    var c = this.cfg;
    if (t - this.t0 < c.anchorGrace || this.moving) { this.anchorBuf = []; this.anchorStart = null; return; }
    if (this.anchorStart === null) this.anchorStart = t;
    this.anchorBuf.push(this.g.slice());
    if (t - this.anchorStart < c.anchorWindow) return;
    var m = meanDir(this.anchorBuf), spread = 0;
    for (var i = 0; i < this.anchorBuf.length; i++) spread = Math.max(spread, angleDeg(this.anchorBuf[i], m));
    if (spread > c.anchorMaxSpread) { this.anchorBuf = []; this.anchorStart = null; return; }
    this.anchor = m;
    this._buildCentroids();
    this.cur = { label: 'STAND', start: this.anchorStart, end: t, confSum: this.anchorBuf.length * 0.8, n: this.anchorBuf.length };
    this.anchorBuf = [];
    this._emit('anchored', t, {});
  };

  SalahEngine.prototype._buildCentroids = function () {
    var cal = this.calibration;
    if (!cal || !cal.stand || !cal.sujood) return;
    var cs = norm(cal.stand), anchor = this.anchor, c = this.cfg;
    if (angleDeg(cs, anchor) > c.anchorMaxCalibDiff) { this._warn('calibrationMismatch', this.lastT); return; }
    var map = function (v) { return rotateMinimal(cs, anchor, norm(v)); };
    // Each centroid: [classLabel, vector, outputLabel]. A posture that is not separable from STAND is kept
    // as an alias of STAND (so e.g. a thigh-pocket Ruku never gets mistaken for a small-tilt Sujood).
    var list = [['STAND', anchor.slice(), 'STAND']];
    var sj = cal.sujood ? map(cal.sujood) : null, si = cal.sit ? map(cal.sit) : null, rk = cal.ruku ? map(cal.ruku) : null;
    if (sj) list.push(['SUJOOD', sj, angleDeg(sj, anchor) >= c.minCentroidSep ? 'SUJOOD' : 'STAND']);
    if (si) list.push(['SIT', si, angleDeg(si, anchor) >= c.minCentroidSep ? 'SIT' : 'STAND']);
    var rukuOk = false;
    if (rk) {
      rukuOk = angleDeg(rk, anchor) >= c.minRukuSep && (!sj || angleDeg(rk, sj) >= c.minCentroidSep);
      list.push(['RUKU', rk, rukuOk ? 'RUKU' : 'STAND']);
    }
    this.centroids = list;
    this.rukuDetectable = rukuOk;
  };

  SalahEngine.prototype._classify = function (g) {
    var angle = angleDeg(g, this.anchor);
    var scale = this.profile.confScale;
    if (this.centroids) {
      var best = null, d1 = 1e9, d2 = 1e9, i, d;
      for (i = 0; i < this.centroids.length; i++) {
        d = angleDeg(g, this.centroids[i][1]);
        if (d < d1) { d1 = d; best = this.centroids[i][2]; }
      }
      for (i = 0; i < this.centroids.length; i++) {   // nearest centroid with a DIFFERENT output label
        if (this.centroids[i][2] === best) continue;
        d = angleDeg(g, this.centroids[i][1]); if (d < d2) d2 = d;
      }
      if (d1 > this.cfg.maxCentroidDist) return { label: null, conf: 0, angle: angle };
      var conf = d2 >= 1e8 ? 1 : clamp((d2 - d1) / (d2 + d1 + 1e-9) * 2, 0, 1);
      return { label: best, conf: conf * scale, angle: angle };
    }
    var bands = this.profile.bands;
    for (var j = 0; j < bands.length; j++) {
      var lo = bands[j][1], hi = bands[j][2];
      if (angle >= lo && angle < hi) {
        var dist = Math.min(lo > 0 ? angle - lo : 1e9, hi < 180 ? hi - angle : 1e9);
        return { label: bands[j][0], conf: (0.55 + 0.45 * clamp(dist / 6, 0, 1)) * scale, angle: angle };
      }
    }
    return { label: null, conf: 0, angle: angle };
  };

  SalahEngine.prototype._segmentStep = function (t, label, conf) {
    var c = this.cfg;
    if (label === null) {                       // moving or unclassifiable
      if (this.energy > this.gapPeak) this.gapPeak = this.energy;
      if (this.moveSince === null) this.moveSince = t;
      this.cand = null;
      if (this.cur && t - this.moveSince >= c.transitionHold) this._closeCurrent();
      return;
    }
    this.moveSince = null;
    if (this.cur && label === this.cur.label) {
      this.cur.end = t; this.cur.confSum += conf; this.cur.n++; this.cand = null; return;
    }
    if (this.cand !== label) { this.cand = label; this.candSince = t; this.candConfSum = 0; this.candN = 0; }
    this.candConfSum += conf; this.candN++;
    if (t - this.candSince >= c.minDwell[label]) {
      this._closeCurrent();
      this._openSegment(label, this.candSince, t, this.candConfSum, this.candN);
      this.cand = null;
    }
  };

  SalahEngine.prototype._closeCurrent = function () {
    if (!this.cur) return;
    this.segs.push(this.cur);
    this.cur = null;
  };

  SalahEngine.prototype._openSegment = function (label, start, t, confSum, n) {
    var last = this.segs.length ? this.segs[this.segs.length - 1] : null;
    if (last && !last.resolved && last.label === label && start - last.end <= this.cfg.mergeGap) {
      this.segs.pop(); last.end = t; last.confSum += confSum; last.n += n; this.cur = last; this.gapPeak = 0; return;
    }
    if (last && !last.resolved) this._resolve(last, label, this.gapPeak);
    this.cur = { label: label, start: start, end: t, confSum: confSum, n: n, entryPeak: this.gapPeak };
    this.gapPeak = 0;
  };

  // One-segment look-ahead: fixes postures the classifier cannot separate in a given pocket.
  SalahEngine.prototype._resolve = function (seg, nextLabel, nextEntryPeak) {
    seg.resolved = true;
    var c = this.cfg, eff = seg.label, inferred = false, dur = seg.end - seg.start, prev = this.prevEff, pair = this.st.pair;
    var onFeet = function (l) { return l === 'STAND' || l === 'RUKU'; };
    var floor = function (l) { return l === 'SUJOOD' || l === 'SIT'; };
    // On-feet -> floor needs a kneeling-size movement; a small one means Ruku/sway misread as a floor posture.
    if (floor(eff) && onFeet(prev) && (seg.entryPeak || 0) < c.floorEntryPeak) eff = 'STAND';
    var next = nextLabel;
    if (floor(next) && onFeet(seg.label) && (nextEntryPeak || 0) < c.floorEntryPeak) next = 'STAND';
    if (eff === 'STAND' && seg.label === 'STAND' && dur <= c.inferMaxSec && (seg.entryPeak || 0) >= c.inferEntryPeak) {
      if (prev === 'SUJOOD' && next === 'SUJOOD') { eff = 'SIT'; inferred = true; }                           // jalsah, upright torso (shirt)
      else if (next === 'SIT' && (prev === 'SIT' || pair === 0)) { eff = 'SUJOOD'; inferred = true; }        // sujood not separable from standing (thigh)
      else if (prev === 'SIT' && pair === 1) { eff = 'SUJOOD'; inferred = true; }                            // 2nd sujood, then rising
    }
    seg.eff = eff; seg.inferred = inferred;
    seg.conf = seg.n ? seg.confSum / seg.n : 0;
    this._count(seg, dur);
    this.prevEff = eff;
  };

  SalahEngine.prototype._count = function (seg, dur) {
    var s = this.st, c = this.cfg, t = seg.end;
    switch (seg.eff) {
      case 'STAND':
        if (dur >= c.minStandForRakah) {
          s.standSeen = true;
          if (s.pair === 1) { s.tilawah++; s.pair = 0; this._emit('tilawah', t, {}); }
        }
        break;
      case 'RUKU':
        s.rukuSeen = true; s.standSeen = true;
        break;
      case 'SUJOOD':
        s.sujood++;
        if (seg.inferred) s.inferred++;
        s.confSum += seg.conf * (seg.inferred ? 0.6 : 1); s.confN++;
        if (dur > c.maxSujoodSec) this._warn('longSujood', t);
        if (s.pair === 0) {
          s.pair = 1; s.jalsahSeen = false;
          this._emit('sujood', t, { index: s.sujood });
        } else {
          if (!s.jalsahSeen) this._warn('noJalsah', t);
          var gate = this.rukuDetectable ? s.rukuSeen : s.standSeen;
          if (gate) {
            s.rakah++; s.standSeen = false; s.rukuSeen = false;
            this._emit('rakah', t, { index: s.rakah });
            if (this.target && s.rakah > this.target) this._warn('overTarget', t);
          } else {
            s.sahw++;
            this._emit('sahw', t, {});
          }
          s.pair = 0;
        }
        break;
      case 'SIT':
        if (s.pair === 1) s.jalsahSeen = true;
        break;
    }
  };

  SalahEngine.prototype._warn = function (code, t) {
    this.st.warnings.push({ code: code, t: +(((t || 0) - (this.t0 || 0))).toFixed(2) });
    this._emit('warning', t, { code: code });
  };
  SalahEngine.prototype._emit = function (type, t, extra) {
    var e = { type: type, t: +(((t || 0) - (this.t0 || 0))).toFixed(2) };
    for (var k in extra) e[k] = extra[k];
    try { this.onEvent(e); } catch (err) { /* never let UI break the engine */ }
  };

  SalahEngine.prototype.livePosture = function () {
    if (!this.anchor) return 'CALIBRATING';
    if (!this.cur) return 'TRANSITION';
    switch (this.cur.label) {
      case 'STAND': return 'QIYAM';
      case 'RUKU': return 'RUKU';
      case 'SUJOOD': return 'SUJOOD';
      case 'SIT': return this.st.pair === 1 ? 'JALSAH' : (this.st.rakah > 0 ? 'TASHAHHUD' : 'JALSAH');
    }
    return 'TRANSITION';
  };

  SalahEngine.prototype.snapshot = function () {
    var s = this.st;
    return {
      anchored: !!this.anchor, calibrated: !!this.centroids, profile: this.profileId, reanchors: this.reanchors,
      posture: this.livePosture(), confidence: this.cur && this.cur.n ? this.cur.confSum / this.cur.n : 0,
      angle: this.liveAngle, moving: this.moving,
      rakah: s.rakah, sujood: s.sujood, sahw: s.sahw, tilawah: s.tilawah, inferred: s.inferred,
      target: this.target, expectedSujood: this.target * 2,
      complete: this.target > 0 && s.rakah >= this.target,
      warnings: s.warnings.slice()
    };
  };

  SalahEngine.prototype.finish = function () {
    this._closeCurrent();
    var last = this.segs.length ? this.segs[this.segs.length - 1] : null;
    if (last && !last.resolved) this._resolve(last, null);
    var s = this.st;
    if (!this.anchor) this._warn('noAnchor', this.lastT);
    if (s.pair === 1) this._warn('unpairedSujood', this.lastT);
    if (this.target && s.rakah !== this.target) this._warn('targetMismatch', this.lastT);
    var codes = {};
    s.warnings.forEach(function (w) { codes[w.code] = 1; });
    var nCodes = Object.keys(codes).length;
    var base = s.confN ? s.confSum / s.confN : 0;
    var snap = this.snapshot();
    var t0 = this.t0 || 0;
    snap.reliability = +clamp(base * Math.pow(0.85, nCodes), 0, 1).toFixed(3);
    snap.segments = this.segs.map(function (g) {
      return { label: g.eff || g.label, raw: g.label, start: +(g.start - t0).toFixed(2), end: +(g.end - t0).toFixed(2), conf: +(g.conf || 0).toFixed(2), inferred: !!g.inferred };
    });
    return snap;
  };

  // Mean direction of still samples for one calibration step.
  function CalibrationStep() { this.buf = []; this.energy = 0.2; this.lastT = null; }
  CalibrationStep.prototype.push = function (t, gx, gy, gz, lin) {
    var dt = this.lastT === null ? 0.02 : t - this.lastT; this.lastT = t;
    if (!(dt > 0) || dt > 0.5) dt = 0.02;
    this.energy += (Math.abs(lin) - this.energy) * (1 - Math.exp(-dt / DEFAULTS.energyTau));
    var v = norm([gx, gy, gz]);
    if (v && this.energy < DEFAULTS.stillExit) this.buf.push(v);
  };
  CalibrationStep.prototype.result = function () {
    if (this.buf.length < 25) return null; // <0.5 s of stillness at 50 Hz
    var m = meanDir(this.buf), spread = 0;
    for (var i = 0; i < this.buf.length; i++) spread = Math.max(spread, angleDeg(this.buf[i], m));
    return { vector: m, spread: spread, samples: this.buf.length };
  };

  var api = {
    SalahEngine: SalahEngine, CalibrationStep: CalibrationStep, evaluateCalibration: evaluateCalibration,
    DEFAULTS: DEFAULTS, PROFILES: PROFILES,
    _v: { norm: norm, angleDeg: angleDeg, rotateMinimal: rotateMinimal, meanDir: meanDir }
  };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  else root.SalahEngineLib = api;
})(typeof self !== 'undefined' ? self : this);
