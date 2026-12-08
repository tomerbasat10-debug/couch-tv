// The native home (MainActivity, HomeView.kt, native-home branch) opens this page for one screen at a time:
// ?screen=settings|studio|ask|kids|reminders. app.js opens that screen as it starts, and closing it calls
// TVOS.closeWeb() instead of showing the page's own home.
const fs = require('fs');
const vm = require('vm');
const assert = require('assert');
const source = fs.readFileSync(require('path').join(__dirname, '../tv-home/web/app.js'), 'utf8');

function pull(name) {
  const start = source.indexOf('  function ' + name + '(');
  assert(start >= 0, 'function exists: ' + name);
  return source.slice(start, source.indexOf('\n  }', start) + 4);
}

function setup(q, extra = {}) {
  const calls = { closeWeb: 0, settings: 0, reminders: 0, ask: 0, kept: [], picked: [], kidSync: 0 };
  const context = Object.assign({
    Q: q, zone: 'grid', who: 'mum', PEOPLE: [{ id: 'mum', name: 'Mum' }, { id: 'ruby', name: 'Ruby' }],
    SET: { sec: 0 }, kids: false,
    TV: { closeWeb() { calls.closeWeb++; }, kept(k) { return k === 'tvhome.who' ? extra.nativeWho || null : null; }, keep(k, v) { calls.kept.push([k, v]); } },
    openSettings() { calls.settings++; context.zone = 'settings'; },
    renderSettings() {},
    secsNow() { return [['language', 'globe'], ['weather', 'cloud'], ['designer', 'designer'], ['about', 'info']]; },
    openReminders() { calls.reminders++; context.zone = 'remind'; },
    kidsOn() { return context.kids; },
    kidSync() { calls.kidSync++; },
    pickWho(id) { calls.picked.push(id); context.who = id; context.kids = id === 'ruby'; },
    window: { Reminders: {}, CouchAsk: { open() { calls.ask++; context.askOpen = true; return true; }, isOpen() { return !!context.askOpen; } } },
    askOpen: false
  }, extra.context || {});
  vm.createContext(context);
  vm.runInContext('var SCREEN = "", SCREEN_DONE = false;', context);
  for (const name of ['screenParam', 'screenOpen', 'screenShown', 'screenCheck', 'screenDone']) vm.runInContext(pull(name), context);
  vm.runInContext('SCREEN = screenParam(Q);', context);
  return { context, calls };
}

// screenParamOpensSettings: ?screen=settings opens Home settings at start; closing it hands back to the native home
{
  const { context, calls } = setup('?tv=den&key=abc&screen=settings');
  assert.strictEqual(context.SCREEN, 'settings');
  context.screenOpen();
  assert.strictEqual(calls.settings, 1, 'Home settings opened');
  assert.strictEqual(context.zone, 'settings');
  context.screenCheck();
  assert.strictEqual(calls.closeWeb, 0, 'still open: nothing handed back');
  context.zone = 'grid';   // closeSettings()
  context.screenCheck();
  assert.strictEqual(calls.closeWeb, 1, 'closed: TVOS.closeWeb()');
  context.screenCheck();
  assert.strictEqual(calls.closeWeb, 1, 'once');
}

// only the five names, as a whole value; anything else is no screen (the page's own home)
for (const q of ['', '?screen=', '?screen=evil', '?screen=settingsx', '?xscreen=settings', '?screen=settings%22']) {
  assert.strictEqual(setup(q).context.SCREEN, '', q);
}
for (const s of ['settings', 'studio', 'ask', 'kids', 'reminders']) {
  assert.strictEqual(setup('?offline=1&alone=1&screen=' + s).context.SCREEN, s);
  assert.strictEqual(setup('?screen=' + s + '&tv=den').context.SCREEN, s);
}
// no screen: nothing opens, nothing is handed back
{
  const { context, calls } = setup('?offline=1');
  context.screenOpen(); context.screenCheck();
  assert.deepStrictEqual([calls.settings, calls.closeWeb], [0, 0]);
}

// studio: Home settings on its Designs section (Couch TV Studio)
{
  const { context, calls } = setup('?screen=studio');
  context.screenOpen();
  assert.strictEqual(calls.settings, 1);
  assert.strictEqual(context.SET.sec, 2);
}

// reminders and ask: their own panels, closed the same way
{
  const { context, calls } = setup('?screen=reminders');
  context.screenOpen();
  assert.strictEqual(calls.reminders, 1);
  context.zone = 'grid'; context.screenCheck();
  assert.strictEqual(calls.closeWeb, 1);
}
{
  const { context, calls } = setup('?screen=ask');
  context.screenOpen();
  assert.strictEqual(calls.ask, 1);
  context.askOpen = false; context.screenCheck();
  assert.strictEqual(calls.closeWeb, 1);
}

// kids: the person the native home chose (TVOS.kept tvhome.who, a plain name) goes into kids mode; when the
// parent PIN ends it, the person now watching is told back to the native home before it closes
{
  const { context, calls } = setup('?screen=kids', { nativeWho: 'Ruby' });
  context.screenOpen();
  assert.deepStrictEqual(calls.picked, ['ruby']);
  assert.strictEqual(calls.closeWeb, 0, 'kids mode is on: stays');
  context.kids = false; context.who = 'mum';   // kidsUnlocked: the first grown-up
  context.screenCheck();
  assert.strictEqual(calls.closeWeb, 1);
  assert.deepStrictEqual(calls.kept, [['tvhome.who', 'Mum']]);
}
// kids asked for, but the person has no kids mode: straight back
{
  const { context, calls } = setup('?screen=kids', { nativeWho: 'Mum' });
  context.screenOpen();
  assert.strictEqual(calls.closeWeb, 1);
}

// wired into the page: the start, Back, closing Home settings, the reminders panel and the kids PIN all check
assert(/var SCREEN = screenParam\(Q\)/.test(source), 'SCREEN read from the address');
assert(/\n    screenOpen\(\);\n/.test(source), 'start() opens the screen');
assert(/back: function \(\) \{ \(function \(\) \{[\s\S]*?\}\)\(\); screenCheck\(\); \}/.test(source), 'tv.back checks after Back');
assert(/function closeSettings\(\) \{[\s\S]*?if \(SCREEN === "settings" \|\| SCREEN === "studio"\) \{ SET\.dirty = false; screenDone\(\); return; \}/.test(source), 'closeSettings hands back');
assert(/done: function \(\) \{[^\n]*screenCheck\(\);/.test(source), 'reminders done checks');
assert(/function kidsUnlocked\(kid, code\) \{[\s\S]*?screenCheck\(\);\n  \}/.test(source), 'kids PIN checks');

console.log('test_screen_param: ok');
