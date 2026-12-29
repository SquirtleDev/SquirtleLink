// Squirtle Link broker — Cloudflare Worker + Durable Object.
//
// Job: 8-digit code rendezvous + WebSocket introduction between a PS5 host
// and a guest phone. Media/input NEVER pass through here; after the host
// approves on the TV, this broker only relays signaling (ICE-lite
// candidates etc.) and session-control messages. The stream itself goes
// direct PS5 <-> guest (hole-punch, TURN relay fallback).
//
// Security model (8 digits is only ~26.6 bits, so the code alone is NOT
// the security — these rules are):
//   * code expires in 10 minutes, single-use (burned by first guest lookup)
//   * per-IP lookup rate limit + progressive lockout (brute-force killer)
//   * generic lookup errors (no oracle for "code exists but expired")
//   * host must approve on console before signaling relay starts
//   * broker never reveals the PS5's IP; tokens are random + hashed at rest
//
// One Durable Object instance ("squirtle-link-v1") serializes registration,
// lookup and rate limiting. That is plenty for personal/small scale; shard
// by code prefix if this ever needs to grow.

const CODE_TTL_MS = 10 * 60 * 1000; // 10 minutes
const MAX_SESSION_MS = 12 * 60 * 60 * 1000; // approved session hard cap
const RECONNECT_GRACE_MS = 60 * 1000;
const MAX_BODY_BYTES = 8192;
const MAX_WS_MESSAGE_BYTES = 64 * 1024;
const MAX_SIGNALS_PER_MINUTE = 300;

// Lookup brute-force limits: 5 failed lookups in 10 min -> lockout,
// doubling each repeat lockout (15m, 30m, 60m, capped 120m).
const LOOKUP_FAIL_LIMIT = 5;
const LOOKUP_FAIL_WINDOW_MS = 10 * 60 * 1000;
const LOCKOUT_BASE_MS = 15 * 60 * 1000;
const LOCKOUT_MAX_MS = 120 * 60 * 1000;
// Host registration limit per IP (code regeneration included).
const REGISTER_LIMIT_PER_HOUR = 30;

const DEFAULT_STUN_URLS = [
  "stun:stun.cloudflare.com:3478",
  "stun:stun.l.google.com:19302",
];

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname === "/" && request.method === "GET") {
      return json({ service: "squirtle-link-broker", version: 1, ok: true });
    }
    if (url.pathname === "/health" && request.method === "GET") {
      return json({ ok: true });
    }
    if (!url.pathname.startsWith("/v1/")) {
      return json({ error: "not_found" }, 404);
    }
    const id = env.BROKER.idFromName("squirtle-link-v1");
    const stub = env.BROKER.get(id);
    return stub.fetch(request);
  },
};

export class LinkBroker {
  constructor(state, env) {
    this.state = state;
    this.env = env;
  }

  async fetch(request) {
    const url = new URL(request.url);
    const ip = request.headers.get("cf-connecting-ip") || "unknown";

    if (request.method === "OPTIONS") return this.corsPreflight(request);

    if (url.pathname === "/v1/host/register" && request.method === "POST") {
      return this.withCors(request, await this.hostRegister(request, ip));
    }
    if (url.pathname === "/v1/guest/lookup" && request.method === "POST") {
      return this.withCors(request, await this.guestLookup(request, ip));
    }
    if (url.pathname === "/v1/host/connect" && request.method === "GET") {
      return this.hostConnect(request, url);
    }
    if (url.pathname === "/v1/guest/connect" && request.method === "GET") {
      return this.guestConnect(request, url);
    }
    return json({ error: "not_found" }, 404);
  }

  // ---- Host registration -------------------------------------------------

  async hostRegister(request, ip) {
    const limited = await this.bumpRegisterCount(ip);
    if (limited) {
      return json(
        { error: "rate_limited", retryAfterSeconds: limited },
        429,
        { "retry-after": String(limited) },
      );
    }
    const body = await readJsonBody(request);
    if (body === null) return json({ error: "bad_request" }, 400);

    const now = Date.now();
    let code = null;
    for (let attempt = 0; attempt < 20 && code === null; attempt++) {
      const candidate = generateCode();
      const existing = await this.state.storage.get(`room:${candidate}`);
      if (!existing || (existing.status !== "approved" && existing.expiresAt <= now)) {
        code = candidate;
      }
    }
    if (code === null) return json({ error: "try_again" }, 503);

    const hostToken = generateToken();
    const room = {
      code,
      hostTokenHash: await sha256Hex(hostToken),
      consoleName: cleanName(body.consoleName, "PS5"),
      hostName: cleanName(body.hostName, "Host"),
      status: "waiting", // waiting -> introduced -> approved | denied | ended
      mode: null, // "view" | "control" once approved
      sessionId: null,
      guest: null, // { name, device, requestedMode, tokenHash }
      createdAt: now,
      expiresAt: now + CODE_TTL_MS,
      approvedAt: null,
      guestDisconnectedAt: null,
      hostDisconnectedAt: null,
    };
    await this.state.storage.put(`room:${code}`, room);
    await this.scheduleCleanup();

    return json({
      code,
      codeFormatted: `${code.slice(0, 4)} ${code.slice(4)}`,
      hostToken,
      expiresAt: new Date(room.expiresAt).toISOString(),
      expiresInSeconds: CODE_TTL_MS / 1000,
      wsPath: `/v1/host/connect?code=${code}`,
      // Client rule: open the host WebSocket BEFORE showing the code on TV.
      // Guest lookup only succeeds while the host socket is live.
    });
  }

  // ---- Guest lookup (burns the code) --------------------------------------

  async guestLookup(request, ip) {
    const lockSeconds = await this.lookupLockRemaining(ip);
    if (lockSeconds > 0) {
      return json(
        { error: "rate_limited", retryAfterSeconds: lockSeconds },
        429,
        { "retry-after": String(lockSeconds) },
      );
    }
    const body = await readJsonBody(request);
    if (body === null) return json({ error: "bad_request" }, 400);

    const code = String(body.code || "").replace(/[\s-]/g, "");
    const now = Date.now();
    const room = /^\d{8}$/.test(code)
      ? await this.state.storage.get(`room:${code}`)
      : null;

    const usable =
      room &&
      room.status === "waiting" &&
      room.expiresAt > now &&
      this.socketsFor("host", code).length > 0;

    if (!usable) {
      // One generic error for wrong/expired/used/host-offline: no oracle.
      await this.recordLookupFailure(ip);
      return json({ error: "invalid_or_expired_code" }, 404);
    }

    await this.clearLookupFailures(ip);
    const guestToken = generateToken();
    room.status = "introduced"; // single-use: code is burned from here
    room.sessionId = generateToken().slice(0, 22);
    room.guest = {
      name: cleanName(body.displayName, "Guest"),
      device: cleanName(body.device, "Phone"),
      requestedMode: body.requestedMode === "control" ? "control" : "view",
      tokenHash: await sha256Hex(guestToken),
    };
    await this.state.storage.put(`room:${code}`, room);
    await this.scheduleCleanup();

    return json({
      sessionId: room.sessionId,
      guestToken,
      host: { consoleName: room.consoleName, hostName: room.hostName },
      wsPath: `/v1/guest/connect?sessionId=${room.sessionId}`,
      // Guest sees "waiting for host" until the TV decision arrives.
    });
  }

  // ---- WebSocket connect ---------------------------------------------------

  async hostConnect(request, url) {
    if (request.headers.get("upgrade") !== "websocket") {
      return json({ error: "websocket_required" }, 426);
    }
    const code = url.searchParams.get("code") || "";
    const token = bearerToken(request);
    const room = await this.state.storage.get(`room:${code}`);
    if (!room || !token || !(await tokenMatches(token, room.hostTokenHash))) {
      return json({ error: "unauthorized" }, 401);
    }
    if (room.status === "denied" || room.status === "ended") {
      return json({ error: "session_ended" }, 410);
    }
    if (room.status === "waiting" && room.expiresAt <= Date.now()) {
      return json({ error: "code_expired" }, 410);
    }
    room.hostDisconnectedAt = null;
    await this.state.storage.put(`room:${code}`, room);

    this.closeSockets("host", code, 4409, "replaced by newer host connection");
    const pair = new WebSocketPair();
    const [client, server] = Object.values(pair);
    this.state.acceptWebSocket(server, [`host:${code}`]);
    server.serializeAttachment({ role: "host", code, signals: [] });
    send(server, {
      type: "host-connected",
      code,
      status: room.status,
      expiresAt: new Date(room.expiresAt).toISOString(),
    });
    // Host reconnected while a guest is waiting/approved: re-notify.
    if (room.guest && (room.status === "introduced" || room.status === "approved")) {
      send(server, guestRequestMessage(room));
      this.sendTo("guest", code, { type: "host-reconnected" });
    }
    return new Response(null, { status: 101, webSocket: client });
  }

  async guestConnect(request, url) {
    if (request.headers.get("upgrade") !== "websocket") {
      return json({ error: "websocket_required" }, 426);
    }
    const sessionId = url.searchParams.get("sessionId") || "";
    const token = bearerToken(request);
    const room = await this.roomBySession(sessionId);
    if (!room || !token || !(await tokenMatches(token, room.guest.tokenHash))) {
      return json({ error: "unauthorized" }, 401);
    }
    if (room.status === "denied" || room.status === "ended") {
      return json({ error: "session_ended" }, 410);
    }
    room.guestDisconnectedAt = null;
    await this.state.storage.put(`room:${room.code}`, room);

    this.closeSockets("guest", room.code, 4409, "replaced by newer guest connection");
    const pair = new WebSocketPair();
    const [client, server] = Object.values(pair);
    this.state.acceptWebSocket(server, [`guest:${room.code}`]);
    server.serializeAttachment({ role: "guest", code: room.code, signals: [] });

    if (room.status === "approved") {
      send(server, {
        type: "approved",
        mode: room.mode,
        iceServers: this.iceServers(),
        reconnected: true,
      });
      this.sendTo("host", room.code, { type: "guest-reconnected" });
    } else {
      send(server, { type: "waiting-for-host", sessionId });
      // This is the introduction: host TV shows Allow control / view / Deny.
      this.sendTo("host", room.code, guestRequestMessage(room));
    }
    return new Response(null, { status: 101, webSocket: client });
  }

  // ---- WebSocket messages ---------------------------------------------------

  async webSocketMessage(ws, message) {
    if (typeof message !== "string" || message.length > MAX_WS_MESSAGE_BYTES) {
      send(ws, { type: "error", error: "message_too_large" });
      return;
    }
    let msg;
    try {
      msg = JSON.parse(message);
    } catch {
      send(ws, { type: "error", error: "bad_json" });
      return;
    }
    const att = ws.deserializeAttachment();
    if (!att) return;
    const room = await this.state.storage.get(`room:${att.code}`);
    if (!room) {
      send(ws, { type: "error", error: "session_gone" });
      ws.close(4404, "session gone");
      return;
    }

    if (msg.type === "ping") {
      send(ws, { type: "pong", t: msg.t ?? null });
      return;
    }

    if (att.role === "host") return this.hostMessage(ws, room, msg);
    return this.guestMessage(ws, room, msg);
  }

  async hostMessage(ws, room, msg) {
    switch (msg.type) {
      case "approve": {
        if (room.status !== "introduced") {
          return send(ws, { type: "error", error: "no_pending_guest" });
        }
        room.status = "approved";
        room.mode = msg.mode === "control" ? "control" : "view";
        room.approvedAt = Date.now();
        await this.state.storage.put(`room:${room.code}`, room);
        await this.scheduleCleanup();
        // Signaling relay opens now, and only now.
        this.sendTo("guest", room.code, {
          type: "approved",
          mode: room.mode,
          iceServers: this.iceServers(),
        });
        send(ws, { type: "approved", mode: room.mode, iceServers: this.iceServers() });
        return;
      }
      case "deny": {
        if (room.status !== "introduced") {
          return send(ws, { type: "error", error: "no_pending_guest" });
        }
        room.status = "denied";
        await this.state.storage.put(`room:${room.code}`, room);
        this.sendTo("guest", room.code, { type: "denied" });
        this.closeSockets("guest", room.code, 4403, "denied by host");
        send(ws, { type: "denied", rotateCode: true });
        return;
      }
      case "set-permission": {
        if (room.status !== "approved") {
          return send(ws, { type: "error", error: "not_approved" });
        }
        room.mode = msg.mode === "control" ? "control" : "view";
        await this.state.storage.put(`room:${room.code}`, room);
        // Broker notifies; the host payload enforces input gating locally
        // (spectator vs virtual pad) — broker is not in the media plane.
        this.sendTo("guest", room.code, {
          type: "permission-changed",
          mode: room.mode,
        });
        send(ws, { type: "permission-changed", mode: room.mode });
        return;
      }
      case "kick": {
        room.status = "ended";
        await this.state.storage.put(`room:${room.code}`, room);
        this.sendTo("guest", room.code, { type: "kicked" });
        this.closeSockets("guest", room.code, 4403, "kicked by host");
        send(ws, { type: "kicked", rotateCode: true });
        return;
      }
      case "end": {
        room.status = "ended";
        await this.state.storage.put(`room:${room.code}`, room);
        this.sendTo("guest", room.code, { type: "host-ended" });
        this.closeSockets("guest", room.code, 4400, "host ended session");
        send(ws, { type: "ended", rotateCode: true });
        return;
      }
      case "signal":
        return this.relaySignal(ws, room, "guest", msg);
      default:
        return send(ws, { type: "error", error: "unknown_type" });
    }
  }

  async guestMessage(ws, room, msg) {
    switch (msg.type) {
      case "signal":
        return this.relaySignal(ws, room, "host", msg);
      case "request-control": {
        if (room.status !== "approved") {
          return send(ws, { type: "error", error: "not_approved" });
        }
        this.sendTo("host", room.code, {
          type: "control-requested",
          guest: { name: room.guest.name, device: room.guest.device },
        });
        return;
      }
      case "leave": {
        room.status = "ended";
        await this.state.storage.put(`room:${room.code}`, room);
        this.sendTo("host", room.code, { type: "guest-left", rotateCode: true });
        ws.close(1000, "guest left");
        return;
      }
      default:
        return send(ws, { type: "error", error: "unknown_type" });
    }
  }

  relaySignal(ws, room, peerRole, msg) {
    if (room.status !== "approved") {
      // No signaling (and no IP candidates) leak before console approval.
      return send(ws, { type: "error", error: "not_approved" });
    }
    const att = ws.deserializeAttachment();
    const now = Date.now();
    att.signals = (att.signals || []).filter((t) => now - t < 60_000);
    if (att.signals.length >= MAX_SIGNALS_PER_MINUTE) {
      return send(ws, { type: "error", error: "signal_rate_limited" });
    }
    att.signals.push(now);
    ws.serializeAttachment(att);
    // Payload is opaque to the broker: ICE-lite candidates, DTLS fingerprints,
    // session params — whatever host/guest negotiate. Capped by message size.
    this.sendTo(peerRole, room.code, { type: "signal", payload: msg.payload ?? null });
  }

  async webSocketClose(ws) {
    const att = ws.deserializeAttachment();
    if (!att) return;
    // A replaced socket closing after a reconnect is not a disconnect.
    if (this.socketsFor(att.role, att.code).some((s) => s !== ws)) return;
    const room = await this.state.storage.get(`room:${att.code}`);
    if (!room || room.status === "ended" || room.status === "denied") return;
    const now = Date.now();
    if (att.role === "guest") {
      room.guestDisconnectedAt = now;
      this.sendTo("host", att.code, {
        type: "guest-disconnected",
        graceSeconds: RECONNECT_GRACE_MS / 1000,
      });
    } else {
      room.hostDisconnectedAt = now;
      this.sendTo("guest", att.code, {
        type: "host-disconnected",
        graceSeconds: RECONNECT_GRACE_MS / 1000,
      });
    }
    await this.state.storage.put(`room:${att.code}`, room);
    await this.scheduleCleanup();
  }

  async webSocketError(ws) {
    return this.webSocketClose(ws);
  }

  // ---- Cleanup alarm ---------------------------------------------------------

  async scheduleCleanup() {
    const existing = await this.state.storage.getAlarm();
    if (existing === null) {
      await this.state.storage.setAlarm(Date.now() + 60_000);
    }
  }

  async alarm() {
    const now = Date.now();
    const rooms = await this.state.storage.list({ prefix: "room:" });
    let remaining = false;
    for (const [key, room] of rooms) {
      const expiredWaiting =
        room.status === "waiting" && room.expiresAt <= now;
      const expiredIntroduction =
        room.status === "introduced" && room.expiresAt + 2 * 60_000 <= now;
      const sessionTooLong =
        room.status === "approved" &&
        room.approvedAt !== null &&
        room.approvedAt + MAX_SESSION_MS <= now;
      const guestGone =
        room.status === "approved" &&
        room.guestDisconnectedAt !== null &&
        room.guestDisconnectedAt + RECONNECT_GRACE_MS <= now &&
        this.socketsFor("guest", room.code).length === 0;
      const dead = room.status === "denied" || room.status === "ended";

      if (expiredWaiting || expiredIntroduction || sessionTooLong || guestGone || dead) {
        if (expiredIntroduction) {
          this.sendTo("guest", room.code, { type: "request-expired" });
          this.sendTo("host", room.code, { type: "request-expired", rotateCode: true });
        }
        if (sessionTooLong || guestGone) {
          this.sendTo("host", room.code, { type: "session-ended", rotateCode: true });
          this.sendTo("guest", room.code, { type: "session-ended" });
        }
        this.closeSockets("guest", room.code, 4400, "session over");
        await this.state.storage.delete(key);
      } else {
        remaining = true;
      }
    }
    // Prune stale rate-limit records.
    for (const prefix of ["attempt:", "register:"]) {
      const records = await this.state.storage.list({ prefix });
      for (const [key, rec] of records) {
        if (rec && rec.pruneAt && rec.pruneAt <= now) {
          await this.state.storage.delete(key);
        } else {
          remaining = true;
        }
      }
    }
    if (remaining) await this.state.storage.setAlarm(now + 60_000);
  }

  // ---- Rate limiting -----------------------------------------------------------

  async ipKey(ip) {
    const salt = this.env.IP_HASH_SALT || "squirtle-link";
    return (await sha256Hex(`${salt}:${ip}`)).slice(0, 32);
  }

  async lookupLockRemaining(ip) {
    const rec = await this.state.storage.get(`attempt:${await this.ipKey(ip)}`);
    if (!rec || !rec.lockedUntil) return 0;
    const remaining = Math.ceil((rec.lockedUntil - Date.now()) / 1000);
    return remaining > 0 ? remaining : 0;
  }

  async recordLookupFailure(ip) {
    const key = `attempt:${await this.ipKey(ip)}`;
    const now = Date.now();
    let rec = (await this.state.storage.get(key)) || {
      fails: [],
      lockCount: 0,
      lockedUntil: 0,
    };
    rec.fails = rec.fails.filter((t) => now - t < LOOKUP_FAIL_WINDOW_MS);
    rec.fails.push(now);
    if (rec.fails.length >= LOOKUP_FAIL_LIMIT) {
      rec.lockCount += 1;
      const lockMs = Math.min(
        LOCKOUT_BASE_MS * 2 ** (rec.lockCount - 1),
        LOCKOUT_MAX_MS,
      );
      rec.lockedUntil = now + lockMs;
      rec.fails = [];
    }
    rec.pruneAt = Math.max(rec.lockedUntil, now + LOOKUP_FAIL_WINDOW_MS) + LOCKOUT_MAX_MS;
    await this.state.storage.put(key, rec);
    await this.scheduleCleanup();
  }

  async clearLookupFailures(ip) {
    const key = `attempt:${await this.ipKey(ip)}`;
    const rec = await this.state.storage.get(key);
    if (rec) {
      rec.fails = [];
      await this.state.storage.put(key, rec);
    }
  }

  // Returns retry-after seconds if limited, else 0.
  async bumpRegisterCount(ip) {
    const key = `register:${await this.ipKey(ip)}`;
    const now = Date.now();
    let rec = (await this.state.storage.get(key)) || { hits: [] };
    rec.hits = rec.hits.filter((t) => now - t < 60 * 60 * 1000);
    if (rec.hits.length >= REGISTER_LIMIT_PER_HOUR) {
      return Math.max(1, Math.ceil((rec.hits[0] + 60 * 60 * 1000 - now) / 1000));
    }
    rec.hits.push(now);
    rec.pruneAt = now + 60 * 60 * 1000;
    await this.state.storage.put(key, rec);
    await this.scheduleCleanup();
    return 0;
  }

  // ---- Helpers -------------------------------------------------------------------

  socketsFor(role, code) {
    return this.state.getWebSockets(`${role}:${code}`);
  }

  sendTo(role, code, message) {
    for (const ws of this.socketsFor(role, code)) send(ws, message);
  }

  closeSockets(role, code, closeCode, reason) {
    for (const ws of this.socketsFor(role, code)) {
      try {
        ws.close(closeCode, reason);
      } catch {
        /* already closed */
      }
    }
  }

  async roomBySession(sessionId) {
    if (!sessionId) return null;
    const rooms = await this.state.storage.list({ prefix: "room:" });
    for (const room of rooms.values()) {
      if (room.sessionId === sessionId) return room;
    }
    return null;
  }

  iceServers() {
    const stun = (this.env.STUN_URLS || "")
      .split(",")
      .map((s) => s.trim())
      .filter(Boolean);
    const servers = [{ urls: stun.length ? stun : DEFAULT_STUN_URLS }];
    // TURN: short-lived credentials minted server-side are the production
    // path (see broker README — Cloudflare Realtime TURN). Static env
    // credentials are accepted ONLY as a testing stopgap; a leaked static
    // credential is an open relay on your bill.
    if (this.env.TURN_URLS && this.env.TURN_USERNAME && this.env.TURN_CREDENTIAL) {
      servers.push({
        urls: this.env.TURN_URLS.split(",").map((s) => s.trim()).filter(Boolean),
        username: this.env.TURN_USERNAME,
        credential: this.env.TURN_CREDENTIAL,
      });
    }
    return servers;
  }

  corsPreflight(request) {
    const origin = this.allowedOrigin(request);
    if (!origin) return json({ error: "not_found" }, 404);
    return new Response(null, {
      status: 204,
      headers: {
        "access-control-allow-origin": origin,
        "access-control-allow-methods": "POST, GET, OPTIONS",
        "access-control-allow-headers": "content-type, authorization",
        "access-control-max-age": "86400",
      },
    });
  }

  withCors(request, response) {
    const origin = this.allowedOrigin(request);
    if (!origin) return response;
    const headers = new Headers(response.headers);
    headers.set("access-control-allow-origin", origin);
    return new Response(response.body, { status: response.status, headers });
  }

  // Native apps don't need CORS. Set ALLOWED_ORIGIN only when the browser
  // guest ships, to that exact origin — never "*".
  allowedOrigin(request) {
    const allowed = this.env.ALLOWED_ORIGIN;
    if (!allowed) return null;
    return request.headers.get("origin") === allowed ? allowed : null;
  }
}

// ---- Module helpers -----------------------------------------------------------

function guestRequestMessage(room) {
  return {
    type: "guest-request",
    sessionId: room.sessionId,
    guest: {
      name: room.guest.name,
      device: room.guest.device,
      requestedMode: room.guest.requestedMode,
    },
    status: room.status,
    mode: room.mode,
  };
}

function send(ws, message) {
  try {
    ws.send(JSON.stringify(message));
  } catch {
    /* socket already gone; close handler cleans up */
  }
}

function json(body, status = 200, extraHeaders = {}) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json", ...extraHeaders },
  });
}

async function readJsonBody(request) {
  const length = Number(request.headers.get("content-length") || 0);
  if (length > MAX_BODY_BYTES) return null;
  try {
    const text = await request.text();
    if (text.length > MAX_BODY_BYTES) return null;
    if (!text) return {};
    const parsed = JSON.parse(text);
    return parsed && typeof parsed === "object" ? parsed : null;
  } catch {
    return null;
  }
}

function bearerToken(request) {
  const auth = request.headers.get("authorization") || "";
  if (auth.startsWith("Bearer ")) return auth.slice(7).trim();
  // Browser WebSocket fallback: Sec-WebSocket-Protocol: squirtle-link, <token>
  const protocols = (request.headers.get("sec-websocket-protocol") || "")
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean);
  if (protocols.length >= 2 && protocols[0] === "squirtle-link") {
    return protocols[1];
  }
  return null;
}

function generateCode() {
  const buf = new Uint32Array(1);
  // Rejection-sample to avoid modulo bias over 0..99,999,999.
  const limit = Math.floor(0x100000000 / 100_000_000) * 100_000_000;
  do {
    crypto.getRandomValues(buf);
  } while (buf[0] >= limit);
  return String(buf[0] % 100_000_000).padStart(8, "0");
}

function generateToken() {
  const bytes = new Uint8Array(32);
  crypto.getRandomValues(bytes);
  let binary = "";
  for (const b of bytes) binary += String.fromCharCode(b);
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

async function sha256Hex(text) {
  const digest = await crypto.subtle.digest(
    "SHA-256",
    new TextEncoder().encode(text),
  );
  return [...new Uint8Array(digest)]
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

async function tokenMatches(token, expectedHash) {
  if (!expectedHash) return false;
  const actual = await sha256Hex(token);
  if (actual.length !== expectedHash.length) return false;
  let diff = 0;
  for (let i = 0; i < actual.length; i++) {
    diff |= actual.charCodeAt(i) ^ expectedHash.charCodeAt(i);
  }
  return diff === 0;
}

function cleanName(value, fallback) {
  if (typeof value !== "string") return fallback;
  // Strip control chars; names are display-only, never identifiers.
  const cleaned = value.replace(/[\u0000-\u001f\u007f]/g, "").trim().slice(0, 32);
  return cleaned || fallback;
}
