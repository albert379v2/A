const NATIVE_HOST = "proxy_router_host";

let rulesByContext = {};
let spoofsByContext = {};
let activeContextId = "";
let pendingProbeContextId = "";
let pendingLoads = [];
const tabToContext = {};
const cookieStoreToContext = {};
let nativePort = null;
// False until Kotlin's rules have been applied at least once. If this
// background script restarts, rulesByContext is empty and anyProxyRule()
// would say "direct" for everyone: fail closed until the first sync.
let stateSynced = false;
let reconnectDelayMs = 500;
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

const lastProxyErrorAt = {};
function notifyProxyError(message) {
  if (!message) return;
  const text = String(message);
  const now = Date.now();
  if (lastProxyErrorAt[text] && now - lastProxyErrorAt[text] < 10000) return;
  lastProxyErrorAt[text] = now;
  try {
    if (nativePort) {
      nativePort.postMessage({ type: "proxyError", message: text });
    }
  } catch (e) {}
}

function ruleRequiresProxy(rule) {
  return !!rule && !!rule.type && rule.type !== "direct";
}

function anyProxyRule() {
  return Object.values(rulesByContext).some((rule) => ruleRequiresProxy(rule));
}

function isValidProxyRule(rule) {
  if (!ruleRequiresProxy(rule) || rule.invalid) return false;
  const cleanHost = normalizeProxyHost(rule.host);
  const portNum = Number(rule.port);
  return !!cleanHost && !cleanHost.includes(" ") &&
    Number.isFinite(portNum) && portNum > 0 && portNum <= 65535;
}

// Dead-end proxy: if webRequest cancellation somehow does not stop the
// request, connecting here fails instead of leaking direct. Never return
// {type:"direct"} or an invalid ProxyInfo for a profile that wants a proxy:
// Firefox falls back to a direct connection in both cases.
function blockedProxyInfo(ctxId) {
  return {
    type: "http",
    host: "127.0.0.1",
    port: 9,
    failoverTimeout: 1,
    connectionIsolationKey: ctxId ? String(ctxId) : "vaulttab-blocked"
  };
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

function ackState(rulesVersion) {
  // Handshake: Kotlin only treats the extension as ready after this ack
  // confirms the rules version it sent is the one applied here.
  try {
    if (nativePort) {
      nativePort.postMessage({
        type: "stateAck",
        rulesVersion: typeof rulesVersion === "number" ? rulesVersion : 0,
        ruleCount: Object.keys(rulesByContext).length
      });
    }
  } catch (e) {}
}

// --- Atribución de la primera petición de una carga ---------------------
// Kotlin registra la URL esperada (expectLoad) y el gate del watchdog solo
// libera la carga tras el ack del sync que la contiene, así que al llegar
// la petición principal esta lista local ya la trae. La misma petición
// pasa por webRequest.onBeforeRequest y por proxy.onRequest, y cada
// listener resuelve por separado: el match NO puede ser destructivo, o
// el segundo listener bloquearía la carga legítima cuando aún no existe
// vínculo tabId -> contenedor (carga inicial de un perfil nuevo, donde
// el content script todavía no corre). Se prefiere una entrada sin usar
// (FIFO si dos perfiles cargan la misma URL) y una ya usada puede volver
// a coincidir dentro de una gracia corta para el segundo listener de la
// misma petición. Sin coincidencia exacta no hay atribución: fail-closed,
// nunca se adivina la pestaña activa. Espejo de PendingLoadMatcher.kt.
const PENDING_LOAD_GRACE_MS = 5000;

function normalizePendingUrl(raw) {
  const trimmed = String(raw || "").trim();
  try {
    const u = new URL(trimmed);
    const path = u.pathname || "/";
    return `${u.protocol}//${u.host}${path}${u.search}`;
  } catch (e) {
    return trimmed.replace(/\/$/, "");
  }
}

function mergePendingLoads(incoming) {
  // Un sync nuevo reemplaza la lista; conserva las marcas de uso locales
  // para que una entrada ya atribuida no vuelva a parecer libre y le
  // robe el match a otra carga idéntica de otro perfil.
  const previous = pendingLoads.slice();
  return incoming.map((entry) => {
    if (!entry || !entry.contextId) return entry;
    const idx = previous.findIndex(
      (old) => old && old.contextId === entry.contextId &&
        normalizePendingUrl(old.url) === normalizePendingUrl(entry.url)
    );
    if (idx >= 0) {
      const old = previous.splice(idx, 1)[0];
      if (old.usedAt) return { ...entry, usedAt: old.usedAt };
    }
    return entry;
  });
}

function matchPendingLoadLocal(url) {
  const normalized = normalizePendingUrl(url);
  if (!normalized) return "";
  const unused = pendingLoads.find(
    (entry) => entry && entry.contextId && !entry.usedAt &&
      normalizePendingUrl(entry.url) === normalized
  );
  if (unused) {
    unused.usedAt = Date.now();
    return unused.contextId;
  }
  const now = Date.now();
  const recent = pendingLoads.find(
    (entry) => entry && entry.contextId && entry.usedAt &&
      now - entry.usedAt <= PENDING_LOAD_GRACE_MS &&
      normalizePendingUrl(entry.url) === normalized
  );
  return recent ? recent.contextId : "";
}

function peekPendingLoadLocal(url) {
  const normalized = normalizePendingUrl(url);
  if (!normalized) return "";
  const entry = pendingLoads.find(
    (e) => e && e.contextId && normalizePendingUrl(e.url) === normalized
  );
  return entry ? entry.contextId : "";
}

function applySyncedState(msg) {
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
  if (Array.isArray(msg.pendingLoads)) {
    pendingLoads = mergePendingLoads(msg.pendingLoads);
  }
  if (msg.rules) {
    stateSynced = true;
  }
  syncWebRtcPrivacy();
  syncPreSpoofContentScript();
}

function connectHostPort() {
  try {
    nativePort = browser.runtime.connectNative(NATIVE_HOST);
    nativePort.onMessage.addListener((msg) => {
      if (!msg) return;
      reconnectDelayMs = 500;
      if (msg.type === "syncState") {
        applySyncedState(msg);
        ackState(msg.rulesVersion);
      } else if (msg.type === "ping") {
        try {
          nativePort.postMessage({ type: "pong", seq: msg.seq || 0 });
        } catch (e) {}
      } else if (msg.type === "bindCookieStore" && !isSharedCookieStore(msg.cookieStoreId) && msg.contextId) {
        cookieStoreToContext[msg.cookieStoreId] = msg.contextId;
      }
    });
    nativePort.onDisconnect.addListener(() => {
      nativePort = null;
      setTimeout(connectHostPort, reconnectDelayMs);
      reconnectDelayMs = Math.min(reconnectDelayMs * 2, 5000);
    });
    nativePort.postMessage({ type: "ready" });
  } catch (e) {
    nativePort = null;
    setTimeout(connectHostPort, reconnectDelayMs);
    reconnectDelayMs = Math.min(reconnectDelayMs * 2, 5000);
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

function lookupBoundContext(requestDetails) {
  const storeId = requestDetails.cookieStoreId || "";
  if (!isSharedCookieStore(storeId) && cookieStoreToContext[storeId]) {
    return cookieStoreToContext[storeId];
  }
  const tabId = typeof requestDetails.tabId === "number" ? requestDetails.tabId : -1;
  if (tabId >= 0 && tabToContext[tabId]) {
    return tabToContext[tabId];
  }
  return "";
}

async function resolveContextIdOnce(requestDetails) {
  const bound = lookupBoundContext(requestDetails);
  if (bound) return bound;
  const storeId = requestDetails.cookieStoreId || "";
  const tabId = typeof requestDetails.tabId === "number" ? requestDetails.tabId : -1;
  // Carga registrada por Kotlin y ya aplicada aquí (el ack del sync es
  // requisito para que la carga arranque): atribuir localmente sin
  // depender del roundtrip nativo ni de que tabId/cookieStore vinculen.
  // Ambos listeners de la misma petición obtienen el mismo contenedor.
  const pendingCtx = matchPendingLoadLocal(requestDetails.url || "");
  if (pendingCtx) {
    if (tabId >= 0) tabToContext[tabId] = pendingCtx;
    if (!isSharedCookieStore(storeId)) {
      cookieStoreToContext[storeId] = pendingCtx;
    }
    return pendingCtx;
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
      applySyncedState(res);
      ackState(res.rulesVersion);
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
  // Fail closed: never guess the active tab. Empty means "unattributed";
  // callers block the request when any proxy profile exists.
  return "";
}

async function resolveContextId(requestDetails) {
  let ctxId = await resolveContextIdOnce(requestDetails);
  if (ctxId) return ctxId;
  const tabId = typeof requestDetails.tabId === "number" ? requestDetails.tabId : -1;
  if (tabId >= 0 && anyProxyRule()) {
    // The content script binds tabId -> context at document_start; give an
    // early subresource a brief window to become attributable before the
    // fail-closed cancellation kicks in.
    await new Promise((resolve) => setTimeout(resolve, 350));
    ctxId = lookupBoundContext(requestDetails);
    if (ctxId) return ctxId;
  }
  return "";
}

function resolveContextSync(details) {
  const bound = lookupBoundContext(details);
  if (bound) return bound;
  if (pendingProbeContextId && (details.url || "").toLowerCase().includes("checkmyip.com")) {
    return pendingProbeContextId;
  }
  return peekPendingLoadLocal(details.url || "");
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
  if (rule && rule.type === "direct") {
    return { type: "direct" };
  }
  if (!isValidProxyRule(rule)) {
    notifyProxyError(
      "Configuración de proxy inválida o incompleta: la petición se bloqueó para no exponer tu IP real."
    );
    return blockedProxyInfo(ctxId);
  }
  const cleanHost = normalizeProxyHost(rule.host);
  const portNum = Number(rule.port);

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
    if (!stateSynced) {
      // Background restarted and Kotlin's rules have not landed yet:
      // empty rules must never read as "everyone direct".
      notifyProxyError(
        "La extensión de proxy aún no sincroniza sus reglas: la petición se bloqueó para no exponer tu IP real."
      );
      return blockedProxyInfo(ctxId);
    }
    if (!ctxId) {
      // Unattributed request: direct only when no profile wants a proxy.
      return anyProxyRule() ? blockedProxyInfo("") : { type: "direct" };
    }
    return buildProxyInfo(rulesByContext[ctxId], ctxId);
  },
  { urls: ["<all_urls>"] }
);

// Fail-closed safety net: proxy.onRequest cannot cancel a request, and an
// invalid ProxyInfo makes Firefox connect direct. Cancel here any web
// request that should use a proxy but cannot be routed safely.
browser.webRequest.onBeforeRequest.addListener(
  async (details) => {
    const tabId = typeof details.tabId === "number" ? details.tabId : -1;
    if (tabId < 0) return {};
    const ctxId = await resolveContextId(details);
    if (!stateSynced) {
      notifyProxyError(
        "La extensión de proxy aún no sincroniza sus reglas: la petición se bloqueó para no exponer tu IP real."
      );
      return { cancel: true };
    }
    if (!ctxId) {
      if (anyProxyRule()) {
        notifyProxyError(
          "No se pudo atribuir la petición a una pestaña: se bloqueó para no exponer tu IP real."
        );
        return { cancel: true };
      }
      return {};
    }
    const rule = rulesByContext[ctxId];
    if (ruleRequiresProxy(rule) && !isValidProxyRule(rule)) {
      notifyProxyError(
        "Configuración de proxy inválida o incompleta: la petición se bloqueó para no exponer tu IP real."
      );
      return { cancel: true };
    }
    if (!rule && anyProxyRule()) {
      notifyProxyError(
        "No se encontró la regla de proxy de la pestaña: la petición se bloqueó para no exponer tu IP real."
      );
      return { cancel: true };
    }
    return {};
  },
  { urls: ["http://*/*", "https://*/*", "ws://*/*", "wss://*/*"] },
  ["blocking"]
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


