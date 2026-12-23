/**
 * 佳眠 Sleepwell — Hardened Cloudflare Worker Gemini Proxy (v2.0)
 *
 * Routes:
 *   GET/HEAD /                                              -> Minimal setup & /health self-test portal
 *   GET      /health                                        -> Authenticated health check (`X-App-Auth-Token`)
 *   POST     /v1beta/models/{model}:generateContent         -> Authenticated streaming JSON proxy to Gemini
 *   POST     /v1beta/models/{model}:streamGenerateContent   -> Authenticated SSE streaming proxy (`?alt=sse`)
 *
 * Security guarantees:
 * - `GEMINI_API_KEY` stays strictly inside Cloudflare Worker Secrets (sent via `x-goog-api-key` header).
 * - Pre-auth IP rate limiting (when `RATE_LIMITER` binding is configured) protects against brute-force probing.
 * - Constant-time SHA-256 + `crypto.subtle.timingSafeEqual` verification of `X-App-Auth-Token`.
 * - Strict path + model allowlist (`ALLOWED_MODELS`) blocks path traversal and unexpected model billing.
 * - Streaming byte-limit TransformStream caps payload memory (default 25 MiB) without buffering body.
 */

const GEMINI_UPSTREAM_ORIGIN = "https://generativelanguage.googleapis.com";
const GEMINI_ACTION_REGEX =
  /^\/v1beta\/models\/([a-zA-Z0-9][a-zA-Z0-9._-]{0,99}):(generateContent|streamGenerateContent)$/;

const DEFAULT_TIMEOUT_MS = 90_000;
const DEFAULT_MAX_PAYLOAD_BYTES = 26_214_400; // 25 MiB
const DEFAULT_ALLOWED_MODELS = [
  "gemini-3.5-flash-lite",
  "gemini-3.6-flash",
  "gemini-3.8-flash",
  "gemini-3-flash-preview",
  "gemini-3.1-flash-lite-preview",
  "gemini-3-pro-preview",
  "gemini-2.5-flash",
  "gemini-2.5-flash-lite",
  "gemini-2.5-pro",
  "gemini-2.0-flash",
  "gemini-2.0-flash-lite",
  "gemini-flash-lite-latest",
  "gemini-flash-latest",
];

/** Constant-time token comparison via SHA-256 digests to prevent length and byte timing leaks. */
export async function verifyAuthToken(provided, expected) {
  if (typeof provided !== "string" || typeof expected !== "string" || !provided || !expected) {
    return false;
  }
  const enc = new TextEncoder();
  const [aBuf, bBuf] = await Promise.all([
    crypto.subtle.digest("SHA-256", enc.encode(provided)),
    crypto.subtle.digest("SHA-256", enc.encode(expected)),
  ]);
  if (typeof crypto.subtle.timingSafeEqual === "function") {
    return crypto.subtle.timingSafeEqual(aBuf, bBuf);
  }
  const a = new Uint8Array(aBuf);
  const b = new Uint8Array(bBuf);
  let diff = 0;
  for (let i = 0; i < a.length; i += 1) diff |= a[i] ^ b[i];
  return diff === 0;
}

function parsePositiveInt(raw, fallback) {
  const n = Number.parseInt(String(raw ?? ""), 10);
  return Number.isFinite(n) && n > 0 ? n : fallback;
}

function resolveAllowedModels(env) {
  const raw = env?.ALLOWED_MODELS;
  if (raw === "*") return null; // explicit wildcard opt-in
  if (typeof raw === "string" && raw.trim()) {
    return new Set(raw.split(",").map((s) => s.trim()).filter(Boolean));
  }
  return new Set(DEFAULT_ALLOWED_MODELS);
}

async function hashIdentifier(input) {
  if (!input) return "unknown";
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(input));
  return Array.from(new Uint8Array(digest).slice(0, 8), (b) => b.toString(16).padStart(2, "0")).join("");
}

function corsHeaders(env) {
  return {
    "Access-Control-Allow-Origin": env?.ALLOWED_ORIGIN || "*",
    "Access-Control-Allow-Methods": "GET, HEAD, POST, OPTIONS",
    "Access-Control-Allow-Headers": "Content-Type, X-App-Auth-Token",
    "Access-Control-Max-Age": "86400",
  };
}

function jsonResponse(body, status, requestId, extraHeaders = {}) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
      "X-Request-Id": requestId,
      ...extraHeaders,
    },
  });
}

function errorResponse(code, statusText, message, requestId, extraHeaders = {}) {
  return jsonResponse({ error: { code, status: statusText, message } }, code, requestId, extraHeaders);
}

function createByteLimitStream(maxBytes) {
  let bytesSeen = 0;
  return new TransformStream({
    transform(chunk, controller) {
      bytesSeen += chunk.byteLength;
      if (bytesSeen > maxBytes) {
        const err = new Error(`Payload exceeds limit (${maxBytes} bytes)`);
        err.code = "PAYLOAD_TOO_LARGE";
        controller.error(err);
        return;
      }
      controller.enqueue(chunk);
    },
  });
}

function logEvent(level, payload) {
  const line = JSON.stringify({ service: "sleepwell-gemini-proxy", ts: new Date().toISOString(), ...payload });
  if (level === "error") console.error(line);
  else console.log(line);
}

function escapeHtml(str) {
  return String(str)
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

function renderPortalHtml(origin, version) {
  const safeOrigin = escapeHtml(origin);
  const safeVer = escapeHtml(version || "2.0.0");
  return `<!DOCTYPE html>
<html lang="zh-CN">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>佳眠 Sleepwell · Gemini Proxy</title>
  <style>
    :root { --bg:#F7F5F0; --card:#EFECE5; --ivory:#FAF8F4; --sage:#E6EFE8; --accent:#4E7B5F; --ink:#2B2A28; --muted:#66625B; --border:#E2DDD3; }
    @media (prefers-color-scheme: dark) {
      :root { --bg:#12141A; --card:#1B1E27; --ivory:#232733; --sage:#1C2B24; --accent:#7BB28E; --ink:#EAE8E3; --muted:#9EA3AE; --border:#2E3342; }
    }
    * { box-sizing:border-box; }
    body { margin:0; font-family:-apple-system,BlinkMacSystemFont,"PingFang SC","Noto Sans SC",sans-serif; background:var(--bg); color:var(--ink); line-height:1.6; }
    .wrap { max-width:680px; margin:0 auto; padding:28px 18px 48px; }
    .card { background:var(--card); border-radius:20px; padding:22px; margin-bottom:14px; }
    .hero { background:var(--sage); }
    h1 { margin:0 0 6px; font-size:24px; }
    h2 { margin:0 0 10px; font-size:16px; }
    p { margin:0 0 10px; color:var(--muted); font-size:14px; }
    code { background:var(--ivory); padding:2px 7px; border-radius:8px; font-family:ui-monospace,Menlo,monospace; font-size:12.5px; word-break:break-all; }
    .row { display:flex; gap:8px; flex-wrap:wrap; margin-top:10px; }
    input { flex:1 1 200px; padding:11px 14px; border-radius:14px; border:1px solid var(--border); background:var(--ivory); color:var(--ink); font-size:14px; }
    button { padding:11px 18px; border-radius:14px; border:none; background:var(--accent); color:#fff; font-weight:600; cursor:pointer; }
    #out { margin-top:10px; font-size:13px; color:var(--muted); }
  </style>
</head>
<body>
  <main class="wrap">
    <section class="card hero">
      <h1>佳眠 Sleepwell · AI 安全代理节点</h1>
      <p>版本 v${safeVer} · 支持标准 JSON 与 SSE 流式对话 · <code>GEMINI_API_KEY</code> 严格隔离于服务端 Secret。</p>
      <p>App 内「Worker 代理地址」填写：<code>${safeOrigin}</code></p>
    </section>
    <section class="card">
      <h2>在线鉴权连通自检</h2>
      <p>输入你通过 <code>openssl rand -hex 32</code> 生成并写入 <code>APP_AUTH_TOKEN</code> 的密钥：</p>
      <div class="row">
        <input id="tok" type="password" placeholder="粘贴 X-App-Auth-Token..." />
        <button type="button" onclick="check()">测试 /health</button>
      </div>
      <div id="out"></div>
    </section>
  </main>
  <script>
    async function check() {
      const out = document.getElementById("out");
      const tok = document.getElementById("tok").value.trim();
      if (!tok) { out.textContent = "请先输入 X-App-Auth-Token"; return; }
      out.textContent = "检测中...";
      try {
        const r = await fetch("/health", { headers: { "X-App-Auth-Token": tok } });
        const d = await r.json();
        out.textContent = r.ok ? "✅ 鉴权通过（v" + d.version + " · " + d.timestamp + "）" : "❌ HTTP " + r.status + ": " + (d.error?.message || "鉴权失败");
      } catch (e) { out.textContent = "❌ 网络异常：" + e.message; }
    }
  </script>
</body>
</html>`;
}

export default {
  async fetch(request, env) {
    const startMs = Date.now();
    const requestId = crypto.randomUUID();
    const url = new URL(request.url);
    const cors = corsHeaders(env);

    try {
      // 1. CORS preflight
      if (request.method === "OPTIONS") {
        return new Response(null, { status: 204, headers: { ...cors, "X-Request-Id": requestId } });
      }

      // 2. Minimal public self-test portal
      if ((url.pathname === "/" || url.pathname === "/index.html") && (request.method === "GET" || request.method === "HEAD")) {
        const html = renderPortalHtml(url.origin, env?.APP_VERSION || "2.0.0");
        return new Response(request.method === "HEAD" ? null : html, {
          status: 200,
          headers: {
            "Content-Type": "text/html; charset=utf-8",
            "Cache-Control": "public, max-age=120",
            "X-Content-Type-Options": "nosniff",
            "X-Request-Id": requestId,
          },
        });
      }

      const clientIp = request.headers.get("CF-Connecting-IP") || request.headers.get("X-Forwarded-For") || "";
      const clientHash = await hashIdentifier(clientIp);

      // 3. Pre-auth rate limiting (protects against brute-force token probing)
      if (env?.RATE_LIMITER && typeof env.RATE_LIMITER.limit === "function") {
        const rl = await env.RATE_LIMITER.limit({ key: `ip:${clientHash}` });
        if (!rl.success) {
          logEvent("error", { event: "rate_limited", requestId, path: url.pathname, clientHash, durationMs: Date.now() - startMs });
          return errorResponse(429, "RESOURCE_EXHAUSTED", "Rate limit exceeded. Please retry shortly.", requestId, { ...cors, "Retry-After": "60" });
        }
      }

      // 4. Verify Worker secrets exist
      if (!env?.APP_AUTH_TOKEN || !env?.GEMINI_API_KEY) {
        logEvent("error", {
          event: "misconfigured_secrets",
          requestId,
          hasAppAuthToken: Boolean(env?.APP_AUTH_TOKEN),
          hasGeminiApiKey: Boolean(env?.GEMINI_API_KEY),
        });
        return errorResponse(500, "INTERNAL", "Worker secrets APP_AUTH_TOKEN or GEMINI_API_KEY are not configured.", requestId, cors);
      }

      // 5. Constant-time X-App-Auth-Token authentication
      const providedToken = request.headers.get("X-App-Auth-Token") ?? "";
      if (!(await verifyAuthToken(providedToken, env.APP_AUTH_TOKEN))) {
        logEvent("error", { event: "auth_failed", requestId, method: request.method, path: url.pathname, clientHash, durationMs: Date.now() - startMs });
        return errorResponse(401, "UNAUTHENTICATED", "Invalid or missing X-App-Auth-Token header.", requestId, cors);
      }

      const maxPayloadBytes = parsePositiveInt(env.MAX_PAYLOAD_BYTES, DEFAULT_MAX_PAYLOAD_BYTES);
      const timeoutMs = parsePositiveInt(env.UPSTREAM_TIMEOUT_MS, DEFAULT_TIMEOUT_MS);

      // 6. Authenticated /health check
      if (url.pathname === "/health") {
        if (request.method !== "GET") {
          return errorResponse(405, "METHOD_NOT_ALLOWED", "Use GET for /health.", requestId, cors);
        }
        logEvent("info", { event: "health_check", requestId, clientHash, durationMs: Date.now() - startMs });
        return jsonResponse(
          {
            ok: true,
            service: "sleepwell-gemini-proxy",
            version: env?.APP_VERSION || "2.0.0",
            streamingSupported: true,
            maxPayloadBytes,
            timeoutMs,
            timestamp: new Date().toISOString(),
          },
          200,
          requestId,
          cors,
        );
      }

      // 7. Strict path & model allowlist (generateContent + streamGenerateContent)
      if (url.pathname.includes("..") || url.pathname.includes("//")) {
        logEvent("error", { event: "path_rejected_traversal", requestId, path: url.pathname, clientHash });
        return errorResponse(403, "PERMISSION_DENIED", "Disallowed request path.", requestId, cors);
      }

      const match = GEMINI_ACTION_REGEX.exec(url.pathname);
      if (!match) {
        logEvent("error", { event: "path_not_allowlisted", requestId, path: url.pathname, clientHash });
        return errorResponse(
          403,
          "PERMISSION_DENIED",
          "Only /v1beta/models/{model}:generateContent and :streamGenerateContent endpoints are permitted.",
          requestId,
          cors,
        );
      }

      if (request.method !== "POST") {
        return errorResponse(405, "METHOD_NOT_ALLOWED", "Only POST is allowed for Gemini endpoints.", requestId, cors);
      }

      const [, modelName, action] = match;
      const allowedModels = resolveAllowedModels(env);
      if (allowedModels && !allowedModels.has(modelName)) {
        logEvent("error", { event: "model_not_allowlisted", requestId, model: modelName, clientHash });
        return errorResponse(403, "PERMISSION_DENIED", `Model '${modelName}' is not in ALLOWED_MODELS.`, requestId, cors);
      }

      // 8. Validate declared Content-Length before forwarding
      const rawLen = request.headers.get("Content-Length");
      let declaredBytes = null;
      if (rawLen !== null) {
        declaredBytes = Number.parseInt(rawLen, 10);
        if (!Number.isFinite(declaredBytes) || declaredBytes < 0) {
          return errorResponse(400, "INVALID_ARGUMENT", "Invalid Content-Length header.", requestId, cors);
        }
        if (declaredBytes > maxPayloadBytes) {
          logEvent("error", { event: "payload_too_large", requestId, model: modelName, declaredBytes, maxPayloadBytes, clientHash });
          return errorResponse(413, "PAYLOAD_TOO_LARGE", `Request payload (${declaredBytes} bytes) exceeds limit (${maxPayloadBytes} bytes).`, requestId, cors);
        }
      }

      // 9. Stream request body to Gemini with x-goog-api-key header
      const isSse = action === "streamGenerateContent";
      const sseQuery = isSse && url.searchParams.get("alt") === "sse" ? "?alt=sse" : isSse ? "?alt=sse" : "";
      const upstreamUrl = `${GEMINI_UPSTREAM_ORIGIN}/v1beta/models/${encodeURIComponent(modelName)}:${action}${sseQuery}`;

      const controller = new AbortController();
      const timerId = setTimeout(() => controller.abort(), timeoutMs);
      const fetchInit = {
        method: "POST",
        headers: {
          "Content-Type": request.headers.get("Content-Type") || "application/json",
          "x-goog-api-key": env.GEMINI_API_KEY,
        },
        signal: controller.signal,
      };
      if (request.body) {
        fetchInit.body = request.body.pipeThrough(createByteLimitStream(maxPayloadBytes));
        fetchInit.duplex = "half";
      }

      let upstream;
      try {
        upstream = await fetch(upstreamUrl, fetchInit);
      } catch (err) {
        clearTimeout(timerId);
        const durationMs = Date.now() - startMs;
        if (err?.code === "PAYLOAD_TOO_LARGE" || err?.cause?.code === "PAYLOAD_TOO_LARGE") {
          logEvent("error", { event: "stream_payload_too_large", requestId, model: modelName, maxPayloadBytes, clientHash, durationMs });
          return errorResponse(413, "PAYLOAD_TOO_LARGE", `Streamed request payload exceeds limit (${maxPayloadBytes} bytes).`, requestId, cors);
        }
        if (err?.name === "AbortError") {
          logEvent("error", { event: "upstream_timeout", requestId, model: modelName, timeoutMs, clientHash, durationMs });
          return errorResponse(504, "DEADLINE_EXCEEDED", `Gemini upstream timed out after ${timeoutMs}ms.`, requestId, cors);
        }
        logEvent("error", { event: "upstream_network_error", requestId, model: modelName, error: err?.message || String(err), clientHash, durationMs });
        return errorResponse(502, "BAD_GATEWAY", "Failed to reach Gemini upstream API.", requestId, cors);
      }

      clearTimeout(timerId);
      const durationMs = Date.now() - startMs;

      const respHeaders = new Headers(cors);
      respHeaders.set(
        "Content-Type",
        upstream.headers.get("Content-Type") || (isSse ? "text/event-stream; charset=utf-8" : "application/json; charset=utf-8"),
      );
      respHeaders.set("Cache-Control", "no-store");
      respHeaders.set("X-Request-Id", requestId);
      respHeaders.set("X-Proxy-Latency-Ms", String(durationMs));
      if (isSse) respHeaders.set("X-Accel-Buffering", "no");
      const retryAfter = upstream.headers.get("Retry-After");
      if (retryAfter) respHeaders.set("Retry-After", retryAfter);

      logEvent(upstream.ok ? "info" : "error", {
        event: "proxy_completed",
        requestId,
        model: modelName,
        action,
        status: upstream.status,
        declaredBytes,
        clientHash,
        durationMs,
        cfRay: request.headers.get("cf-ray") || null,
      });

      return new Response(upstream.body, {
        status: upstream.status,
        statusText: upstream.statusText,
        headers: respHeaders,
      });
    } catch (err) {
      logEvent("error", {
        event: "unhandled_exception",
        requestId,
        path: url.pathname,
        error: err instanceof Error ? err.message : String(err),
        durationMs: Date.now() - startMs,
      });
      return errorResponse(500, "INTERNAL", "Internal proxy error.", requestId, cors);
    }
  },
};
