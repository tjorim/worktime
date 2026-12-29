/** The HTML pages the helper serves. */

import { HOST, PORT } from "./config";
import { candidateHelperUrls } from "./hosts";
import { type SettingsFormValues, currentEnvValues } from "./settings";

export function escapeHtml(value: string): string {
  return value
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

export const PAGE_STYLE = `
  body { font: 14px/1.5 system-ui, sans-serif; max-width: 40rem; margin: 2rem auto; padding: 0 1rem; }
  nav { margin-bottom: 1.5rem; }
  nav a { margin-right: 1rem; }
  label { display: block; margin-bottom: 1rem; }
  input { display: block; width: 100%; box-sizing: border-box; padding: 0.4rem; margin-top: 0.25rem; }
  button { padding: 0.5rem 1rem; }
  .error { color: #b00020; }
  .warn { color: #8a6100; }
  .helper-urls { background: #f0f4f8; border-radius: 4px; padding: 0.75rem 1rem; margin-bottom: 1.5rem; }
  .helper-urls ul { list-style: none; padding: 0; margin: 0.5rem 0 0; }
  .helper-urls li { display: flex; align-items: center; gap: 0.5rem; margin-bottom: 0.4rem; }
  .helper-urls code { background: #fff; border: 1px solid #ccc; border-radius: 3px; padding: 0.15rem 0.4rem; }
  .helper-urls button { padding: 0.15rem 0.6rem; }
`;

export function renderHelperUrls(): string {
  const urls = candidateHelperUrls(HOST, PORT);
  return `<div class="helper-urls">
  <p>Paste one of these into Worktime → Settings → About → Developer Options as the <code>.hday</code> helper URL:</p>
  <ul>
    ${urls
      .map(
        (url) =>
          `<li><code>${escapeHtml(url)}</code><button type="button" class="copy-btn" data-url="${escapeHtml(url)}">Copy</button></li>`,
      )
      .join("\n    ")}
  </ul>
</div>
<script>
(function () {
  // navigator.clipboard requires a secure context (HTTPS, or the
  // localhost/127.0.0.1 origin) — a LAN address loaded over plain HTTP,
  // exactly the case these 0.0.0.0-derived URLs exist for, doesn't qualify.
  // Fall back to the legacy execCommand("copy") technique there.
  function copyText(text) {
    if (window.isSecureContext && navigator.clipboard) {
      return navigator.clipboard.writeText(text);
    }
    var ta = document.createElement("textarea");
    ta.value = text;
    ta.style.position = "fixed";
    ta.style.opacity = "0";
    document.body.appendChild(ta);
    ta.focus();
    ta.select();
    try {
      document.execCommand("copy");
    } finally {
      document.body.removeChild(ta);
    }
    return Promise.resolve();
  }

  document.querySelectorAll(".copy-btn").forEach(function (btn) {
    btn.addEventListener("click", function () {
      copyText(btn.dataset.url).then(function () {
        var original = btn.textContent;
        btn.textContent = "Copied!";
        setTimeout(function () { btn.textContent = original; }, 1500);
      });
    });
  });
})();
</script>`;
}

export function renderSettingsPage(values: SettingsFormValues, error: string | null): string {
  // The warning must compare against the address this process is actually
  // bound to right now — not `values`, which after a rejected submission
  // (validation, share-dir, or bind-check failure below) holds the rejected
  // draft the user is being asked to correct, not the config still in
  // effect. Falling back to `values` here would hide the warning on the very
  // next (this time valid) submit, since the draft would already equal
  // itself.
  const original = currentEnvValues();
  return `<!doctype html>
<html>
<head>
<meta charset="utf-8">
<title>.hday Helper — Settings</title>
<style>${PAGE_STYLE}</style>
</head>
<body>
<nav><a href="/settings">Settings</a><a href="/logs">Logs</a></nav>
<h1>.hday Helper Settings</h1>
${renderHelperUrls()}
<p class="warn">Saving rewrites <code>.env</code> with just these five keys — any other lines or
comments in your existing <code>.env</code> file will not be preserved. Saving restarts the helper
immediately.</p>
${error ? `<p class="error">${escapeHtml(error)}</p>` : ""}
<form method="POST" action="/settings">
  <label>SHARE_DIR
    <input type="text" name="SHARE_DIR" value="${escapeHtml(values.SHARE_DIR)}" required>
  </label>
  <label>HOST
    <input type="text" name="HOST" id="host-input" data-original="${escapeHtml(original.HOST)}"
      value="${escapeHtml(values.HOST)}" required>
  </label>
  <label>PORT
    <input type="number" name="PORT" id="port-input" data-original="${escapeHtml(original.PORT)}"
      min="1" max="65535" value="${escapeHtml(values.PORT)}" required>
  </label>
  <p id="host-port-warn" class="warn" hidden>Changing HOST or PORT moves this helper to a new
  address. Any Worktime device already pointed at the current one will show it as unavailable
  until you paste the new URL (see above) into Worktime → Settings → About → Developer Options
  on that device.</p>
  <label>CORS_ORIGINS
    <input type="text" name="CORS_ORIGINS" value="${escapeHtml(values.CORS_ORIGINS)}">
  </label>
  <label>ALLOWED_HOSTS
    <input type="text" name="ALLOWED_HOSTS" value="${escapeHtml(values.ALLOWED_HOSTS)}"
      placeholder="e.g. myhelper.local:8080">
  </label>
  <p>Requests are only accepted for a <code>Host</code> matching one of the URLs above or an entry
  here — comma-separated <code>host:port</code> values, for reaching this helper by a name that
  isn't one of its own IP addresses (an mDNS name, a reverse-proxy hostname). Defends against DNS
  rebinding; leave empty unless you need one.</p>
  <button type="submit">Save &amp; restart</button>
</form>
<script>
(function () {
  var hostInput = document.getElementById("host-input");
  var portInput = document.getElementById("port-input");
  var warn = document.getElementById("host-port-warn");
  function update() {
    // Trimmed/numeric comparison so incidental formatting differences (stray
    // whitespace, a leading zero on the port) don't trigger a false warning
    // — the same normalization the server applies before writing .env.
    var hostChanged = hostInput.value.trim() !== hostInput.dataset.original.trim();
    var portChanged = String(Number(portInput.value)) !== String(Number(portInput.dataset.original));
    warn.hidden = !hostChanged && !portChanged;
  }
  hostInput.addEventListener("input", update);
  portInput.addEventListener("input", update);
  update();
})();
</script>
</body>
</html>`;
}

export function renderRestartingPage(newPort: number): string {
  return `<!doctype html>
<html>
<head>
<meta charset="utf-8">
<title>.hday Helper — Restarting…</title>
<style>${PAGE_STYLE}</style>
</head>
<body>
<h1>Restarting…</h1>
<p id="status">Settings saved. Waiting for the helper to come back up…</p>
<script>
(function () {
  // location.hostname reports an IPv6 literal unbracketed (e.g. "::1"), which
  // must be re-bracketed to build a valid URL — same fix as formatHostForUrl().
  var hostname = location.hostname.indexOf(":") !== -1 ? "[" + location.hostname + "]" : location.hostname;
  var newOrigin = "http://" + hostname + ":" + ${JSON.stringify(newPort)};
  var deadline = Date.now() + 20000;
  function poll() {
    fetch(newOrigin + "/health", { mode: "no-cors", cache: "no-store" })
      .then(function () { location.href = newOrigin + "/settings"; })
      .catch(function () {
        if (Date.now() > deadline) {
          document.getElementById("status").textContent =
            "Still not reachable at " + newOrigin + " — check the port isn't blocked and reload manually.";
          return;
        }
        setTimeout(poll, 500);
      });
  }
  setTimeout(poll, 1000);
})();
</script>
</body>
</html>`;
}

export function renderLogsPage(initialLines: string[]): string {
  return `<!doctype html>
<html>
<head>
<meta charset="utf-8">
<title>.hday Helper — Logs</title>
<style>
  body { font: 13px/1.5 ui-monospace, monospace; margin: 0; padding: 1rem; background: #111; color: #ddd; }
  nav { margin-bottom: 1rem; font-family: system-ui, sans-serif; }
  nav a { color: #8ab4f8; margin-right: 1rem; }
  pre { white-space: pre-wrap; word-break: break-all; margin: 0; }
</style>
</head>
<body>
<nav><a href="/settings">Settings</a><a href="/logs">Logs</a></nav>
<pre id="log">${escapeHtml(initialLines.join("\n"))}</pre>
<script>
(function () {
  var pre = document.getElementById("log");
  var es = new EventSource("/logs/events");
  es.addEventListener("log_line", function (e) {
    var data = JSON.parse(e.data);
    pre.textContent += (pre.textContent ? "\\n" : "") + data.line;
    window.scrollTo(0, document.body.scrollHeight);
  });
})();
</script>
</body>
</html>`;
}
