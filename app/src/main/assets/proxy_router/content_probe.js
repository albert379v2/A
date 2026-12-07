(() => {
  if (window.__vaultTabProbeSent) return;
  window.__vaultTabProbeSent = true;

  function applyPageSpoof(spoof) {
    if (!spoof) return;
    try {
      const script = document.createElement("script");
      const cfgJson = JSON.stringify(spoof);
      script.textContent = `(() => {
        const cfg = ${cfgJson};
        const defineProp = (obj, prop, value) => {
          try {
            Object.defineProperty(obj, prop, {
              get: () => value,
              configurable: true
            });
          } catch (e) {}
        };

        if (cfg.localeCode) {
          defineProp(Navigator.prototype, "language", cfg.localeCode);
          const base = cfg.localeCode.split("-")[0];
          defineProp(Navigator.prototype, "languages", Object.freeze([cfg.localeCode, base]));
        }

        if (cfg.antiFingerprint) {
          defineProp(Navigator.prototype, "webdriver", false);
          if (cfg.platform) defineProp(Navigator.prototype, "platform", cfg.platform);
          if (cfg.hardwareConcurrency > 0) {
            defineProp(Navigator.prototype, "hardwareConcurrency", cfg.hardwareConcurrency);
          }
          if (cfg.deviceMemoryGb > 0 && "deviceMemory" in Navigator.prototype) {
            defineProp(Navigator.prototype, "deviceMemory", cfg.deviceMemoryGb);
          }
          if (cfg.screenWidth > 0 && cfg.screenHeight > 0) {
            defineProp(Screen.prototype, "width", cfg.screenWidth);
            defineProp(Screen.prototype, "height", cfg.screenHeight);
            defineProp(Screen.prototype, "availWidth", cfg.screenWidth);
            defineProp(Screen.prototype, "availHeight", cfg.screenHeight);
          }
          if (cfg.pixelRatio > 0) {
            defineProp(window, "devicePixelRatio", cfg.pixelRatio);
          }

          if (cfg.webglVendor || cfg.webglRenderer) {
            const patchWebGL = (Proto) => {
              if (!Proto || !Proto.prototype || !Proto.prototype.getParameter) return;
              const origGetParam = Proto.prototype.getParameter;
              Proto.prototype.getParameter = function(param) {
                if (param === 37445 && cfg.webglVendor) return cfg.webglVendor;
                if (param === 37446 && cfg.webglRenderer) return cfg.webglRenderer;
                return origGetParam.apply(this, arguments);
              };
            };
            patchWebGL(window.WebGLRenderingContext);
            patchWebGL(window.WebGL2RenderingContext);
          }

          if (cfg.seed) {
            const seed = Number(cfg.seed) || 1337;
            const origToDataURL = HTMLCanvasElement.prototype.toDataURL;
            HTMLCanvasElement.prototype.toDataURL = function() {
              try {
                const ctx = this.getContext("2d");
                if (ctx && this.width > 0 && this.height > 0) {
                  const img = ctx.getImageData(0, 0, 1, 1);
                  img.data[0] = (img.data[0] ^ (seed & 1)) & 255;
                  img.data[2] = (img.data[2] ^ ((seed >> 1) & 1)) & 255;
                  ctx.putImageData(img, 0, 0);
                }
              } catch (e) {}
              return origToDataURL.apply(this, arguments);
            };
          }
        }

        if (cfg.blockWebRtc) {
          try {
            const blockedRtc = function() {
              throw new DOMException("WebRTC disabled by VaultTab profile isolation", "NotAllowedError");
            };
            window.RTCPeerConnection = blockedRtc;
            window.webkitRTCPeerConnection = blockedRtc;
            window.mozRTCPeerConnection = blockedRtc;
          } catch (e) {}
        }
      })();`;
      (document.documentElement || document.head || document).appendChild(script);
      script.remove();
    } catch (e) {}
  }

  try {
    browser.runtime
      .sendNativeMessage("proxy_router_session", {
        type: "probe",
        href: window.location ? window.location.href : ""
      })
      .then((response) => {
        if (response && response.spoof) {
          applyPageSpoof(response.spoof);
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
