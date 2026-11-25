import { test } from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, readFileSync, readdirSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { dirname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { asModule, emojisOf, joined, withoutFonts } from '../build.mjs';
import { icon } from '../icon.mjs';
import { isPlayer, isSafeLink, isSafeMedia } from '../src/page/sanitize.js';

const root = fileURLToPath(new URL('..', import.meta.url));
const dist = join(root, 'dist');
execFileSync(process.execPath, [join(root, 'build.mjs')]);
const read = name => readFileSync(join(dist, name), 'utf8');
const manifest = JSON.parse(read('manifest.json'));

test('the manifest is one of version 3, and all that it names is there', () => {
  assert.equal(manifest.manifest_version, 3);
  assert.match(manifest.version, /^\d+(\.\d+){0,3}$/);
  assert.ok(manifest.name.length <= 75 && manifest.description.length <= 132);
  const named = [...Object.values(manifest.icons), ...Object.values(manifest.action.default_icon), manifest.background.service_worker,
    manifest.options_ui.page, ...manifest.content_scripts.flatMap(it => it.js)];
  for (const file of named) {
    assert.ok(existsSync(join(dist, file)), file);
  }
  for (const pattern of [...manifest.host_permissions, ...manifest.content_scripts[0].matches]) {
    assert.match(pattern, /^(\*|https?):\/\/\*\/|^file:\/\/(\*)?\//, pattern);
  }
  assert.equal(manifest.web_accessible_resources, undefined, 'no page can tell that this is here');
  assert.doesNotMatch(manifest.content_security_policy.extension_pages, /unsafe-eval(?<!wasm-unsafe-eval)/);
  assert.doesNotMatch(manifest.content_security_policy.extension_pages, /script-src[^;]*https?:/);
});

test('what modules import is there, and nothing is imported from the network', () => {
  const seen = new Set();
  const visit = file => {
    if (seen.has(file)) {
      return;
    }
    seen.add(file);
    for (const [, from] of read(file).matchAll(/^import (?:[^'"\n]* from )?['"]([^'"]+)['"];$/gm)) {
      assert.match(from, /^\.\.?\//, `${file}: ${from}`);
      const target = normalize(join(dirname(file), from));
      assert.ok(existsSync(join(dist, target)), `${file}: ${target}`);
      visit(target);
    }
  };
  ['background.js', 'options.js', 'preview.js'].forEach(visit);
  assert.ok(seen.has('vendor/adoc.js') && seen.has('lib/convert.js'));
  for (const page of ['options.html', 'preview.html']) {
    for (const [, file] of read(page).matchAll(/(?:src|href)="([^"#]+)"/g)) {
      assert.ok(existsSync(join(dist, file)), `${page}: ${file}`);
    }
    assert.doesNotMatch(read(page), /<script(?![^>]*src=)|\son\w+=/, 'no scripts in the page');
  }
  execFileSync(process.execPath, ['--check', join(dist, 'content.js')]);
});

test('style sheets load nothing', () => {
  for (const file of readdirSync(join(dist, 'css'))) {
    assert.doesNotMatch(read(`css/${file}`).replace(/\/\*[^]*?\*\//g, ''), /@import|url\(/, file);
  }
  assert.equal(withoutFonts('a{}@font-face{src:url(x)}b{}'), 'a{}b{}');
});

test('joining modules', () => {
  const files = { 'a/x.js': 'export const A = 1;\n', 'b.js': "import { A } from './a/x.js';\nexport async function b() { return A; }\n" };
  assert.match(joined(['a/x.js', 'b.js'], it => files[it]), /\nconst A = 1;[^]*\nasync function b\(\)/);
  assert.throws(() => joined(['b.js'], it => files[it]), /does not come before/);
  assert.throws(() => joined(['a/x.js', 'c.js'], it => files[it] ?? 'function A() {}\n'), /A is in a\/x.js and c.js/);
  assert.throws(() => joined(['a.js'], () => 'export default 1;\n'), /export default/);
  assert.match(asModule('module.exports = 1'), /export default module.exports/);
});

test('emojis, and the icon', () => {
  assert.deepEqual(emojisOf("{\n emoji: '👍',\n names: ['+1', 'thumbsup'],\n}"), { '+1': '👍', thumbsup: '👍' });
  assert.equal(icon(16).readUInt32BE(16), 16);
});

test('which addresses are safe', () => {
  for (const url of ['a.adoc', '#x', '//x.org/', '/a:b', 'https://x.org', 'mailto:a@b', 'file:///a', 'a?b:c']) {
    assert.ok(isSafeLink(url), url);
  }
  for (const url of ['javascript:alert(1)', ' javascript:1', 'java\nscript:1', 'JaVaScRiPt:1', '\u0001javascript:1', 'data:text/html,x',
    'vbscript:x', 'blob:x', 'chrome://x', 'view-source:x', 'filesystem:x']) {
    assert.ok(!isSafeLink(url), JSON.stringify(url));
    assert.ok(!isSafeMedia(url), JSON.stringify(url));
  }
  assert.ok(isSafeMedia('data:image/png;base64,x') && !isSafeLink('data:image/png;base64,x'));
  assert.ok(isPlayer('https://www.youtube.com/embed/x') && !isPlayer('https://www.youtube.com.evil.example/x') && !isPlayer('x'));
});
