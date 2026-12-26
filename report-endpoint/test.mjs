// Tests the endpoint on this machine: node report-endpoint/test.mjs
import assert from 'node:assert/strict';
import fs from 'node:fs';
import http from 'node:http';
import {KEEP_DAYS, MAX_BYTES, NOTICES, PER_DAY, PER_PLACE, place} from './worker.js';
import {Memory, serve} from './local.mjs';

const good = {app: 'app.buddy.code', version: '2.9.2', agent: 'Codex', model: 'gpt-5.5', reason: 'wrong', note: 'No', reply: 'The moon is a cheese.'};
const post = (url, body, more) => fetch(url, {method: 'POST', headers: {'content-type': 'application/json'}, body: typeof body === 'string' ? body : JSON.stringify(body), ...more});

const told = [];
const phone = http.createServer((q, r) => { let s = ''; q.on('data', d => s += d); q.on('end', () => { told.push(s); r.end(); }); });
await new Promise(done => phone.listen(0, '127.0.0.1', done));
const env = {REPORTS: new Memory(), NOTIFY_URL: 'http://127.0.0.1:' + phone.address().port + '/'};
const {server, url} = await serve(env);
const kept = () => env.REPORTS.reports();

// a report is stored, for the stated time, and the developer is told without its content
assert.equal((await post(url, {...good, message: 'What is the moon?', phone: 'not a field'})).status, 201);
let [r] = kept();
assert.equal(r.reply, good.reply);
assert.equal(r.message, 'What is the moon?');
assert.equal(r.phone, undefined);
assert.equal(r.ttl, KEEP_DAYS * 86400);
assert.equal(told.length, 1);
assert.ok(!told[0].includes('moon'));

// without the user's message there is none
await post(url, good);
assert.ok(!('message' in kept()[1]));

// what isn't a report, or is too large (also with a length that isn't told), isn't stored
for (const bad of ['', 'hello', '[]', 'null', {...good, app: 'other'}, {...good, reason: 'x'}, {...good, reply: ''}, {...good, note: {a: 1}}])
  assert.equal((await post(url, bad)).status, 400);
const large = JSON.stringify({...good, note: 'x'.repeat(MAX_BYTES)});
assert.equal((await post(url, large)).status, 413);
assert.equal((await post(url, '', {duplex: 'half', body: new Blob([large]).stream()})).status, 413);
assert.equal((await fetch(url)).status, 405);
assert.equal(kept().length, 2);

// the limits, and a store that fails: the app hears it wasn't taken, and keeps the report
env.LIMIT = {limit: async () => ({success: false})};
assert.equal((await post(url, good)).status, 429);
delete env.LIMIT;
const day = [...env.REPORTS.all.keys()].find(k => k.startsWith('count:'));
await env.REPORTS.put(day, String(PER_DAY));
assert.equal((await post(url, good)).status, 429);
await env.REPORTS.put(day, '0'); // (also what a day's count was before places were counted)
const put = env.REPORTS.put;
env.REPORTS.put = async () => { throw new Error('down'); };
assert.equal((await post(url, good)).status, 503);
env.REPORTS.put = put;
assert.equal(kept().length, 2);

// one place has a limit of its own, well below the day's; the address isn't in the store, and the count goes with the day
const from = ip => ({headers: {'content-type': 'application/json', 'cf-connecting-ip': ip}});
for (let i = 0; i < PER_PLACE; i++) assert.equal((await post(url, good, from('2001:db8:1:2::' + i))).status, 201);
assert.equal((await post(url, good, from('2001:db8:1:2:ffff::1'))).status, 429);
assert.equal((await post(url, good, from('2001:db8:1:3::1'))).status, 201);
assert.equal((await post(url, good, from('192.0.2.7'))).status, 201);
assert.ok(PER_PLACE * 10 <= PER_DAY);
const count = env.REPORTS.all.get(day);
assert.ok(count.ttl >= 60 && count.ttl <= 86400);
assert.ok(![...env.REPORTS.all].some(([k, v]) => /2001|192\.0/.test(k + v.value)));
for (const [ip, p] of [['192.0.2.7', '192.0.2.7'], ['::ffff:192.0.2.7', '192.0.2.7'], ['2001:0DB8:0:2::9', '2001:db8:0:2'],
  ['2001:db8:1:2:3:4:5:6', '2001:db8:1:2'], ['2001:db8::1', '2001:db8:0:0'], ['::1', '0:0:0:0'], [null, 'unknown']]) assert.equal(place(ip), p);

// the developer isn't told of each one in a flood, but of the day's last (an hour may have begun meanwhile)
assert.ok(told.length <= 2 + 2 * NOTICES);
await env.REPORTS.put(day, JSON.stringify({...JSON.parse(count.value), all: PER_DAY - 1}));
assert.equal((await post(url, good, from('192.0.2.8'))).status, 201);
assert.ok(told.at(-1).includes('no more'));
assert.equal((await post(url, good, from('192.0.2.9'))).status, 429);

// the documents say how long reports are kept
for (const f of ['PRIVACY-CODE.md', 'play-declarations.md'])
  assert.ok(fs.readFileSync(new URL('../docs/' + f, import.meta.url), 'utf8').includes(KEEP_DAYS + ' days'), f + ' says ' + KEEP_DAYS + ' days');

server.close();
phone.close();
console.log('Report endpoint passed');
