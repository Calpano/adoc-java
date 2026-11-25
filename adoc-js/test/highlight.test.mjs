import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

createRequire(import.meta.url)(fileURLToPath(new URL('../target/js/adoc.js', import.meta.url)));
const { createHighlighter } = await import('../target/js/highlight.mjs');
const { adoc } = globalThis;
const highlighter = await createHighlighter();
const convert = (source, options) => adoc.convert(source, { safe: 'safe', highlighter, ...options });
const strip = html => {
  const kept = [];
  return html.replace(/<span\b[^>]*>|<\/span>/g, tag => {
    const keep = tag === '</span>' ? kept.length === 0 || kept.pop()
      : !/^<span class="(?!hll|eop)[a-z0-9]{1,3}">$|^<span style="[^"]*">$/.test(tag);
    if (tag !== '</span>') kept.push(keep);
    return keep ? tag : '';
  }).replaceAll('\n</code></pre>', '</code></pre>');
};

test('all but the tokens is as with Rouge', () => {
  const cases = JSON.parse(readFileSync(new URL('../../upstream/asciidoctor/highlight.json', import.meta.url), 'utf8'));
  assert.equal(cases.length, 200);
  for (const it of cases) {
    assert.equal(strip(convert(it.input)), strip(it.main), it.input);
    assert.equal(strip(convert(it.input, { version: '2.0' })), strip(it.release), it.input);
  }
});

test('tokens', () => {
  assert.match(convert(':source-highlighter: rouge\n\n[source,java]\n----\nint x = 1; // c\n----'),
    /<span class="kt">int<\/span> x <span class="o">=<\/span> <span class="mi">1<\/span><span class="p">;<\/span> <span class="c1">\/\/ c<\/span>/);
  assert.deepEqual(highlighter.tokens('a\n', 'nope'), [[null, 'a'], []]);
});

test('the style is in the page, and an untrusted document has no say', () => {
  const source = ':source-highlighter: rouge\n:rouge-style: monokai\n\n[source,java]\n----\nint x;\n----';
  assert.match(convert(source, { standalone: true }), /<style>\npre.rouge table td/);
  assert.doesNotMatch(convert(source, { safe: 'secure' }), /rouge/);
});

test('only some languages, read otherwise', async () => {
  const read = [];
  const some = await createHighlighter({
    languages: ['json'], styles: ['github'],
    read: (name, binary) => { read.push(name); return readFileSync(new URL('../target/js/' + name, import.meta.url), binary ? undefined : 'utf8'); },
  });
  assert.deepEqual(read, ['languages.tsv', 'grammars/json.json', 'styles/github.css']);
  assert.deepEqual(some.tokens('{"a": 1}', 'json')[0].filter((it, i) => i % 2 === 0), ['p', 'nl', 'p', null, 'mi', 'p']);
  assert.deepEqual(some.tokens('int x;', 'java'), [[null, 'int x;']]);
});
