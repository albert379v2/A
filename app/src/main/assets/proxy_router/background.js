const NATIVE_HOST = "proxy_router_host";

let rulesByContext = {};
let spoofsByContext = {};
let activeContextId = "";
let pendingProbeContextId = "";
const tabToContext = {};
const cookieStoreToContext = {};
let nativePort = null;
let registeredPreSpoof = null;
let lastPreSpoofJson = "";
let preSpoofSeq = 0;

function isSharedCookieStore(storeId) {
  return !storeId || storeId === "firefox-default" || storeId === "firefox-private";
}

function utf8ToBase64(input) {
  try {
    const bytes = new TextEncoder().encode(input);
    let binary = "";
    for (let i = 0; i < bytes.length; i++) {
      binary += String.fromCharCode(bytes[i]);
    }
    return btoa(binary);
  } catch (e) {
    try {
      return btoa(unescape(encodeURIComponent(input)));
    } catch (e2) {
      return "";
    }
  }
}

function notifyProxyError(message) {
  if (!message) return;
  try {
    if (nativePort) {
      nativePort.postMessage({ type: "proxyError", message: String(message) });
    }
  } catch (e) {}
}

function shouldBlockWebRtcForActive() {
  const activeSpoof = activeContextId ? spoofsByContext[activeContextId] : null;
  if (activeSpoof && typeof activeSpoof.blockWebRtc === "boolean") {
    return activeSpoof.blockWebRtc;
  }
  const values = Object.values(spoofsByContext);
  if (values.length > 0 && typeof values[0].blockWebRtc === "boolean") {
    return values[0].blockWebRtc;
  }
  return true;
}

function syncWebRtcPrivacy() {
  if (!browser.privacy || !browser.privacy.network) return;
  const block = shouldBlockWebRtcForActive();
  try {
    browser.privacy.network.peerConnectionEnabled.set({ value: !block });
  } catch (e) {}
  try {
    browser.privacy.network.webRTCIPHandlingPolicy.set({
      value: block ? "disable_non_proxied_udp" : "default"
    });
  } catch (e) {}
}

async function syncPreSpoofContentScript() {
  if (!browser.contentScripts || !browser.contentScripts.register) return;
  const activeSpoof = activeContextId ? spoofsByContext[activeContextId] : null;
  if (!activeSpoof) return;
  const json = JSON.stringify(activeSpoof);
  if (json === lastPreSpoofJson) return;
  lastPreSpoofJson = json;
  const seq = ++preSpoofSeq;
  try {
    const prev = registeredPreSpoof;
    registeredPreSpoof = null;
    if (prev) {
      await prev.unregister();
    }
    if (seq !== preSpoofSeq) return;
    registeredPreSpoof = await browser.contentScripts.register({
      matches: ["<all_urls>"],
      allFrames: true,
      matchAboutBlank: true,
      runAt: "document_start",
      js: [{
        code: `try { window.__vaultTabPreSpoof = ${json}; if (typeof window.__vaultTabUpdateCfg === "function") window.__vaultTabUpdateCfg(window.__vaultTabPreSpoof); } catch (e) {}`
      }]
    });
  } catch (e) {}
}

syncWebRtcPrivacy();

function connectHostPort() {
  try {
    nativePort = browser.runtime.connectNative(NATIVE_HOST);
    nativePort.onMessage.addListener((msg) => {
      if (!msg) return;
      if (msg.type === "syncState") {
        if (msg.rules) {
          rulesByContext = msg.rules;
        }
        if (msg.spoofs) {
          spoofsByContext = msg.spoofs;
        }
        if (typeof msg.activeContextId === "string") {
          activeContextId = msg.activeContextId;
        }
        if (typeof msg.pendingProbeContextId === "string") {
          pendingProbeContextId = msg.pendingProbeContextId;
        }
        syncWebRtcPrivacy();
        syncPreSpoofContentScript();
      } else if (msg.type === "bindCookieStore" && !isSharedCookieStore(msg.cookieStoreId) && msg.contextId) {
        cookieStoreToContext[msg.cookieStoreId] = msg.contextId;
      }
    });
    nativePort.onDisconnect.addListener(() => {
      nativePort = null;
      setTimeout(connectHostPort, 500);
    });
    nativePort.postMessage({ type: "ready" });
  } catch (e) {
    nativePort = null;
  }
}

connectHostPort();

browser.runtime.onMessage.addListener((msg, sender) => {
  if (!msg || msg.type !== "bindTab" || !msg.contextId) return;
  if (sender && sender.tab) {
    if (typeof sender.tab.id === "number" && sender.tab.id >= 0) {
      tabToContext[sender.tab.id] = msg.contextId;
    }
    if (!isSharedCookieStore(sender.tab.cookieStoreId)) {
      cookieStoreToContext[sender.tab.cookieStoreId] = msg.contextId;
    }
    if (nativePort) {
      try {
        nativePort.postMessage({
          type: "tabBound",
          tabId: sender.tab.id,
          cookieStoreId: isSharedCookieStore(sender.tab.cookieStoreId) ? "" : sender.tab.cookieStoreId,
          contextId: msg.contextId
        });
      } catch (e) {}
    }
  }
});

async function resolveContextId(requestDetails) {
  const storeId = requestDetails.cookieStoreId || "";
  if (!isSharedCookieStore(storeId) && cookieStoreToContext[storeId]) {
    return cookieStoreToContext[storeId];
  }
  const tabId = typeof requestDetails.tabId === "number" ? requestDetails.tabId : -1;
  if (tabId >= 0 && tabToContext[tabId]) {
    return tabToContext[tabId];
  }
  try {
    const res = await Promise.race([
      browser.runtime.sendNativeMessage(NATIVE_HOST, {
        type: "resolve",
        tabId: tabId,
        cookieStoreId: isSharedCookieStore(storeId) ? "" : storeId,
        url: requestDetails.url || ""
      }),
      new Promise((resolve) => setTimeout(() => resolve(null), 1500))
    ]);
    if (res) {
      if (res.rules) {
        rulesByContext = res.rules;
      }
      if (res.spoofs) {
        spoofsByContext = res.spoofs;
      }
      if (res.pendingProbeContextId !== undefined) {
        pendingProbeContextId = res.pendingProbeContextId || "";
      }
      if (res.contextId) {
        if (tabId >= 0) tabToContext[tabId] = res.contextId;
        if (!isSharedCookieStore(storeId)) {
          cookieStoreToContext[storeId] = res.contextId;
        }
        return res.contextId;
      }
    }
  } catch (e) {}
  if (pendingProbeContextId && (requestDetails.url || "").toLowerCase().includes("checkmyip.com")) {
    return pendingProbeContextId;
  }
  return activeContextId || "";
}

function resolveContextSync(details) {
  const storeId = details.cookieStoreId || "";
  if (!isSharedCookieStore(storeId) && cookieStoreToContext[storeId]) {
    return cookieStoreToContext[storeId];
  }
  const tabId = typeof details.tabId === "number" ? details.tabId : -1;
  if (tabId >= 0 && tabToContext[tabId]) {
    return tabToContext[tabId];
  }
  if (pendingProbeContextId && (details.url || "").toLowerCase().includes("checkmyip.com")) {
    return pendingProbeContextId;
  }
  return activeContextId || "";
}

function normalizeProxyHost(rawHost) {
  if (!rawHost || typeof rawHost !== "string") return "";
  let host = rawHost.trim()
    .replace(/^https?:\/\//i, "")
    .replace(/^socks5?:\/\//i, "");
  const slashIdx = host.indexOf("/");
  if (slashIdx >= 0) {
    host = host.slice(0, slashIdx);
  }
  const atIdx = host.lastIndexOf("@");
  if (atIdx >= 0) {
    host = host.slice(atIdx + 1);
  }
  return host.trim();
}

function buildProxyInfo(rule, ctxId) {
  if (!rule || !rule.type || rule.type === "direct") {
    return { type: "direct" };
  }
  const cleanHost = normalizeProxyHost(rule.host);
  const portNum = Number(rule.port);
  if (!cleanHost || cleanHost.includes(" ") || !Number.isFinite(portNum) || portNum <= 0 || portNum > 65535) {
    return { type: "direct" };
  }

  const isolationKey = ctxId ? String(ctxId) : "";

  if (rule.type === "socks") {
    const info = {
      type: "socks",
      host: cleanHost,
      port: portNum,
      proxyDNS: true,
      failoverTimeout: 15
    };
    if (isolationKey) info.connectionIsolationKey = isolationKey;
    if (rule.username) {
      info.username = rule.username;
      info.password = rule.password || "";
    }
    return info;
  }

  const proxyType = rule.type === "https" ? "https" : "http";
  const info = {
    type: proxyType,
    host: cleanHost,
    port: portNum,
    failoverTimeout: 15
  };
  if (isolationKey) info.connectionIsolationKey = isolationKey;
  if (rule.username) {
    const encoded = utf8ToBase64(`${rule.username}:${rule.password || ""}`);
    if (encoded) {
      info.proxyAuthorizationHeader = `Basic ${encoded}`;
    }
  }
  return info;
}

if (browser.proxy && browser.proxy.onError) {
  browser.proxy.onError.addListener((error) => {
    const msg = error && error.message ? error.message : String(error);
    notifyProxyError(`Proxy error: ${msg}`);
  });
}

browser.proxy.onRequest.addListener(
  async (requestDetails) => {
    const ctxId = await resolveContextId(requestDetails);
    const rule = ctxId ? rulesByContext[ctxId] : null;
    return buildProxyInfo(rule, ctxId);
  },
  { urls: ["<all_urls>"] }
);

browser.webRequest.onBeforeSendHeaders.addListener(
  (details) => {
    const ctxId = resolveContextSync(details);
    const spoof = ctxId ? spoofsByContext[ctxId] : null;
    if (!spoof) return {};

    const headers = details.requestHeaders || [];
    let modified = false;

    if (spoof.acceptLanguage) {
      let foundLang = false;
      for (const h of headers) {
        if (h.name.toLowerCase() === "accept-language") {
          h.value = spoof.acceptLanguage;
          foundLang = true;
          modified = true;
          break;
        }
      }
      if (!foundLang) {
        headers.push({ name: "Accept-Language", value: spoof.acceptLanguage });
        modified = true;
      }
    }

    if (spoof.userAgent) {
      for (const h of headers) {
        if (h.name.toLowerCase() === "user-agent") {
          h.value = spoof.userAgent;
          modified = true;
          break;
        }
      }
    }

    return modified ? { requestHeaders: headers } : {};
  },
  { urls: ["<all_urls>"] },
  ["blocking", "requestHeaders"]
);

function findRuleByChallenger(challenger) {
  if (!challenger || !challenger.host) return null;
  const targetHost = String(challenger.host).trim().toLowerCase();
  const targetPort = Number(challenger.port);
  for (const rule of Object.values(rulesByContext)) {
    if (!rule || rule.type === "direct" || !rule.username) continue;
    const ruleHost = normalizeProxyHost(rule.host).toLowerCase();
    if (ruleHost === targetHost && Number(rule.port) === targetPort) {
      return rule;
    }
  }
  return null;
}

browser.webRequest.onAuthRequired.addListener(
  async (details) => {
    if (!details.isProxy) return {};
    const ctxId = await resolveContextId(details);
    let rule = ctxId ? rulesByContext[ctxId] : null;
    if ((!rule || !rule.username) && details.challenger) {
      rule = findRuleByChallenger(details.challenger);
    }
    if (rule && rule.username) {
      return {
        authCredentials: {
          username: rule.username,
          password: rule.password || ""
        }
      };
    }
    return {};
  },
  { urls: ["<all_urls>"] },
  ["blocking"]
);
