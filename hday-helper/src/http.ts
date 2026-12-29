/** CORS, JSON responses and request bodies. */

import { CORS_ORIGINS } from "./config";
import { PayloadTooLargeError } from "./files";

// ---------------------------------------------------------------------------
// CORS helpers
// ---------------------------------------------------------------------------

export function getCorsHeaders(origin: string | null): Record<string, string> {
  const allowed =
    CORS_ORIGINS.includes("*") || (origin !== null && CORS_ORIGINS.includes(origin));

  const headers: Record<string, string> = {
    "Access-Control-Allow-Methods": "GET, PUT, OPTIONS",
    "Access-Control-Allow-Headers": "Content-Type, If-None-Match",
    "Access-Control-Expose-Headers": "ETag, X-File-Read-Ms, X-Parse-Time-Ms",
  };

  if (allowed && origin) {
    headers["Access-Control-Allow-Origin"] = origin;
    headers["Vary"] = "Origin";
  }

  return headers;
}

// ---------------------------------------------------------------------------
// Response helpers
// ---------------------------------------------------------------------------

export function jsonResponse(
  body: unknown,
  status: number,
  extraHeaders: Record<string, string> = {},
): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json", ...extraHeaders },
  });
}

// ---------------------------------------------------------------------------
// Request body helpers
// ---------------------------------------------------------------------------

// Reads the request body as UTF-8 text, aborting once more than `maxBytes` have
// actually been received. Content-Length is client-supplied and not trustworthy
// on its own — a client that omits it or lies about it can otherwise stream an
// unbounded amount of data into memory via req.json()/req.text(). This caps the
// real byte count regardless of what the header claims.
export async function readBodyTextWithLimit(req: Request, maxBytes: number): Promise<string> {
  if (!req.body) return "";

  const reader = req.body.getReader();
  // Decode incrementally (stream: true carries partial multi-byte UTF-8
  // sequences across chunk boundaries) instead of collecting raw chunks and
  // concatenating them into a second full-size buffer before decoding —
  // avoids holding two complete copies of a near-limit body in memory at once.
  const decoder = new TextDecoder("utf-8");
  const parts: string[] = [];
  let total = 0;

  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    total += value.byteLength;
    if (total > maxBytes) {
      await reader.cancel();
      throw new PayloadTooLargeError();
    }
    parts.push(decoder.decode(value, { stream: true }));
  }
  parts.push(decoder.decode());

  return parts.join("");
}
