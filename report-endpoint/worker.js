// Takes the reports Buddy Code sends when somebody uses Report under a reply (ReportSheet.java), and keeps each for
// KEEP_DAYS. One small function for a serverless host, with a key-value store that forgets entries by itself; README.md
// says how to set it up. Nothing here answers with what is stored: the developer reads it in the host's own console.
//
// What it uses, given by the host (wrangler.toml):
//   REPORTS     the key-value store, private to the developer's account
//   LIMIT       optional: at most so many requests a minute from one address
//   NOTIFY_URL  optional, a secret: gets a line without any content when a report arrives (at most NOTICES an hour)

/** docs/PRIVACY-CODE.md and docs/play-declarations.md say the same number (test.mjs checks). */
export const KEEP_DAYS = 90;
export const MAX_BYTES = 32 * 1024;
/** All reports of one day together: a flood can't fill the store. */
export const PER_DAY = 500;
/** Those from one place (see place): several people can share an address, and all together they can't take the day. */
export const PER_PLACE = 20;
/** How many times an hour the developer is told of a report at most. */
export const NOTICES = 4;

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

/** Where a request comes from, for counting: the address, or an IPv6 one's network (/64), which one device has whole. */
export function place(ip) {
  if (!ip) return 'unknown';
  if (!ip.includes(':')) return ip;
  const v4 = /^::ffff:(\d+\.\d+\.\d+\.\d+)$/i.exec(ip);
  if (v4) return v4[1];
  const [head, tail] = ip.toLowerCase().split('::');
  const a = head ? head.split(':') : [], b = tail ? tail.split(':') : [];
  const all = tail === undefined ? a : [...a, ...Array(Math.max(0, 8 - a.length - b.length)).fill('0'), ...b];
  return all.slice(0, 4).map(g => g.replace(/^0+(?=.)/, '')).join(':');
}

/** A place's name in the day's counts: a hash with that day's own random salt, so it says nothing once the day is over. */
async function hashed(salt, from) {
  const d = new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(salt + ' ' + from)));
  return [...d.slice(0, 8)].map(x => x.toString(16).padStart(2, '0')).join('');
}

/** What is counted for a day: all reports, those from each place, and the hour's notices. */
function counts(text) {
  let o = null;
  try { o = JSON.parse(text); } catch (e) { /* (none yet) */ }
  if (typeof o === 'number') o = {all: o}; // (as it was before places were counted)
  return {all: 0, salt: crypto.randomUUID(), from: {}, hour: -1, told: 0, ...o};
}

export default {
  async fetch(request, env, ctx) {
    if (request.method !== 'POST') return answer(405, 'POST a report');
    // (the address is only counted, and never stored: see hashed for the day's count)
    const from = place(request.headers.get('cf-connecting-ip'));
    if (env.LIMIT) {
      const {success} = await env.LIMIT.limit({key: from});
      if (!success) return answer(429, 'Too many reports, try again later');
    }
    const text = await body(request);
    if (text === null) return answer(413, 'Too large');
    const kept = report(text);
    if (!kept) return answer(400, 'Not a report');

    const now = new Date(), day = 'count:' + now.toISOString().slice(0, 10), hour = now.getUTCHours();
    let tell = null;
    try {
      // (two reports at the same moment may count as one: it is a rough limit)
      const n = counts(await env.REPORTS.get(day)), who = await hashed(n.salt, from);
      if (n.all >= PER_DAY || (n.from[who] || 0) >= PER_PLACE) return answer(429, 'Too many reports today, try again tomorrow');
      n.all++;
      n.from[who] = (n.from[who] || 0) + 1;
      if (n.hour !== hour) { n.hour = hour; n.told = 0; }
      if (n.told < NOTICES) { n.told++; tell = 'Somebody reported a reply in Buddy Code.'; }
      if (n.all === PER_DAY) tell = 'Buddy Code has today\'s ' + PER_DAY + ' reports: no more are taken until tomorrow.';
      // (gone with the day; a minute is the least the store takes)
      const left = 86400 - Math.floor(now.getTime() / 1000) % 86400;
      await env.REPORTS.put(day, JSON.stringify(n), {expirationTtl: Math.max(60, left)});
      await env.REPORTS.put('report:' + now.toISOString() + ':' + crypto.randomUUID().slice(0, 8),
        JSON.stringify({received: now.toISOString(), ...kept}, null, 1), {expirationTtl: KEEP_DAYS * 86400});
    } catch (e) {
      return answer(503, 'Not stored, try again later'); // (the app keeps the report and tries again)
    }
    if (env.NOTIFY_URL && tell) {
      const told = fetch(env.NOTIFY_URL, {method: 'POST', body: tell}).catch(() => {});
      if (ctx && ctx.waitUntil) ctx.waitUntil(told); else await told;
    }
    return answer(201, 'Thank you');
  }
};
