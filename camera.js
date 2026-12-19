/*
 * Floor mode — counts sujood with the FRONT CAMERA of a phone lying face-up on the prayer mat.
 * Each sujood puts the chest/head right above the lens: the image goes dark and featureless (defocused).
 * Pure logic: push(t, luma, detail) at ~10 Hz. No frames are stored or sent anywhere.
 *
 * Counting
 *   sujood  = a confirmed "covered" episode (≥ 0.5 s)
 *   pair    = two sujood whose uncovered gap (the jalsah) is ≤ pairGapMax
 *   rak'ah  = a completed pair; once the expected number is reached, a further pair = sujood as-sahw
 *   tilawah = a single sujood followed by a long uncovered period
 */
(function (root) {
  'use strict';
  var DEFAULTS = {
    graceSec: 3,          // ignore the first seconds (walking back from the phone)
    baseSec: 2,           // seconds of uncovered view to learn the baseline
    enterRatio: 0.50,     // covered when brightness < 50 % of baseline …
    enterRatioSoft: 0.75, // … or < 75 % AND detail < 35 % of baseline (auto-exposure lifts a dark blob)
    enterDetail: 0.35,
    exitDetail: 0.55,     // uncovered again only when picture detail returns
    exitRatio: 0.60,
    enterHold: 0.5,       // s
    exitHold: 0.4,        // s
    minSujood: 0.6,       // s, shorter covers are ignored
    pairGapMax: 8,        // s, longest jalsah between the two sujood of one rak'ah
    minBaseLuma: 10       // 0-255; darker rooms cannot be measured
  };

  function CameraCounter(opts) {
    opts = opts || {};
    this.cfg = {}; for (var k in DEFAULTS) this.cfg[k] = (opts.config && k in opts.config) ? opts.config[k] : DEFAULTS[k];
    this.target = opts.targetRakahs || 0;
    this.onEvent = opts.onEvent || function () {};
    this.t0 = null; this.base = null; this.baseDet = null; this.baseBuf = [];
    this.covered = false; this.candSince = null; this.coverStart = 0; this.lastUncover = null; this.minRatio = 1;
    this.pending = false; this.lastSujoodEnd = null;
    this.rakah = 0; this.sujood = 0; this.sahw = 0; this.tilawah = 0; this.episodes = []; this.warnings = [];
    this.ratio = 1; this.det = 1; this.depths = [];
  }

  CameraCounter.prototype.push = function (t, luma, detail) {
    var c = this.cfg;
    if (this.t0 === null) this.t0 = t;
    var rel = t - this.t0;
    if (rel < c.graceSec) return;
    if (this.base === null) {                                    // learn the uncovered view
      this.baseBuf.push([luma, detail]);
      if (rel < c.graceSec + c.baseSec) return;
      var L = 0, D = 0; this.baseBuf.forEach(function (x) { L += x[0]; D += x[1]; });
      this.base = L / this.baseBuf.length; this.baseDet = Math.max(1, D / this.baseBuf.length);
      if (this.base < c.minBaseLuma) this._warn('tooDark', t);
      this.lastUncover = t; this._emit('ready', t);
      return;
    }
    var ratio = luma / Math.max(1, this.base), det = detail / this.baseDet;
    this.ratio = ratio; this.det = det;
    if (!this.covered) {
      // slowly follow daylight / lamp changes while uncovered
      if (ratio > 0.8 && ratio < 1.3) { this.base += (luma - this.base) * 0.01; this.baseDet += (detail - this.baseDet) * 0.01; }
      var enter = ratio < c.enterRatio || (ratio < c.enterRatioSoft && det < c.enterDetail);
      if (enter) {
        if (this.candSince === null) this.candSince = t;
        if (t - this.candSince >= c.enterHold) { this.covered = true; this.coverStart = this.candSince; this.candSince = null; this.minRatio = ratio; this._onCover(this.coverStart); }
      } else this.candSince = null;
      // a lone sujood followed by a long open period = sujood at-tilawah (or an unfinished pair)
      if (this.pending && this.lastSujoodEnd !== null && t - this.lastSujoodEnd > c.pairGapMax) { this.pending = false; this.tilawah++; this._emit('tilawah', t); }
    } else {
      this.minRatio = Math.min(this.minRatio, ratio);
      var exit = det > c.exitDetail && ratio > c.exitRatio;
      if (exit) {
        if (this.candSince === null) this.candSince = t;
        if (t - this.candSince >= c.exitHold) { this.covered = false; this._onUncover(this.candSince); this.candSince = null; }
      } else this.candSince = null;
    }
  };

  CameraCounter.prototype._onCover = function (t) { this._emit('covered', t); };

  // Counted when the sujood ENDS, so a brief shadow (< minSujood) never reaches the totals.
  CameraCounter.prototype._onUncover = function (t) {
    var start = this.coverStart, dur = t - start;
    if (dur < this.cfg.minSujood) return;
    this.episodes.push({ start: +(start - this.t0).toFixed(2), end: +(t - this.t0).toFixed(2) });
    this.depths.push(1 - this.minRatio);
    this.sujood++;
    var gap = this.lastSujoodEnd === null ? Infinity : start - this.lastSujoodEnd;
    if (this.pending && gap <= this.cfg.pairGapMax) {
      this.pending = false;
      if (this.target && this.rakah >= this.target) { this.sahw++; this._emit('sahw', t); }
      else { this.rakah++; this._emit('rakah', t); }
    } else {
      this.pending = true;
      this._emit('sujood', t);
    }
    this.lastSujoodEnd = t;
  };

  CameraCounter.prototype._warn = function (code, t) { this.warnings.push({ code: code, t: +((t - (this.t0 || 0))).toFixed(2) }); };
  CameraCounter.prototype._emit = function (type, t) { this._lastWas = type; try { this.onEvent({ type: type, t: +((t - (this.t0 || 0))).toFixed(2) }); } catch (e) {} };

  CameraCounter.prototype.snapshot = function () {
    return {
      ready: this.base !== null, covered: this.covered, brightness: this.ratio, detail: this.det,
      posture: this.base === null ? 'CALIBRATING' : (this.covered ? 'SUJOOD' : (this.pending ? 'JALSAH' : 'QIYAM')),
      confidence: this.base === null ? 0 : Math.max(0, Math.min(1, this.covered ? 1 - this.ratio : this.ratio)),
      rakah: this.rakah, sujood: this.sujood, sahw: this.sahw, tilawah: this.tilawah,
      target: this.target, expectedSujood: this.target * 2, complete: this.target > 0 && this.rakah >= this.target,
      anchored: this.base !== null, warnings: this.warnings.slice()
    };
  };

  CameraCounter.prototype.finish = function (t) {
    if (this.covered) this._onUncover(t);
    if (this.base === null) this._warn('noAnchor', t);
    if (this.pending) this._warn('unpairedSujood', t);
    if (this.target && this.rakah !== this.target) this._warn('targetMismatch', t);
    var s = this.snapshot();
    var depth = this.depths.length ? this.depths.reduce(function (a, b) { return a + b; }, 0) / this.depths.length : 0;
    var codes = {}; this.warnings.forEach(function (w) { codes[w.code] = 1; });
    s.reliability = +Math.max(0, Math.min(1, Math.min(1, depth * 1.6) * Math.pow(0.85, Object.keys(codes).length))).toFixed(3);
    var segs = [], prevEnd = 0, self = this;
    this.episodes.forEach(function (e, i) {
      if (e.start > prevEnd) segs.push({ label: (i > 0 && e.start - prevEnd <= self.cfg.pairGapMax) ? 'SIT' : 'STAND', start: prevEnd, end: e.start, conf: 1, inferred: false });
      segs.push({ label: 'SUJOOD', start: e.start, end: e.end, conf: 1, inferred: false }); prevEnd = e.end;
    });
    s.segments = segs;
    return s;
  };

  var api = { CameraCounter: CameraCounter, CAMERA_DEFAULTS: DEFAULTS };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  else root.CameraLib = api;
})(typeof self !== 'undefined' ? self : this);
