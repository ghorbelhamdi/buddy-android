// Runs worker.js on this machine, over plain HTTP on 127.0.0.1, with a store in memory: for the tests.
//   node local.mjs          prints its address; GET /stored shows what it keeps (only here: the real one never does)
import http from 'node:http';
import {Readable} from 'node:stream';
import worker from './worker.js';

/** A stand-in for the host's key-value store. */
export class Memory {
  constructor() { this.all = new Map(); }
  async get(k) { return this.all.has(k) ? this.all.get(k).value : null; }
  async put(k, value, options) { this.all.set(k, {value, ttl: options && options.expirationTtl}); }
  reports() { return [...this.all].filter(([k]) => k.startsWith('report:')).map(([key, v]) => ({key, ttl: v.ttl, ...JSON.parse(v.value)})); }
}

export function serve(env) {
  const server = http.createServer(async (q, r) => {
    if (q.method === 'GET' && q.url === '/stored') {
      r.end(JSON.stringify(env.REPORTS.reports()));
      return;
    }
    const request = new Request('http://' + q.headers.host + q.url, {method: q.method, headers: q.headers,
      ...(q.method === 'POST' ? {body: Readable.toWeb(q), duplex: 'half'} : {})});
    const a = await worker.fetch(request, env, {});
    r.writeHead(a.status, Object.fromEntries(a.headers));
    r.end(await a.text());
  });
  return new Promise(done => server.listen(0, '127.0.0.1', () => done({server, url: 'http://127.0.0.1:' + server.address().port + '/'})));
}

if (process.argv[1] && import.meta.url === new URL('file://' + process.argv[1]).href) {
  const {url} = await serve({REPORTS: new Memory()});
  console.log(url);
}
