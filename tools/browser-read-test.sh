#!/usr/bin/env bash
# What an agent reads of a page in the background browser when its buttons are switched off, and when Cloudflare's check
# of the browser is named (app/src/main/assets/browser.js), on a computer with a stand-in page.
#   tools/browser-read-test.sh     needs Node
set -eu
cd "$(dirname "$0")/.."
node tools/browser-read-test.js
