import { test } from 'node:test';
import assert from 'node:assert/strict';
import { Files } from '../src/lib/files.js';
import { run } from './engine.mjs';

const texts = body => [...body.matchAll(/<p>([^]*?)<\/p>/g)].map(it => it[1]);

test('nested includes, with attributes in the target, tags, lines and a level offset', async () => {
  const { body, messages, fetched } = await run('https://x.org/d/a.adoc', {
    'https://x.org/d/a.adoc': '= T\n:part: one\n\ninclude::sub/{part}.adoc[leveloffset=+1]\n\ninclude::code.txt[tag=a]\n\ninclude::code.txt[lines=1..1]',
    'https://x.org/d/sub/one.adoc': '= One\n\nFirst.\n\ninclude::two%20b.adoc[]\n\ninclude::two b.adoc[]',
    'https://x.org/d/sub/two%20b.adoc': 'Second.',
    'https://x.org/d/code.txt': 'line 1\n// tag::a[]\nline 2\n// end::a[]\n',
  });
  assert.match(body, /<h2 id="_one">One<\/h2>/);
  assert.deepEqual(texts(body).filter(it => !it.includes('Unresolved')), ['First.', 'Second.', 'line 2', 'line 1']);
  assert.equal(messages.length, 1, JSON.stringify(messages));
  assert.match(messages[0].text, /include file not found: .*two%20b.adoc/);
  assert.equal(new Set(fetched.map(it => it[0])).size, fetched.length, 'each file is fetched once');
});

test('only includes that are reached are fetched', async () => {
  const { fetched, body } = await run('https://x.org/a.adoc', {
    'https://x.org/a.adoc': 'ifdef::nope[]\ninclude::b.adoc[]\nendif::[]\n\n// include::c.adoc[]\n\n\\include::d.adoc[]\n\ninclude::e.adoc[opts=optional]',
  });
  assert.deepEqual(fetched, [['https://x.org/e.adoc', true]]);
  assert.match(body, /include::d.adoc\[\]/);
});

test('a circle of includes ends', async () => {
  const { messages, fetched } = await run('https://x.org/a.adoc', {
    'https://x.org/a.adoc': 'include::b.adoc[]', 'https://x.org/b.adoc': 'x\n\ninclude::b.adoc[]\n',
  });
  assert.equal(fetched.length, 1);
  assert.ok(messages.some(it => /maximum include depth/.test(it.text)));
});

test('the safe modes', async () => {
  const site = {
    'https://x.org/d/a.adoc': 'include::../b.adoc[]', 'https://x.org/b.adoc': 'above', 'https://x.org/d/b.adoc': 'inside',
  };
  assert.deepEqual(texts((await run('https://x.org/d/a.adoc', site, { safe: 'unsafe' })).body), ['above']);
  // As Asciidoctor has it, the way up ends at the directory of the document.
  assert.deepEqual(texts((await run('https://x.org/d/a.adoc', site, { safe: 'safe' })).body), ['inside']);
  const secure = await run('https://x.org/d/a.adoc', site, { safe: 'secure' });
  assert.match(secure.body, /<a href="..\/b.adoc"/);
  assert.deepEqual(secure.fetched, []);
});

test('a document never reads what is on another site, or on this computer', async () => {
  for (const target of ['/etc/passwd', 'file:///etc/passwd', '../../../../etc/passwd', '../../../other.org/secret.adoc',
    '../../../../https/other.org/secret.adoc', '/https/other.org/secret.adoc', '.uri/https/other.org/secret.adoc',
    'https://other.org/secret.adoc', '//other.org/secret.adoc', '.uri/file/etc/passwd', 'http://x.org/d/secret.adoc']) {
    for (const safe of ['unsafe', 'safe']) {
      const { fetched } = await run('https://x.org/d/e/a.adoc', { 'https://x.org/d/e/a.adoc': `:allow-uri-read:\n\ninclude::${target}[]` }, { safe });
      assert.ok(fetched.every(([url, own]) => url.startsWith('https://x.org/') && own), `${safe} ${target}: ${fetched}`);
    }
  }
});

test('with allow-uri-read, as the user has it, other sites are read, but not this computer', async () => {
  const site = {
    'https://x.org/a.adoc': 'include::https://other.org/p/b.adoc[tag=t]\n\ninclude::file:///etc/passwd[]\n\ninclude::.uri/file/etc/passwd[]',
    'https://other.org/p/b.adoc': 'no\n\n// tag::t[]\nremote\n\ninclude::c.adoc[]\n// end::t[]\n',
    'https://other.org/p/c.adoc': 'nested',
  };
  const { body, fetched } = await run('https://x.org/a.adoc', site, { attributes: 'allow-uri-read' });
  assert.deepEqual(texts(body).slice(0, 2), ['remote', 'nested']);
  assert.deepEqual(fetched.map(it => it[1]), [false, false], 'without cookies');
  assert.ok(fetched.every(it => it[0].startsWith('https://other.org/')), fetched.join());
  const byLink = await run('https://x.org/a.adoc?allow-uri-read', { ...site, 'https://x.org/a.adoc?allow-uri-read': site['https://x.org/a.adoc'] });
  assert.deepEqual(byLink.fetched, []);
});

test('what is next to the document, by its whole address', async () => {
  const { body, fetched } = await run('https://x.org/d/a.adoc', {
    'https://x.org/d/a.adoc': 'include::{docdir}/b.adoc[]\n\ninclude::https://x.org/d/b.adoc[]', 'https://x.org/d/b.adoc': 'here',
  });
  assert.deepEqual(texts(body), ['here', 'here']);
  assert.equal(fetched.length, 1);
});

test('local files', async () => {
  const site = {
    'file:///home/me/my%20docs/a.adoc': 'include::b.adoc[]\n\ninclude::{docdir}/b.adoc[]\n\ninclude::../c.adoc[]',
    'file:///home/me/my%20docs/b.adoc': 'b', 'file:///home/me/c.adoc': 'c',
  };
  assert.deepEqual(texts((await run('file:///home/me/my%20docs/a.adoc', site, { safe: 'unsafe' })).body), ['b', 'b', 'c']);
  const safe = await run('file:///home/me/my%20docs/a.adoc', site);
  assert.ok(safe.fetched.every(([url]) => url.startsWith('file:///home/me/my%20docs/')), safe.fetched.join());
  const windows = new Files('file:///C:/d/a.adoc', false);
  assert.equal(windows.urlOf(windows.base + '/b%.adoc'), 'file:///C%3A/d/b%25.adoc');
});

test('other files that the engine reads', async () => {
  const { body } = await run('https://x.org/a.adoc', {
    'https://x.org/a.adoc': ',===\ninclude::t.csv[]\n,===\n\nimage::i.svg[opts=inline]',
    'https://x.org/t.csv': 'a,b\nc,d\n', 'https://x.org/i.svg': '<svg><path d="M0 0"/></svg>',
  });
  assert.match(body, /<td[^>]*><p class="tableblock">d<\/p>/);
  assert.match(body, /<svg><path d="M0 0"\/><\/svg>/);
});
