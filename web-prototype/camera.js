/*
 * Floor mode v2 — counts sujood with the FRONT CAMERA of a phone lying face-up on the prayer mat.
 * push(t, luma, detail) at ~10 Hz. No frames are stored or sent anywhere.
 *
 * Covering score  s = max( (1 − brightness/baseline) / depth , (1 − detail/baseline) / detDepth )
 *   depth / detDepth = how much THIS user's sujood darkens / blurs the picture (personal placement test),
 *   so a partial shadow at 20–40 cm counts — the lens never needs to be fully covered.
 *   covered when s ≥ 0.45 for 0.4 s, uncovered when s ≤ 0.25 for 0.4 s.
 *
 * Counting by CLUSTERS of covers separated by an open gap > clusterGap (Qiyam / Tashahhud):
 *   1 cover   → single sujood (tilawah)
 *   2 covers  → one rak'ah (sujood, jalsah, sujood)
 *   3 covers  → one rak'ah; the first was the Ruku‘ shadow
 *   once the expected rak'ahs are reached, a further 2-cover cluster = sujood as-sahw
 */
(function (root) {
  'use strict';
  var DEFAULTS = {
    graceSec: 3, baseSec: 2,
    depth: 0.45, detDepth: 0.45,   // defaults before a personal placement test
    enterScore: 0.45, exitScore: 0.25,
    enterHold: 0.4, exitHold: 0.4,
    minSujood: 0.6,
    clusterGap: 7,                // s; jalsah and the Ruku‘→Sujood gap are shorter, Qiyam is longer
    jalsahMax: 4.5,               // s; longest sitting between the two sujood when rak'ahs had to be split
    minBaseLuma: 10
  };

  function CameraCounter(opts) {
    opts = opts || {};
    var cin = opts.config || {};
    this.cfg = {}; for (var k in DEFAULTS) this.cfg[k] = (k in cin && cin[k] != null) ? cin[k] : DEFAULTS[k];
    this.target = opts.targetRakahs || 0;
    this.onEvent = opts.onEvent || function () {};
    this.t0 = null; this.base = null; this.baseDet = null; this.baseBuf = [];
    this.covered = false; this.candSince = null; this.coverStart = 0; this.peakScore = 0;
    this.cluster = []; this.lastEnd = null;
    this.rakah = 0; this.sujood = 0; this.sahw = 0; this.tilawah = 0;
    this.episodes = []; this.warnings = []; this.ratio = 1; this.det = 1; this.score = 0;
    this.minRatio = 1; this.minDet = 1; this.win = [];   // for the placement test
  }

  CameraCounter.prototype.push = function (t, luma, detail) {
    var c = this.cfg;
    if (this.t0 === null) this.t0 = t;
    var rel = t - this.t0;
    if (rel < c.graceSec) return;
    if (this.base === null) {
      this.baseBuf.push([luma, detail]);
      if (rel < c.graceSec + c.baseSec) return;
      var L = 0, D = 0; this.baseBuf.forEach(function (x) { L += x[0]; D += x[1]; });
      this.base = L / this.baseBuf.length; this.baseDet = Math.max(0.5, D / this.baseBuf.length);
      if (this.base < c.minBaseLuma) this._warn('tooDark', t);
      this._emit('ready', t);
      return;
    }
    var ratio = luma / Math.max(1, this.base), det = detail / this.baseDet;
    var s = Math.max((1 - ratio) / c.depth, (1 - det) / c.detDepth);
    this.ratio = ratio; this.det = det; this.score = s;
    // 1-second running mean → deepest sustained darkening (placement test)
    this.win.push([t, ratio, det]); while (this.win.length && t - this.win[0][0] > 1) this.win.shift();
    if (this.win.length >= 6) {
      var mr = 0, md = 0; this.win.forEach(function (w) { mr += w[1]; md += w[2]; });
      this.minRatio = Math.min(this.minRatio, mr / this.win.length); this.minDet = Math.min(this.minDet, md / this.win.length);
    }
    if (!this.covered) {
      if (s < 0.15) { this.base += (luma - this.base) * 0.01; this.baseDet += (detail - this.baseDet) * 0.01; } // follow daylight
      if (s >= c.enterScore) {
        if (this.candSince === null) this.candSince = t;
        if (t - this.candSince >= c.enterHold) { this.covered = true; this.coverStart = this.candSince; this.candSince = null; this.peakScore = s; this._emit('covered', t); }
      } else this.candSince = null;
      if (this.cluster.length && t - this.lastEnd > c.clusterGap) this._closeCluster(t);
    } else {
      this.peakScore = Math.max(this.peakScore, s);
      if (s <= c.exitScore) {
        if (this.candSince === null) this.candSince = t;
        if (t - this.candSince >= c.exitHold) { this.covered = false; this._endCover(this.candSince); this.candSince = null; }
      } else this.candSince = null;
    }
  };

  CameraCounter.prototype._endCover = function (t) {
    if (t - this.coverStart < this.cfg.minSujood) return;
    if (this.cluster.length && this.coverStart - this.lastEnd > this.cfg.clusterGap) this._closeCluster(this.coverStart);
    var e = { start: +(this.coverStart - this.t0).toFixed(2), end: +(t - this.t0).toFixed(2), peak: +this.peakScore.toFixed(2) };
    this.cluster.push(e); this.episodes.push(e);
    this.lastEnd = t;
    this._emit('cover', t);
  };

  CameraCounter.prototype._closeCluster = function (t) {
    var n = this.cluster.length; if (!n) return;
    if (n === 1) { this.sujood += 1; this.tilawah++; this.cluster[0].kind = 'SUJOOD'; this._emit('tilawah', t); }
    else if (n <= 3) {
      var off = n === 3 ? 1 : 0;
      if (off) this.cluster[0].kind = 'RUKU';
      this.cluster.slice(off, off + 2).forEach(function (e) { e.kind = 'SUJOOD'; });
      this._pair(t);
    } else {
      // A very short Qiyam merged two rak'ahs: pair covers across the shortest gaps (the jalsahs).
      var cl = this.cluster, idx = [];
      for (var i = 0; i < n - 1; i++) idx.push(i);
      idx.sort(function (a, b) { return (cl[a + 1].start - cl[a].end) - (cl[b + 1].start - cl[b].end); });
      var used = {}, pairs = 0;
      for (var j = 0; j < idx.length; j++) {
        var a = idx[j];
        if (used[a] || used[a + 1] || cl[a + 1].start - cl[a].end > this.cfg.jalsahMax) continue;
        used[a] = used[a + 1] = true; cl[a].kind = cl[a + 1].kind = 'SUJOOD'; pairs++;
      }
      if (!pairs) pairs = Math.floor(n / 2);
      cl.forEach(function (e) { if (!e.kind) e.kind = 'RUKU'; });
      for (var k = 0; k < pairs; k++) this._pair(t);
    }
    this.cluster = [];
  };

  CameraCounter.prototype._pair = function (t) {
    this.sujood += 2;
    if (this.target && this.rakah >= this.target) { this.sahw++; this._emit('sahw', t); }
    else { this.rakah++; this._emit('rakah', t); }
  };

  CameraCounter.prototype._warn = function (code, t) { this.warnings.push({ code: code, t: +((t - (this.t0 || 0))).toFixed(2) }); };
  CameraCounter.prototype._emit = function (type, t) { try { this.onEvent({ type: type, t: +((t - (this.t0 || 0))).toFixed(2) }); } catch (e) {} };

  // Live view includes the cluster still in progress, so the numbers move during the rak'ah itself.
  CameraCounter.prototype.snapshot = function () {
    var n = this.cluster.length + (this.covered ? 1 : 0);
    var provSuj = n === 0 ? 0 : (n === 1 ? 1 : 2);
    var provRak = (n >= 2 && !(this.target && this.rakah >= this.target)) ? 1 : 0;
    return {
      ready: this.base !== null, covered: this.covered, brightness: this.ratio, detail: this.det, score: this.score,
      posture: this.base === null ? 'CALIBRATING' : (this.covered ? 'SUJOOD' : (n ? 'JALSAH' : 'QIYAM')),
      confidence: this.base === null ? 0 : Math.max(0, Math.min(1, this.covered ? this.score : 1 - this.score)),
      rakah: this.rakah + provRak, sujood: this.sujood + provSuj, sahw: this.sahw, tilawah: this.tilawah,
      target: this.target, expectedSujood: this.target * 2, complete: this.target > 0 && this.rakah + provRak >= this.target,
      anchored: this.base !== null, warnings: this.warnings.slice()
    };
  };

  /** Personal sensitivity from a placement test: how deep this user's sujood darkens/blurs the view. */
  CameraCounter.prototype.calibration = function () {
    var depth = 1 - this.minRatio, detDepth = 1 - this.minDet;
    if (depth < 0.12 && detDepth < 0.12) return null;              // no sujood seen during the test
    return { depth: +Math.max(0.12, depth).toFixed(3), detDepth: +Math.max(0.12, detDepth).toFixed(3) };
  };

  CameraCounter.prototype.finish = function (t) {
    if (this.covered) { this.covered = false; this._endCover(t); }
    this._closeCluster(t);
    if (this.base === null) this._warn('noAnchor', t);
    if (this.target && this.rakah !== this.target) this._warn('targetMismatch', t);
    var s = this.snapshot();
    var peaks = this.episodes.filter(function (e) { return e.kind === 'SUJOOD'; }).map(function (e) { return Math.min(1, Math.max(0, (e.peak - 0.45) / 0.55)); });
    var q = peaks.length ? peaks.reduce(function (a, b) { return a + b; }, 0) / peaks.length : 0;
    var codes = {}; this.warnings.forEach(function (w) { codes[w.code] = 1; });
    s.reliability = +Math.max(0, Math.min(1, (0.6 + 0.4 * q) * Math.pow(0.85, Object.keys(codes).length))).toFixed(3);
    var segs = [], prev = 0, self = this;
    this.episodes.forEach(function (e) {
      if (e.start > prev) segs.push({ label: (e.start - prev <= self.cfg.clusterGap && prev > 0) ? 'SIT' : 'STAND', start: prev, end: e.start, conf: 1, inferred: false });
      segs.push({ label: e.kind || 'SUJOOD', start: e.start, end: e.end, conf: 1, inferred: false }); prev = e.end;
    });
    s.segments = segs;
    return s;
  };

  var api = { CameraCounter: CameraCounter, CAMERA_DEFAULTS: DEFAULTS };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  else root.CameraLib = api;
})(typeof self !== 'undefined' ? self : this);
