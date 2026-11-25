import { test } from 'node:test';
import assert from 'node:assert/strict';
import { documentAttributes, exportName, isAsciiDoc, isSourceType, matchPatterns, origin } from '../src/lib/urls.js';

test('which addresses are AsciiDoc', () => {
  for (const url of ['https://x.org/a.adoc', 'http://x.org/a.asciidoc?raw=1', 'file:///C:/d/a.adoc', 'https://x.org/a.adoc#part',
    'https://x.org/a.adoc.txt', 'https://x.org/A.ADOC', 'https://x.org/view?file=a.adoc']) {
    assert.ok(isAsciiDoc(url), url);
  }
  for (const url of ['https://x.org/a.md', 'https://x.org/adoc', 'https://x.org/a.adocx', 'https://x.org/#a.adoc', 'ftp://x.org/a.adoc',
    'chrome://a.adoc', 'javascript:a.adoc', 'nonsense', 'https://a.adoc/']) {
    assert.ok(!isAsciiDoc(url), url);
  }
});

test('extensions that have to be allowed', () => {
  for (const [extension, setting] of [['ad', 'allowAd'], ['asc', 'allowAsc'], ['txt', 'allowTxt']]) {
    const url = `https://x.org/a.${extension}`;
    assert.ok(!isAsciiDoc(url, {}), url);
    assert.ok(isAsciiDoc(url, { [setting]: true }), url);
  }
  assert.ok(!isAsciiDoc('https://x.org/a.ascii', { allowAsc: true }));
});

test('the patterns of the manifest match what is AsciiDoc', () => {
  // As Chrome matches them: the path with the query, and * for anything.
  const matches = (pattern, url) => {
    const [, scheme, , path] = /^(\*|file):\/\/(\*)(\/.*)$/.exec(pattern);
    const parsed = new URL(url);
    return (scheme === '*' ? /^https?:$/ : /^file:$/).test(parsed.protocol)
      && new RegExp('^' + path.replace(/[.?]/g, '\\$&').replace(/\*/g, '.*') + '$').test(parsed.pathname + parsed.search);
  };
  for (const url of ['https://x.org/a.adoc', 'http://x.org/b/a.asciidoc?raw=1', 'file:///d/a.adoc', 'https://x.org/a.txt', 'file:///a.ad']) {
    assert.ok(matchPatterns().some(it => matches(it, url)), url);
  }
  assert.ok(!matchPatterns().some(it => matches(it, 'https://x.org/a.html')));
});

test('which types are source', () => {
  for (const type of ['text/plain', 'text/plain; charset=utf-8', 'text/asciidoc', 'text/x-asciidoc', '', undefined, 'application/octet-stream']) {
    assert.ok(isSourceType(type), type);
  }
  for (const type of ['text/html', 'TEXT/HTML; charset=utf-8', 'application/xhtml+xml', 'image/png', 'text/xml', 'application/pdf']) {
    assert.ok(!isSourceType(type), type);
  }
});

test('what a document is called', () => {
  assert.deepEqual(documentAttributes('https://x.org/d/My%20doc.v2.adoc?a=b/c#part'), {
    docname: 'My doc.v2', docfilesuffix: '.adoc', outfilesuffix: '.adoc',
  });
  assert.equal(documentAttributes('file:///d/a.asciidoc').outfilesuffix, '.asciidoc');
  assert.equal(documentAttributes('file:///d/a.adoc.toString').outfilesuffix, '.adoc');
  assert.equal(exportName('https://x.org/d/a%20b.adoc?x=y'), 'a b.html');
  assert.equal(exportName('https://x.org/'), 'document.html');
  assert.equal(origin('file:///a/b'), 'file://');
  assert.equal(origin('http://x.org:80/a'), 'http://x.org');
});
