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
        if (response && response.contextId) {
          return browser.runtime.sendMessage({
            type: "bindTab",
            contextId: response.contextId
          });
        }
      })
      .catch(() => {});
  } catch (e) {}
})();
