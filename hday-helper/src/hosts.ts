/** Which host:port values reach this helper, and which `Host` headers it accepts. */

import { networkInterfaces } from "os";
import { ALLOWED_HOSTS, HOST, PORT } from "./config";
import { isWildcardBindAddress } from "./settings";

// An IPv6 literal must be bracketed inside a URL ("http://[::1]:8080") —
// its own colons would otherwise be indistinguishable from the URL's
// port separator. IPv4 addresses and hostnames never contain a colon.
export function formatHostForUrl(host: string): string {
  return host.includes(":") ? `[${host}]` : host;
}

// The value pasted into Worktime's Developer Options has to be something a
// browser/fetch can actually dial — "0.0.0.0" itself isn't (it means "every
// interface", not an address a client connects to). When bound that way,
// offer loopback (for Worktime running on this same machine) plus every
// non-internal IPv4 address (other machines on the LAN, the actual reason to
// bind 0.0.0.0 in the first place) instead of the raw HOST value. Any other
// HOST is already a concrete, dialable address, so it's used as-is.
// Bare "host:port" values (no scheme) a client can actually dial this server
// at, given its bind address — shared by candidateHelperUrls() (rendered as
// clickable URLs) and isAllowedHostHeader() (compared against the raw Host
// header). See that function for why 0.0.0.0 expands into a concrete list
// rather than being treated as a wildcard.
export function candidateHelperHosts(host: string, port: number): string[] {
  // "::" is the IPv6 equivalent of 0.0.0.0 — "every interface" (and, on most
  // platforms, IPv4 clients too, via a dual-stack socket), not itself a
  // dialable address. Treated the same as 0.0.0.0 below rather than falling
  // through to the single-literal branch, which would otherwise produce only
  // the non-dialable "[::]:port" — offered as the sole copy-paste URL and the
  // sole allowed Host, locking out every real client bound this way.
  if (!isWildcardBindAddress(host)) return [`${formatHostForUrl(host)}:${port}`];

  // IPv6 loopback only under HOST=:: — a dual-stack socket accepts [::1]
  // clients there, but HOST=0.0.0.0 is an IPv4-only socket no such client
  // could ever actually reach, so listing it would be actively misleading.
  const hosts = host === "::" ? [`127.0.0.1:${port}`, `[::1]:${port}`] : [`127.0.0.1:${port}`];
  for (const addrs of Object.values(networkInterfaces())) {
    for (const addr of addrs ?? []) {
      if (addr.family === "IPv4" && !addr.internal) {
        hosts.push(`${addr.address}:${port}`);
      }
    }
  }
  return hosts;
}

export function candidateHelperUrls(host: string, port: number): string[] {
  return candidateHelperHosts(host, port).map((h) => `http://${h}`);
}

// DNS-rebinding defense (#1293): a same-origin/CSRF check alone (see
// isSameOriginRequest above) compares `Origin` against `Host` — but an
// attacker who controls DNS resolution for a domain can make both headers
// carry that same attacker-controlled value while the browser is actually
// connected to this server, defeating that check entirely. Validating `Host`
// itself against a known-good allowlist closes that gap: an attacker can put
// anything they want in DNS, but they can't make the victim's browser send a
// `Host` header this server doesn't recognize as one of its own addresses.
//
// Applied to every route, not just the mutating POST /settings — the read
// endpoints (GET/PUT /hday, GET /team, both SSE streams) have exactly the
// same exposure and were never carved out as a smaller, deliberately-accepted
// risk.
//
// The allowed set is derived from HOST/PORT the same way the copy-paste URLs
// on /settings are (candidateHelperHosts) — under HOST=0.0.0.0 (documented,
// intentional LAN access) that expands to loopback plus every non-internal
// IPv4 address this machine actually has, never treating 0.0.0.0 itself as an
// allow-all wildcard. ALLOWED_HOSTS adds operator-specified extras (e.g. an
// mDNS name or a reverse-proxy hostname) the auto-derived IP list can't cover.
// HTTP's default port for a plain (non-TLS) origin is 80 — a client is
// allowed to omit ":80" from its Host header entirely, so a candidate ending
// in it must also match the bare host on its own. A no-op for every other
// port, which no client omits.
export function withPortlessDefaultVariant(hostPort: string): string[] {
  const suffix = ":80";
  return hostPort.endsWith(suffix) ? [hostPort, hostPort.slice(0, -suffix.length)] : [hostPort];
}

// Computed once at startup, not per request: HOST/PORT/ALLOWED_HOSTS are
// fixed for the life of the process (a settings change takes effect via a
// full restart, never in place), and candidateHelperHosts() calls the
// synchronous networkInterfaces() syscall under a wildcard bind — worth
// avoiding on every single request. A LAN interface added after startup
// (e.g. a new network connected) isn't picked up until the next restart,
// same as every other setting here.
export const ALLOWED_HOST_HEADERS = new Set(
  [...candidateHelperHosts(HOST, PORT), ...ALLOWED_HOSTS].flatMap(withPortlessDefaultVariant).map((h) => h.toLowerCase()),
);

export function isAllowedHostHeader(hostHeader: string | null): boolean {
  return hostHeader !== null && ALLOWED_HOST_HEADERS.has(hostHeader.toLowerCase());
}

/** Whether the thing already answering at `url` is a .hday helper. */
export async function isHelperAt(url: string): Promise<boolean> {
  try {
    const response = await fetch(`${url}/health`, { signal: AbortSignal.timeout(2_000) });
    const body = (await response.json()) as Record<string, unknown>;
    return typeof body.version === "string" && typeof body.share_dir === "string";
  } catch {
    return false;
  }
}
