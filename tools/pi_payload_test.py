"""Run real Pi against loopback MCP and check automatic overflow recovery (#134)."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

ROOT = Path(__file__).resolve().parents[1]
tools = json.loads((ROOT / 'mcp-bridge/tools.json').read_text())
requests = []
MESSAGE = 'Messages, tools and response format exceed the 100,000 character limit.'
ERROR = json.dumps({'message': MESSAGE, 'type': 'invalid_request_error', 'param': 'messages',
                    'code': 'invalid_request_error'}, separators=(',', ':'))


def compile_relay(tmp):
    # Exercise the actual Java error path without Android. ANDROID_JSON_JAR is
    # com.vaadin.external.google:android-json:0.0.20131108.vaadin1.
    source = (ROOT / 'app/src/main/java/app/buddy/assistant/Relay.java').read_text()
    methods = source[source.index('    static String hideKey'):source.index('    private static String read(')]
    expression = source.split('byte[] said = ', 1)[1].split(';', 1)[0].replace('read(in)', 'body')
    harness = tmp / 'Probe.java'
    harness.write_text('import java.nio.charset.StandardCharsets; class Probe {\n' + methods + """
    public static void main(String[] args) throws Exception {
        int code = Integer.parseInt(args[0]);
        String body = new String(System.in.readAllBytes(), StandardCharsets.UTF_8), key = "redact-test";
        System.out.write(""" + expression + "); }}")
    jar = os.environ['ANDROID_JSON_JAR']
    subprocess.run(['javac', '-cp', jar, '-d', str(tmp), str(harness)], check=True)

    def relay(code, body):
        return subprocess.run(['java', '-cp', os.pathsep.join([str(tmp), jar]), 'Probe', str(code)],
                              input=body, text=True, capture_output=True, check=True).stdout
    return relay


class Capture(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_POST(self):
        raw = self.rfile.read(int(self.headers['Content-Length'])).decode()
        req = json.loads(raw)
        if self.path.startswith('/mcp?'):
            if 'id' not in req:
                self.send_response(202)
                self.end_headers()
                return
            result = {'initialize': {'protocolVersion': req.get('params', {}).get('protocolVersion'),
                                     'capabilities': {'tools': {}}, 'serverInfo': {'name': 'phone', 'version': '1'}},
                      'tools/list': {'tools': tools}}[req['method']]
            data = json.dumps({'jsonrpc': '2.0', 'id': req['id'], 'result': result}).encode()
            self.send_response(200)
        else:
            assert self.path == '/llm/test/o/chat/completions'
            names = {t['function']['name'] for t in req.get('tools', [])}
            if names:
                assert all(any(name.endswith(t['name']) for name in names) for t in tools)
            rejected = len(raw) > 100000
            requests.append((len(raw), len(names), rejected, 'continue-please' in raw))
            print('request:', requests[-1], flush=True)
            if rejected:
                data = relay(400, ERROR).encode()
                self.send_response(400)
            else:
                reply = 'summary-marker' if not names else 'continued' if 'continue-please' in raw else 'ok'
                def chunk(delta, finish):
                    return 'data: ' + json.dumps({'id': 'probe', 'object': 'chat.completion.chunk',
                        'model': 'probe', 'created': 1, 'choices': [{'index': 0, 'delta': delta,
                        'finish_reason': finish}]}) + '\n\n'
                data = (chunk({'role': 'assistant', 'content': reply}, None) + chunk({}, 'stop')
                        + 'data: [DONE]\n\n').encode()
                self.send_response(200)
        content = 'text/event-stream' if data.startswith(b'data:') else 'application/json'
        self.send_header('Content-Type', content)
        self.send_header('Content-Length', str(len(data)))
        self.end_headers()
        self.wfile.write(data)


def capture(home, url, text):
    buddy = home / '.buddy'
    (buddy / 'providers').mkdir(parents=True, exist_ok=True)
    (buddy / 'browser-on').touch()
    for name in ('system-prompt.md', 'browser-prompt.md'):
        (buddy / name).write_bytes((ROOT / 'linux' / name).read_bytes())
    (buddy / 'providers/test.json').write_text(json.dumps({
        'openai': 'chat', 'models': {'probe': {'window': 128000}}}))
    # Run Buddy's launcher and installed Pi in an empty home. Only the loopback port changes.
    launcher = (ROOT / 'linux/buddy-run').read_text()
    assert 'URL=http://127.0.0.1:8765' in launcher
    script = home / 'buddy-run'
    script.write_text(launcher.replace('URL=http://127.0.0.1:8765', 'URL=' + url))
    (home / 'events').write_text('')
    run = subprocess.run(['bash', str(script), 'test', 'ask', 'probe', 'pi', '1', text, '@test/probe'],
                         env={'HOME': str(home), 'PATH': os.environ['PATH'], 'BUDDY_TEST_EVENTS': str(home / 'events'),
                              'PI_SKIP_VERSION_CHECK': '1', 'TMPDIR': str(home)}, cwd=home,
                         capture_output=True, timeout=60)
    events = [json.loads(line) for line in (home / 'events').read_text().splitlines() if line.strip()]
    answers = [e['message']['content'][0]['text'] for e in events if e['type'] == 'assistant']
    assert answers, (run.stderr[-200:], str(events[-3:])[:500])
    return answers[-1]


if __name__ == '__main__':
    with ThreadingHTTPServer(('127.0.0.1', 0), Capture) as server, tempfile.TemporaryDirectory() as tmp:
        home = Path(tmp)
        relay = compile_relay(home)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        url = 'http://127.0.0.1:%s' % server.server_port
        for i in range(4):
            assert capture(home, url, str(i) + ' abcd' * 1800) == 'ok'
        requests.clear()
        assert capture(home, url, 'continue-please' + ' abcd' * 1800) == 'continued'
        assert requests[0][2] and requests[0][1] >= len(tools)
        assert any(not r[1] for r in requests[1:-1]), 'no summary request'
        assert not any(r[2] for r in requests[1:])
        assert requests[-1][1] == requests[0][1] and requests[-1][3]
        assert capture(home, url, 'continue-please again') == 'continued'
        assert not requests[-1][2]
        for code in (400, 413):
            expected = json.loads(ERROR)
            expected['message'] += ' (context window exceeded)'
            assert json.loads(relay(code, ERROR)) == expected
            assert json.loads(relay(code, json.dumps({'error': json.loads(ERROR)}))) == {'error': expected}
            assert relay(code, 'unrelated error') == 'unrelated error'
            assert 'redact-test' not in relay(code, ERROR.replace('Messages', 'redact-test'))
            # a field's own limit isn't the request's: compacting the session wouldn't help
            for other in ('tools[0].function.name: maximum 64 characters', 'messages[0].name is over the 64 character limit',
                          "The request's tool name has a max 64 characters", 'Tool description exceeds the 1024 character limit.'):
                assert relay(code, other) == other
            assert relay(code, 'Prompt exceeds the maximum of 200,000 characters').endswith(' (context window exceeded)')
        assert relay(429, ERROR) == ERROR
        print('Pi automatic recovery passed')
