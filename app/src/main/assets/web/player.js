(function () {
  "use strict";

  const root = document.getElementById("playerRoot");
  const video = document.getElementById("videoEl");
  const $ = (id) => document.getElementById(id);

  const token = root.dataset.token && !root.dataset.token.startsWith("__") ? root.dataset.token : "";
  const mediaUrl = root.dataset.mediaUrl && !root.dataset.mediaUrl.startsWith("__") ? root.dataset.mediaUrl : "";
  const isServerMode = Boolean(token && mediaUrl);
  const initialIsHls = root.dataset.isHls === "true";
  const initialTaskId = Number(root.dataset.taskId || "-1");

  const dsp = new window.QdmWebAudioDsp(video);
  const ASPECT_MODES = [
    { label: "Fit", fit: "contain" },
    { label: "Fill", fit: "fill" },
    { label: "Zoom", fit: "cover" },
    { label: "16:9", fit: "cover" }
  ];
  const SPEEDS = [0.5, 0.75, 1.0, 1.25, 1.5, 2.0];

  const state = {
    controlsOn: true,
    aspectIdx: 0,
    speed: 1.0,
    brightness: 1.0,
    volume: 100,
    muted: false,
    autoPlayNext: true,
    subCues: [],
    subOffsetSec: 0,
    subDir: "rtl",
    currentPath: "",
    explorerFiles: [],
    activeExplorerUrl: mediaUrl,
    hls: null,
    autoplayTimer: null,
    testBattery: 85,
    testLive: false
  };

  function formatTime(sec) {
    if (!Number.isFinite(sec) || sec < 0) return "00:00";
    const s = Math.floor(sec);
    const h = Math.floor(s / 3600);
    const m = Math.floor((s % 3600) / 60);
    const rem = s % 60;
    const p = (n) => String(n).padStart(2, "0");
    return h > 0 ? `${h}:${p(m)}:${p(rem)}` : `${p(m)}:${p(rem)}`;
  }

  function formatTimeFull(sec) {
    const s = Math.max(0, Math.floor(sec || 0));
    const h = Math.floor(s / 3600);
    const m = Math.floor((s % 3600) / 60);
    const rem = s % 60;
    const p = (n) => String(n).padStart(2, "0");
    return `${p(h)}:${p(m)}:${p(rem)}`;
  }

  function parseTimestamp(str) {
    const parts = String(str || "").trim().split(":").map(Number);
    if (parts.some((n) => !Number.isFinite(n))) return null;
    if (parts.length === 3) return parts[0] * 3600 + parts[1] * 60 + parts[2];
    if (parts.length === 2) return parts[0] * 60 + parts[1];
    if (parts.length === 1) return parts[0];
    return null;
  }

  function setControlsVisible(vis) {
    state.controlsOn = vis;
    root.classList.toggle("controls-on", vis);
  }

  function showGestureHud(text) {
    const hud = $("gestureHud");
    $("gestureHudText").textContent = text;
    hud.classList.remove("hidden");
    clearTimeout(showGestureHud._t);
    showGestureHud._t = setTimeout(() => hud.classList.add("hidden"), 900);
  }

  function showSeekRipple(side, label) {
    const el = $(side === "left" ? "rippleLeft" : "rippleRight");
    el.textContent = label;
    el.classList.remove("hidden");
    clearTimeout(el._t);
    el._t = setTimeout(() => el.classList.add("hidden"), 550);
  }

  function loadMedia(url, isHls, titleText) {
    cancelAutoplayCountdown();
    if (titleText) $("titleText").textContent = titleText;
    state.activeExplorerUrl = url;
    if (state.hls) {
      state.hls.destroy();
      state.hls = null;
    }
    if (!url) return;
    if (isHls && window.Hls && window.Hls.isSupported()) {
      const hls = new window.Hls({ maxBufferLength: 60, maxMaxBufferLength: 120, enableWorker: true });
      hls.loadSource(url);
      hls.attachMedia(video);
      hls.on(window.Hls.Events.MANIFEST_PARSED, () => {
        video.play().catch(() => {});
      });
      state.hls = hls;
    } else {
      video.src = url;
      video.load();
      video.play().catch(() => {});
    }
    dsp.ensureInit();
  }

  // Controls Wiring
  function syncPlayIcon() {
    const paused = video.paused;
    $("iconPlay").classList.toggle("hidden", !paused);
    $("iconPause").classList.toggle("hidden", paused);
    $("diagState").textContent = paused ? "Paused" : "Playing";
  }

  $("btnPlayPause").addEventListener("click", () => {
    dsp.ensureInit();
    if (video.paused) video.play().catch(() => {});
    else video.pause();
  });

  $("btnRew10").addEventListener("click", () => {
    video.currentTime = Math.max(0, (video.currentTime || 0) - 10);
    showSeekRipple("left", "-10s");
  });

  $("btnFwd10").addEventListener("click", () => {
    const dur = Number.isFinite(video.duration) ? video.duration : Infinity;
    video.currentTime = Math.min(dur, (video.currentTime || 0) + 10);
    showSeekRipple("right", "+10s");
  });

  $("btnAspect").addEventListener("click", () => {
    state.aspectIdx = (state.aspectIdx + 1) % ASPECT_MODES.length;
    const mode = ASPECT_MODES[state.aspectIdx];
    video.style.objectFit = mode.fit;
    $("btnAspect").textContent = mode.label;
  });

  function applySpeed(val) {
    state.speed = val;
    video.playbackRate = val;
    $("btnSpeed").textContent = `${val.toFixed(val % 1 === 0 ? 1 : 2)}x`;
    document.querySelectorAll("#speedChipGroup .chip-btn").forEach((b) => {
      b.classList.toggle("active", Math.abs(Number(b.dataset.speed) - val) < 0.01);
    });
  }

  $("btnSpeed").addEventListener("click", () => {
    const idx = SPEEDS.findIndex((s) => Math.abs(s - state.speed) < 0.01);
    applySpeed(SPEEDS[(idx + 1) % SPEEDS.length]);
  });

  document.querySelectorAll("#speedChipGroup .chip-btn").forEach((btn) => {
    btn.addEventListener("click", () => applySpeed(Number(btn.dataset.speed)));
  });

  function updateVolumeUi() {
    const v = state.muted ? 0 : state.volume;
    $("quickVolSlider").value = String(v);
    $("settingsVolSlider").value = String(v);
    $("quickVolLabel").textContent = `${v}%`;
    $("settingsVolVal").textContent = `${v}%`;
    $("diagBoost").textContent = `${v}%`;
  }

  $("quickVolSlider").addEventListener("input", (e) => {
    dsp.ensureInit();
    state.volume = Number(e.target.value);
    state.muted = state.volume === 0;
    dsp.setVolume(state.volume, state.muted);
    updateVolumeUi();
  });

  $("settingsVolSlider").addEventListener("input", (e) => {
    dsp.ensureInit();
    state.volume = Number(e.target.value);
    state.muted = state.volume === 0;
    dsp.setVolume(state.volume, state.muted);
    updateVolumeUi();
  });

  $("btnMute").addEventListener("click", () => {
    dsp.ensureInit();
    state.muted = !state.muted;
    dsp.setVolume(state.volume, state.muted);
    updateVolumeUi();
  });

  $("btnFullscreen").addEventListener("click", () => {
    if (!document.fullscreenElement) {
      root.requestFullscreen?.().catch(() => {});
    } else {
      document.exitFullscreen?.().catch(() => {});
    }
  });

  $("btnScreenshot").addEventListener("click", () => {
    if (!video.videoWidth || !video.videoHeight) return;
    try {
      const c = document.createElement("canvas");
      c.width = video.videoWidth;
      c.height = video.videoHeight;
      c.getContext("2d").drawImage(video, 0, 0, c.width, c.height);
      const a = document.createElement("a");
      a.download = `QDM_${Date.now()}.png`;
      a.href = c.toDataURL("image/png");
      a.click();
      showGestureHud("Saved PNG");
    } catch (_) {
      showGestureHud("Screenshot blocked");
    }
  });

  // Seek Strip + Tooltip
  const seekInput = $("seekInput");
  const seekTooltip = $("seekTooltip");
  let isSeeking = false;

  seekInput.addEventListener("input", () => {
    isSeeking = true;
    const dur = Number.isFinite(video.duration) ? video.duration : 0;
    const target = (Number(seekInput.value) / 1000) * dur;
    $("timeCurrent").textContent = formatTime(target);
    seekTooltip.textContent = formatTimeFull(target);
    seekTooltip.style.left = `${Number(seekInput.value) / 10}%`;
    seekTooltip.classList.remove("hidden");
  });

  seekInput.addEventListener("change", () => {
    const dur = Number.isFinite(video.duration) ? video.duration : 0;
    video.currentTime = (Number(seekInput.value) / 1000) * dur;
    isSeeking = false;
    seekTooltip.classList.add("hidden");
  });

  $("seekWrap").addEventListener("mousemove", (e) => {
    const rect = $("seekWrap").getBoundingClientRect();
    const frac = Math.max(0, Math.min(1, (e.clientX - rect.left) / Math.max(1, rect.width)));
    const dur = Number.isFinite(video.duration) ? video.duration : 0;
    seekTooltip.textContent = formatTimeFull(frac * dur);
    seekTooltip.style.left = `${frac * 100}%`;
    seekTooltip.classList.remove("hidden");
  });
  $("seekWrap").addEventListener("mouseleave", () => {
    if (!isSeeking) seekTooltip.classList.add("hidden");
  });

  // Drawers
  function toggleDrawer(id, open) {
    const el = $(id);
    if (open) {
      $("settingsDrawer").classList.add("hidden");
      $("explorerDrawer").classList.add("hidden");
      el.classList.remove("hidden");
      setControlsVisible(true);
    } else {
      el.classList.add("hidden");
    }
  }
  $("btnSettings").addEventListener("click", () => toggleDrawer("settingsDrawer", $("settingsDrawer").classList.contains("hidden")));
  $("btnCloseSettings").addEventListener("click", () => toggleDrawer("settingsDrawer", false));
  $("btnSubQuick").addEventListener("click", () => toggleDrawer("settingsDrawer", true));
  $("btnExplorer").addEventListener("click", () => {
    const willOpen = $("explorerDrawer").classList.contains("hidden");
    toggleDrawer("explorerDrawer", willOpen);
    if (willOpen) fetchExplorer(state.currentPath);
  });
  $("btnCloseExplorer").addEventListener("click", () => toggleDrawer("explorerDrawer", false));

  // Dolby Atmos & 5-Band EQ Wiring
  $("toggleDolbyAtmos").addEventListener("click", () => {
    dsp.ensureInit();
    const next = !dsp.dolbyEnabled;
    $("toggleDolbyAtmos").classList.toggle("on", next);
    $("toggleDolbyAtmos").setAttribute("aria-checked", String(next));
    dsp.setDolby(next, dsp.dolbyProfile);
  });

  document.querySelectorAll("#dolbyModeGroup .chip-btn").forEach((b) => {
    b.addEventListener("click", () => {
      dsp.ensureInit();
      document.querySelectorAll("#dolbyModeGroup .chip-btn").forEach((x) => x.classList.remove("active"));
      b.classList.add("active");
      dsp.setDolby(dsp.dolbyEnabled, b.dataset.dolby);
    });
  });

  function syncEqSliders(bands) {
    bands.forEach((v, i) => {
      const sl = document.querySelector(`#eqCustomPanel input[data-band="${i}"]`);
      if (sl) sl.value = String(v);
      const lbl = $(`eqVal${i}`);
      if (lbl) lbl.textContent = `${v >= 0 ? "+" : ""}${v}dB`;
    });
  }

  document.querySelectorAll("#eqPresetGroup .chip-btn").forEach((b) => {
    b.addEventListener("click", () => {
      dsp.ensureInit();
      const key = b.dataset.eq;
      document.querySelectorAll("#eqPresetGroup .chip-btn").forEach((x) => x.classList.remove("active"));
      b.classList.add("active");
      $("eqPresetLabel").textContent = window.QDM_EQ_PRESETS[key].label;
      dsp.setEqPreset(key);
      if (key !== "custom") {
        syncEqSliders(window.QDM_EQ_PRESETS[key].bands);
      } else {
        syncEqSliders(dsp.customBands);
      }
    });
  });

  document.querySelectorAll("#eqCustomPanel input[data-band]").forEach((sl) => {
    sl.addEventListener("input", () => {
      dsp.ensureInit();
      const idx = Number(sl.dataset.band);
      const val = Number(sl.value);
      $(`eqVal${idx}`).textContent = `${val >= 0 ? "+" : ""}${val}dB`;
      dsp.setCustomBand(idx, val);
      $("eqPresetLabel").textContent = "Custom";
      document.querySelectorAll("#eqPresetGroup .chip-btn").forEach((x) => {
        x.classList.toggle("active", x.dataset.eq === "custom");
      });
    });
  });

  // Jump to Time
  $("btnJumpGo").addEventListener("click", () => {
    const sec = parseTimestamp($("jumpTimeInput").value);
    if (sec !== null) {
      video.currentTime = Math.max(0, Math.min(video.duration || sec, sec));
      showGestureHud(`Jumped ${formatTimeFull(sec)}`);
    }
  });

  // Subtitles (UTF-8 & Windows-1256)
  function parseSrtVtt(text) {
    const blocks = text.replace(/\r\n/g, "\n").replace(/\r/g, "\n").split(/\n{2,}/);
    const re = /(\d{1,2}:)?(\d{2}):(\d{2})[.,](\d{3})\s*-->\s*(\d{1,2}:)?(\d{2}):(\d{2})[.,](\d{3})/;
    const cues = [];
    for (const blk of blocks) {
      const lines = blk.split("\n").map((l) => l.trim()).filter(Boolean);
      const ti = lines.findIndex((l) => re.test(l));
      if (ti < 0) continue;
      const m = re.exec(lines[ti]);
      const toS = (h, mm, ss, ms) => (Number((h || "0").replace(":", "")) * 3600) + Number(mm) * 60 + Number(ss) + Number(ms) / 1000;
      cues.push({ start: toS(m[1], m[2], m[3], m[4]), end: toS(m[5], m[6], m[7], m[8]), text: lines.slice(ti + 1).join("\n").replace(/<[^>]+>/g, "") });
    }
    return cues.sort((a, b) => a.start - b.start);
  }

  $("subFileInput").addEventListener("change", (e) => {
    const file = e.target.files?.[0];
    if (!file) return;
    const reader = new FileReader();
    reader.onload = () => {
      try {
        const enc = $("subEncodingSelect").value || "utf-8";
        const text = new TextDecoder(enc).decode(reader.result);
        state.subCues = parseSrtVtt(text);
        $("subTrackLabel").textContent = `${file.name} (${state.subCues.length} cues)`;
      } catch (_) {
        $("subTrackLabel").textContent = "Failed to decode subtitle";
      }
    };
    reader.readAsArrayBuffer(file);
  });
  $("btnClearSub").addEventListener("click", () => {
    state.subCues = [];
    $("subTrackLabel").textContent = "No subtitle loaded";
    $("subtitleText").classList.add("hidden");
  });
  $("subSizeSlider").addEventListener("input", (e) => {
    root.style.setProperty("--sub-size", `${e.target.value}px`);
    $("subSizeVal").textContent = `${e.target.value}px`;
  });
  $("subOpacitySlider").addEventListener("input", (e) => {
    root.style.setProperty("--sub-bg-opacity", String(Number(e.target.value) / 100));
    $("subOpacityVal").textContent = `${e.target.value}%`;
  });
  $("subColorInput").addEventListener("input", (e) => {
    root.style.setProperty("--sub-color", e.target.value);
  });
  $("btnSubDir").addEventListener("click", () => {
    state.subDir = state.subDir === "rtl" ? "ltr" : "rtl";
    $("subtitleOverlay").setAttribute("dir", state.subDir);
    $("btnSubDir").textContent = state.subDir.toUpperCase();
  });
  $("btnSubSyncMinus").addEventListener("click", () => {
    state.subOffsetSec = Math.max(-5, state.subOffsetSec - 0.5);
    $("subSyncVal").textContent = `${state.subOffsetSec >= 0 ? "+" : ""}${state.subOffsetSec.toFixed(1)}s`;
  });
  $("btnSubSyncPlus").addEventListener("click", () => {
    state.subOffsetSec = Math.min(5, state.subOffsetSec + 0.5);
    $("subSyncVal").textContent = `${state.subOffsetSec >= 0 ? "+" : ""}${state.subOffsetSec.toFixed(1)}s`;
  });
  $("toggleAutoPlay").addEventListener("click", () => {
    state.autoPlayNext = !state.autoPlayNext;
    $("toggleAutoPlay").classList.toggle("on", state.autoPlayNext);
    $("toggleAutoPlay").setAttribute("aria-checked", String(state.autoPlayNext));
  });

  // Pointer Gestures (zero blue flash, persistent tap toggle, vertical Vol/Bright, double-tap ±10s, long-press 2x)
  const surf = $("gestureSurface");
  let ptrStart = null;
  let lastTap = { time: 0, x: 0 };
  let longPressTimer = null;
  let isTemp2x = false;

  surf.addEventListener("pointerdown", (e) => {
    dsp.ensureInit();
    ptrStart = { x: e.clientX, y: e.clientY, startVol: state.volume, startBright: state.brightness, moved: false };
    longPressTimer = setTimeout(() => {
      if (ptrStart && !ptrStart.moved) {
        isTemp2x = true;
        video.playbackRate = 2.0;
        $("speed2xPill").classList.remove("hidden");
      }
    }, 420);
  });

  surf.addEventListener("pointermove", (e) => {
    if (!ptrStart) return;
    const dy = ptrStart.y - e.clientY;
    const dx = Math.abs(e.clientX - ptrStart.x);
    if (Math.abs(dy) > 12 || dx > 12) {
      ptrStart.moved = true;
      clearTimeout(longPressTimer);
    }
    if (Math.abs(dy) > 12 && Math.abs(dy) > dx) {
      const frac = dy / Math.max(200, window.innerHeight * 0.6);
      if (ptrStart.x < window.innerWidth / 2) {
        state.brightness = Math.max(0.2, Math.min(1.0, ptrStart.startBright + frac));
        video.style.filter = `brightness(${state.brightness})`;
        showGestureHud(`Brightness ${Math.round(state.brightness * 100)}%`);
      } else {
        state.volume = Math.round(Math.max(0, Math.min(200, ptrStart.startVol + frac * 180)));
        state.muted = state.volume === 0;
        dsp.setVolume(state.volume, state.muted);
        updateVolumeUi();
        showGestureHud(`Volume ${state.volume}%`);
      }
    }
  });

  function endPointer(e) {
    clearTimeout(longPressTimer);
    if (isTemp2x) {
      isTemp2x = false;
      video.playbackRate = state.speed;
      $("speed2xPill").classList.add("hidden");
      ptrStart = null;
      return;
    }
    if (ptrStart && !ptrStart.moved) {
      const now = Date.now();
      if (now - lastTap.time < 280) {
        const w = window.innerWidth;
        if (e.clientX < w * 0.35) {
          video.currentTime = Math.max(0, (video.currentTime || 0) - 10);
          showSeekRipple("left", "-10s");
        } else if (e.clientX > w * 0.65) {
          video.currentTime = Math.min(video.duration || Infinity, (video.currentTime || 0) + 10);
          showSeekRipple("right", "+10s");
        } else {
          if (video.paused) video.play().catch(() => {}); else video.pause();
        }
        lastTap.time = 0;
      } else {
        lastTap = { time: now, x: e.clientX };
        if ($("settingsDrawer").classList.contains("hidden") && $("explorerDrawer").classList.contains("hidden")) {
          setControlsVisible(!state.controlsOn);
        } else {
          toggleDrawer("settingsDrawer", false);
          toggleDrawer("explorerDrawer", false);
        }
      }
    }
    ptrStart = null;
  }

  surf.addEventListener("pointerup", endPointer);
  surf.addEventListener("pointercancel", endPointer);

  // Video Events & Loop
  video.addEventListener("play", syncPlayIcon);
  video.addEventListener("pause", syncPlayIcon);
  video.addEventListener("ended", () => {
    syncPlayIcon();
    if (state.autoPlayNext) triggerAutoplayNext();
  });
  video.addEventListener("loadedmetadata", () => {
    $("diagRes").textContent = `${video.videoWidth}×${video.videoHeight}`;
    $("timeDuration").textContent = formatTime(video.duration);
  });
  video.addEventListener("timeupdate", () => {
    const cur = video.currentTime || 0;
    const dur = Number.isFinite(video.duration) && video.duration > 0 ? video.duration : 0;
    if (!isSeeking && dur > 0) {
      $("timeCurrent").textContent = formatTime(cur);
      $("timeDuration").textContent = formatTime(dur);
      const frac = cur / dur;
      seekInput.value = String(Math.round(frac * 1000));
      $("seekPlayed").style.width = `${frac * 100}%`;
    }
    if (dur > 0 && video.buffered.length > 0) {
      const bEnd = video.buffered.end(video.buffered.length - 1);
      const bFrac = Math.min(1, bEnd / dur);
      $("seekBuffered").style.width = `${bFrac * 100}%`;
      $("diagBuf").textContent = `${Math.round(bFrac * 100)}%`;
    }
    const adj = cur - state.subOffsetSec;
    const cue = state.subCues.find((c) => adj >= c.start && adj <= c.end);
    const subEl = $("subtitleText");
    if (cue) {
      subEl.textContent = cue.text;
      subEl.classList.remove("hidden");
    } else {
      subEl.classList.add("hidden");
    }
  });

  // Real Server Telemetry & Sync
  function applyTelemetry(data) {
    const pct = Math.max(0, Math.min(100, Math.round(data.battery ?? 100)));
    const chg = Boolean(data.charging);
    const low = pct < 15 && !chg;
    $("batteryText").textContent = `${pct}%${chg ? " ⚡" : (low ? " !" : "")}`;
    $("batteryPill").classList.toggle("low", low);

    const net = data.mode || "Wi-Fi";
    $("netPill").textContent = net;
    $("netPill").classList.toggle("hotspot", net === "Hotspot");

    const live = Boolean(data.isLive);
    $("liveBadge").classList.toggle("hidden", !live);
    const dlPct = Math.round(data.percent || 0);
    const speedMb = ((data.speedBytesPerSec || 0) / (1024 * 1024)).toFixed(1);
    $("liveBadgeText").textContent = `LIVE • ${dlPct}% • ${speedMb} MB/s`;

    const rateMb = ((data.serverRateBps || 0) / (1024 * 1024)).toFixed(1);
    $("diagRate").textContent = `${rateMb} MB/s`;
    if (data.engine) $("diagEngine").textContent = data.engine;
  }

  async function pollServerStatus() {
    if (!isServerMode) return;
    try {
      const r = await fetch(`/api/status?token=${encodeURIComponent(token)}`, { cache: "no-store" });
      if (r.ok) applyTelemetry(await r.json());
    } catch (_) {}
  }

  async function syncPositionFromServer() {
    if (!isServerMode || initialTaskId <= 0) return;
    try {
      const r = await fetch(`/api/sync/position?token=${encodeURIComponent(token)}&taskId=${initialTaskId}`);
      if (!r.ok) return;
      const d = await r.json();
      if (d.positionMs > 1000) {
        const jump = () => { video.currentTime = d.positionMs / 1000; };
        if (video.readyState >= 1) jump();
        else video.addEventListener("loadedmetadata", jump, { once: true });
      }
      if (d.playbackSpeed) applySpeed(Number(d.playbackSpeed));
    } catch (_) {}
  }

  function postPositionToServer() {
    if (!isServerMode || initialTaskId <= 0 || video.paused) return;
    fetch(`/api/sync/position?token=${encodeURIComponent(token)}`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        taskId: initialTaskId,
        positionMs: Math.round((video.currentTime || 0) * 1000),
        playbackSpeed: state.speed,
        subtitleOffsetMs: Math.round(state.subOffsetSec * 1000)
      })
    }).catch(() => {});
  }

  // Explorer
  function humanBytes(b) {
    if (!b || b <= 0) return "0 B";
    const u = ["B", "KB", "MB", "GB", "TB"];
    const i = Math.min(u.length - 1, Math.floor(Math.log(b) / Math.log(1024)));
    return `${(b / Math.pow(1024, i)).toFixed(i === 0 ? 0 : 1)} ${u[i]}`;
  }

  function renderExplorer(items) {
    const q = ($("explorerSearch").value || "").trim().toLowerCase();
    const list = $("explorerList");
    list.innerHTML = "";
    const filtered = items.filter((it) => !q || it.name.toLowerCase().includes(q));
    state.explorerFiles = filtered.filter((it) => !it.isDir && /\.(mp4|mkv|webm|mov|ts|m3u8|m4v)$/i.test(it.name));
    filtered.forEach((it) => {
      const row = document.createElement("div");
      row.className = "explorer-item" + (it.streamUrl && it.streamUrl === state.activeExplorerUrl ? " active" : "");
      const info = document.createElement("div");
      info.className = "explorer-item-info";
      info.innerHTML = `<div class="explorer-item-name ltr">${it.isDir ? "📁 " : "🎬 "}${it.name.replace(/</g, "&lt;")}</div>` +
        `<div class="explorer-item-meta ltr">${it.isDir ? "Folder" : humanBytes(it.size)}${it.resumeMs > 0 ? " • Resume " + formatTime(it.resumeMs / 1000) : ""}</div>`;
      row.appendChild(info);
      if (!it.isDir) {
        const actions = document.createElement("div");
        actions.className = "explorer-item-actions";
        const dl = document.createElement("a");
        dl.className = "btn-glass ltr";
        dl.href = it.downloadUrl || "#";
        dl.textContent = "↓";
        dl.onclick = (e) => e.stopPropagation();
        actions.appendChild(dl);
        row.appendChild(actions);
      }
      row.addEventListener("click", () => {
        if (it.isDir) {
          fetchExplorer(it.path);
        } else {
          loadMedia(it.streamUrl, it.ext === "m3u8", it.name);
          toggleDrawer("explorerDrawer", false);
        }
      });
      list.appendChild(row);
    });
  }

  async function fetchExplorer(path) {
    state.currentPath = path || "";
    $("explorerPath").textContent = "/" + state.currentPath;
    if (!isServerMode) return;
    try {
      const r = await fetch(`/api/explorer?path=${encodeURIComponent(state.currentPath)}&token=${encodeURIComponent(token)}`);
      if (r.ok) {
        const d = await r.json();
        renderExplorer(d.items || []);
      }
    } catch (_) {}
  }

  $("btnExplorerUp").addEventListener("click", () => {
    const parts = state.currentPath.split("/").filter(Boolean);
    parts.pop();
    fetchExplorer(parts.join("/"));
  });
  $("explorerSearch").addEventListener("input", () => fetchExplorer(state.currentPath));

  function playAdjacent(step) {
    const files = state.explorerFiles;
    if (!files.length) return;
    const idx = files.findIndex((f) => f.streamUrl === state.activeExplorerUrl);
    const nextIdx = (idx + step + files.length) % files.length;
    const item = files[nextIdx];
    if (item) loadMedia(item.streamUrl, item.ext === "m3u8", item.name);
  }
  $("btnPrevFile").addEventListener("click", () => playAdjacent(-1));
  $("btnNextFile").addEventListener("click", () => playAdjacent(1));

  function cancelAutoplayCountdown() {
    clearInterval(state.autoplayTimer);
    state.autoplayTimer = null;
    $("autoplayBanner").classList.add("hidden");
  }

  function triggerAutoplayNext() {
    const files = state.explorerFiles;
    if (!files.length) return;
    const idx = files.findIndex((f) => f.streamUrl === state.activeExplorerUrl);
    const next = idx >= 0 ? files[idx + 1] : null;
    if (!next) return;
    let secs = 5;
    $("autoplayNextName").textContent = next.name;
    $("autoplaySecs").textContent = String(secs);
    $("autoplayBanner").classList.remove("hidden");
    $("btnAutoplayPlayNow").onclick = () => {
      cancelAutoplayCountdown();
      loadMedia(next.streamUrl, next.ext === "m3u8", next.name);
    };
    $("btnAutoplayCancel").onclick = cancelAutoplayCountdown;
    clearInterval(state.autoplayTimer);
    state.autoplayTimer = setInterval(() => {
      secs--;
      if (secs <= 0) {
        cancelAutoplayCountdown();
        loadMedia(next.streamUrl, next.ext === "m3u8", next.name);
      } else {
        $("autoplaySecs").textContent = String(secs);
      }
    }, 1000);
  }

  // Test mode fallback controls (hidden on Server Mode)
  $("diagMode").textContent = isServerMode ? "QDM Server" : "Local Test";
  $("testTelemetrySection").style.display = isServerMode ? "none" : "";
  if (!isServerMode) {
    $("simToggleLive").addEventListener("click", () => {
      state.testLive = !state.testLive;
      $("simToggleLive").classList.toggle("on", state.testLive);
      applyTelemetry({ isLive: state.testLive, battery: state.testBattery, charging: false, mode: "Wi-Fi", percent: 42, speedBytesPerSec: 8 * 1024 * 1024 });
    });
    $("simBattSlider").addEventListener("input", (e) => {
      state.testBattery = Number(e.target.value);
      $("simBattVal").textContent = `${state.testBattery}%`;
      applyTelemetry({ isLive: state.testLive, battery: state.testBattery, charging: false, mode: "Wi-Fi" });
    });
    applyTelemetry({ isLive: false, battery: 85, charging: false, mode: "Wi-Fi" });
  } else {
    loadMedia(mediaUrl, initialIsHls, $("titleText").textContent);
    pollServerStatus();
    syncPositionFromServer();
    fetchExplorer("");
    setInterval(pollServerStatus, 2500);
    setInterval(postPositionToServer, 4000);
  }

  updateVolumeUi();
})();
