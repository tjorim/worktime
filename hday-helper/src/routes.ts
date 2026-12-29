/** The HTTP API. */

import { parseHday } from "../../frontend/src/lib/hday/parser";
import type { HdayEvent } from "../../frontend/src/lib/hday/types";
import { HELPER_VERSION, MAX_REQUEST_BODY_BYTES, MAX_SETTINGS_BODY_BYTES, SHARE_DIR, SKIP_RESTART_FOR_TESTS } from "./config";
import { HdayConflictError, HdayFileNotFoundError, PayloadTooLargeError, ShareNotAccessibleError, TeamNotFoundError, getHdayPath, getTeamFilePath, isShareAccessible, readHdayFile, readHdayFileAsync, writeHdayFile } from "./files";
import { isAllowedHostHeader } from "./hosts";
import { getCorsHeaders, jsonResponse, readBodyTextWithLimit } from "./http";
import { performSettingsRestart } from "./lifecycle";
import { MAX_LOG_SSE_SUBSCRIBERS, logLine, logRingBuffer, logSseSubscribers, recordLogLine } from "./logging";
import { renderLogsPage, renderRestartingPage, renderSettingsPage } from "./pages";
import { type SettingsFormValues, checkAddressBindable, checkShareDirUsable, currentEnvValues, isSameOriginRequest, validateSettingsForm, writeEnvFile } from "./settings";
import { type TeamMemberHdayData, type TeamSectionHdayData, eventsToText, parsePeopleFile, parseTeamConfig } from "./team";
import { HDAY_SSE_KEEPALIVE_MS, SSE_ENCODER, subscribeToHdayChanges } from "./watch";

// ---------------------------------------------------------------------------
// Request handler
// ---------------------------------------------------------------------------

export async function handleRequest(req: Request): Promise<Response> {
  // Checked before anything else — including CORS preflight — so a
  // DNS-rebinding request never reaches route dispatch and never gets a
  // populated Access-Control-Allow-Origin to work with. See
  // isAllowedHostHeader() for what's allowed and why.
  if (!isAllowedHostHeader(req.headers.get("Host"))) {
    return jsonResponse({ detail: "Host header not allowed" }, 403, {});
  }

  const url = new URL(req.url);
  const { pathname } = url;
  const origin = req.headers.get("Origin");
  const corsHeaders = getCorsHeaders(origin);

  // CORS preflight
  if (req.method === "OPTIONS") {
    return new Response(null, { status: 204, headers: corsHeaders });
  }

  // GET /health
  if (req.method === "GET" && pathname === "/health") {
    const shareOk = isShareAccessible();
    return jsonResponse(
      {
        status: "ok",
        version: HELPER_VERSION,
        share: shareOk ? "accessible" : "inaccessible",
        share_dir: SHARE_DIR,
      },
      shareOk ? 200 : 503,
      corsHeaders,
    );
  }

  // GET/POST /settings
  if (pathname === "/settings") {
    if (req.method === "GET") {
      return new Response(renderSettingsPage(currentEnvValues(), null), {
        status: 200,
        headers: { "Content-Type": "text/html; charset=utf-8" },
      });
    }

    if (req.method === "POST") {
      if (!isSameOriginRequest(req)) {
        return jsonResponse({ detail: "Cross-origin settings changes are not allowed" }, 403, {});
      }

      // A url-encoded form body is plain text, so the same streaming byte cap
      // used for PUT /hday/:username bodies applies here too — this also
      // catches an oversized body sent without a (trustworthy) Content-Length.
      const declaredLength = parseInt(req.headers.get("content-length") ?? "0", 10);
      if (!Number.isNaN(declaredLength) && declaredLength > MAX_SETTINGS_BODY_BYTES) {
        return jsonResponse({ detail: "Payload too large" }, 413, {});
      }

      let bodyText: string;
      try {
        bodyText = await readBodyTextWithLimit(req, MAX_SETTINGS_BODY_BYTES);
      } catch (err) {
        if (err instanceof PayloadTooLargeError) {
          return jsonResponse({ detail: "Payload too large" }, 413, {});
        }
        return jsonResponse({ detail: "Invalid form body" }, 400, {});
      }

      const form = new URLSearchParams(bodyText);
      const values: SettingsFormValues = {
        SHARE_DIR: form.get("SHARE_DIR") ?? "",
        HOST: form.get("HOST") ?? "",
        PORT: form.get("PORT") ?? "",
        CORS_ORIGINS: form.get("CORS_ORIGINS") ?? "",
        ALLOWED_HOSTS: form.get("ALLOWED_HOSTS") ?? "",
      };

      const error = validateSettingsForm(values);
      if (error) {
        return new Response(renderSettingsPage(values, error), {
          status: 400,
          headers: { "Content-Type": "text/html; charset=utf-8" },
        });
      }

      const newShareDir = values.SHARE_DIR.trim();
      const shareDirError = checkShareDirUsable(newShareDir);
      if (shareDirError) {
        return new Response(renderSettingsPage(values, shareDirError), {
          status: 400,
          headers: { "Content-Type": "text/html; charset=utf-8" },
        });
      }

      const newPort = Number(values.PORT);
      const newHost = values.HOST.trim();
      const bindError = await checkAddressBindable(newHost, newPort);
      if (bindError) {
        return new Response(renderSettingsPage(values, bindError), {
          status: 400,
          headers: { "Content-Type": "text/html; charset=utf-8" },
        });
      }

      const newValues: SettingsFormValues = {
        SHARE_DIR: newShareDir,
        HOST: newHost,
        PORT: String(newPort),
        CORS_ORIGINS: values.CORS_ORIGINS.trim(),
        ALLOWED_HOSTS: values.ALLOWED_HOSTS.trim(),
      };

      // Tests disable the real restart (which detaches a second, untracked OS
      // process) but still want the rest of the request/response cycle —
      // validation, the rewritten .env, the response body — real and
      // observable. There's nothing to hand off to or roll back here without
      // an actual replacement process, so this mirrors only that much of
      // performSettingsRestart()'s behavior directly.
      if (SKIP_RESTART_FOR_TESTS) {
        writeEnvFile(newValues);
        logLine(`Settings saved via /settings; restarting on ${newHost}:${newPort}`);
        return new Response(renderRestartingPage(newPort), {
          status: 200,
          headers: { "Content-Type": "text/html; charset=utf-8" },
        });
      }

      const restartOutcome = await performSettingsRestart(currentEnvValues(), newValues, newHost, newPort);
      if (!restartOutcome.ok) {
        return new Response(renderSettingsPage(values, restartOutcome.error), {
          status: 400,
          headers: { "Content-Type": "text/html; charset=utf-8" },
        });
      }

      // Deferred until after the response below is actually sent: `finish`
      // may call process.exit(), which would otherwise cut it off mid-flight
      // (see performSettingsRestart()'s comment).
      const { finish } = restartOutcome;
      setTimeout(() => void finish(), 50);

      return new Response(renderRestartingPage(newPort), {
        status: 200,
        headers: { "Content-Type": "text/html; charset=utf-8" },
      });
    }

    return jsonResponse({ detail: "Method not allowed" }, 405, {});
  }

  // GET /logs — plain text for scripts/curl, an HTML viewer for a browser
  if (pathname === "/logs") {
    if (req.method !== "GET") {
      return jsonResponse({ detail: "Method not allowed" }, 405, {});
    }
    const acceptsHtml = (req.headers.get("Accept") ?? "").includes("text/html");
    if (!acceptsHtml) {
      const body = logRingBuffer.length > 0 ? logRingBuffer.join("\n") + "\n" : "";
      return new Response(body, { status: 200, headers: { "Content-Type": "text/plain; charset=utf-8" } });
    }
    return new Response(renderLogsPage(logRingBuffer), {
      status: 200,
      headers: { "Content-Type": "text/html; charset=utf-8" },
    });
  }

  // GET /logs/events — SSE stream of new log lines as they're written
  if (pathname === "/logs/events") {
    if (req.method !== "GET") {
      return jsonResponse({ detail: "Method not allowed" }, 405, {});
    }
    if (logSseSubscribers.size >= MAX_LOG_SSE_SUBSCRIBERS) {
      return jsonResponse({ detail: "Too many /logs/events subscribers" }, 503, {});
    }

    let cleanup: (() => void) | null = null;
    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(SSE_ENCODER.encode(": connected\n\n"));
        logSseSubscribers.add(controller);
        const keepaliveTimer = setInterval(() => {
          try {
            controller.enqueue(SSE_ENCODER.encode(": keepalive\n\n"));
          } catch {
            // Client already gone; cancel() (below) runs cleanup().
          }
        }, HDAY_SSE_KEEPALIVE_MS);
        cleanup = () => {
          clearInterval(keepaliveTimer);
          logSseSubscribers.delete(controller);
        };
      },
      cancel() {
        cleanup?.();
      },
    });

    return new Response(stream, {
      status: 200,
      headers: {
        "Content-Type": "text/event-stream",
        "Cache-Control": "no-cache",
        Connection: "keep-alive",
        "X-Accel-Buffering": "no",
      },
    });
  }

  // GET /hday/:username/events — SSE change-notification stream
  const hdayEventsMatch = pathname.match(/^\/hday\/([^/]+)\/events$/);
  if (hdayEventsMatch) {
    const username = decodeURIComponent(hdayEventsMatch[1] ?? "");

    try {
      getHdayPath(username);
    } catch {
      return jsonResponse({ detail: "Invalid username format" }, 400, corsHeaders);
    }

    if (req.method !== "GET") {
      return jsonResponse({ detail: "Method not allowed" }, 405, corsHeaders);
    }

    let cleanup: (() => void) | null = null;
    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(SSE_ENCODER.encode(": connected\n\n"));
        const unsubscribe = subscribeToHdayChanges(username, controller);
        const keepaliveTimer = setInterval(() => {
          try {
            controller.enqueue(SSE_ENCODER.encode(": keepalive\n\n"));
          } catch {
            // Client already gone; cancel() (below) will run cleanup().
          }
        }, HDAY_SSE_KEEPALIVE_MS);
        cleanup = () => {
          clearInterval(keepaliveTimer);
          unsubscribe();
        };
      },
      cancel() {
        cleanup?.();
      },
    });

    return new Response(stream, {
      status: 200,
      headers: {
        ...corsHeaders,
        "Content-Type": "text/event-stream",
        "Cache-Control": "no-cache",
        Connection: "keep-alive",
        "X-Accel-Buffering": "no",
      },
    });
  }

  // /hday/:username
  const hdayMatch = pathname.match(/^\/hday\/([^/]+)$/);
  if (hdayMatch) {
    const username = decodeURIComponent(hdayMatch[1] ?? "");

    try {
      // validate early — getHdayPath throws RangeError on bad username
      getHdayPath(username);
    } catch {
      return jsonResponse({ detail: "Invalid username format" }, 400, corsHeaders);
    }

    // GET /hday/:username
    if (req.method === "GET") {
      const t0 = performance.now();

      let raw: string;
      let etag: string;
      try {
        ({ raw, etag } = readHdayFile(username));
      } catch (err) {
        if (err instanceof HdayFileNotFoundError) {
          return jsonResponse({ detail: err.message }, 404, corsHeaders);
        }
        return jsonResponse({ detail: "Share directory not accessible" }, 503, corsHeaders);
      }

      const fileReadMs = performance.now() - t0;

      const parseT0 = performance.now();
      let events: HdayEvent[] = [];
      try {
        events = parseHday(raw);
      } catch {
        // malformed file — return empty events
      }
      const parseMs = performance.now() - parseT0;

      return jsonResponse(
        { username, raw, etag, events },
        200,
        {
          ...corsHeaders,
          ETag: etag,
          "X-File-Read-Ms": fileReadMs.toFixed(3),
          "X-Parse-Time-Ms": parseMs.toFixed(3),
        },
      );
    }

    // PUT /hday/:username
    if (req.method === "PUT") {
      // Fast-path rejection when the client declares an oversized body up front.
      // readBodyTextWithLimit() below is the authoritative cap regardless — this
      // just avoids reading anything at all from an honestly-labeled huge request.
      const declaredLength = parseInt(req.headers.get("content-length") ?? "0", 10);
      if (!Number.isNaN(declaredLength) && declaredLength > MAX_REQUEST_BODY_BYTES) {
        return jsonResponse({ detail: "Payload too large" }, 413, corsHeaders);
      }

      let bodyText: string;
      try {
        bodyText = await readBodyTextWithLimit(req, MAX_REQUEST_BODY_BYTES);
      } catch (err) {
        if (err instanceof PayloadTooLargeError) {
          return jsonResponse({ detail: "Payload too large" }, 413, corsHeaders);
        }
        return jsonResponse({ detail: "Invalid request body" }, 400, corsHeaders);
      }

      let body: { raw?: string; events?: HdayEvent[]; etag?: string | null };
      try {
        body = JSON.parse(bodyText) as { raw?: string; events?: HdayEvent[]; etag?: string | null };
      } catch {
        return jsonResponse({ detail: "Invalid JSON body" }, 400, corsHeaders);
      }

      if (body.raw == null && body.events == null) {
        return jsonResponse(
          { detail: "Either 'raw' or 'events' must be provided" },
          422,
          corsHeaders,
        );
      }

      if (body.raw != null && typeof body.raw !== "string") {
        return jsonResponse({ detail: "'raw' must be a string" }, 400, corsHeaders);
      }

      if (body.events != null && !Array.isArray(body.events)) {
        return jsonResponse({ detail: "'events' must be an array" }, 422, corsHeaders);
      }

      // events takes precedence over raw when both are provided
      let content: string;
      if (body.events != null) {
        try {
          content = eventsToText(body.events);
        } catch {
          return jsonResponse({ detail: "Failed to serialize events" }, 422, corsHeaders);
        }
      } else {
        content = body.raw as string;
      }
      const expectedEtag = body.etag ?? null;

      try {
        const newEtag = await writeHdayFile(username, content, expectedEtag);
        return jsonResponse({ etag: newEtag }, 200, corsHeaders);
      } catch (err) {
        if (err instanceof HdayConflictError) {
          // Return current file state for the client to resolve the conflict.
          try {
            const { raw: currentRaw, etag: currentEtag } = readHdayFile(username);
            let currentEvents: HdayEvent[] = [];
            try {
              currentEvents = parseHday(currentRaw);
            } catch {
              // return empty list on parse failure
            }
            return jsonResponse(
              { raw: currentRaw, events: currentEvents, etag: currentEtag },
              409,
              corsHeaders,
            );
          } catch {
            return jsonResponse({ raw: "", events: [], etag: null }, 409, corsHeaders);
          }
        }
        return jsonResponse({ detail: "Share directory not accessible" }, 503, corsHeaders);
      }
    }

    return jsonResponse({ detail: "Method not allowed" }, 405, corsHeaders);
  }

  // /team/:teamId[/hday]
  const teamMatch = pathname.match(/^\/team\/([^/]+)(\/hday)?$/);
  if (teamMatch) {
    const teamId = decodeURIComponent(teamMatch[1] ?? "");
    const isHdayRoute = !!teamMatch[2];

    try {
      getTeamFilePath(teamId, "conf");
    } catch {
      return jsonResponse({ detail: "Invalid team_id format" }, 400, corsHeaders);
    }

    if (req.method !== "GET") {
      return jsonResponse({ detail: "Method not allowed" }, 405, corsHeaders);
    }

    // GET /team/:teamId
    if (!isHdayRoute) {
      try {
        const teamName = parseTeamConfig(teamId);
        const { sections, members } = parsePeopleFile(teamId);
        return jsonResponse({ team_id: teamId, name: teamName, sections, members }, 200, corsHeaders);
      } catch (err) {
        if (err instanceof TeamNotFoundError) {
          return jsonResponse({ detail: err.message }, 404, corsHeaders);
        }
        return jsonResponse({ detail: "Share directory not accessible" }, 503, corsHeaders);
      }
    }

    // GET /team/:teamId/hday
    try {
      const teamName = parseTeamConfig(teamId);
      const { sections, members } = parsePeopleFile(teamId);

      const fileReadT0 = performance.now();
      const memberData = await Promise.all(
        members.map(async (member): Promise<TeamMemberHdayData> => {
          try {
            const { raw, etag } = await readHdayFileAsync(member.username);
            return { ...member, raw, etag, events: [] };
          } catch (err) {
            if (err instanceof ShareNotAccessibleError) throw err;
            // File missing or invalid username — return empty data for this member
            return { ...member, raw: "", etag: null, events: [] };
          }
        }),
      );
      const memberDataMap = new Map(memberData.map((data) => [data.username, data]));
      const fileReadMs = performance.now() - fileReadT0;

      const parseT0 = performance.now();
      for (const data of memberDataMap.values()) {
        if (data.raw) {
          try { data.events = parseHday(data.raw); } catch { data.events = []; }
        }
      }
      const parseMs = performance.now() - parseT0;

      const sectionsWithHday: TeamSectionHdayData[] = sections.map((s) => ({
        title: s.title,
        members: s.members.map((m) => memberDataMap.get(m.username)!),
      }));

      return jsonResponse(
        {
          team_id: teamId,
          name: teamName,
          sections: sectionsWithHday,
          members: members.map((m) => memberDataMap.get(m.username)!),
        },
        200,
        {
          ...corsHeaders,
          "X-File-Read-Ms": fileReadMs.toFixed(3),
          "X-Parse-Time-Ms": parseMs.toFixed(3),
        },
      );
    } catch (err) {
      if (err instanceof TeamNotFoundError) {
        return jsonResponse({ detail: err.message }, 404, corsHeaders);
      }
      return jsonResponse({ detail: "Share directory not accessible" }, 503, corsHeaders);
    }
  }

  return jsonResponse({ detail: "Not found" }, 404, corsHeaders);
}

// ---------------------------------------------------------------------------
// Request logging — the only diagnostic output available to someone running
// this as a standalone EXE with no other way to see what it's doing.
// ---------------------------------------------------------------------------

export async function loggedHandleRequest(req: Request): Promise<Response> {
  const start = performance.now();
  const { pathname } = new URL(req.url);
  try {
    const response = await handleRequest(req);
    const ms = (performance.now() - start).toFixed(1);
    logLine(`${req.method} ${pathname} -> ${response.status} (${ms}ms)`);
    return response;
  } catch (err) {
    const ms = (performance.now() - start).toFixed(1);
    const summary = `${req.method} ${pathname} -> unhandled error (${ms}ms)`;
    // The full error (stack included, which can contain local filesystem
    // paths) stays console-only (seen under `bun run`). /logs and /logs/events are unauthenticated
    // and network-reachable (including over the LAN with HOST=0.0.0.0), so
    // the ring buffer/file/SSE fan-out only gets the bare message.
    console.error(summary + ":", err);
    const detail = err instanceof Error ? err.message : String(err);
    recordLogLine(`[${new Date().toISOString()}] ${summary}: ${detail}`);
    // Every known error path in handleRequest already returns a CORS-headered
    // response — this only catches genuine bugs. Respond ourselves (with CORS
    // headers) rather than letting it fall through to Bun's default handling,
    // which would omit them and surface to the browser as an opaque "CORS
    // error" that hides the real problem.
    return jsonResponse(
      { detail: "Internal server error" },
      500,
      getCorsHeaders(req.headers.get("Origin")),
    );
  }
}
