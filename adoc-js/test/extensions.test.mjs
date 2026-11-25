import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';

createRequire(import.meta.url)(fileURLToPath(new URL('../target/js/adoc.js', import.meta.url)));
const { adoc } = globalThis;
const convert = (source, extensions, options) => adoc.convert(source, { extensions, ...options });

test('a block, as a function and as an object', () => {
  const shout = function () {
    this.named('shout');
    this.onContext('paragraph');
    this.positionalAttributes('mark');
    this.process(function (parent, reader, attrs) {
      return this.createBlock(parent, 'paragraph', reader.getLines().map(l => l.toUpperCase() + (attrs.mark ?? '')), attrs);
    });
  };
  const expected = '<div class="paragraph">\n<p>HELLO <strong>YOU</strong>!</p>\n</div>';
  assert.equal(convert('[shout,!]\nhello *you*', r => r.block(shout)), expected);
  assert.equal(convert('[shout,!]\nhello *you*', r => r.block('shout', {
    onContext: 'paragraph', positionalAttributes: ['mark'],
    process(parent, reader, attrs) { return this.createParagraph(parent, reader.read().toUpperCase() + attrs.mark, attrs); },
  })), expected);
});

test('macros', () => {
  const extensions = [
    r => r.blockMacro('gist', function () {
      this.defaultAttributes({ theme: 'light' });
      this.positionalAttributes(['lang']);
      this.process((parent, target, attrs) => this.createPassBlock(parent, `<b>${target} ${attrs.lang} ${attrs.theme}</b>`, {}));
    }),
    r => r.inlineMacro('man', function () {
      this.process((parent, target, attrs) => this.createInline(parent, 'anchor', `${target}(${attrs[1]})`, { target: target + '.html' }));
    }),
    r => r.inlineMacro('label', function () {
      this.format('short');
      this.contentModel('text');
      this.process((parent, target) => this.createInlinePass(parent, `<i>${target}</i>`));
    }),
    r => r.inlineMacro('user', function () {
      this.match(/@(\w+)/);
      this.process((parent, target) => `<u>${target}</u>`);
    }),
  ];
  assert.equal(convert('gist::123[ruby]', extensions), '<b>123 ruby light</b>');
  assert.equal(convert('See man:ls[1], label:[x] and @jo.', extensions),
    '<div class="paragraph">\n<p>See <a href="ls.html">ls(1)</a>, <i>x</i> and <u>jo</u>.</p>\n</div>');
});

test('processors of the source, the tree, the output, docinfo and includes', () => {
  const html = convert('= T\n\n{{x}}\n\n== A\n\ninclude::mem:data[lines=1]\n', [
    r => r.preprocessor(function () {
      this.process((document, reader) => reader.setLines(reader.getLines().map(l => l.replace('{{x}}', 'ex'))));
    }),
    r => r.treeProcessor(function () {
      this.process(document => {
        assert.equal(document.getDocumentTitle(), 'T');
        const [section] = document.findBy({ context: 'section' });
        section.setTitle(section.getTitle() + '!');
        section.append(this.createListingBlock(section, 'code', { language: 'js', style: 'source' }));
        for (const p of document.findBy({ context: 'paragraph' })) p.setAttribute('role', 'r');
      });
    }),
    r => r.postprocessor({ process: (document, output) => output + '<!-- ' + document.getBackend() + ' -->' }),
    r => r.docinfoProcessor(function () { this.atLocation('head'); this.process(() => '<meta name="x">'); }),
    r => r.includeProcessor(function () {
      this.handles(target => target.startsWith('mem:'));
      this.process((document, reader, target, attrs) => reader.pushInclude(`from ${target} ${attrs.lines}`, target, target, 1, attrs));
    }),
  ], { standalone: true, safe: 'safe' });
  for (const part of ['<meta name="x">', '<div class="paragraph r">\n<p>ex</p>', '<h2 id="_a">A!</h2>', '<p>from mem:data 1</p>',
    '<code class="language-js" data-lang="js">code</code>', '<!-- html5 -->']) {
    assert.ok(html.includes(part), part);
  }
});

test('nodes', () => {
  const seen = {};
  convert('= T\n:a: 1\n\n.Title\n[#id.r1.r2%o,k=v]\n* one\n** two\n\n[NOTE]\nx\n', r => r.treeProcessor({
    process(document) {
      const [list] = document.findBy({ context: 'ulist' });
      const [item] = list.getItems();
      Object.assign(seen, {
        a: document.getAttribute('a'), none: list.getAttribute('a'), inherited: list.getAttribute('a', null, true),
        fallback: list.getAttribute('zz', 'f'), k: list.getAttribute('k'), id: list.getId(), roles: list.getRoles(),
        option: list.isOption('o'), title: list.getTitle(), text: item.getText(), parent: item.getParent() === list,
        document: item.getDocument() === document, count: document.findBy({ context: 'list_item' }).length,
        style: document.findBy({ context: 'admonition' })[0].getStyle(), ref: document.getRef('id') === list,
        counter: [document.counter('c'), document.counter('c')], subs: document.applySubstitutions('*b* <', ['specialcharacters', 'quotes']),
      });
      item.setText('changed');
      document.log('warn', 'hm');
    },
  }));
  assert.deepEqual(seen, {
    a: '1', none: undefined, inherited: '1', fallback: 'f', k: 'v', id: 'id', roles: ['r1', 'r2'], option: true, title: 'Title',
    text: 'one', parent: true, document: true, count: 2, style: 'NOTE', ref: true, counter: ['1', '2'],
    subs: '<strong>b</strong> &lt;',
  });
});

test('nested content, and what is wrong', () => {
  const html = convert('[box]\n--\n* a\n\nb\n--', r => r.block('box', {
    onContext: 'open',
    process(parent, reader) {
      const block = this.createExampleBlock(parent, [], {});
      return this.parseContent(block, reader.readLines());
    },
  }));
  assert.match(html, /class="exampleblock">[\s\S]*<li>\n<p>a<\/p>[\s\S]*<p>b<\/p>/);
  assert.throws(() => convert('', r => r.block('x', { })), /has no process/);
  assert.throws(() => convert('[x]\na', r => r.block('x', { process() { throw new Error('mine'); } })), /mine/);
});

test('a registry can be used again', () => {
  const extensions = adoc.Extensions.create();
  extensions.postprocessor({ process: (document, output) => output + '!' });
  assert.equal(adoc.convert('', { extensions }), '!');
  assert.equal(adoc.convert('', { extensions }), '!');
});

test('an include without a file', () => {
  const include = r => r.includeProcessor(function () {
    this.handles(target => target === 'x');
    this.process((document, reader) => reader.pushInclude(['*included*']));
  });
  assert.match(convert('include::x[]', include), /<strong>included<\/strong>/);
});
