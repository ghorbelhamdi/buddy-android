// Draws the web page for other devices (app/src/main/assets/web/index.html) without a browser: its script runs here with
// a stand-in for the browser's document and for the phone's answers. It opens every view, then on a fresh page each time
// presses every button, tick and list of that view. tools/web-caps-test.sh says what is checked and runs this:
//   node tools/web_caps_test.js code|on|off [<an index.html to compare the full Buddy's page with>]
// code is Buddy Code's page, on and off the full Buddy's with phone control and background mode on, and off.
'use strict';
const fs = require('fs'), path = require('path'), vm = require('vm');
const APP = process.argv[2], BASE = process.argv[3], ROOT = path.dirname(__dirname);
const PAGE = path.join(ROOT, 'app/src/main/assets/web/index.html');
const JAVA = dir => path.join(ROOT, 'app/src', dir, 'java/app/buddy/assistant');
const NOW = Date.UTC(2026, 0, 14, 10, 0, 0);

const problems = [];
function problem(where, what) {
  const line = where + ': ' + what;
  if (!problems.includes(line)) problems.push(line);
}

// ------------------------------------------------------------ the words the phone sends

/** The names in a class's LABELS array, in its order. */
function labels(file) {
  const src = fs.readFileSync(file, 'utf8'), from = src.indexOf('int[] LABELS = {');
  if (from < 0) throw new Error('no LABELS in ' + file);
  return [...src.slice(from, src.indexOf('};', from)).matchAll(/R\.string\.(\w+)/g)].map(m => m[1]);
}

/** The English texts of a res folder, as the app shows them. */
function texts(res) {
  const out = {}, dir = path.join(ROOT, 'app/src', res, 'res/values');
  const plain = s => s.replace(/<[^>]*>/g, '').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&apos;/g, "'")
    .replace(/&#(\d+);/g, (_, n) => String.fromCodePoint(n)).replace(/&amp;/g, '&')
    .replace(/\\(u[0-9a-fA-F]{4}|.)/g, (_, c) => c === 'n' ? '\n' : c.length === 5 ? String.fromCharCode(parseInt(c.slice(1), 16)) : c);
  for (const f of fs.readdirSync(dir)) if (f.endsWith('.xml'))
    for (const m of fs.readFileSync(path.join(dir, f), 'utf8').replace(/<!--[\s\S]*?-->/g, '').matchAll(/<string name="(\w+)"[^>]*>([\s\S]*?)<\/string>/g))
      out[m[1]] = plain(m[2]);
  return out;
}

const CORE = labels(path.join(JAVA('main'), 'WebDevices.java')), FULL_ONLY = labels(path.join(JAVA('full'), 'FullWebSettings.java'));

/** T as WebDevices.page() writes it: the words an app sends, and its caps under the names page() gives them. */
function words(full) {
  const all = Object.assign({cancel: 'Cancel'}, texts('main'), texts(full ? 'full' : 'play')), t = {lang: 'en', rtl: false};
  for (const name of full ? [...CORE, ...FULL_ONLY] : CORE) {
    if (all[name] == null) throw new Error('no text for ' + name);
    t[name] = all[name];
  }
  const page = fs.readFileSync(path.join(JAVA('main'), 'WebDevices.java'), 'utf8').match(/words\.put\("caps",([\s\S]*?)\);\n/);
  if (!page) throw new Error('WebDevices.page() sends no caps');
  t.caps = {};
  for (const [, name, value] of page[1].matchAll(/\.put\("(\w+)", ([\w.]+)\)/g)) t.caps[name] = value === 'has' ? full : full ? 'full' : 'play';
  return t;
}

// ------------------------------------------------------------ a stand-in for the browser's document

const VOID = () => {};

class Nodes {
  constructor() { this.childNodes = []; this.parentNode = null; }
  get firstChild() { return this.childNodes[0] || null; }
  get children() { return this.childNodes.filter(n => n.nodeType === 1); }
  get firstElementChild() { return this.children[0] || null; }
  get isConnected() { let n = this; while (n.parentNode) n = n.parentNode; return n instanceof Doc; }
  get textContent() { return this.childNodes.map(n => n.textContent).join(''); }
  set textContent(s) { this.replaceChildren(...(s === '' || s == null ? [] : [String(s)])); }
  get innerText() { return this.textContent; }
  insert(at, nodes) {
    for (const n of nodes.flatMap(n => n instanceof Fragment ? [...n.childNodes] : [n])) {
      const node = n instanceof Nodes ? n : new Text(String(n));
      if (node.parentNode) node.remove();
      node.parentNode = this;
      this.childNodes.splice(at++, 0, node);
    }
  }
  append(...nodes) { this.insert(this.childNodes.length, nodes); }
  replaceChildren(...nodes) { for (const n of [...this.childNodes]) n.remove(); this.append(...nodes); }
  before(...nodes) { this.parentNode.insert(this.parentNode.childNodes.indexOf(this), nodes); }
  remove() {
    if (!this.parentNode) return;
    this.parentNode.childNodes.splice(this.parentNode.childNodes.indexOf(this), 1);
    this.parentNode = null;
  }
  contains(n) { for (; n; n = n.parentNode) if (n === this) return true; return false; }
  /** The elements in it, in the page's order. */
  all(into = []) { for (const n of this.childNodes) if (n.nodeType === 1) { into.push(n); n.all(into); } return into; }
  querySelectorAll(selector) { return this.all().filter(e => e.is(selector)); }
  querySelector(selector) { return this.querySelectorAll(selector)[0] || null; }
}

class Text extends Nodes {
  constructor(text) { super(); this.nodeType = 3; this.text = text; }
  get textContent() { return this.text; }
}

class Fragment extends Nodes {
  constructor() { super(); this.nodeType = 11; }
}

class Element extends Nodes {
  constructor(tag) {
    super();
    this.nodeType = 1; this.tag = tag.toLowerCase(); this.tagName = tag.toUpperCase();
    this.attrs = new Map(); this.listeners = {}; this.dataset = {};
    const style = {};
    this.style = new Proxy(style, {get: (_, k) => k === 'setProperty' ? (name, value) => { style[name] = value; }
      : k === 'removeProperty' ? name => { delete style[name]; } : style[k]});
    this.scrollTop = this.scrollHeight = this.clientHeight = this.clientWidth = this.offsetWidth = this.offsetHeight = this.naturalWidth = 0;
    this.selectionStart = this.selectionEnd = 0;
    this.upload = {};
  }
  setAttribute(k, v) { this.attrs.set(k, String(v)); if (k.startsWith('data-')) this.dataset[k.slice(5)] = String(v); }
  getAttribute(k) { return this.attrs.has(k) ? this.attrs.get(k) : null; }
  flag(k, on) { if (on) this.attrs.set(k, ''); else this.attrs.delete(k); }
  get className() { return this.getAttribute('class') || ''; }
  set className(v) { this.setAttribute('class', v); }
  get classList() {
    const e = this, get = () => e.className.split(/\s+/).filter(Boolean), set = l => { if (l.length || e.attrs.has('class')) e.className = l.join(' '); };
    return {contains: c => get().includes(c), add: (...c) => set([...new Set([...get(), ...c])]), remove: (...c) => set(get().filter(x => !c.includes(x))),
      toggle: (c, on = !get().includes(c)) => { set(on ? [...new Set([...get(), c])] : get().filter(x => x !== c)); return on; }};
  }
  get checked() { return this.isChecked ?? this.attrs.has('checked'); }
  set checked(on) { this.isChecked = !!on; }
  get value() {
    if (this.tag === 'select') {
      const o = this.querySelectorAll('option');
      return (o.find(x => x === this.picked) || o.find(x => x.attrs.has('selected')) || o.find(x => !x.disabled) || {value: ''}).value;
    }
    return this.typed ?? this.getAttribute('value') ?? (this.tag === 'textarea' || this.tag === 'option' ? this.textContent : '');
  }
  set value(v) { if (this.tag === 'select') this.picked = this.querySelectorAll('option').find(o => o.value === String(v)); else this.typed = String(v); }
  get previousElementSibling() { const l = this.parentNode.children; return l[l.indexOf(this) - 1] || null; }
  is(selector) {
    for (const [, name, attr, not] of selector.matchAll(/([.#]?[\w-]+)|\[([\w-]+)\]|:not\(([^)]*)\)/g)) {
      if (not ? this.is(not) : attr ? !this.attrs.has(attr) : name[0] === '.' ? !this.classList.contains(name.slice(1))
        : name[0] === '#' ? this.id !== name.slice(1) : this.tag !== name) return false;
    }
    return true;
  }
  addEventListener(type, run) { (this.listeners[type] ||= []).push(run); }
  removeEventListener(type, run) { this.listeners[type] = (this.listeners[type] || []).filter(x => x !== run); }
  dispatch(type, more) {
    const e = Object.assign({type, target: this, preventDefault: VOID}, more);
    for (let n = this; n; n = type === 'click' ? n.parentNode : null) {
      e.currentTarget = n;
      if (typeof n['on' + type] === 'function') n['on' + type](e);
      for (const run of [...(n.listeners[type] || [])]) run(e);
    }
  }
  click() {
    if (this.disabled) return;
    if (this.tag === 'input' && this.getAttribute('type') === 'checkbox') { this.checked = !this.checked; this.dispatch('change'); }
    this.dispatch('click');
  }
  showModal() { this.open = true; }
  close() { this.open = false; this.dispatch('close'); }
  getBoundingClientRect() { return {top: 0, bottom: 0, left: 0, right: 0}; }
  setRangeText(s) { this.value += s; }
  reportValidity() { return true; }
}
for (const f of ['focus', 'select', 'scrollIntoView', 'setSelectionRange']) Element.prototype[f] = VOID;
for (const k of ['id', 'title', 'href', 'src', 'alt', 'placeholder', 'type', 'autocomplete', 'lang', 'dir', 'onload'])
  Object.defineProperty(Element.prototype, k, {get() { return this.getAttribute(k) || ''; }, set(v) { this.setAttribute(k, v); }});
for (const k of ['hidden', 'disabled']) Object.defineProperty(Element.prototype, k, {get() { return this.attrs.has(k); }, set(v) { this.flag(k, v); }});

class Doc extends Nodes {
  constructor() {
    super();
    this.documentElement = new Element('html'); this.body = new Element('body'); this.listeners = {}; this.hidden = false; this.title = '';
    this.append(this.documentElement); this.documentElement.append(this.body);
    const app = new Element('div');
    app.id = 'app';
    this.body.append(app);
  }
  createElement(tag) { return new Element(tag); }
  createElementNS(_, tag) { return new Element(tag); }
  createTextNode(s) { return new Text(s); }
  createDocumentFragment() { return new Fragment(); }
  getElementById(id) {
    const find = n => { for (const c of n.childNodes) if (c.nodeType === 1) { const hit = c.attrs.get('id') === id ? c : find(c); if (hit) return hit; } return null; };
    return find(this);
  }
  addEventListener(type, run) { (this.listeners[type] ||= []).push(run); }
  removeEventListener(type, run) { this.listeners[type] = (this.listeners[type] || []).filter(x => x !== run); }
  execCommand() { return true; }
}

const shown = e => { for (; e; e = e.parentNode) if (e.hidden && !(e instanceof Doc)) return false; return true; };

/** The page as text, a line for each element and text: what is compared, and what a failure shows. */
function dump(n, depth = 0) {
  const pad = ' '.repeat(depth);
  if (n.nodeType === 3) return pad + JSON.stringify(n.text) + '\n';
  const state = n.tag === 'input' || n.tag === 'select' || n.tag === 'textarea' ? ' =' + JSON.stringify([n.value, n.checked]) : '';
  const style = Object.entries(n.style).map(([k, v]) => k + ':' + v).join(';');
  return pad + '<' + n.tag + [...n.attrs].sort().map(([k, v]) => ' ' + k + '=' + JSON.stringify(v)).join('') + (style ? ' {' + style + '}' : '') + state
    + (Object.values(n.listeners).some(l => l.length) || n.onclick ? ' *' : '') + '>\n' + n.childNodes.map(c => dump(c, depth + 1)).join('');
}

/** Every text a reader sees or hears: the texts, titles, labels, hints and picked values of what isn't hidden. */
function said(doc) {
  const out = [doc.title];
  const walk = n => {
    if (n.nodeType === 3) { out.push(n.text); return; }
    if (n.hidden) return;
    for (const a of ['title', 'aria-label', 'placeholder', 'alt']) if (n.attrs.has(a)) out.push(n.attrs.get(a));
    if ((n.tag === 'input' || n.tag === 'textarea') && n.value) out.push(n.value);
    n.childNodes.forEach(walk);
  };
  walk(doc.body);
  return out;
}

// ------------------------------------------------------------ a stand-in for the phone

/**
 * What the phone answers. app: 'code', or the full Buddy 'on' (phone control and background mode on) or 'off'. What Buddy
 * Code's phone leaves out or sends empty is so here too (WebDevices.chat, WebPlaces.plans, WebSettings), but for background
 * mode's fields: those say yes, as the page has to go by its caps alone.
 */
function phone(app, t) {
  const on = app === 'on', full = app !== 'code', back = app !== 'off', ago = min => NOW - min * 60000;

  const chats = [
    {id: 'moons', title: 'Compare the moons', agent: 'claude-code', model: 'Sonnet 5.5', running: true, status: 'Reading', unread: true, updated: ago(1),
      ago: '1 min', preview: 'The **notes** are ready.'},
    {id: 'guide', title: 'Review the guide', agent: 'codex', model: 'GPT-5.5', running: true, updated: ago(9), preview: 'The maps are ready.', scheduled: true},
    {id: 'walk', title: 'Plan a walk', agent: 'opencode', model: 'Big Pickle', waiting: true, updated: ago(20), preview: 'Which trail?'},
    {id: 'draft', title: 'A team for the garden', agent: 'pi', model: '', updated: ago(90), preview: 'Set up?', pinned: true},
    {id: 'plain', title: 'Shopping list', agent: 'agy', model: 'Gemini', updated: ago(4000), preview: 'Apples and bread.'},
    {id: 'old', title: 'Last year', agent: 'grok', model: 'Grok', updated: ago(90000), preview: 'Done.', archived: true}
  ].map(c => ({running: false, waiting: false, unread: false, pinned: false, archived: false, scheduled: false, status: '', ...c}));
  const state = {v: 1, chats, palette: {tone: 'dark', bg: '#121110', accent: '#4F8BFF'}, phoneCard: true,
    card: {chat: 'walk', text: 'Send the invitation?', remaining: 9000, duration: 30000, options: null}};

  const colours = [['#6FA8FF', '#2563C9'], ['#5CC08A', '#1E7F4E']];
  const members = [{name: 'Maps', agent: 'codex', model: '', goal: 'Draw the maps', color: 0}, {name: 'Captions', agent: 'claude', model: 'opus', goal: '', color: 1}];
  const plan = {structure: 'pipe', workspace: 'same', apps: on ? 'diff' : 'none', handoff: 'A report', rules: 'Be brief', members};
  const team = {name: 'Pipeline', structure: 'pipe', how: 'One after another', workspace: 'All in the chat’s folder',
    apps: t.team_apps_diff && on ? t.team_apps_diff : 'No phone apps', handoff: 'A report', rules: 'Be brief',
    leader: {agent: 'codex', model: 'GPT-5.5', running: true, waiting: true, chat: 'guide'},
    members: members.map((m, i) => ({id: 'm' + (i + 1), chat: 'member' + (i + 1), name: m.name, on: 'Codex', goal: m.goal, state: 'working', running: !i,
      c: colours[i], last: 'Two maps done', screen: on && !i}))};

  const step = (kind, title, time, more) => ({k: 'step', kind, title, sub: '', time, version: 1, ...more});
  const messages = [
    {k: 'user', t: 'Compare them', f: [{id: 'p1', name: 'moons.jpg', image: true}, {id: 'f1', name: 'notes.pdf', image: false}], lx: ['/root/.buddy/work/moons.csv']},
    {k: 'thought', title: 'Thought for 8 s', t: 'I’ll **check** both.', fold: 1, done: {title: 'Done in 36 s', many: '3 steps', kinds: [0, 3]}},
    step(0, 'Searched the web', '5 s', {fold: 1}), step(3, 'Ran curl', '2 s', {repeat: 'Ran curl ×2', count: 2}),
    step(3, 'Ran curl', '8 s', {sub: 'It took too long', failed: true}),
    {k: 'buddy', t: '# Moons\n\nMars has **two**, see [the notes](/root/.buddy/work/moons) or https://example.org.\n\n| Planet | Moons |\n|---|---|\n| Mars | 2 |\n\n'
      + '- Phobos\n- Deimos\n\n> small ones\n\n```\nls\n```'},
    {k: 'user', t: '> small ones\n\nHow small?', to: 'Maps'}, {k: 'user', t: 'word '.repeat(80), s: true}, {k: 'note', t: 'Carried on'}, {k: 'error', t: 'The server is busy'},
    step(4, 'Opened a page', '1 s', {sub: 'example.org', picture: true, live: true}), {k: 'user', t: 'And the date', pending: '1'}];
  const round = members.map((m, i) => ({k: 'buddy', t: 'My part is ready.', fn: m.name, fo: 'Codex', from: 'm' + (i + 1), c: colours[i], q: 'Is it done?', qf: 'Leader'}));
  const engine = {phase: 'reading', summary: 'Reading · 46 tok/s', title: 'Reading your request', percent: 35, rate: '46 tok/s', eta: '1 min', elapsed: '1 min so far',
    temp: '52 °C', skin: 52, limit: 56, saved: '0 saved', read: '2,048 read', left: '3,696 left', speeds: [43, 47], note: 'Warm'};
  const chat = id => {
    const member = id.startsWith('member'), c = chats.find(x => x.id === (member ? 'guide' : id));
    if (!c) return {error: 'no such chat'};
    const all = id === 'guide' ? [messages[0], ...round, ...round.map(r => ({...r, dr: true}))] : id === 'moons' ? messages : messages.slice(5, 7);
    const first = id === 'plain' ? 40 : 0;
    return {id, title: member ? 'Maps' : c.title, agent: c.agent, running: c.running, status: c.status, model: c.model, dev: id === 'moons', linux: true,
      archived: c.archived, background: back && id === 'moons', canBackground: back, screen: back && id === 'moons', hint: 'Ask ' + c.agent + '…', busy: '', first,
      activity: id === 'walk' ? {line: 'Reading', stop: 'Stop', engine} : c.running ? {line: 'Checking the sources · 12 s', stop: 'Stop', next: true} : {},
      ...(full ? {approvals: ''} : {}), memberOf: member ? {id: 'guide', title: 'Review the guide'} : null,
      team: id === 'guide' || member ? team : id === 'plain' ? {off: true, last: plan}
        : id === 'draft' ? {off: true, draft: {team: plan, structure: true, workspace: false, apps: true, members: true, handoff: false}} : null,
      messages: all.map((m, i) => ({...m, i: first + i, stamp: 's' + i}))};
  };

  const agents = [['claude', 'Claude Code'], ['codex', 'Codex'], ['opencode', 'OpenCode']]
    .map(([id, name], i) => ({id, name, about: 'Your plan', def: !i, version: i ? '' : '2.1'}));
  const models = [{id: '', name: ''}, {heading: 'Newest'}, {id: 'opus', name: 'Opus 5.5', detail: 'opus-5-5', efforts: ['', 'low', 'high']},
    {id: 'sonnet', name: 'Sonnet 5.5', efforts: ['', 'low']},
    {id: 'haiku', name: 'Haiku 5.5'}, {id: 'gpt', name: 'GPT-5.5'}];
  const options = {agents, models, agent: 'claude', picked: 'claude', model: 'opus', working: false, running: false, effort: 'high',
    efforts: [{id: '', name: 'Auto'}, {id: 'high', name: 'High'}], auto: false, percent: 20, used: '20% used', help: 'What it keeps in mind',
    groups: [{id: 'one', ready: true, on: true, name: 'OpenCode', state: 'ready'}, {id: 'two', ready: true, on: false, name: 'Antigravity', state: 'at its limit'}],
    canBackground: back, linux: true, background: false};

  // The rows of a settings page. The text of most doesn't matter here, only that each kind of row is drawn and works.
  const row = (title, info, more) => ({title, info, ...more});
  const link = (title, info, page) => row(title, info, {page});
  const form = (title, name, id = '') => row(title, '', {form: name, id});
  const pick = (title, id, values, info = '') => row(title, info, {id, current: values[0], choices: values.map(v => ({value: v, label: v + '!', ask: true}))});
  const flip = (title, id, info = '') => row(title, info, {id, toggle: true, current: 'true', choices: [{value: 'true', label: 'On'}, {value: 'false', label: 'Off'}]});
  const act = (title, id, info = '') => row(title, info, {id, current: '', action: true, choices: [{value: 'go', label: 'Go', ask: true}]});
  const only = (...rows) => full ? rows : [];
  const rule = {pkg: 'app.one', backend: 'codex', model: 'gpt', approval: 'countdown', seconds: 30, limit: 20, instruction: 'Answer it'};
  const rows = section => {
    if (section.startsWith('chat.')) return [row('Compare the moons', '', {chat: 'moons'}), flip('Keep the screen on', 'awake'),
      link(t.tools_chat_title, t.tools_chat_intro, 'chatTools.moons'), ...only(row(t.chat_allowed, '', {heading: true}), row(t.chat_allowed, t.chat_allowed_short),
        pick(t.chat_allowed, 'allow', ['app.one', 'app.two']))];
    if (section.startsWith('space.')) return [row('Compare the moons', '1 MB', {chat: 'moons'}), row(t.files_title, '', {files: 'moons'}), act('Steps', 'steps', '1 MB'),
      row(t.main_delete_title, 'Compare the moons', {remove: 'moons', folder: 'moons', records: '2 MB'})];
    if (section === 'toolList' || section.startsWith('chatTools.')) return [row('Tools', 'All of them'), row('Web', '2 of 2', {group: 'web'}),
      flip('Open a page', 'browser_open'), row('Ask', 'Always on'), row('Time', '1 of 1', {group: 'time'}), flip('Set a timer', 'set_timer')];
    return {
      guide: [link(t.setup_step_name_install, 'Claude Code', 'agents'), link(t.setup_step_try_title, '', 'new')],
      agents: [pick(t.agents_new_chats, 'agent', ['claude', 'codex']), row(t.api_keys_key_hint, 'Claude Code', {credential: 'agent:claude'}),
        row(t.go_key_hint, '', {credential: 'opencode:go'}), form('Mirror', 'mirror'), link('Services', '', 'services')],
      services: [form('A service', 'service'), row('Ollama', '', {credential: '+Ollama', optional: true})],
      bubble: only(flip(t.phone_control, 'phoneControl', t.phone_control_info), flip(t.setup_chat_bubble, 'show', t.setup_chat_bubble_info)),
      voice: [pick(t.setup_voice, 'input', ['phone', 'chatgpt'])],
      safety: [link(t.setup_rules, t.setup_rules_info, 'rules'), link(t.setup_app_permissions, t.setup_app_permissions_info, 'permissions'), link(t.files_title, '', 'files')],
      permissions: [...only(row(t.perms_title, 'What each mode does')), link('Button rules', '', 'buttons'), pick('Second AI', 'reviewer', ['same', 'claude']),
        ...only(row(t.perms_apps, '', {heading: true}), pick('Clock · app.clock', 'app.clock', ['trust', 'hard', 'smart'], 'Suggested'), act(t.perms_all_apps, 'reset'))],
      buttons: [row('Always ask', '', {heading: true}), act('Always ask · Send', 'ask0'), form('Add to always ask', 'button', 'ask'),
        form('Add to never ask', 'button', 'allow')],
      rules: [flip('Run rules', 'run'), row('Edit', 'Answer it', {form: 'rule', id: 'r1', fields: rule}), form('Add', 'rule')],
      background: [...only(flip(t.background_title, 'default')), flip('Browser', 'browser'), link(t.schedules_title, '', 'plans')],
      tools: [link(t.tools_title, '', 'toolList'), link(t.skills_title, '', 'skills'), link(t.mcp_title, '', 'servers'),
        link(t.web_title, t.web_row, 'devices'), act('Turn off', 'disconnect')],
      skills: [form('Write one', 'skill')], servers: [form('Add one', 'server'), form('Key', 'server', 's1')],
      appearance: [pick(t.setup_theme_mode, 'mode', ['dark', 'light']), row('Colour', '#4F8BFF', {form: 'colour', id: 'hex'}),
        row('What you call Buddy', 'Buddy', {form: 'name', id: 'name', name: ''})],
      about: [link(t.backup_title, t.backup_row, 'backup'), link(t.storage_title, t.storage_row, 'storage'),
        row('Guide', '', {url: 'https://example.org'}), row('Buddy', '2.9.1')],
      backup: [act(t.backup_title, 'make')], storage: [link('Compare the moons', '1 MB', 'space.moons')]
    }[section];
  };
  const ruleOptions = {examples: [{name: 'Reply', text: 'Reply in my style'}], apps: {'app.one': 'One', 'app.two': 'Two'},
    agents: [{id: 'codex', name: 'Codex', checker: 'Checked by Codex.'}], seconds: [10, 30], limits: [0, 20]};

  const schedule = {chat: 'guide', title: 'Review the guide', text: 'Look again', when: 'Next: tomorrow', paused: false, running: false, timed: true, minutes: [540, 990],
    days: 62, quiet: true, events: true, triggers: ['wifi_on', 'bt_on', 'unlock'], wifi: 'Home', btName: 'Car', unlockFrom: 390, cap: 5, today: '1 of 5 today', ...(full ? {wake: true} : {})};
  const routine = {name: 'Morning', about: 'Opens the news', summary: '2 steps', detail: '1. Open', steps: 2, blanks: []};
  const plans = {schedules: [schedule, {...schedule, chat: 'plain', title: 'Shopping list', paused: true, triggers: [], events: false, today: ''}],
    later: [{chat: 'plain', id: 'l1', title: 'Shopping list', text: 'Buy bread', when: 'at 18:00', remind: true}],
    events: ['charger_on', 'wifi_on', 'bt_on', 'unlock'].map(id => ({id, label: 'When ' + id})), exact: false, location: on, bluetooth: on, min: 1, max: 20, cap: 5,
    routines: on ? [routine, {...routine, name: 'Send', about: '', blanks: ['who']}] : []};
  const file = {name: 'a.txt', dir: false, link: false, size: 2100, time: ago(3), to: ''};
  const folder = {path: '/root/.buddy/work', more: 2, hidden: 1, busy: true,
    entries: [{...file, name: 'moons', dir: true, project: true}, file, {...file, name: 'l', link: true, to: '/x'}]};
  const screens = on ? [{chat: 'moons', title: 'Compare the moons', app: 'Clock', running: true}, {chat: 'plain', title: 'Shopping list', app: '', running: false}] : [];

  return (url, body) => {
    const u = new URL(url, 'http://phone'), q = k => u.searchParams.get(k);
    switch (u.pathname) {
      case '/web/pair': return {key: 'wd-1'};
      case '/web/state': return q('v') === '0' ? state : null; // (nothing new afterwards: that answer never comes)
      case '/web/chat': return chat(q('id'));
      case '/web/settings': return body ? {ok: true} : q('section') === 'rule-options' ? ruleOptions : {rows: rows(q('section')), refresh: false};
      case '/web/options': return options;
      case '/web/new': return {auto: true, agents, agent: q('agent') || 'claude', models, effortNames: {'': 'Auto', low: 'Low', high: 'High'}, dev: false, linux: true, background: false, canBackground: back};
      case '/web/team-preset': return {team: {...plan, structure: q('structure')}, agent: 'claude', model: 'sonnet', effort: 'low', screens: back};
      case '/web/plans': return plans;
      case '/web/screens': return {phone: on, screens};
      case '/web/places': return {places: [{name: 'Workspace', path: '/root/.buddy/work', about: 'For every chat'}]};
      case '/web/files': return folder;
      case '/web/devices': return {devices: [{id: 'd1', name: 'Laptop', seen: ago(1), me: true}, {id: 'd2', name: 'Tablet', seen: ago(3000)}],
        computers: [{id: 'c1', name: 'My PC', where: 'me@pc'}], linux: true};
      case '/web/computer-key': return {key: 'ssh-ed25519 AAAA buddy'};
      case '/web/run': return {running: true, cmd: 'curl example.org', since: 12, procs: [{pid: 7, args: 'curl example.org', seconds: 12, cpu: 1, depth: 0}]};
      case '/web/activity': return {line: 'Checking', stop: 'Stop'};
      case '/web/step': return {text: 'HTTP 200', more: 'Show 3 more lines'};
      case '/web/search': return {hits: [{id: 'plain', index: 41, count: 1, preview: 'bread'}]};
      case '/web/send': return {chat: body.chat || 'moons'};
      case '/web/fork': return {chat: 'plain'};
      case '/web/ticket': return {t: 'x1'};
      case '/web/schedule': return {next: 'tomorrow'};
      case '/web/take-back': return {text: body.text};
      case '/web/send-now': return {};
      case '/web/unsent': return {text: ''}; // (after Stop: the agent had every word)
      case '/web/set': case '/web/answer': case '/web/plan': case '/web/routine': case '/web/team': case '/web/fs': case '/web/next': case '/web/stop':
      case '/web/edit': case '/web/delete': case '/web/device-remove': case '/web/computer-remove': case '/web/computer-add': case '/web/close-screen':
      case '/web/step-picture': case '/web/pic': case '/web/shot': return {}; // (a picture is any bytes)
    }
    throw new Error('no answer here for ' + url);
  };
}

// ------------------------------------------------------------ the page, opened

const scripts = new Map();
/** The page's script, with T given from here, and every error it catches told to caught() first. */
function script(file) {
  if (!scripts.has(file)) {
    const html = fs.readFileSync(file, 'utf8');
    let js = html.slice(html.indexOf('<script>') + 8, html.lastIndexOf('</script>'));
    if (!js.includes('/*phone*/null')) throw new Error('no place for the phone’s words in ' + file);
    js = js.replace('/*phone*/null', 'phoneWords').replace(/catch ?\((\w+)\) ?\{/g, 'catch ($1) { caught($1);')
      .replace(/\.catch\((?:\(\)|(\w+)) => \{/g, (_, e = 'e') => `.catch(${e} => { caught(${e});`);
    scripts.set(file, new vm.Script(js, {filename: path.basename(file)}));
  }
  return scripts.get(file);
}

let current = null; // the page that is open, for an error nobody caught
process.on('unhandledRejection', e => current ? current.wrong(e) : problem('test', e.stack));

/** An object whose missing names are told: a word or a cap the phone doesn't send may not be read. */
function strict(o, missing) {
  return o && new Proxy(o, {get: (_, k) => {
    if (typeof k === 'string' && !(k in o)) missing(k);
    return k === 'caps' ? strict(o[k], cap => missing('caps.' + cap)) : o[k];
  }});
}

class Page {
  constructor(file, app, t, {narrow = false, key = 'wd-1', demo = null} = {}) {
    current = this;
    this.errors = []; this.missing = new Set(); this.asked = []; this.timers = []; this.doc = new Doc();
    const answer = demo == null ? phone(app, t) : () => { throw new Error('the preview asked the phone'); };
    const store = new Map(key ? [['buddy-key', key]] : []);
    class FixedDate extends Date {
      constructor(...a) { super(...(a.length ? a : [NOW])); }
      static now() { return NOW; }
    }
    class PageURL extends URL {
      static createObjectURL() { return 'blob:picture'; }
      static revokeObjectURL() {}
    }
    const w = {
      phoneWords: strict(t, k => this.missing.add(k)), caught: e => this.wrong(e),
      document: this.doc, console, URLSearchParams, URL: PageURL, Date: FixedDate, performance: {now: () => 0},
      navigator: {userAgent: 'Mozilla/5.0 (X11; Linux x86_64) Firefox/140.0'}, innerWidth: narrow ? 400 : 1300, innerHeight: 900,
      location: demo == null ? {protocol: 'http:', search: '', hash: '', href: 'http://100.64.0.1/'}
        : {protocol: 'file:', search: '?demo=1', hash: demo, href: 'file:///index.html?demo=1' + demo},
      localStorage: {getItem: k => store.has(k) ? store.get(k) : null, setItem: (k, v) => store.set(k, String(v)), removeItem: k => store.delete(k)},
      matchMedia: q => ({matches: /max-width: 820/.test(q) ? narrow : /min-width: 821/.test(q) ? !narrow : true}),
      setTimeout: (run, ms = 0) => this.timers.push({run, ms}), clearTimeout: id => { if (id) this.timers[id - 1] = null; },
      requestAnimationFrame: run => this.timers.push({run, ms: 0}), confirm: () => true,
      speechSynthesis: {cancel: VOID, speak: VOID}, SpeechSynthesisUtterance: class {},
      Option: class { constructor(name, value) { const o = new Element('option'); o.append(name); o.setAttribute('value', value); return o; } },
      fetch: async (url, options = {}) => {
        const body = options.body ? JSON.parse(options.body) : null, r = answer(url, body);
        this.asked.push(url + (body ? ' ' + options.body : ''));
        return r === null ? new Promise(VOID) : {ok: true, status: 200, json: async () => JSON.parse(JSON.stringify(r)), blob: async () => ({})};
      }
    };
    w.window = w;
    this.context = vm.createContext(w);
    vm.runInContext('Math.random = () => 0.5', this.context);
    this.run(() => script(file).runInContext(this.context));
  }
  /** An error of the page's own code (the phone's "no such chat" and the like are not). */
  wrong(e) {
    if (/^(Type|Reference|Range|Syntax)Error$/.test(e.name) || /^no answer here|^the preview asked/.test(e.message))
      this.errors.push(e.message + ' ' + (e.stack.match(/index\.html:\d+/) || [''])[0]);
  }
  run(what) { try { what(); } catch (e) { this.wrong(e); } }
  /** Runs a line of the page's own script, to its end. */
  async js(code) { this.run(() => vm.runInContext(code, this.context)); await this.settle(); }
  /** Lets everything that was started finish. What waits longer (a next look at the phone) doesn't run. */
  async settle() {
    for (let i = 0; i < 40; i++) {
      await new Promise(setImmediate);
      const due = this.timers.map((t, n) => [t, n]).filter(([t]) => t && t.ms <= 50);
      if (!due.length) return;
      for (const [t, n] of due) { this.timers[n] = null; this.run(t.run); }
    }
  }
  sheet() { return this.doc.querySelectorAll('dialog').at(-1) || this.doc.querySelector('.pop'); }
  /** What can be used now: in the sheet or menu that is open, else in the view; with the list of chats beside it, all. */
  uses(beside) {
    const list = [];
    for (const e of (this.sheet() || !beside && this.doc.querySelector('.chat') || this.doc.body).all()) {
      if (!shown(e) || e.disabled || e.tag === 'dialog') continue;
      if (e.tag === 'select') for (const o of e.querySelectorAll('option')) { if (o.value !== e.value && !o.disabled) list.push([e, o]); }
      else if (e.onclick || (e.listeners.click || []).length || e.getAttribute('type') === 'checkbox') list.push([e]);
    }
    return list;
  }
  async use([e, option]) {
    this.run(() => { if (option) { e.value = option.value; e.dispatch('change'); } else e.click(); });
    await this.settle();
  }
  async press(text) {
    const e = (this.sheet() || this.doc.body).all().find(x => (x.onclick || x.listeners.click) && shown(x) && x.textContent.trim() === text);
    if (!e) { this.errors.push('no button “' + text + '”'); return; }
    await this.use([e]);
  }
  result() { return this.doc.title + '\n' + dump(this.doc.body) + this.asked.join('\n') + '\n' + this.errors.join('\n'); }
}

// ------------------------------------------------------------ the views, and how to get to each

const chat = id => p => p.js(`show('${id}')`);
const view = (name, ...then) => async p => { await p.use([p.doc.getElementById('go-' + name)]); for (const text of then) await p.press(text); };
const settings = id => async p => { await view('settings')(p); await p.js(`settingsPage('${id}', 'A page')`); };
const menu = (id, ...then) => async p => { await chat(id)(p); await p.use([p.doc.getElementById('optbtn')]); for (const text of then) await p.press(text); };
const views = t => [
  ['the pairing page', async () => {}, {key: null}],
  ['New chat', async () => {}, {beside: true}],
  ['a chat', chat('moons')], ['a chat with a card', chat('walk')], ['a chat with earlier messages', chat('plain')],
  ['a chat’s menu', menu('moons')], ['a chat’s menu on a narrow window', menu('moons'), {narrow: true}],
  ['the model sheet', async p => { await chat('moons')(p); await p.js('pickModel()'); }],
  ['Chat options', menu('moons', t.chat_options)],
  ['a chat with a team', chat('guide')], ['a member’s chat', chat('member1')], ['the team’s panel', menu('guide', t.chat_team)],
  ['the team setup', menu('moons', t.chat_team)], ['the team setup from the chat', async p => { await chat('draft')(p); await p.press(t.common_set_up); }],
  ['Settings', view('settings')],
  ...['guide', 'agents', 'services', 'voice', 'safety', 'permissions', 'buttons', 'rules', 'background', 'tools', 'toolList', 'skills', 'servers', 'appearance',
    'about', 'storage', 'space.moons'].map(id => ['Settings, ' + id, settings(id)]),
  ['Files', view('files')], ['a folder', async p => { await view('files')(p); await p.js("goFiles('/root/.buddy/work')"); }],
  ['Schedules', view('plans')], ['a new schedule', view('plans', t.schedule_set)], ['a schedule', view('plans', t.chat_edit)],
  ['Other devices', view('devices')]
];
const fullViews = [['Settings, bubble', settings('bubble')], ['Screens', view('screens')],
  ['one screen', async p => { await view('screens')(p); await p.js("openView('screens', 'moons')"); }]];

/** Opens a view; with n, uses the nth thing in it. */
async function visit(file, app, t, [, go, how], n) {
  const p = new Page(file, app, t, how);
  await p.settle();
  await go(p);
  p.count = p.uses(how && how.beside).length;
  if (n != null) {
    const u = p.uses(how && how.beside)[n];
    if (u) {
      p.used = (u[1] ? u[1].textContent : u[0].textContent || u[0].title || u[0].getAttribute('aria-label') || u[0].tag).trim().slice(0, 40);
      await p.use(u);
    } else p.errors.push('nothing to use at ' + n);
  }
  return p;
}

/** Every view, and every use of what is in it, handed to look(page, where, view, n). */
async function everything(file, app, t, list, look) {
  let count = 0;
  for (const v of list) {
    const p = await visit(file, app, t, v);
    await look(p, v[0], v);
    for (let n = 0; n < p.count; n++) {
      const x = await visit(file, app, t, v, n);
      await look(x, v[0] + ', “' + x.used + '” used', v, n);
    }
    count += p.count + 1;
  }
  return count;
}

/** What holds for any page: no error of its own, no word or cap that wasn't sent, nothing said that is no text. */
function sound(p, where) {
  for (const e of p.errors) problem(where, e);
  for (const k of p.missing) problem(where, 'reads ' + k + ', which the phone doesn’t send');
  for (const s of said(p.doc)) if (/\bundefined\b|\bNaN\b|\[object |\bnull\b/.test(s)) problem(where, 'says “' + s.slice(0, 120) + '”');
}

// ------------------------------------------------------------ the checks

/** Each member's effort in the team setup: there where its model has levels, and sent only as it was picked. */
async function teamEffort(t) {
  const p = new Page(PAGE, APP, t), where = 'the team setup’s effort';
  await p.settle();
  await menu('moons', t.chat_team)(p);
  const lists = name => p.sheet().querySelectorAll('.tcard').find(c => c.querySelectorAll('input').some(i => i.value === name)).querySelectorAll('select');
  const pick = async (name, n, value) => { const e = lists(name)[n]; e.value = value; e.dispatch('change'); await p.settle(); };
  const is = (what, got, want) => { if (JSON.stringify(got) !== JSON.stringify(want)) problem(where, what + ': ' + JSON.stringify(got) + ', not ' + JSON.stringify(want)); };
  const start = async () => {
    await p.press(t.team_start);
    const sent = JSON.parse(p.asked.filter(a => a.startsWith('/web/team ')).at(-1).slice(10)).team.members;
    await menu('moons', t.chat_team)(p); // (the setup again, from the start)
    return sent.map(m => 'effort' in m ? m.effort : null);
  };
  is('a model without levels', lists('Maps').length, 2);
  is('never picked, on another model than the leader’s', lists('Captions')[2].value, '');
  await pick('Captions', 1, 'sonnet');
  is('never picked, on the leader’s model', lists('Captions')[2].value, 'low');
  is('never picked, sent', await start(), [null, null]);
  await pick('Captions', 2, 'high');
  await pick('Maps', 0, 'claude');
  await pick('Maps', 1, 'opus');
  await pick('Maps', 2, 'low');
  is('picked, sent', await start(), ['low', 'high']);
  await pick('Captions', 2, 'high');
  await pick('Captions', 1, 'sonnet');
  is('a level the new model lacks', lists('Captions')[2].value, 'low');
  await pick('Captions', 2, '');
  is('Auto, sent', await start(), [null, '']);
  sound(p, where);
}

// What Buddy Code's page never says, in any case, and what it never asks its phone for (404 there) or sends.
const NOT_CODE = /bubble|accessibility|phone control|background mode|hidden screen|routine|opened clock/i;
const NOT_ASKED = /^\/web\/(screens|shot|close-screen|routine)\b/, NOT_SENT = /"(wake|approvals)":|"background":true/;
// Shared words of parts only the full Buddy has.
const FULL_PARTS = ['team_q_apps', 'team_q_apps_no_background', 'team_apps_diff', 'team_apps_diff_info', 'team_apps_turn', 'team_apps_turn_info',
  'team_apps_none', 'team_apps_none_info', 'team_tab_screens', 'web_screens_info', 'web_screens_switch', 'schedule_wake', 'schedule_wake_info',
  'chat_allowed', 'perms_apps', 'perms_all_apps'];

async function buddyCode() {
  const t = words(false), all = words(true), shared = new Set(CORE.filter(k => !FULL_PARTS.includes(k)).map(k => all[k]));
  // (a text that a shared word has too, such as "Ready", says nothing: that its own word isn't read is told by strict())
  const banned = [...FULL_ONLY, ...FULL_PARTS].filter(k => !shared.has(all[k])).map(k => [k, all[k]]);
  let saved = 0;
  const look = (p, where) => {
    sound(p, where);
    for (const s of said(p.doc)) {
      if (NOT_CODE.test(s)) problem(where, 'says “' + s.slice(0, 120) + '”');
      for (const [k, text] of banned)
        if (s.split(' · ').some(x => x.trim() === text) || text.length > 11 && s.includes(text)) problem(where, 'shows ' + k + ', “' + text.slice(0, 60) + '”');
    }
    for (const id of ['go-screens', 'scrchip', 'scrpanel', 'bgchip']) if (p.doc.getElementById(id)) problem(where, 'has #' + id);
    if (where === 'Settings, permissions' && p.doc.querySelector('.filter')) problem(where, 'has a search box for apps');
    const line = p.doc.getElementById('approvals');
    if (line && shown(line)) problem(where, 'shows the approvals line');
    for (const a of p.asked) {
      if (NOT_ASKED.test(a) || NOT_SENT.test(a)) problem(where, 'asks ' + a);
      if (a.startsWith('/web/schedule ')) saved++;
    }
  };
  let n = await everything(PAGE, 'code', t, views(t), look);
  if (!saved) problem('Schedules', 'nothing was saved');
  // the preview of a page saved from Buddy Code
  for (const [where, open] of previews(t)) { look(await open(PAGE), where); n++; }
  return n;
}

async function fullBuddy() {
  const t = words(true), list = [...views(t), ...fullViews], heard = new Set();
  const same = (was, now, where) => {
    const x = was.result().split('\n'), y = now.result().split('\n'), i = y.findIndex((l, n) => l !== x[n]);
    const short = l => (l || '').trim().slice(0, 300);
    if (i >= 0 || x.length !== y.length) problem(where, 'isn’t drawn as before\n    was ' + short(x[i]) + '\n    now ' + short(y[i]));
  };
  let n = await everything(PAGE, APP, t, list, async (p, where, v, i) => {
    sound(p, where);
    for (const s of said(p.doc)) heard.add(s);
    if (BASE) same(await visit(BASE, APP, t, v, i), p, where);
  });
  // Each part only the full Buddy has is there: its words show somewhere. Not those of the preview and of a page with the
  // screens switched off, nor those for the other state of phone control.
  const everywhere = [...heard].join('\n'), elsewhere = /^(background_(mute|ready|shell)|setup_bubble|setup_step_name_a11y|web_screens_switch)/;
  const other = APP === 'on' ? /^(routines_none|team_q_apps_no_background)$/ : /^(background_title|chat_background|routines_(run|delete)|team_apps_)/;
  for (const k of [...FULL_ONLY, ...FULL_PARTS])
    if (!elsewhere.test(k) && !other.test(k) && !everywhere.includes(t[k].split('%1$s')[0])) problem('the whole page', k + ' shows nowhere');
  if (APP === 'off') return n;
  // Without T.caps it's the full page: the words of a phone that says nothing about caps, and the preview with its own.
  const {caps, ...old} = t;
  for (const [where, open] of [...list.map(v => [v[0], file => visit(file, APP, old, v)]), ...previews(null)]) {
    const p = await open(PAGE);
    p.missing.delete('caps');
    sound(p, 'without caps, ' + where);
    if (BASE) same(await open(BASE), p, 'without caps, ' + where);
    n++;
  }
  return n;
}

/** The local preview's pages (index.html?demo=1 as a file), with T's words or, for null, its own. */
function previews(t) {
  const open = (hash, section) => async file => {
    const p = new Page(file, null, t, {demo: hash});
    await p.settle();
    if (section) await p.js(`settingsPage('${section}', 'A page')`);
    return p;
  };
  return [...['', '#new', '#model', '#question', '#approval', '#team', '#reply', '#moons', '#clock', '#files', '#plans', '#devices', '#settings', ...(t ? [] : ['#screens'])]
    .map(hash => ['the preview ' + hash, open(hash)]),
  ...['guide', 'agents', 'voice', 'safety', 'background', 'tools', 'appearance', 'about', 'chat.notes', ...(t ? [] : ['bubble'])]
    .map(id => ['the preview, ' + id, open('#settings', id)])];
}

(async () => {
  const name = {code: 'Buddy Code', on: 'the full Buddy', off: 'the full Buddy, phone control off'}[APP];
  if (!name) throw new Error('code, on or off?');
  const n = await (APP === 'code' ? buddyCode() : fullBuddy());
  await teamEffort(words(APP !== 'code'));
  console.log(name + ': ' + n + ' pages drawn, ' + (problems.length ? problems.length + ' problems' : BASE && APP !== 'code' ? 'all as before, no problem' : 'no problem'));
  for (const p of problems.slice(0, 30)) console.log('  ' + p);
  if (problems.length > 30) console.log('  … and ' + (problems.length - 30) + ' more');
  process.exit(problems.length ? 1 : 0);
})();
