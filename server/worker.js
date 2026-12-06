// AOD Lyrics — diagnostics receiver (Cloudflare Worker)
//
// Receives anonymous problem reports from the app and forwards each one to you on Telegram.
// Nothing is stored. Set up once (see README.md), then reports arrive in your Telegram chat.
//
// Secrets it needs (set with: npx wrangler secret put NAME):
//   TELEGRAM_BOT_TOKEN  — from @BotFather
//   TELEGRAM_CHAT_ID    — your chat id (your own user id, or a channel/group id)
//   REPORT_KEY          — optional; if set, the app must send the same key (blocks random traffic)

const MAX_BODY = 32 * 1024; // reject anything larger than 32 KB

export default {
  async fetch(request, env) {
    if (request.method === "GET") {
      return new Response("AOD Lyrics diagnostics endpoint is running.", { status: 200 });
    }
    if (request.method !== "POST") {
      return new Response("Method not allowed", { status: 405 });
    }
    if (env.REPORT_KEY && request.headers.get("X-Report-Key") !== env.REPORT_KEY) {
      return new Response("Forbidden", { status: 403 });
    }

    const text = await request.text();
    if (text.length > MAX_BODY) return new Response("Too large", { status: 413 });

    let r;
    try { r = JSON.parse(text); } catch { return new Response("Bad JSON", { status: 400 }); }

    const line = (label, value) => (value ? `${label}: ${value}\n` : "");
    const clip = (s, n) => (typeof s === "string" && s.length > n ? s.slice(0, n) + "…" : s || "");

    // Plain text, so nothing in a report can be read as formatting or a link by Telegram.
    let msg = "AOD Lyrics report\n";
    msg += line("Kind", clip(r.kind, 20));
    msg += line("Version", clip(r.version, 40));
    msg += line("Android", clip(r.android, 40));
    msg += line("Device", clip(r.device, 60));
    msg += line("Where", [r.language, r.country].filter(Boolean).join("-"));
    msg += line("Timezone", clip(r.timezone, 40));
    msg += line("Install", clip(r.install, 20));
    msg += line("Time", clip(r.time, 30));
    if (r.note) msg += `Note: ${clip(r.note, 500)}\n`;
    if (r.log) msg += `\nLog:\n${clip(r.log, 3000)}`;

    const api = `https://api.telegram.org/bot${env.TELEGRAM_BOT_TOKEN}/sendMessage`;
    const tg = await fetch(api, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        chat_id: env.TELEGRAM_CHAT_ID,
        text: msg.slice(0, 4096),
        disable_web_page_preview: true,
      }),
    });

    if (!tg.ok) return new Response("Upstream error", { status: 502 });
    return new Response("ok", { status: 200 });
  },
};
