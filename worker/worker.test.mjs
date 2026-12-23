import test from "node:test";
import assert from "node:assert/strict";
import worker, { verifyAuthToken } from "./worker.js";

const BASE_ENV = {
  APP_AUTH_TOKEN: "test-secret-token-64-chars-minimum-recommended-entropy-value",
  GEMINI_API_KEY: "test-upstream-gemini-key",
  APP_VERSION: "2.0.0",
  UPSTREAM_TIMEOUT_MS: "5000",
  MAX_PAYLOAD_BYTES: "1024",
  ALLOWED_ORIGIN: "*",
  ALLOWED_MODELS: "gemini-3.5-flash-lite,gemini-3.6-flash,gemini-3.8-flash",
};

test("verifyAuthToken uses constant-time digest equality", async () => {
  assert.equal(await verifyAuthToken("abc123", "abc123"), true);
  assert.equal(await verifyAuthToken("abc123", "abc124"), false);
  assert.equal(await verifyAuthToken("", "abc123"), false);
  assert.equal(await verifyAuthToken("abc123", ""), false);
});

test("GET / serves clean setup portal without leaking secrets", async () => {
  const res = await worker.fetch(new Request("https://proxy.example.com/"), BASE_ENV);
  assert.equal(res.status, 200);
  const html = await res.text();
  assert.match(html, /佳眠 Sleepwell/);
  assert.match(html, /openssl rand -hex 32/);
  assert.ok(!html.includes(BASE_ENV.GEMINI_API_KEY));
  assert.ok(!html.includes(BASE_ENV.APP_AUTH_TOKEN));
});

test("enforces pre-auth RATE_LIMITER even when auth token is invalid", async () => {
  const env = {
    ...BASE_ENV,
    RATE_LIMITER: { limit: async () => ({ success: false }) },
  };
  const req = new Request("https://proxy.example.com/health", {
    headers: { "X-App-Auth-Token": "wrong-token" },
  });
  const res = await worker.fetch(req, env);
  assert.equal(res.status, 429);
  assert.equal(res.headers.get("Retry-After"), "60");
});

test("rejects missing or invalid X-App-Auth-Token with 401", async () => {
  const req = new Request("https://proxy.example.com/v1beta/models/gemini-3.5-flash-lite:generateContent", {
    method: "POST",
    headers: { "Content-Type": "application/json", "X-App-Auth-Token": "wrong" },
    body: "{}",
  });
  const res = await worker.fetch(req, BASE_ENV);
  assert.equal(res.status, 401);
});

test("authenticated /health returns 200 with streamingSupported flag", async () => {
  const req = new Request("https://proxy.example.com/health", {
    headers: { "X-App-Auth-Token": BASE_ENV.APP_AUTH_TOKEN },
  });
  const res = await worker.fetch(req, BASE_ENV);
  assert.equal(res.status, 200);
  const json = await res.json();
  assert.equal(json.ok, true);
  assert.equal(json.streamingSupported, true);
  assert.equal(json.version, "2.0.0");
});

test("rejects non-allowlisted paths, traversal, and disallowed models with 403", async () => {
  const badPaths = [
    "/v1beta/models",
    "/v1/models/gemini-3.5-flash-lite:generateContent",
    "/v1beta/models/..%2Fsecret:generateContent",
    "/admin/apk/Sleepwell-v2.0.0.apk",
    "/v1beta/models/gemini-ultra-expensive:generateContent",
  ];
  for (const path of badPaths) {
    const req = new Request(`https://proxy.example.com${path}`, {
      method: "POST",
      headers: { "Content-Type": "application/json", "X-App-Auth-Token": BASE_ENV.APP_AUTH_TOKEN },
      body: "{}",
    });
    const res = await worker.fetch(req, BASE_ENV);
    assert.equal(res.status, 403, `Expected 403 for ${path}, got ${res.status}`);
  }
});

test("rejects oversized payload with 413 via Content-Length", async () => {
  const req = new Request("https://proxy.example.com/v1beta/models/gemini-3.5-flash-lite:generateContent", {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "Content-Length": "2048",
      "X-App-Auth-Token": BASE_ENV.APP_AUTH_TOKEN,
    },
    body: "x".repeat(64),
  });
  const res = await worker.fetch(req, BASE_ENV);
  assert.equal(res.status, 413);
});

test("forwards generateContent and SSE streamGenerateContent with x-goog-api-key", async () => {
  const originalFetch = globalThis.fetch;
  const captured = [];
  globalThis.fetch = async (url, init) => {
    captured.push({ url, apiKey: init.headers["x-goog-api-key"] });
    const isSse = url.includes("streamGenerateContent");
    return new Response(isSse ? 'data: {"candidates":[]}\n\n' : '{"candidates":[]}', {
      status: 200,
      headers: { "Content-Type": isSse ? "text/event-stream" : "application/json" },
    });
  };
  try {
    const resJson = await worker.fetch(
      new Request("https://proxy.example.com/v1beta/models/gemini-3.5-flash-lite:generateContent", {
        method: "POST",
        headers: { "Content-Type": "application/json", "X-App-Auth-Token": BASE_ENV.APP_AUTH_TOKEN },
        body: '{"contents":[]}',
      }),
      BASE_ENV,
    );
    assert.equal(resJson.status, 200);

    const resSse = await worker.fetch(
      new Request("https://proxy.example.com/v1beta/models/gemini-3.6-flash:streamGenerateContent?alt=sse", {
        method: "POST",
        headers: { "Content-Type": "application/json", "X-App-Auth-Token": BASE_ENV.APP_AUTH_TOKEN },
        body: '{"contents":[]}',
      }),
      BASE_ENV,
    );
    assert.equal(resSse.status, 200);
    assert.equal(resSse.headers.get("X-Accel-Buffering"), "no");
    assert.match(await resSse.text(), /data: /);

    assert.equal(captured[0].apiKey, BASE_ENV.GEMINI_API_KEY);
    assert.match(captured[1].url, /gemini-3\.6-flash:streamGenerateContent\?alt=sse$/);
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("returns 504 DEADLINE_EXCEEDED on upstream timeout", async () => {
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async (_url, init) =>
    new Promise((_resolve, reject) => {
      init.signal.addEventListener("abort", () => {
        const err = new Error("aborted");
        err.name = "AbortError";
        reject(err);
      });
    });
  try {
    const res = await worker.fetch(
      new Request("https://proxy.example.com/v1beta/models/gemini-3.5-flash-lite:generateContent", {
        method: "POST",
        headers: { "Content-Type": "application/json", "X-App-Auth-Token": BASE_ENV.APP_AUTH_TOKEN },
        body: "{}",
      }),
      { ...BASE_ENV, UPSTREAM_TIMEOUT_MS: "40" },
    );
    assert.equal(res.status, 504);
  } finally {
    globalThis.fetch = originalFetch;
  }
});
