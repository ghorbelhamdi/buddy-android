// Takes the reports Buddy Code sends when somebody uses Report under a reply (ReportSheet.java), and keeps each for
// KEEP_DAYS. One small function for a serverless host, with a key-value store that forgets entries by itself; README.md
// says how to set it up. Nothing here answers with what is stored: the developer reads it in the host's own console.
//
// What it uses, given by the host (wrangler.toml):
//   REPORTS     the key-value store, private to the developer's account
//   LIMIT       optional: at most so many requests a minute from one address
//   NOTIFY_URL  optional, a secret: gets a line without any content when a report arrives

/** docs/PRIVACY-CODE.md and docs/play-declarations.md say the same number (test.mjs checks). */
export const KEEP_DAYS = 90;
export const MAX_BYTES = 32 * 1024;
/** All reports of one day together: a flood can't fill the store. */
export const PER_DAY = 500;

const APP = 'app.buddy.code';
const REASONS = ['offensive', 'harmful', 'wrong', 'other'];
/** The fields that are kept, and how long each may be. Anything else in the request is dropped. */
const TEXTS = {version: 40, agent: 100, model: 200, note: 4096, reply: 4096, message: 4096};

const answer = (status, text) => new Response(text + '\n', {status, headers: {'content-type': 'text/plain; charset=utf-8', 'cache-control': 'no-store'}});

/** The request's body as text, or null once it is over the limit (its length may be missing, or not true). */
async function body(request) {
  if (Number(request.headers.get('content-length')) > MAX_BYTES) return null;
  if (!request.body) return '';
  const reader = request.body.getReader(), parts = [];
  let size = 0;
  for (;;) {
    const {done, value} = await reader.read();
    if (done) break;
    size += value.length;
    if (size > MAX_BYTES) {
      await reader.cancel();
      return null;
    }
    parts.push(value);
  }
  const all = new Uint8Array(size);
  let at = 0;
  for (const p of parts) { all.set(p, at); at += p.length; }
  return new TextDecoder().decode(all);
}

/** The report as it is stored, or null when it isn't one of Buddy Code's. */
export function report(text) {
  let o;
  try { o = JSON.parse(text); } catch (e) { return null; }
  if (!o || typeof o !== 'object' || o.app !== APP || !REASONS.includes(o.reason)) return null;
  if (typeof o.reply !== 'string' || !o.reply.trim()) return null;
  const kept = {app: APP, reason: o.reason};
  for (const [k, max] of Object.entries(TEXTS)) {
    if (o[k] === undefined) continue;
    if (typeof o[k] !== 'string') return null;
    kept[k] = o[k].slice(0, max);
  }
  return kept;
}

export default {
  async fetch(request, env, ctx) {
    if (request.method !== 'POST') return answer(405, 'POST a report');
    // (the address is only counted, for a minute, and never stored with a report)
    if (env.LIMIT) {
      const {success} = await env.LIMIT.limit({key: request.headers.get('cf-connecting-ip') || 'unknown'});
      if (!success) return answer(429, 'Too many reports, try again later');
    }
    const text = await body(request);
    if (text === null) return answer(413, 'Too large');
    const kept = report(text);
    if (!kept) return answer(400, 'Not a report');

    const now = new Date(), day = 'count:' + now.toISOString().slice(0, 10);
    try {
      // (two reports at the same moment may count as one: it is a rough limit)
      const count = Number(await env.REPORTS.get(day)) || 0;
      if (count >= PER_DAY) return answer(429, 'Too many reports today, try again tomorrow');
      await env.REPORTS.put(day, String(count + 1), {expirationTtl: 2 * 86400});
      await env.REPORTS.put('report:' + now.toISOString() + ':' + crypto.randomUUID().slice(0, 8),
        JSON.stringify({received: now.toISOString(), ...kept}, null, 1), {expirationTtl: KEEP_DAYS * 86400});
    } catch (e) {
      return answer(503, 'Not stored, try again later'); // (the app keeps the report and tries again)
    }
    if (env.NOTIFY_URL) {
      const told = fetch(env.NOTIFY_URL, {method: 'POST', body: 'Somebody reported a reply in Buddy Code.'}).catch(() => {});
      if (ctx && ctx.waitUntil) ctx.waitUntil(told); else await told;
    }
    return answer(201, 'Thank you');
  }
};
