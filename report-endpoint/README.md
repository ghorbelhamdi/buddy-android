# Report endpoint

Buddy Code, the Google Play app, has a **Report** button under each reply. Google Play asks for one in apps with AI chats. This small function receives those reports. It runs on Cloudflare Workers; `Edition.REPORT_URL` in `app/src/play` holds its address. The build doesn't deploy it: after a change here, run `npx wrangler deploy`.

It takes a JSON report of at most 32 KB over HTTPS, stores it privately for 90 days, and sends the developer a line that a report came in, without its content. It never answers with stored reports, and it stores no address of the sender. One address (an IPv6 network) can send 20 reports a day, all together 500: for that count a hash of the address with a random salt is kept until the day ends (UTC). At most 4 lines an hour are sent, and one when the day's 500 are reached.

| Field | |
|---|---|
| `app`, `version` | `app.buddy.code` and the app's version |
| `agent`, `model` | what wrote the reply |
| `reason` | `offensive`, `harmful`, `wrong` or `other` |
| `note` | what the user added, may be empty |
| `reply` | the first 4 KB of the reply |
| `message` | the first 4 KB of the user's message, only if they switched that on |

## Test it here

    node report-endpoint/test.mjs
    tools/report-test.sh

The first tests the function, the second the app's side of it against the function (both on this machine only).

## Set it up

`wrangler.toml` is for Cloudflare Workers. For another host, only that file and the store (`env.REPORTS`: `get`, and `put` with a time to live) change.

1. Open an account, then in this folder: `npx wrangler login`.
2. `npx wrangler kv namespace create REPORTS`, and put the id it prints into `wrangler.toml`.
3. To be told of a report: `npx wrangler secret put NOTIFY_URL`, with an address that takes a plain POST and sends you a notification.
4. `npx wrangler deploy`. It prints the address.
5. Send a test: `curl -i -H 'Content-Type: application/json' -d '{"app":"app.buddy.code","reason":"other","reply":"test"}' <address>` answers 201.
6. Put the address (it starts with `https://`) into `REPORT_URL` in `app/src/play/java/app/buddy/assistant/Edition.java`, fill in what is marked TO FILL IN in `docs/PRIVACY-CODE.md`.

## Read and delete reports

    npx wrangler kv key list --binding REPORTS --remote --prefix report:
    npx wrangler kv key get --binding REPORTS --remote "<key>"
    npx wrangler kv key delete --binding REPORTS --remote "<key>"

The key holds the time the report came in. Somebody who asks for theirs to be deleted has no name in it: ask when they sent it and for a few words of the reply. Everything goes by itself after 90 days; `KEEP_DAYS` in `worker.js`, the privacy policy and the Data safety form must say the same.
