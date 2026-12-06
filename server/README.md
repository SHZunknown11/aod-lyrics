# Diagnostics endpoint (Cloudflare Worker → Telegram)

This tiny server receives anonymous problem reports from the app and forwards each one to you on
Telegram. It stores nothing, and the free Cloudflare plan is plenty for personal use.

You only set this up once. Until you do, the app still works — "Report a problem" just lets the
person send the report by email/share instead.

## 1. Make a Telegram bot

1. In Telegram, open **@BotFather**, send `/newbot`, follow the prompts.
2. It gives you a **bot token** like `123456:ABC-DEF...`. Keep it.
3. Send your new bot any message (say "hi"), so it's allowed to message you.
4. Get your **chat id**: open `https://api.telegram.org/bot<YOUR_TOKEN>/getUpdates` in a browser
   and look for `"chat":{"id":...}`. That number is your chat id.

## 2. Deploy the Worker

With [Node.js](https://nodejs.org) installed, in this `server` folder run:

```
npx wrangler login
npx wrangler secret put TELEGRAM_BOT_TOKEN      # paste the bot token
npx wrangler secret put TELEGRAM_CHAT_ID        # paste the chat id
npx wrangler secret put REPORT_KEY              # optional: any random word
npx wrangler deploy
```

`wrangler deploy` prints a URL like `https://aodlyrics-reports.<you>.workers.dev`.

## 3. Point the app at it

Edit **`config.json`** in the top of this repository and set:

```json
"diagnostics_url": "https://aodlyrics-reports.<you>.workers.dev"
```

Commit and push. Every phone picks it up within a day, and reports start arriving in your Telegram.
(If you set a `REPORT_KEY`, tell me and I'll add the matching key to the app.)

## What a report contains

App version, phone model, Android version, language and country (from the phone's settings), the
timezone, a random per-install id, and the app's own recent error log. **No GPS location, no
contacts, no accounts, no name** — nothing that identifies the person. Sending is the person's
choice, asked once when they first open the app.
