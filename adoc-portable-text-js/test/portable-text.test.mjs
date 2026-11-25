import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';
import '../target/js/adoc-portable-text.js';

const {adoc} = globalThis;

const counting = () => {
  let i = 0;
  return () => 'k' + i++;
};

test('the example of @portabletext/markdown, in AsciiDoc', () => {
  assert.deepEqual(adoc.toPortableText('= Hello *world*', {keyGenerator: counting()}), [{
    _type: 'block', _key: 'k2', style: 'h1', markDefs: [], children: [
      {_type: 'span', _key: 'k0', text: 'Hello ', marks: []},
      {_type: 'span', _key: 'k1', text: 'world', marks: ['strong']}],
  }]);
  const source = '= Hello World\n\nThis is *bold* and _italic_ text with a https://example.com[link].\n\n* First item\n* Second item';
  assert.equal(adoc.fromPortableText(adoc.toPortableText(source)), source);
});

test('all documents of the corpus come back as they were, and nothing is said to be lost', () => {
  const onDegradation = report => assert.fail(report.message);
  const withoutKeys = nodes => JSON.stringify(nodes, (name, it) => name === '_key' || name === 'marks' || name === 'markDefs' ? undefined : it);
  const corpus = new URL('../../upstream/asciidoctor/corpus/', import.meta.url);
  let count = 0;
  for (const file of fs.readdirSync(corpus)) {
    for (const {source} of JSON.parse(fs.readFileSync(new URL(file, corpus), 'utf8'))) {
      const nodes = adoc.toPortableText(source.join('\n'), {onDegradation});
      const back = adoc.toPortableText(adoc.fromPortableText(nodes, {onDegradation}));
      assert.equal(withoutKeys(back), withoutKeys(nodes), source.join('\n'));
      assert.deepEqual(adoc.portableText.validate(nodes), []);
      count++;
    }
  }
  assert.ok(count > 2000);
});

test('a schema, and what it does not have', () => {
  const reports = [];
  const schema = {styles: [{name: 'normal'}, {name: 'h1'}], decorators: [{name: 'strong'}], lists: [], annotations: [],
    blockObjects: [{name: 'code', fields: [{name: 'code', type: 'string'}]}], inlineObjects: []};
  const nodes = adoc.toPortableText('= A\n\n*b* _c_\n\n----\nd\n----', {schema, onDegradation: it => reports.push(it)});
  assert.deepEqual(nodes.map(it => it._type), ['block', 'block', 'code']);
  assert.equal(reports.length, 1);
  assert.deepEqual(reports[0].degradations.map(it => [it.type, it.snippet]), [['DECORATOR_DROPPED', 'c']]);
  assert.throws(() => adoc.toPortableText('_c_', {schema, onDegradation: it => {
    throw new Error(it.message);
  }}), /could not be converted without loss/);
  assert.ok(adoc.portableText.schema().blockObjects.some(it => it.name === 'table'));
});

test('functions that write AsciiDoc', () => {
  const block = {_type: 'block', style: 'lead', markDefs: [{_type: 'comment', _key: 'c', text: '?'}], children: [
    {_type: 'span', text: 'a', marks: ['c']}, {_type: 'chart', id: 7}]};
  const out = adoc.fromPortableText([block, {_type: 'box', content: [{...block, style: 'normal', children: [{_type: 'span', text: 'in', marks: []}]}]},
    {_type: 'other'}, {...block, style: 'normal', listItem: 'number', level: 1, children: [{_type: 'span', text: 'x', marks: []}]}], {
    types: {
      chart: ({value, isInline}) => `chart:${value.id}[${isInline}]`,
      box: ({value, renderNodes}) => `****\n${renderNodes(value.content)}\n****`,
    },
    styles: {lead: ({children}) => `[.big]\n${children}`},
    marks: {comment: ({value, children, text}) => `${children} (${value.text} ${text})`},
    listItem: {number: ({children, depth, index}) => `${depth}.${index} ${children}`},
    unknownType: ({value}) => `// ${value._type}`,
  });
  assert.equal(out, '[.big]\na (? a)chart:7[true]\n\n****\nin\n****\n\n// other\n\n1.1 x');
});

test('an edit keeps keys', () => {
  const stored = adoc.toPortableText('= A\n\nOne *two* three.\n\nFour.');
  const reports = [];
  const edited = adoc.editPortableText(stored, adoc.fromPortableText(stored).replace('three', 'words'),
      {onReconciliation: it => reports.push(it)});
  assert.deepEqual(edited.map(it => it._key), stored.map(it => it._key));
  assert.equal(adoc.portableText.toPlainText(edited), 'A\n\nOne two words.\n\nFour.');
  assert.equal(reports[0].matched, true);
});

test('typography, HTML and the options of AsciiDoc', () => {
  const text = (source, options) => adoc.portableText.toPlainText(adoc.toPortableText(source, options));
  assert.equal(text("don't"), "don't");
  assert.equal(text("don't", {typography: 'unicode'}), 'don’t');
  assert.equal(text('a +++<i>b</i>+++', {inlineHtml: 'text'}), 'a <i>b</i>');
  assert.equal(text('{v}', {asciidoctor: {attributes: {v: 'x'}}}), 'x');
});
