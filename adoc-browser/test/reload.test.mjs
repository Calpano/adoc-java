import { test } from 'node:test';
import assert from 'node:assert/strict';
import { fingerprint, render } from '../src/lib/reload.js';
import { normalize } from '../src/lib/settings.js';
import { convert } from '../src/lib/convert.js';
import { engine } from './engine.mjs';

const URL = 'https://x.org/a.adoc';

function page(site, memory = new Map()) {
  let conversions = 0;
  const it = {
    site, memory, settings: normalize({}),
    get conversions() { return conversions; },
    async look(known = null) {
      const fetchFile = async url => (url in it.site ? new TextEncoder().encode(it.site[url]) : null);
      return render({
        url: URL, known, memory: it.memory, key: 1, settings: it.settings, fetchFile, fetchSource: async url => it.site[url] ?? null,
        convert: given => {
          conversions++;
          return convert({ ...given, url: URL, engine, fetchFile, settings: it.settings, features: { highlighting: null } });
        },
      });
    },
  };
  return it;
}

test('a document that stays the same is not converted again', async () => {
  const it = page({ [URL]: 'x\n\ninclude::b.adoc[]', 'https://x.org/b.adoc': 'y' });
  const first = await it.look();
  assert.match(first.html, /<p>y<\/p>/);
  assert.match(first.fingerprint, /^[0-9a-f]{64}$/);
  assert.deepEqual(await it.look(first.fingerprint), { unchanged: true });
  assert.equal(it.conversions, 1);
});

test('a change in the document, in an include, or in the settings', async () => {
  const it = page({ [URL]: 'x\n\ninclude::b.adoc[]' });
  let last = null;
  const changed = async change => {
    change();
    const result = await it.look(last);
    assert.ok(result.html, 'it has changed');
    last = result.fingerprint;
    assert.deepEqual(await it.look(last), { unchanged: true });
    return result.html;
  };
  assert.match(await changed(() => {}), /Unresolved/);
  assert.match(await changed(() => { it.site['https://x.org/b.adoc'] = 'appears'; }), /appears/);
  assert.match(await changed(() => { it.site['https://x.org/b.adoc'] = 'include::c.adoc[opts=optional]'; }), /./);
  assert.match(await changed(() => { it.site['https://x.org/c.adoc'] = 'deeper'; }), /deeper/);
  assert.match(await changed(() => { delete it.site['https://x.org/b.adoc']; }), /Unresolved/);
  assert.match(await changed(() => { it.site[URL] = 'other'; }), /other/);
  await changed(() => { it.settings = normalize({ theme: 'serif' }); });
});

test('the service worker has been stopped and knows nothing any more', async () => {
  const it = page({ [URL]: 'x' });
  const { fingerprint: last } = await it.look();
  it.memory.clear();
  assert.deepEqual(await it.look(last), { unchanged: true });
  it.memory.clear();
  it.site[URL] = 'y';
  assert.match((await it.look(last)).html, /<p>y/);
});

test('a document that is gone', async () => {
  const it = page({ [URL]: 'x' });
  const { fingerprint: last } = await it.look();
  delete it.site[URL];
  assert.deepEqual(await it.look(last), { gone: true });
});

test('a fingerprint says where one file ends and another starts', async () => {
  const bytes = text => new TextEncoder().encode(text);
  const all = await Promise.all([
    fingerprint('ab', new Map(), {}), fingerprint('a', new Map([['b', null]]), {}), fingerprint('a', new Map([['b', bytes('')]]), {}),
    fingerprint('a', new Map([['b', bytes('c')]]), {}), fingerprint('a', new Map([['bc', bytes('')]]), {}),
  ]);
  assert.equal(new Set(all).size, all.length);
});
