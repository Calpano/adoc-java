import { test } from 'node:test';
import assert from 'node:assert/strict';
import { DEFAULTS, normalize, parseAttributes, queryAttributes, themeOf } from '../src/lib/settings.js';

test('settings that are missing or make no sense', () => {
  assert.deepEqual(normalize(undefined), DEFAULTS);
  assert.deepEqual(normalize({ safe: 'reckless', pollLocal: 0.01, pollRemote: '1', scriptWhen: 'never', krokiServer: 'javascript:1', more: 1 }), DEFAULTS);
  assert.equal(normalize({ safe: 'secure', pollLocal: 0 }).safe, 'secure');
  assert.equal(normalize({ pollLocal: 0 }).pollLocal, 0);
  assert.equal(DEFAULTS.safe, 'safe');
  assert.equal(DEFAULTS.diagrams, false);
});

test('attributes in one line', () => {
  assert.deepEqual(parseAttributes('toc=left icons! !sectnums  idprefix= name=a\\ b title="x y \\" z" Soft=1@ gone!@ x="a"b'), {
    toc: 'left', icons: null, sectnums: null, idprefix: '', name: 'a b', title: 'x y " z', soft: '1@', gone: false, x: 'ab',
  });
  assert.deepEqual(parseAttributes('experimental'), { experimental: '' });
  assert.deepEqual(parseAttributes('a@=1'), { a: '1@' });
  assert.deepEqual(parseAttributes(''), {});
  assert.deepEqual(parseAttributes('-x=1 <b>=2 "'), {});
});

test('attributes in an address', () => {
  assert.deepEqual(queryAttributes('https://x.org/a.adoc?toc=left&sectnums&icons!&t=a%20b+c&&bad=%E0'), {
    toc: 'left', sectnums: '', icons: null, t: 'a b c', bad: '%E0',
  });
});

test('attributes that an address may not set', () => {
  for (const name of ['allow-uri-read', 'Allow-URI-Read', 'allow-uri-read@', '!allow-uri-read', 'kroki-server-url', 'docdir', 'docinfo',
    'docinfo1', 'outfilesuffix', 'linkcss', 'data-uri', 'env-github', 'max-include-depth', 'safe-mode-unsafe', 'emoji-pattern']) {
    assert.deepEqual(queryAttributes(`https://x.org/a.adoc?${encodeURIComponent(name)}=1`), {}, name);
  }
});

test('the theme', () => {
  const settings = { theme: 'serif' };
  assert.equal(themeOf(null, settings, []), 'serif');
  assert.equal(themeOf('plain.css', settings, []), 'plain');
  assert.equal(themeOf('mine', settings, ['mine']), 'mine');
  assert.equal(themeOf('../../x', settings, []), 'serif');
});
