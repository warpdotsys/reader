const assert = require('node:assert/strict');
const test = require('node:test');

const {
  normalizeRenderPayload,
  buildJsEvaluator,
  renderCache,
} = require('../src/index');
const { RenderCache } = require('../src/render-cache');

test('normalizeRenderPayload accepts the extended WebView contract', () => {
  const options = normalizeRenderPayload({
    url: 'https://example.test/book',
    html: '',
    payloadCache: 'not-a-field',
    sourceRegex: '/api/book/\\d+',
    overrideUrlRegex: 'https://cdn\\.example\\.test/reader/.*',
    cacheFirst: 'true',
    delayTime: '321.9',
    resultMode: 'url',
    result: '{"tags":["a","b"]}',
    isRule: 'true',
    userNS: 'user-a',
    sourceHost: 'example.test',
  });

  assert.equal(options.url, 'https://example.test/book');
  assert.equal(options.cacheFirst, true);
  assert.equal(options.delayTime, 321);
  assert.equal(options.resultMode, 'url');
  assert.equal(options.ruleResult, '{"tags":["a","b"]}');
  assert.equal(options.isRule, true);
  assert.equal(options.sourceRegex, '/api/book/\\d+');
  assert.ok(options.sourceRe instanceof RegExp);
  assert.equal(options.overrideUrlRegex, 'https://cdn\\.example\\.test/reader/.*');
  assert.ok(options.overrideRe instanceof RegExp);
});

test('normalizeRenderPayload clamps negative delay and validates required inputs', () => {
  const options = normalizeRenderPayload({
    html: '<html></html>',
    delayTime: -10,
    cacheFirst: false,
  });
  assert.equal(options.delayTime, 0);
  assert.equal(options.cacheFirst, false);
  assert.equal(options.resultMode, 'body');
  assert.equal(options.ruleResult, '');
  assert.equal(options.isRule, false);

  assert.throws(() => normalizeRenderPayload({}), /either url or html/);
  assert.throws(
    () => normalizeRenderPayload({ url: 'https://example.test', overrideUrlRegex: '[' }),
    SyntaxError
  );
});

test('WebJs rule evaluator exposes parsed result and preserves non-rule scripts', () => {
  const rule = buildJsEvaluator(
    'return result.tags.join("-")',
    true,
    '{"tags":["a","b"]}'
  );
  assert.equal(typeof rule.fn, 'function');
  assert.deepEqual(rule.arg, { tags: ['a', 'b'] });
  assert.equal(rule.fn(rule.arg), 'a-b');

  const plain = buildJsEvaluator('return 40 + 2', false, '{"ignored":true}');
  assert.equal(typeof plain.fn, 'function');
  assert.equal(plain.arg, undefined);
  assert.equal(plain.fn(), 42);
});

test('render cache is order-stable for headers and respects generation and ttl', () => {
  let now = 1000;
  const cache = new RenderCache({
    ttlMs: 100,
    maxEntries: 2,
    maxBytes: 100,
    now: () => now,
  });
  const keyA = cache.keyFor({
    url: 'https://example.test',
    headers: { B: '2', A: '1' },
    userNS: 'user-a',
  });
  const keyB = cache.keyFor({
    url: 'https://example.test',
    headers: { A: '1', B: '2' },
    userNS: 'user-a',
  });
  assert.equal(keyA, keyB);
  const keyRuleResult = cache.keyFor({
    url: 'https://example.test',
    headers: { A: '1', B: '2' },
    userNS: 'user-a',
    result: '{"x":1}',
    isRule: true,
  });
  assert.notEqual(keyA, keyRuleResult);

  assert.equal(cache.put(keyA, 1, 'first', ['sid=1']), true);
  const hit = cache.get(keyA, 1);
  assert.equal(hit.value, 'first');
  assert.deepEqual(hit.cookies, ['sid=1']);
  assert.equal(cache.get(keyA, 2), null);

  cache.put(keyA, 2, 'second', []);
  now += 101;
  assert.equal(cache.get(keyA, 2), null);
  assert.equal(cache.put('too-big', 2, 'x'.repeat(101), []), false);
});

test('render cache evicts the least recently used entry', () => {
  const cache = new RenderCache({ ttlMs: 1000, maxEntries: 2, maxBytes: 100 });
  cache.put('a', 1, 'A', []);
  cache.put('b', 1, 'B', []);
  assert.equal(cache.get('a', 1).value, 'A');
  cache.put('c', 1, 'C', []);
  assert.equal(cache.get('b', 1), null);
  assert.equal(cache.get('a', 1).value, 'A');
  assert.equal(cache.get('c', 1).value, 'C');
});

test('default renderer cache exists and is exposed for health metrics', () => {
  assert.ok(renderCache instanceof RenderCache);
});
