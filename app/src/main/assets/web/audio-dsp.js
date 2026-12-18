/**
 * QDM Web Audio API 100% Software DSP Engine (Offline, zero external assets).
 * Mirrors Android QdmAudioDspProcessor identically:
 * - 5-band Biquad EQ (60Hz lowshelf, 230/910/3600Hz peaking, 14kHz highshelf)
 * - Software Dolby Atmos spatial simulation (Mid/Side matrix + procedural early-reflection IR Convolver)
 * - DynamicsCompressorNode adaptive limiter + 0-200% GainNode boost
 */
(function (global) {
  "use strict";

  const EQ_FREQS = [60, 230, 910, 3600, 14000];
  const EQ_PRESETS = {
    balanced: { label: "Balanced", bands: [0, 0, 0, 0, 0] },
    bass_boost: { label: "Bass Boost", bands: [7, 4.5, 0, 0.5, 1] },
    smooth: { label: "Smooth", bands: [2.5, 1.5, -1, -0.5, 1.5] },
    dynamic: { label: "Dynamic", bands: [5, 2, -1, 3, 5.5] },
    clear: { label: "Clear", bands: [-1, 0, 3.5, 4.5, 2.5] },
    treble_boost: { label: "Treble Boost", bands: [-1, 0, 1.5, 4.5, 7] },
    custom: { label: "Custom", bands: [0, 0, 0, 0, 0] }
  };

  const ATMOS_PROFILES = {
    movies: { label: "Movies", width: 1.45, subBass: 3.0, dialogue: 2.0, reflMix: 0.16, compThr: -18, compRatio: 3.2, delaySec: 0.014 },
    music: { label: "Music", width: 1.32, subBass: 2.0, dialogue: 0.5, reflMix: 0.14, compThr: -14, compRatio: 2.2, delaySec: 0.018 },
    voice: { label: "Voice", width: 0.85, subBass: -2.5, dialogue: 4.5, reflMix: 0.05, compThr: -20, compRatio: 4.0, delaySec: 0.006 },
    dynamic: { label: "Dynamic", width: 1.28, subBass: 1.8, dialogue: 1.8, reflMix: 0.11, compThr: -19, compRatio: 3.8, delaySec: 0.011 }
  };

  class QdmWebAudioDsp {
    constructor(videoEl) {
      this.videoEl = videoEl;
      this.ctx = null;
      this.source = null;
      this.filters = [];
      this.initialized = false;
      this.volumePct = 100;
      this.muted = false;
      this.eqPreset = "balanced";
      this.customBands = [0, 0, 0, 0, 0];
      this.dolbyEnabled = false;
      this.dolbyProfile = "movies";
    }

    ensureInit() {
      if (this.initialized) {
        if (this.ctx && this.ctx.state === "suspended") {
          this.ctx.resume().catch(() => {});
        }
        return true;
      }
      const AudioCtx = global.AudioContext || global.webkitAudioContext;
      if (!AudioCtx || !this.videoEl) return false;
      try {
        this.ctx = new AudioCtx();
        this.source = this.ctx.createMediaElementSource(this.videoEl);

        // 5-band Parametric/Shelf EQ
        this.filters = EQ_FREQS.map((freq, idx) => {
          const f = this.ctx.createBiquadFilter();
          f.frequency.value = freq;
          if (idx === 0) {
            f.type = "lowshelf";
          } else if (idx === 4) {
            f.type = "highshelf";
          } else {
            f.type = "peaking";
            f.Q.value = 1.15;
          }
          f.gain.value = 0;
          return f;
        });

        let lastNode = this.source;
        this.filters.forEach((f) => {
          lastNode.connect(f);
          lastNode = f;
        });

        // Mid/Side spatial matrix + subtle early-reflection delay
        this.splitter = this.ctx.createChannelSplitter(2);
        this.merger = this.ctx.createChannelMerger(2);

        this.midL = this.ctx.createGain(); this.midL.gain.value = 0.5;
        this.midR = this.ctx.createGain(); this.midR.gain.value = 0.5;
        this.sideL = this.ctx.createGain(); this.sideL.gain.value = 0.5;
        this.sideR = this.ctx.createGain(); this.sideR.gain.value = -0.5;

        this.midOutL = this.ctx.createGain(); this.midOutL.gain.value = 1.0;
        this.midOutR = this.ctx.createGain(); this.midOutR.gain.value = 1.0;
        this.sideOutL = this.ctx.createGain(); this.sideOutL.gain.value = 1.0;
        this.sideOutR = this.ctx.createGain(); this.sideOutR.gain.value = -1.0;

        this.reflDelayL = this.ctx.createDelay(0.05); this.reflDelayL.delayTime.value = 0.014;
        this.reflDelayR = this.ctx.createDelay(0.05); this.reflDelayR.delayTime.value = 0.014;
        this.reflGainL = this.ctx.createGain(); this.reflGainL.gain.value = 0;
        this.reflGainR = this.ctx.createGain(); this.reflGainR.gain.value = 0;

        this.midSum = this.ctx.createGain();
        this.sideSum = this.ctx.createGain();

        lastNode.connect(this.splitter);
        this.splitter.connect(this.midL, 0);
        this.splitter.connect(this.midR, 1);
        this.midL.connect(this.midSum);
        this.midR.connect(this.midSum);

        this.splitter.connect(this.sideL, 0);
        this.splitter.connect(this.sideR, 1);
        this.sideL.connect(this.sideSum);
        this.sideR.connect(this.sideSum);

        this.midSum.connect(this.midOutL);
        this.midSum.connect(this.midOutR);
        this.sideSum.connect(this.sideOutL);
        this.sideSum.connect(this.sideOutR);

        this.midOutL.connect(this.merger, 0, 0);
        this.sideOutL.connect(this.merger, 0, 0);
        this.midOutR.connect(this.merger, 0, 1);
        this.sideOutR.connect(this.merger, 0, 1);

        // Crossfeed early reflections (R->L and L->R)
        this.splitter.connect(this.reflDelayR, 1);
        this.splitter.connect(this.reflDelayL, 0);
        this.reflDelayR.connect(this.reflGainL);
        this.reflDelayL.connect(this.reflGainR);
        this.reflGainL.connect(this.merger, 0, 0);
        this.reflGainR.connect(this.merger, 0, 1);

        // Procedural soft-room ConvolverNode (tiny 65ms IR generated offline)
        this.convolver = this.ctx.createConvolver();
        this.convolver.buffer = this.buildImpulseResponse(this.ctx, 0.065);
        this.convolverGain = this.ctx.createGain();
        this.convolverGain.gain.value = 0;
        lastNode.connect(this.convolver);
        this.convolver.connect(this.convolverGain);
        this.convolverGain.connect(this.merger);

        // Adaptive limiter / compressor
        this.compressor = this.ctx.createDynamicsCompressor();
        this.compressor.threshold.value = -4;
        this.compressor.knee.value = 18;
        this.compressor.ratio.value = 3;
        this.compressor.attack.value = 0.008;
        this.compressor.release.value = 0.14;

        // Soft-clipping waveshaper preventing distortion above 100%
        this.limiter = this.ctx.createWaveShaper();
        this.limiter.curve = this.buildSoftClipCurve();
        this.limiter.oversample = "2x";

        // Master Gain 0% - 200%
        this.gainNode = this.ctx.createGain();

        this.merger.connect(this.gainNode);
        this.gainNode.connect(this.compressor);
        this.compressor.connect(this.limiter);
        this.limiter.connect(this.ctx.destination);

        this.initialized = true;
        this.applyAll();
        return true;
      } catch (_) {
        this.initialized = false;
        return false;
      }
    }

    buildImpulseResponse(ctx, seconds) {
      const len = Math.max(256, Math.floor(ctx.sampleRate * seconds));
      const ir = ctx.createBuffer(2, len, ctx.sampleRate);
      for (let ch = 0; ch < 2; ch++) {
        const data = ir.getChannelData(ch);
        for (let i = 0; i < len; i++) {
          const decay = Math.pow(1 - i / len, 3.2);
          data[i] = (Math.random() * 2 - 1) * decay * 0.18;
        }
      }
      return ir;
    }

    buildSoftClipCurve() {
      const n = 2048;
      const curve = new Float32Array(n);
      for (let i = 0; i < n; i++) {
        const x = (i * 2) / n - 1;
        curve[i] = Math.abs(x) <= 0.72 ? x : Math.sign(x) * (0.72 + 0.27 * Math.tanh((Math.abs(x) - 0.72) / 0.28));
      }
      return curve;
    }

    setVolume(pct, muted) {
      this.volumePct = Math.max(0, Math.min(200, Number(pct) || 0));
      if (typeof muted === "boolean") this.muted = muted;
      if (this.initialized && this.gainNode) {
        this.videoEl.volume = 1;
        this.videoEl.muted = this.muted;
        this.gainNode.gain.setTargetAtTime(this.muted ? 0 : this.volumePct / 100, this.ctx.currentTime, 0.02);
      } else {
        this.videoEl.muted = this.muted;
        this.videoEl.volume = Math.min(1, this.volumePct / 100);
      }
    }

    setEqPreset(presetKey) {
      this.eqPreset = EQ_PRESETS[presetKey] ? presetKey : "balanced";
      this.applyAll();
    }

    setCustomBand(idx, dbVal) {
      if (idx < 0 || idx > 4) return;
      this.customBands[idx] = Math.max(-12, Math.min(12, Number(dbVal) || 0));
      this.eqPreset = "custom";
      this.applyAll();
    }

    setDolby(enabled, profileKey) {
      this.dolbyEnabled = Boolean(enabled);
      if (profileKey && ATMOS_PROFILES[profileKey]) {
        this.dolbyProfile = profileKey;
      }
      this.applyAll();
    }

    applyAll() {
      this.setVolume(this.volumePct, this.muted);
      if (!this.initialized) return;
      const now = this.ctx.currentTime;
      const preset = EQ_PRESETS[this.eqPreset] || EQ_PRESETS.balanced;
      const baseBands = this.eqPreset === "custom" ? this.customBands.slice() : preset.bands.slice();
      const prof = ATMOS_PROFILES[this.dolbyProfile] || ATMOS_PROFILES.movies;

      if (this.dolbyEnabled) {
        baseBands[0] = Math.max(-12, Math.min(12, baseBands[0] + prof.subBass));
        baseBands[2] = Math.max(-12, Math.min(12, baseBands[2] + prof.dialogue * 0.7));
        baseBands[3] = Math.max(-12, Math.min(12, baseBands[3] + prof.dialogue * 0.5));
      }

      this.filters.forEach((f, idx) => {
        f.gain.setTargetAtTime(baseBands[idx] || 0, now, 0.04);
      });

      const width = this.dolbyEnabled ? prof.width : 1.0;
      this.sideOutL.gain.setTargetAtTime(width, now, 0.04);
      this.sideOutR.gain.setTargetAtTime(-width, now, 0.04);

      this.reflDelayL.delayTime.setTargetAtTime(prof.delaySec, now, 0.04);
      this.reflDelayR.delayTime.setTargetAtTime(prof.delaySec, now, 0.04);
      this.reflGainL.gain.setTargetAtTime(this.dolbyEnabled ? prof.reflMix : 0, now, 0.04);
      this.reflGainR.gain.setTargetAtTime(this.dolbyEnabled ? prof.reflMix : 0, now, 0.04);
      this.convolverGain.gain.setTargetAtTime(this.dolbyEnabled ? prof.reflMix * 0.45 : 0, now, 0.04);

      this.compressor.threshold.setTargetAtTime(this.dolbyEnabled ? prof.compThr : -4, now, 0.04);
      this.compressor.ratio.setTargetAtTime(this.dolbyEnabled ? prof.compRatio : 2.5, now, 0.04);
    }
  }

  global.QdmWebAudioDsp = QdmWebAudioDsp;
  global.QDM_EQ_PRESETS = EQ_PRESETS;
  global.QDM_ATMOS_PROFILES = ATMOS_PROFILES;
})(window);
