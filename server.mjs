#!/usr/bin/env node
// Offline ChatGPT - local web server.
// Serves the chat page and forwards chat requests to llama-server.
// No dependencies. Node 18 or newer.

import { createServer } from "node:http";
import { readFile } from "node:fs/promises";
import { join, normalize, sep } from "node:path";
import { fileURLToPath } from "node:url";

const HERE = fileURLToPath(new URL(".", import.meta.url));
const WEB_DIR = join(HERE, "web");

const PORT = Number(process.env.PORT || 3000);
const HOST = process.env.HOST || "127.0.0.1";
const LLAMA_URL = (process.env.LLAMA_URL || "http://127.0.0.1:8080").replace(/\/+$/, "");
const MODEL = process.env.MODEL_NAME || "Qwen3.5-4B";
const MAX_BODY = 4 * 1024 * 1024;

const TYPES = {
  ".html": "text/html; charset=utf-8",
  ".js": "text/javascript; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".svg": "image/svg+xml",
  ".png": "image/png",
  ".ico": "image/x-icon",
  ".json": "application/json; charset=utf-8",
  ".webmanifest": "application/manifest+json",
};

function sendJson(res, status, value) {
  const body = JSON.stringify(value);
  res.writeHead(status, {
    "content-type": "application/json; charset=utf-8",
    "cache-control": "no-store",
    "content-length": Buffer.byteLength(body),
  });
  res.end(body);
}

function readBody(req) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    req.on("data", (chunk) => {
      size += chunk.length;
      if (size > MAX_BODY) {
        reject(Object.assign(new Error("request body is too large"), { status: 413 }));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on("end", () => resolve(Buffer.concat(chunks).toString("utf8")));
    req.on("error", reject);
  });
}

async function serveFile(res, name) {
  // Keep the path inside web/. No "../" escapes.
  const path = normalize(join(WEB_DIR, name));
  if (!path.startsWith(WEB_DIR + sep) && path !== WEB_DIR) {
    return sendJson(res, 403, { error: "forbidden" });
  }
  const dot = path.lastIndexOf(".");
  const type = TYPES[path.slice(dot)] || "application/octet-stream";
  try {
    const data = await readFile(path);
    res.writeHead(200, { "content-type": type, "cache-control": "no-cache" });
    res.end(data);
  } catch {
    sendJson(res, 404, { error: "not found" });
  }
}

async function llamaFetch(path, options = {}, timeoutMs = 5000) {
  return fetch(LLAMA_URL + path, { ...options, signal: AbortSignal.timeout(timeoutMs) });
}

async function handleStatus(res) {
  try {
    const health = await llamaFetch("/health", {}, 2500);
    const payload = await health.json().catch(() => ({}));
    if (!health.ok) {
      return sendJson(res, 503, { ready: false, model: MODEL, state: payload.status || "loading" });
    }
    let context = null;
    try {
      const models = await (await llamaFetch("/v1/models", {}, 2500)).json();
      context = models?.data?.[0]?.meta?.n_ctx_train ?? null;
      if (models?.data?.[0]?.meta?.n_ctx) context = models.data[0].meta.n_ctx;
    } catch {
      // The model list is optional. The server is still ready.
    }
    sendJson(res, 200, { ready: true, model: MODEL, state: "ready", context });
  } catch {
    sendJson(res, 503, { ready: false, model: MODEL, state: "offline" });
  }
}

async function handleChat(req, res) {
  let body;
  try {
    body = JSON.parse(await readBody(req));
  } catch (err) {
    return sendJson(res, err.status || 400, { error: err.status ? err.message : "bad JSON body" });
  }
  if (!Array.isArray(body.messages) || body.messages.length === 0) {
    return sendJson(res, 400, { error: "messages must be a non-empty array" });
  }

  const payload = {
    model: MODEL,
    messages: body.messages,
    stream: body.stream !== false,
    temperature: clamp(body.temperature ?? 0.7, 0, 2),
    top_p: clamp(body.top_p ?? 0.95, 0, 1),
    max_tokens: Math.round(clamp(body.max_tokens ?? 1024, 16, 8192)),
  };

  const abort = new AbortController();
  // Stop the model work if the phone closes the page.
  res.on("close", () => abort.abort());

  let upstream;
  try {
    upstream = await llamaFetch(
      "/v1/chat/completions",
      {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify(payload),
        signal: AbortSignal.any([abort.signal, AbortSignal.timeout(10 * 60 * 1000)]),
      },
      10 * 60 * 1000,
    );
  } catch {
    if (!res.headersSent) sendJson(res, 503, { error: "The model server is not running. Start it with ./start.sh." });
    return;
  }

  if (!upstream.ok || !upstream.body) {
    const text = await upstream.text().catch(() => "");
    let detail = text.slice(0, 500);
    try {
      detail = JSON.parse(text)?.error?.message || detail;
    } catch {
      // Keep the raw text.
    }
    if (!res.headersSent) sendJson(res, 502, { error: detail || `model server returned ${upstream.status}` });
    return;
  }

  res.writeHead(200, {
    "content-type": upstream.headers.get("content-type") || "text/event-stream",
    "cache-control": "no-cache",
    "x-accel-buffering": "no",
  });

  const reader = upstream.body.getReader();
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      if (!res.write(Buffer.from(value))) {
        await new Promise((resolve) => res.once("drain", resolve));
      }
    }
  } catch {
    // The client left or the model stopped. Close the stream.
  } finally {
    res.end();
  }
}

function clamp(value, low, high) {
  const number = Number(value);
  if (!Number.isFinite(number)) return low;
  return Math.min(high, Math.max(low, number));
}

const server = createServer(async (req, res) => {
  const url = new URL(req.url || "/", "http://localhost");
  const path = decodeURIComponent(url.pathname);

  if (req.method === "GET" && (path === "/" || path === "/index.html")) return serveFile(res, "index.html");
  if (req.method === "GET" && path === "/api/status") return handleStatus(res);
  if (req.method === "POST" && path === "/api/chat") return handleChat(req, res);
  if (req.method === "GET" && path.startsWith("/api/")) return sendJson(res, 404, { error: "unknown route" });
  if (req.method === "GET") return serveFile(res, path.slice(1));

  sendJson(res, 405, { error: "method not allowed" });
});

server.listen(PORT, HOST, () => {
  console.log(`Offline ChatGPT is at http://${HOST}:${PORT}`);
  console.log(`Model server: ${LLAMA_URL}`);
});
