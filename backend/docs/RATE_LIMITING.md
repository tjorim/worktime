# REST rate limiting

## Request-limit contract

Rate limiting uses public FastAPI dependencies and the public `limits` API.
Full route templates include static router prefixes: methods and different IDs
share a bucket, while different prefixes and clients remain independent.
`Retry-After` and `X-RateLimit-Limit`, `X-RateLimit-Remaining`, and
`X-RateLimit-Reset` survive explicit responses, authentication/validation errors
and streams. Multiple configured windows are supported; a rejection reports the
longest exhausted window. A 429 is not cacheable and is raised before the route
handler; it does not make an uncertain earlier write safe to retry. Reconcile
writes after a timeout rather than automatically replaying them.

Client keys use the socket peer. `X-Real-IP` replaces it only when the peer is
exactly `RATE_LIMIT_TRUSTED_PROXY_IP` and the request carries exactly one
well-formed value; a missing, repeated or malformed header keys on the peer. IPv6
subscribers share a /64 bucket and IPv4-mapped addresses (peer, header and setting
alike) count as their IPv4 address.

## Behind a reverse proxy

- Give the proxy a fixed private address and set `RATE_LIMIT_TRUSTED_PROXY_IP` to
  it. Startup fails on anything but a single private, non-loopback IP address: a
  hostname, a network range, a list or a public address.
- Have the proxy replace `X-Real-IP` with the address it saw (Caddy:
  `header_up X-Real-IP {client_ip}`) instead of passing a client's value on.
- Run Uvicorn with `--no-proxy-headers`, as the backend image does, so that
  `X-Forwarded-For` cannot rewrite the socket peer before this check.
- The same setting also decides the request scheme, whether or not rate limiting
  is enabled: one `X-Forwarded-Proto` header with `http` or `https` from that peer
  is applied, so that redirects use the public scheme (Caddy sends it by default).
  Forwarded host headers are never applied; the proxy passes `Host` unchanged.
- With the setting empty (the default) no header is trusted, so behind a proxy
  every visitor shares the proxy's bucket and redirects use `http`. No Compose file
  in this repository puts a proxy in front of the API; the production stack sets
  the address itself.

Counters are fixed-window and process-local; the current Docker command starts
one worker. Restarting resets counters. Add shared storage before deploying
multiple workers or replicas; do not multiply the effective allowance silently.

Review access logs by client and route before rollout, particularly shared NATs
and polling clients. Keep existing thresholds and exemptions. Where enforcement
or bucket grouping changes, `RATE_LIMIT_ENABLED=false` can stage rollout while
traffic is measured; it is not a shadow-counting mode. Monitor 429 rates when
enabling enforcement. Mounted MCP applications retain their own policies.

Purpose-specific 429 responses retain their own backoff and quota headers. A
general allowance never overwrites a stricter endpoint policy or reports a
positive general balance as the cause of that rejection.

Body admission runs after route selection but before the first body read, so
malformed JSON consumes the same allowance and an exhausted request is rejected
before decoding. The dependency covers bodyless requests; a per-request marker
prevents double charging. Mounted applications remain outside the REST policy.
