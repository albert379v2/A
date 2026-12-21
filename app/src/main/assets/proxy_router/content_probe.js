(() => {
  if (window.__vaultTabProbeSent) return;
  window.__vaultTabProbeSent = true;

  const initialSpoof = window.__vaultTabPreSpoof || {
    antiFingerprint: true,
    blockWebRtc: true,
    hardwareConcurrency: 8,
    webglVendor: "Qualcomm",
    webglRenderer: "Adreno (TM) 650",
    seed: 0
  };

  function injectPageShield(initialCfg) {
    try {
      const script = document.createElement("script");
      const cfgJson = JSON.stringify(initialCfg);
      script.textContent = `(() => {
        if (window.__vaultTabPageShieldInstalled) return;
        window.__vaultTabPageShieldInstalled = true;

        const cfg = ${cfgJson};
        window.addEventListener("__vaultTabCfg", (ev) => {
          try {
            if (ev && typeof ev.detail === "string") {
              const next = JSON.parse(ev.detail);
              Object.assign(cfg, next);
            }
          } catch (e) {}
        });

        function mulberry32(a) {
          let t = a >>> 0;
          return function() {
            t += 0x6D2B79F5;
            let r = Math.imul(t ^ (t >>> 15), 1 | t);
            r ^= r + Math.imul(r ^ (r >>> 7), 61 | r);
            return ((r ^ (r >>> 14)) >>> 0) / 4294967296;
          };
        }

        function applyDeterministicCanvasNoise(imgData, seed, width, height) {
          const data = imgData.data;
          const totalPixels = Math.floor(data.length / 4);
          if (totalPixels <= 0) return;
          const rng = mulberry32((Number(seed) ^ (width * 73856093) ^ (height * 19349663)) >>> 0);
          const steps = Math.min(24, totalPixels);
          for (let i = 0; i < steps; i++) {
            const pIdx = Math.floor(rng() * totalPixels) * 4;
            if (data[pIdx + 3] === 0) continue;
            const channel = Math.floor(rng() * 3);
            const delta = rng() > 0.5 ? 1 : -1;
            const cur = data[pIdx + channel];
            data[pIdx + channel] = cur === 255 ? 254 : (cur === 0 ? 1 : cur + delta);
          }
        }

        function patchWindow(win) {
          try {
            if (!win || win.__vaultWindowPatched) return;
            win.__vaultWindowPatched = true;

            const defGetter = (proto, prop, getter) => {
              if (!proto) return;
              const origDesc = Object.getOwnPropertyDescriptor(proto, prop);
              try {
                Object.defineProperty(proto, prop, {
                  get: function() {
                    return getter(this, origDesc);
                  },
                  configurable: true
                });
              } catch (e) {}
            };

            // Locale & Navigator
            if (win.Navigator && win.Navigator.prototype) {
              const NavP = win.Navigator.prototype;
              defGetter(NavP, "language", (self, orig) => {
                if (cfg.localeCode) return cfg.localeCode;
                return orig && orig.get ? orig.get.call(self) : "en-US";
              });
              defGetter(NavP, "languages", (self, orig) => {
                if (cfg.localeCode) {
                  const base = cfg.localeCode.split("-")[0];
                  return Object.freeze(base && base !== cfg.localeCode ? [cfg.localeCode, base] : [cfg.localeCode]);
                }
                return orig && orig.get ? orig.get.call(self) : ["en-US", "en"];
              });
              defGetter(NavP, "webdriver", (self, orig) => {
                if (cfg.antiFingerprint) return false;
                return orig && orig.get ? orig.get.call(self) : false;
              });
              defGetter(NavP, "platform", (self, orig) => {
                if (cfg.antiFingerprint && cfg.platform) return cfg.platform;
                return orig && orig.get ? orig.get.call(self) : "Linux armv8l";
              });
              defGetter(NavP, "hardwareConcurrency", (self, orig) => {
                if (cfg.antiFingerprint && cfg.hardwareConcurrency > 0) return cfg.hardwareConcurrency;
                return orig && orig.get ? orig.get.call(self) : 8;
              });
            }

            // Optional per-profile timezone override (keeps Intl & Date offset aligned with proxy IP)
            if (win.Intl && win.Intl.DateTimeFormat && win.Intl.DateTimeFormat.prototype) {
              const OrigDTF = win.Intl.DateTimeFormat;
              const origResolved = OrigDTF.prototype.resolvedOptions;
              const getZoneOffsetMinutes = (dateObj, tz) => {
                try {
                  const d = dateObj instanceof Date ? dateObj : new Date(dateObj);
                  if (Number.isNaN(d.getTime())) return null;
                  const parts = new OrigDTF("en-US", {
                    timeZone: tz,
                    hour12: false,
                    year: "numeric",
                    month: "2-digit",
                    day: "2-digit",
                    hour: "2-digit",
                    minute: "2-digit",
                    second: "2-digit"
                  }).formatToParts(d);
                  const map = {};
                  for (const p of parts) map[p.type] = p.value;
                  const h = map.hour === "24" ? 0 : Number(map.hour);
                  const asUtc = Date.UTC(
                    Number(map.year),
                    Number(map.month) - 1,
                    Number(map.day),
                    h,
                    Number(map.minute),
                    Number(map.second)
                  );
                  return Math.round((d.getTime() - asUtc) / 60000);
                } catch (e) {
                  return null;
                }
              };

              if (origResolved) {
                OrigDTF.prototype.resolvedOptions = function() {
                  const res = origResolved.call(this);
                  if (cfg.timezone && !this.__vaultHasExplicitTz) {
                    res.timeZone = cfg.timezone;
                  }
                  return res;
                };
              }

              const WrappedDTF = function(locales, options) {
                const hasExplicit = options && options.timeZone;
                const nextOpts = (cfg.timezone && !hasExplicit)
                  ? Object.assign({}, options || {}, { timeZone: cfg.timezone })
                  : options;
                const inst = new OrigDTF(locales, nextOpts);
                try {
                  Object.defineProperty(inst, "__vaultHasExplicitTz", { value: !!hasExplicit });
                } catch (e) {}
                return inst;
              };
              WrappedDTF.prototype = OrigDTF.prototype;
              WrappedDTF.supportedLocalesOf = OrigDTF.supportedLocalesOf.bind(OrigDTF);
              try {
                win.Intl.DateTimeFormat = WrappedDTF;
              } catch (e) {}

              if (win.Date && win.Date.prototype && win.Date.prototype.getTimezoneOffset) {
                const origOffset = win.Date.prototype.getTimezoneOffset;
                win.Date.prototype.getTimezoneOffset = function() {
                  if (cfg.timezone) {
                    const computed = getZoneOffsetMinutes(this, cfg.timezone);
                    if (computed !== null) return computed;
                  }
                  return origOffset.call(this);
                };
              }
            }

            // Screen dimensions & DPR
            if (win.Screen && win.Screen.prototype) {
              const ScrP = win.Screen.prototype;
              defGetter(ScrP, "width", (self, orig) =>
                (cfg.antiFingerprint && cfg.screenWidth > 0) ? cfg.screenWidth : (orig && orig.get ? orig.get.call(self) : 393)
              );
              defGetter(ScrP, "height", (self, orig) =>
                (cfg.antiFingerprint && cfg.screenHeight > 0) ? cfg.screenHeight : (orig && orig.get ? orig.get.call(self) : 873)
              );
              defGetter(ScrP, "availWidth", (self, orig) =>
                (cfg.antiFingerprint && cfg.screenWidth > 0) ? cfg.screenWidth : (orig && orig.get ? orig.get.call(self) : 393)
              );
              defGetter(ScrP, "availHeight", (self, orig) =>
                (cfg.antiFingerprint && cfg.screenHeight > 0) ? cfg.screenHeight : (orig && orig.get ? orig.get.call(self) : 873)
              );
            }

            defGetter(win, "devicePixelRatio", (self, orig) =>
              (cfg.antiFingerprint && cfg.pixelRatio > 0) ? cfg.pixelRatio : (orig && orig.get ? orig.get.call(self) : 2.75)
            );

            // WebGL Vendor / Renderer
            const patchWebGL = (Proto) => {
              if (!Proto || !Proto.prototype || !Proto.prototype.getParameter) return;
              const origGetParam = Proto.prototype.getParameter;
              Proto.prototype.getParameter = function(param) {
                if (cfg.antiFingerprint) {
                  if (param === 37445 && cfg.webglVendor) return cfg.webglVendor;
                  if (param === 37446 && cfg.webglRenderer) return cfg.webglRenderer;
                }
                return origGetParam.apply(this, arguments);
              };
            };
            patchWebGL(win.WebGLRenderingContext);
            patchWebGL(win.WebGL2RenderingContext);

            // Canvas deterministic noise (toDataURL, toBlob, getImageData)
            if (win.HTMLCanvasElement && win.HTMLCanvasElement.prototype) {
              const origToDataURL = win.HTMLCanvasElement.prototype.toDataURL;
              const origToBlob = win.HTMLCanvasElement.prototype.toBlob;

              const makeNoisyClone = (canvas) => {
                if (!cfg.antiFingerprint || !cfg.seed || canvas.width <= 0 || canvas.height <= 0) {
                  return null;
                }
                try {
                  const ctx2d = canvas.getContext("2d");
                  if (!ctx2d) return null;
                  const clone = win.document.createElement("canvas");
                  clone.width = canvas.width;
                  clone.height = canvas.height;
                  const cloneCtx = clone.getContext("2d");
                  if (!cloneCtx) return null;
                  cloneCtx.drawImage(canvas, 0, 0);
                  const img = cloneCtx.getImageData(0, 0, clone.width, clone.height);
                  applyDeterministicCanvasNoise(img, cfg.seed, clone.width, clone.height);
                  cloneCtx.putImageData(img, 0, 0);
                  return clone;
                } catch (e) {
                  return null;
                }
              };

              win.HTMLCanvasElement.prototype.toDataURL = function() {
                const clone = makeNoisyClone(this);
                if (clone) return origToDataURL.apply(clone, arguments);
                return origToDataURL.apply(this, arguments);
              };

              if (origToBlob) {
                win.HTMLCanvasElement.prototype.toBlob = function() {
                  const clone = makeNoisyClone(this);
                  if (clone) return origToBlob.apply(clone, arguments);
                  return origToBlob.apply(this, arguments);
                };
              }
            }

            if (win.CanvasRenderingContext2D && win.CanvasRenderingContext2D.prototype) {
              const origGetImageData = win.CanvasRenderingContext2D.prototype.getImageData;
              win.CanvasRenderingContext2D.prototype.getImageData = function() {
                const img = origGetImageData.apply(this, arguments);
                if (cfg.antiFingerprint && cfg.seed && this.canvas && this.canvas.width > 0 && this.canvas.height > 0) {
                  try {
                    applyDeterministicCanvasNoise(img, cfg.seed, this.canvas.width, this.canvas.height);
                  } catch (e) {}
                }
                return img;
              };
            }

            // AudioBuffer deterministic noise
            if (win.AudioBuffer && win.AudioBuffer.prototype && win.AudioBuffer.prototype.getChannelData) {
              const origGetChannelData = win.AudioBuffer.prototype.getChannelData;
              const noisyBuffers = new WeakSet();
              win.AudioBuffer.prototype.getChannelData = function(channel) {
                const data = origGetChannelData.apply(this, arguments);
                if (cfg.antiFingerprint && cfg.seed && data && data.length > 0 && !noisyBuffers.has(data)) {
                  noisyBuffers.add(data);
                  try {
                    const rng = mulberry32((Number(cfg.seed) + Number(channel || 0) * 31337) >>> 0);
                    const count = Math.min(16, data.length);
                    for (let i = 0; i < count; i++) {
                      const idx = Math.floor(rng() * data.length);
                      data[idx] = data[idx] + (rng() - 0.5) * 1e-6;
                    }
                  } catch (e) {}
                }
                return data;
              };
            }

            // WebRTC blocking / leak guard
            const wrapRtc = (propName) => {
              const OrigRtc = win[propName];
              if (!OrigRtc) return;
              const GuardedRtc = function(...args) {
                if (cfg.blockWebRtc) {
                  throw new win.DOMException("WebRTC disabled by VaultTab profile isolation", "NotAllowedError");
                }
                return new OrigRtc(...args);
              };
              GuardedRtc.prototype = OrigRtc.prototype;
              try {
                win[propName] = GuardedRtc;
              } catch (e) {}
            };
            wrapRtc("RTCPeerConnection");
            wrapRtc("webkitRTCPeerConnection");
            wrapRtc("mozRTCPeerConnection");

            // Propagate synchronously into dynamically created about:blank / srcdoc iframes
            if (win.HTMLIFrameElement && win.HTMLIFrameElement.prototype) {
              const cwDesc = Object.getOwnPropertyDescriptor(win.HTMLIFrameElement.prototype, "contentWindow");
              if (cwDesc && cwDesc.get) {
                Object.defineProperty(win.HTMLIFrameElement.prototype, "contentWindow", {
                  get: function() {
                    const subWin = cwDesc.get.call(this);
                    if (subWin) patchWindow(subWin);
                    return subWin;
                  },
                  configurable: true
                });
              }
              const cdDesc = Object.getOwnPropertyDescriptor(win.HTMLIFrameElement.prototype, "contentDocument");
              if (cdDesc && cdDesc.get) {
                Object.defineProperty(win.HTMLIFrameElement.prototype, "contentDocument", {
                  get: function() {
                    const subDoc = cdDesc.get.call(this);
                    if (subDoc && subDoc.defaultView) patchWindow(subDoc.defaultView);
                    return subDoc;
                  },
                  configurable: true
                });
              }
            }
          } catch (e) {}
        }

        patchWindow(window);
      })();`;
      (document.documentElement || document.head || document).appendChild(script);
      script.remove();
    } catch (e) {}
  }

  function pushConfigUpdate(spoof) {
    if (!spoof) return;
    try {
      window.dispatchEvent(new CustomEvent("__vaultTabCfg", { detail: JSON.stringify(spoof) }));
    } catch (e) {}
  }

  window.__vaultTabUpdateCfg = pushConfigUpdate;
  injectPageShield(initialSpoof);

  function extractCheckMyIpSnapshot() {
    try {
      const body = document.body;
      if (!body) return null;
      // Preserve line breaks while normalizing wrapped IANA timezone names (e.g. "America/\nNew_York")
      const rawText = (body.innerText || body.textContent || "")
        .replace(/\r/g, "")
        .replace(/([A-Za-z_]+)\/\s+([A-Za-z_]+)/g, "$1/$2");
      const lines = rawText.split("\n").map((l) => l.replace(/\s+/g, " ").trim()).filter(Boolean);
      const compact = lines.join(" | ");

      const afterLabel = (regex, maxLookahead = 5) => {
        for (let i = 0; i < lines.length; i++) {
          if (regex.test(lines[i])) {
            const out = [];
            for (let j = i + 1; j < Math.min(lines.length, i + 1 + maxLookahead); j++) {
              out.push(lines[j]);
            }
            return out;
          }
        }
        return [];
      };

      const scoreWord = "(Excelente|Buena|Regular|Mala|Riesgosa|Pobre|Aceptable|Sospechosa|Moderada|Baja|Alta|Good|Fair|Poor|Excellent)";

      // Overall score: "Puntuación de reputación | Estimación | 80 | Buena"
      let overallScore = null;
      let overallLabel = "";
      const overallSectionMatch = compact.match(new RegExp(`Puntuaci[oó]n de reputaci[oó]n[\\s|A-Za-zÁÉÍÓÚáéíóú·]{0,120}?(\\d{1,3})[\\s|]+${scoreWord}`, "i"));
      if (overallSectionMatch) {
        const n = Number(overallSectionMatch[1]);
        if (n >= 0 && n <= 100) {
          overallScore = n;
          overallLabel = overallSectionMatch[2];
        }
      }
      if (overallScore === null) {
        const altOverall = compact.match(new RegExp(`(\\d{1,3})\\s+de\\s+100\\s*[·|]?\\s*${scoreWord}`, "i"));
        if (altOverall) {
          const n = Number(altOverall[1]);
          if (n >= 0 && n <= 100) {
            overallScore = n;
            overallLabel = altOverall[2];
          }
        }
      }

      const parseSubScore = (labelPattern) => {
        // Matches either "Reputación de la IP | Buena | 85", "Reputación de la IP | Buena 85", or "Reputación de la IP | 85"
        const withWord = compact.match(new RegExp(`${labelPattern}[\\s|]+${scoreWord}[\\s|]+(\\d{1,3})`, "i"));
        if (withWord) {
          const n = Number(withWord[2]);
          if (n >= 0 && n <= 100) return { label: withWord[1], score: n };
        }
        const numFirst = compact.match(new RegExp(`${labelPattern}[\\s|]+(\\d{1,3})[\\s|]+${scoreWord}`, "i"));
        if (numFirst) {
          const n = Number(numFirst[1]);
          if (n >= 0 && n <= 100) return { label: numFirst[2], score: n };
        }
        const numOnly = compact.match(new RegExp(`${labelPattern}[^0-9]{0,50}(\\d{1,3})`, "i"));
        if (numOnly) {
          const n = Number(numOnly[1]);
          if (n >= 0 && n <= 100) return { label: "", score: n };
        }
        return { label: "", score: null };
      };

      const ipRep = parseSubScore("Reputaci[oó]n de la IP");
      const brRep = parseSubScore("Reputaci[oó]n del navegador");

      const ipMatch = rawText.match(/\b((?:25[0-5]|2[0-4]\d|1?\d?\d)(?:\.(?:25[0-5]|2[0-4]\d|1?\d?\d)){3})\b/);
      const ipv6Line = lines.find((l) => /Sin direcci[oó]n IPv6/i.test(l)) || "";
      const ipv4 = ipMatch ? ipMatch[1] : "";

      let location = "";
      let isp = "";
      let connectionType = "";
      const connTypeMatch = compact.match(/(Centro de datos|Residencial|M[oó]vil|Proxy|VPN|Hosting)/i);
      if (connTypeMatch) connectionType = connTypeMatch[1];

      for (const l of lines) {
        if (!location && /,\s*(Estados Unidos|M[eé]xico|Espa[nñ]a|Colombia|Argentina|Brasil|Chile|Per[uú]|Canad[aá]|Francia|Alemania|Reino Unido|United States|Mexico|Spain|Brazil|Canada|Germany|France|United Kingdom)/i.test(l) && l.length < 80) {
          location = l.replace(/·\s*$/, "").trim();
        }
        if (!isp && /(Centro de datos|Residencial|M[oó]vil)/i.test(l) && l.includes("·")) {
          isp = l.split("·")[0].trim();
        }
      }

      const issuesMatch = rawText.match(/(\d+\s+problemas?\s+encontrados?(?:\s*·\s*[^.\n]+)?)/i);
      const issuesSummary = issuesMatch ? issuesMatch[1].trim() : "";

      const tzRegex = /((?:Africa|America|Asia|Atlantic|Australia|Europe|Indian|Pacific)\/[A-Za-z_]+(?:\/[A-Za-z_]+)?)/;
      const devLines = afterLabel(/^Tu dispositivo$/i, 5);
      const ipClockLines = afterLabel(/^Tu direcci[oó]n IP$/i, 5);
      const devTzMatch = devLines.join(" ").match(tzRegex);
      const ipTzMatch = ipClockLines.join(" ").match(tzRegex);
      const tzDiffMatch = rawText.match(/(\d+(?:[.,]\d+)?\s+horas?\s+de\s+diferencia)/i);

      const pickStatus = (labelRegex) => {
        const next = afterLabel(labelRegex, 2);
        return next.length > 0 ? next[0] : "";
      };

      const vpnProxyStatus = pickStatus(/^VPN o proxy$/i);
      const dnsLeakStatus = pickStatus(/^Fuga de DNS$/i);
      const webrtcStatus = pickStatus(/^Fuga de WebRTC$/i);
      const blacklistStatus = pickStatus(/^Listas negras$/i);
      const tzMatchStatus = pickStatus(/^Zona horaria frente a IP$/i);

      const bitsMatch = rawText.match(/~?\s*(\d{1,3}\s*bits)/i);
      const fpBits = bitsMatch ? `~${bitsMatch[1].replace(/^~\s*/, "")}` : "";
      const fpSummary = lines.find((l) => /(Firefox|Chrome|Safari)\s+\d+\s+en\s+Android/i.test(l)) || "";

      return {
        overallScore,
        overallLabel,
        ipScore: ipRep.score,
        ipLabel: ipRep.label,
        browserScore: brRep.score,
        browserLabel: brRep.label,
        issuesSummary,
        ip: ipv4,
        ipv6: ipv6Line,
        location,
        isp,
        connectionType,
        deviceClock: devLines.find((l) => /\d{1,2}:\d{2}:\d{2}/.test(l)) || devLines[0] || "",
        deviceTimezone: devTzMatch ? devTzMatch[1] : "",
        ipClock: ipClockLines.find((l) => /\d{1,2}:\d{2}:\d{2}/.test(l)) || ipClockLines[0] || "",
        ipTimezone: ipTzMatch ? ipTzMatch[1] : "",
        tzDifferenceLabel: tzDiffMatch ? tzDiffMatch[1] : "",
        vpnProxyStatus,
        dnsLeakStatus,
        webrtcStatus,
        blacklistStatus,
        tzMatchStatus,
        fingerprintBits: fpBits,
        fingerprintSummary: fpSummary,
        rawUrl: window.location ? window.location.href : ""
      };
    } catch (e) {
      return null;
    }
  }

  function startCheckMyIpPolling() {
    if (window.__vaultTabCheckMyIpPolling) return;
    window.__vaultTabCheckMyIpPolling = true;
    const isTop = (() => {
      try { return window.top === window; } catch (e) { return true; }
    })();
    if (!isTop) return;
    const host = (window.location && window.location.hostname ? window.location.hostname : "").toLowerCase();
    if (!host.endsWith("checkmyip.com")) return;

    let attempts = 0;
    const maxAttempts = 40;
    let sentFinal = false;

    const sendResult = (data) => {
      if (sentFinal) return;
      sentFinal = true;
      try {
        browser.runtime.sendNativeMessage("proxy_router_session", {
          type: "checkMyIpResult",
          isFinal: true,
          data: data || {}
        }).catch(() => {});
      } catch (e) {}
    };

    const tick = () => {
      if (sentFinal) return;
      attempts++;
      const data = extractCheckMyIpSnapshot();
      const hasScore = data && data.overallScore !== null;
      const hasPrivacy = data && (data.blacklistStatus || data.dnsLeakStatus || data.vpnProxyStatus);
      const pendingWords = /comprobando|analizando|calculando|ejecutando|checking|loading|\.\.\.|…/i;
      const privacyPending = pendingWords.test((data?.blacklistStatus || "") + " " + (data?.dnsLeakStatus || "") + " " + (data?.vpnProxyStatus || ""));
      const isComplete = !!(hasScore && hasPrivacy && !privacyPending);

      if (isComplete) {
        sendResult(data);
        return;
      }

      if (attempts >= maxAttempts) {
        sendResult(data);
        return;
      }

      setTimeout(tick, 600);
    };

    const begin = () => setTimeout(tick, 1200);
    if (document.readyState === "loading") {
      document.addEventListener("DOMContentLoaded", begin, { once: true });
      setTimeout(begin, 3000);
    } else {
      begin();
    }
  }

  const probeOnce = (retriesLeft) => {
    try {
      browser.runtime
        .sendNativeMessage("proxy_router_session", {
          type: "probe",
          href: window.location ? window.location.href : ""
        })
        .then((response) => {
          if (response && response.spoof) {
            pushConfigUpdate(response.spoof);
          }
          if (response && response.isCheckMyIpProbe) {
            startCheckMyIpPolling();
          }
          if (response && response.contextId) {
            return browser.runtime.sendMessage({
              type: "bindTab",
              contextId: response.contextId
            });
          }
        })
        .catch(() => {
          if (retriesLeft > 0) {
            setTimeout(() => probeOnce(retriesLeft - 1), 350);
          }
        });
    } catch (e) {
      if (retriesLeft > 0) {
        setTimeout(() => probeOnce(retriesLeft - 1), 350);
      }
    }
  };
  probeOnce(2);
})();
