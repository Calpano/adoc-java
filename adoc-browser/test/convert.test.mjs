import { test } from 'node:test';
import assert from 'node:assert/strict';
import { inflateSync } from 'node:zlib';
import { parse, scale, svg } from '../src/lib/chart.js';
import { stored } from '../src/lib/kroki.js';
import { Highlighting } from '../src/lib/convert.js';
import { run } from './engine.mjs';

const URL = 'https://x.org/d/a.adoc';
const one = (source, settings, more) => run(URL, { [URL]: source }, settings, more);

test('a page', async () => {
  const { body, info } = await one('= T\nJane Doe <j@x.org>\nv1.0, 2026-01-01\n:toc: left\n:stem:\n:eqnums: wrong\n:stylesheet: serif.css\n\n== S\n\nTIP: x {docname} {docdir}\n\nxref:b.adoc[b]');
  assert.match(body, /<body class="article toc2 toc-left">/);
  assert.match(body, /<span id="author" class="author">Jane Doe<\/span>/);
  assert.match(body, /<i class="fa icon-tip"/);
  assert.match(body, /x a \/d\n/);
  assert.match(body, /<a href="b.adoc">b<\/a>/);
  assert.doesNotMatch(body, /Last updated/);
  assert.deepEqual(info, { stem: true, eqnums: 'ams', stylesheet: 'serif.css', fontIcons: true, webFonts: true, highlightCss: null });
});

test('attributes of the options and the address', async () => {
  const url = `${URL}?name=you&kroki-server-url=https://evil.example`;
  const { body } = await run(url, { [url]: ':name: doc\n:soft: doc\n\n{name} {soft} {hard} {kroki-server-url}' }, { attributes: 'hard=1 soft=2@ name=me' });
  assert.match(body, /<p>you doc 1 \{kroki-server-url\}<\/p>/);
});

test('for a file, it is what Asciidoctor writes', async () => {
  const { html } = await one('= T\n\nx', {}, { options: { standalone: true } });
  assert.match(html, /<style>\n\/\*! Asciidoctor default stylesheet/);
  assert.match(html, /Last updated/);
  const url = `${URL}?stylesheet=plain`;
  const named = await run(url, { [url]: 'x' }, {}, { options: { standalone: true } });
  assert.match(named.html, /Asciidoctor default stylesheet/);
  assert.equal((await run(url, { [url]: 'x' })).info.stylesheet, 'plain');
});

test('charts', async () => {
  assert.deepEqual(parse('a, b\n1,2\n\n3,\n'), { labels: ['a', 'b'], series: [[1, 2], [3, null]] });
  assert.deepEqual(scale(0, 9), [0, 2, 4, 6, 8, 10]);
  assert.deepEqual(scale(5, 5), [0, 1, 2, 3, 4, 5]);
  assert.doesNotMatch(svg('', 'bar') + svg('a\nx', 'line') + svg('a,b\n-1,1', 'bar'), /NaN|Infinity/);
  assert.match(svg('<b>\n1', 'line'), /&lt;b&gt;/);
  const { body } = await run(URL, {
    [URL]: '.Title\nchart::c.csv[bar,300,200]\n\n[chart,line]\n....\na,b\n1,2\n3,4\n....\n\nchart::gone.csv[]', 'https://x.org/d/c.csv': 'x,y\n1,2\n',
  });
  assert.match(body, /<div class="openblock chart">\n<div class="title">Title<\/div>\n<div class="content"><svg class="adoc-chart"[^>]*viewBox="0 0 300 200"/);
  assert.equal(body.match(/<rect /g).length, 2);
  assert.equal(body.match(/<path /g).length, 2);
  assert.match(body, /Unresolved chart/);
});

test('emojis', async () => {
  const { body, messages } = await one('I emoji:heart[2x] you, emoji:constructor[].');
  assert.match(body, /I <span class="emoji" title="heart" style="font-size:34px">❤️<\/span> you, emoji:constructor\[\] unresolved\./);
  assert.match(messages[0].text, /constructor not found/);
  assert.match((await one(':emoji-pattern: https://c.example/{codepoint}.svg\n\nemoji:heart[]')).body, /<img src="https:\/\/c.example\/2764.svg" alt="heart" width="24px" height="24px">/);
});

const code = (body, type) => {
  const encoded = new RegExp(`https://kroki.example/${type}/\\w+/([\\w-]+=*)`).exec(body)[1];
  return inflateSync(Buffer.from(encoded, 'base64url')).toString();
};

test('diagrams', async () => {
  const source = '.D\n[plantuml]\n----\nA -> B: hello hello hello hello hello hello hello\n----\n\n[ditaa,format=png]\n....\n+-+ +-+ +-+ +-+ +-+ +-+ +-+\n....\n\nsvgbob::b.txt[]\n\n[d2,n,svg,width=20]\n----\na -> b\n----';
  const off = await one(source);
  assert.match(off.body, /<pre[^]*A -&gt; B/);
  assert.doesNotMatch(off.body, /kroki/);
  const { body } = await run(URL, { [URL]: source, 'https://x.org/d/b.txt': 'o--o' }, { diagrams: true, krokiServer: 'https://kroki.example/' });
  assert.equal(code(body, 'plantuml'), 'A -> B: hello hello hello hello hello hello hello');
  assert.equal(code(body, 'ditaa'), '+-+ +-+ +-+ +-+ +-+ +-+ +-+');
  assert.equal(code(body, 'svgbob'), 'o--o');
  assert.equal(code(body, 'd2'), 'a -> b');
  assert.match(body, /kroki.example\/ditaa\/png\/eJ/, 'it is compressed');
  assert.match(body, /Figure 1. D/);
  const evil = await one(':kroki-server-url: https://evil.example\n\n[plantuml]\n----\nsecret\n----', { diagrams: true });
  assert.doesNotMatch(evil.html, /evil/);
});

test('what is stored can be read', () => {
  const bytes = crypto.getRandomValues(new Uint8Array(65535));
  const twice = Uint8Array.from([...bytes, ...bytes.subarray(0, 100)]);
  for (const it of [bytes, twice, new Uint8Array(0)]) {
    assert.deepEqual(new Uint8Array(inflateSync(stored(it))), it);
  }
});

test('highlighting, with whichever highlighter the document wants', async () => {
  const calls = [];
  const highlighting = new Highlighting(async options => {
    calls.push(options);
    return { tokens: source => source.split('\n').map(it => ['k', it]), stylesheet: style => `/* ${style} */` };
  });
  const more = { features: { highlighting, styles: ['github', 'github.dark', 'molokai'] } };
  for (const name of ['highlight.js', 'coderay', 'rouge', 'nonsense']) {
    const { body, info } = await one(`:source-highlighter: ${name}\n\n[source,java]\n----\nclass\n----`, {}, more);
    assert.match(body, /<pre class="rouge highlight"><code data-lang="java"><span class="k">class<\/span><\/code><\/pre>/, name);
    assert.deepEqual(info.highlightCss, { light: '/* github */', dark: '/* github.dark */' });
  }
  assert.deepEqual(calls, [{ languages: ['java'], styles: ['github', 'github.dark'] }]);
  const { info } = await one(':source-highlighter: rouge\n:rouge-style: molokai\n\n[source,c]\n----\nx\n----', {}, more);
  assert.deepEqual(info.highlightCss, { light: '/* molokai */', dark: null });
  assert.doesNotMatch((await one('[source,java]\n----\nclass\n----', {}, more)).body, /rouge/);
  const without = await one(':source-highlighter: rouge\n\n[source,java]\n----\nclass\n----');
  assert.match(without.body, />class</);
});
