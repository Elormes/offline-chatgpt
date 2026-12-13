// Offline ChatGPT - chat page logic.
// It talks to server.mjs, which talks to llama-server.

const STORE_KEY = "offline-chat.v1";

const els = {
  messages: document.getElementById("messages"),
  empty: document.getElementById("empty"),
  input: document.getElementById("input"),
  composer: document.getElementById("composer"),
  send: document.getElementById("send"),
  stop: document.getElementById("stop"),
  dot: document.getElementById("dot"),
  status: document.getElementById("status"),
  newChat: document.getElementById("new-chat"),
  openSettings: document.getElementById("open-settings"),
  settings: document.getElementById("settings"),
  system: document.getElementById("system"),
  temperature: document.getElementById("temperature"),
  tempValue: document.getElementById("temp-value"),
  maxTokens: document.getElementById("max-tokens"),
  tokensValue: document.getElementById("tokens-value"),
  ctxValue: document.getElementById("ctx-value"),
  resetSettings: document.getElementById("reset-settings"),
};

const DEFAULTS = {
  system: "You are a warm, direct assistant. Answer in short, clear sentences. If you are not sure, say so.",
  temperature: 0.7,
  maxTokens: 1024,
};

const state = {
  messages: [],
  settings: { ...DEFAULTS },
  busy: false,
  controller: null,
};

/* ---------- storage ---------- */

function load() {
  try {
    const raw = localStorage.getItem(STORE_KEY);
    if (!raw) return;
    const saved = JSON.parse(raw);
    if (Array.isArray(saved.messages)) state.messages = saved.messages;
    if (saved.settings) state.settings = { ...DEFAULTS, ...saved.settings };
  } catch {
    // A broken store must not stop the app.
  }
}

function save() {
  try {
    localStorage.setItem(
      STORE_KEY,
      JSON.stringify({ messages: state.messages, settings: state.settings }),
    );
  } catch {
    // Storage may be full. The chat keeps working.
  }
}

/* ---------- markdown, small and safe ---------- */

function esc(text) {
  return String(text)
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

function inline(text) {
  return text
    .replace(/`([^`\n]+)`/g, "<code>$1</code>")
    .replace(/\*\*([^*\n]+)\*\*/g, "<strong>$1</strong>")
    .replace(/(^|[\s(])\*([^*\n]+)\*/g, "$1<em>$2</em>")
    .replace(/\[([^\]\n]+)\]\((https?:\/\/[^\s)]+)\)/g, '<a href="$2" target="_blank" rel="noreferrer">$1</a>');
}

function renderText(chunk) {
  const lines = esc(chunk).split("\n");
  const out = [];
  let list = null;

  const closeList = () => {
    if (list) {
      out.push(`</${list}>`);
      list = null;
    }
  };

  for (const line of lines) {
    const heading = line.match(/^(#{1,3})\s+(.*)$/);
    const bullet = line.match(/^\s*[-*]\s+(.*)$/);
    const numbered = line.match(/^\s*\d+[.)]\s+(.*)$/);

    if (heading) {
      closeList();
      const level = heading[1].length + 1;
      out.push(`<h${level}>${inline(heading[2])}</h${level}>`);
    } else if (bullet || numbered) {
      const kind = bullet ? "ul" : "ol";
      if (list !== kind) {
        closeList();
        out.push(`<${kind}>`);
        list = kind;
      }
      out.push(`<li>${inline((bullet || numbered)[1])}</li>`);
    } else if (!line.trim()) {
      closeList();
    } else {
      closeList();
      out.push(`<p>${inline(line)}</p>`);
    }
  }
  closeList();
  return out.join("");
}

function renderMarkdown(raw) {
  const parts = String(raw).split("```");
  let html = "";
  parts.forEach((part, index) => {
    if (index % 2 === 1) {
      const cut = part.indexOf("\n");
      const lang = cut >= 0 ? part.slice(0, cut).trim() : "";
      const code = cut >= 0 ? part.slice(cut + 1) : part;
      html += `<pre><code data-lang="${esc(lang)}">${esc(code.replace(/\n$/, ""))}</code></pre>`;
    } else {
      html += renderText(part);
    }
  });
  return html;
}

/* ---------- view ---------- */

function atBottom() {
  const el = els.messages;
  return el.scrollHeight - el.scrollTop - el.clientHeight < 120;
}

function scrollDown() {
  els.messages.scrollTop = els.messages.scrollHeight;
}

function addBubble(role, text) {
  els.empty.hidden = true;
  const wrap = document.createElement("div");
  wrap.className = `msg ${role}`;

  const who = document.createElement("span");
  who.className = "who";
  who.textContent = role === "user" ? "You" : role === "error" ? "Error" : "Model";

  const bubble = document.createElement("div");
  bubble.className = "bubble";
  if (role === "user") bubble.textContent = text;
  else bubble.innerHTML = renderMarkdown(text);

  wrap.append(who, bubble);
  els.messages.append(wrap);
  scrollDown();
  return { wrap, bubble };
}

function addMeta(wrap, text) {
  const meta = document.createElement("span");
  meta.className = "meta";
  meta.textContent = text;
  wrap.append(meta);
}

function draw() {
  for (const node of [...els.messages.children]) {
    if (node.id !== "empty") node.remove();
  }
  if (state.messages.length === 0) {
    els.empty.hidden = false;
    return;
  }
  els.empty.hidden = true;
  for (const message of state.messages) addBubble(message.role, message.content);
}

function setBusy(busy) {
  state.busy = busy;
  els.send.hidden = busy;
  els.stop.hidden = !busy;
  els.input.disabled = busy;
  if (!busy) els.input.focus();
}

function setStatus(kind, text) {
  els.dot.className = `dot ${kind}`;
  els.status.textContent = text;
}

async function checkStatus() {
  try {
    const res = await fetch("/api/status");
    const data = await res.json();
    if (data.ready) {
      setStatus("ready", `${data.model} ready · ${data.context ? `${data.context} context` : "on this phone"}`);
      els.ctxValue.textContent = data.context ? String(data.context) : "-";
      return true;
    }
    setStatus(data.state === "loading" ? "loading" : "offline",
      data.state === "loading" ? "Model is loading..." : "Model server is off. Run ./start.sh.");
  } catch {
    setStatus("offline", "Cannot reach the local server.");
  }
  return false;
}

/* ---------- chat ---------- */

async function send(text) {
  const content = text.trim();
  if (!content || state.busy) return;

  els.input.value = "";
  resizeInput();
  state.messages.push({ role: "user", content });
  addBubble("user", content);
  save();

  const { wrap, bubble } = addBubble("assistant", "");
  bubble.classList.add("cursor");
  setBusy(true);

  const started = performance.now();
  let firstAt = 0;
  let answer = "";
  const controller = new AbortController();
  state.controller = controller;

  const history = state.messages
    .filter((m) => m.role === "user" || m.role === "assistant")
    .slice(-40);
  if (state.settings.system.trim()) {
    history.unshift({ role: "system", content: state.settings.system.trim() });
  }

  try {
    const res = await fetch("/api/chat", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({
        messages: history,
        temperature: Number(state.settings.temperature),
        max_tokens: Number(state.settings.maxTokens),
        stream: true,
      }),
      signal: controller.signal,
    });

    if (!res.ok || !res.body) {
      const detail = await res.json().catch(() => ({}));
      throw new Error(detail.error || `The server returned ${res.status}.`);
    }

    const reader = res.body.getReader();
    const decoder = new TextDecoder();
    let buffer = "";

    const paint = () => {
      bubble.innerHTML = renderMarkdown(answer);
      if (atBottom()) scrollDown();
    };

    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true });

      const frames = buffer.split("\n\n");
      buffer = frames.pop() || "";

      for (const frame of frames) {
        for (const line of frame.split("\n")) {
          if (!line.startsWith("data:")) continue;
          const data = line.slice(5).trim();
          if (!data || data === "[DONE]") continue;
          try {
            const event = JSON.parse(data);
            const delta = event.choices?.[0]?.delta?.content;
            if (delta) {
              if (!firstAt) firstAt = performance.now();
              answer += delta;
              paint();
            }
          } catch {
            // A keep-alive or a partial frame. Skip it.
          }
        }
      }
    }
  } catch (err) {
    if (err.name === "AbortError") {
      if (!answer) answer = "Stopped before the model answered.";
    } else {
      wrap.classList.add("error");
      bubble.classList.remove("cursor");
      bubble.innerHTML = renderMarkdown(answer || err.message);
      addMeta(wrap, "The reply did not finish.");
      state.controller = null;
      setBusy(false);
      return;
    }
  }

  bubble.classList.remove("cursor");
  bubble.innerHTML = renderMarkdown(answer);

  if (answer) {
    state.messages.push({ role: "assistant", content: answer });
    save();
    const seconds = (performance.now() - (firstAt || started)) / 1000;
    const tokens = Math.max(1, Math.round(answer.length / 4));
    const rate = seconds > 0.2 ? ` · ~${(tokens / seconds).toFixed(1)} tokens per second` : "";
    addMeta(wrap, `${tokens} tokens${rate}`);
  }

  state.controller = null;
  setBusy(false);
}

/* ---------- input ---------- */

function resizeInput() {
  els.input.style.height = "auto";
  els.input.style.height = `${Math.min(els.input.scrollHeight, 160)}px`;
}

els.composer.addEventListener("submit", (event) => {
  event.preventDefault();
  send(els.input.value);
});

els.input.addEventListener("input", resizeInput);

els.input.addEventListener("keydown", (event) => {
  if (event.key === "Enter" && !event.shiftKey && !event.isComposing) {
    event.preventDefault();
    send(els.input.value);
  }
});

els.stop.addEventListener("click", () => {
  state.controller?.abort();
});

els.newChat.addEventListener("click", () => {
  if (state.busy) state.controller?.abort();
  state.messages = [];
  save();
  draw();
  els.input.focus();
});

for (const chip of document.querySelectorAll(".chip")) {
  chip.addEventListener("click", () => {
    els.input.value = chip.textContent;
    resizeInput();
    els.input.focus();
  });
}

/* ---------- settings ---------- */

function fillSettings() {
  els.system.value = state.settings.system;
  els.temperature.value = String(state.settings.temperature);
  els.tempValue.textContent = Number(state.settings.temperature).toFixed(1);
  els.maxTokens.value = String(state.settings.maxTokens);
  els.tokensValue.textContent = String(state.settings.maxTokens);
}

els.openSettings.addEventListener("click", () => {
  fillSettings();
  els.settings.showModal();
});

els.system.addEventListener("input", () => {
  state.settings.system = els.system.value;
  save();
});

els.temperature.addEventListener("input", () => {
  state.settings.temperature = Number(els.temperature.value);
  els.tempValue.textContent = state.settings.temperature.toFixed(1);
  save();
});

els.maxTokens.addEventListener("input", () => {
  state.settings.maxTokens = Number(els.maxTokens.value);
  els.tokensValue.textContent = els.maxTokens.value;
  save();
});

els.resetSettings.addEventListener("click", () => {
  state.settings = { ...DEFAULTS };
  fillSettings();
  save();
});

/* ---------- start ---------- */

load();
fillSettings();
draw();
resizeInput();
checkStatus();
setInterval(checkStatus, 15000);
