const NATIVE_HOST = "proxy_router_host";

let rulesByContext = {};
let spoofsByContext = {};
let activeContextId = "";
const tabToContext = {};
const cookieStoreToContext = {};
let nativePort = null;
let registeredPreSpoof = null;
let lastPreSpoofJson = "";
let preSpoofSeq = 0;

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
        syncWebRtcPrivacy();
        syncPreSpoofContentScript();
      } else if (msg.type === "bindCookieStore" && msg.cookieStoreId && msg.contextId) {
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
    if (sender.tab.cookieStoreId && sender.tab.cookieStoreId !== "firefox-default") {
      cookieStoreToContext[sender.tab.cookieStoreId] = msg.contextId;
    }
    if (nativePort) {
      try {
        nativePort.postMessage({
          type: "tabBound",
          tabId: sender.tab.id,
          cookieStoreId: sender.tab.cookieStoreId || "",
          contextId: msg.contextId
        });
      } catch (e) {}
    }
  }
});

async function resolveContextId(requestDetails) {
  const storeId = requestDetails.cookieStoreId || "";
  if (storeId && cookieStoreToContext[storeId]) {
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
        cookieStoreId: storeId,
        url: requestDetails.url || ""
      }),
      new Promise((resolve) => setTimeout(() => resolve(null), 150))
    ]);
    if (res && res.contextId) {
      if (tabId >= 0) tabToContext[tabId] = res.contextId;
      if (storeId && storeId !== "firefox-default") {
        cookieStoreToContext[storeId] = res.contextId;
      }
      if (res.rules) {
        rulesByContext = res.rules;
      }
      if (res.spoofs) {
        spoofsByContext = res.spoofs;
      }
      return res.contextId;
    }
  } catch (e) {}
  return activeContextId || "";
}

function resolveContextSync(details) {
  const storeId = details.cookieStoreId || "";
  if (storeId && cookieStoreToContext[storeId]) {
    return cookieStoreToContext[storeId];
  }
  const tabId = typeof details.tabId === "number" ? details.tabId : -1;
  if (tabId >= 0 && tabToContext[tabId]) {
    return tabToContext[tabId];
  }
  return activeContextId || "";
}

function buildProxyInfo(rule) {
  if (!rule || !rule.type || rule.type === "direct" || !rule.host || !rule.port) {
    return { type: "direct" };
  }
  const portNum = Number(rule.port);
  if (!Number.isFinite(portNum) || portNum <= 0 || portNum > 65535) {
    return { type: "direct" };
  }
  if (rule.type === "socks") {
    const info = {
      type: "socks",
      host: rule.host,
      port: portNum,
      proxyDNS: true
    };
    if (rule.username) {
      info.username = rule.username;
      info.password = rule.password || "";
    }
    return info;
  }
  if (rule.type === "https") {
    return {
      type: "https",
      host: rule.host,
      port: portNum
    };
  }
  return {
    type: "http",
    host: rule.host,
    port: portNum
  };
}

browser.proxy.onRequest.addListener(
  async (requestDetails) => {
    const ctxId = await resolveContextId(requestDetails);
    const rule = ctxId ? rulesByContext[ctxId] : null;
    return buildProxyInfo(rule);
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

browser.webRequest.onAuthRequired.addListener(
  async (details) => {
    if (!details.isProxy) return {};
    const ctxId = await resolveContextId(details);
    const rule = ctxId ? rulesByContext[ctxId] : null;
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
