import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import { mkdtempSync, readFileSync, rmSync, statSync, utimesSync, writeFileSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

createRequire(import.meta.url)(fileURLToPath(new URL('../target/js/adoc.js', import.meta.url)));
const { adoc } = globalThis;
const has = command => {
  try {
    execFileSync('/bin/sh', ['-c', `command -v ${command}`]);
    return true;
  } catch (e) {
    return false;
  }
};

function inDir(action) {
  const dir = mkdtempSync(join(tmpdir(), 'adoc-'));
  const log = [];
  const convert = (source, attributes, options) => adoc.convert(source, {
    safe: 'unsafe', baseDir: dir, diagrams: true, log: (severity, location, text) => log.push(`${severity} ${location} ${text}`),
    attributes: { outdir: join(dir, 'out'), imagesdir: 'img', ...attributes }, ...options,
  });
  try {
    action(convert, dir, log);
  } finally {
    rmSync(dir, { recursive: true });
  }
}

const SVG = '<svg xmlns="http://www.w3.org/2000/svg" width="40px" height="20px" viewBox="0 0 40 20"><text>x</text></svg>';

test('plantuml', { skip: !has('plantuml') }, () => inDir((convert, dir, log) => {
  assert.match(convert('.My diagram\n[plantuml,seq]\n----\nAlice -> Bob: hi\n----'),
    /<img src="img\/seq.png" alt="seq" width="\d+" height="\d+">\n<\/div>\n<div class="title">Figure 1. My diagram/);
  assert.equal(readFileSync(join(dir, 'out/img/seq.png')).subarray(1, 4).toString(), 'PNG');
  const at = statSync(join(dir, 'out/img/seq.png')).mtimeMs;
  convert('.My diagram\n[plantuml,seq]\n----\nAlice -> Bob: hi\n----');
  assert.equal(statSync(join(dir, 'out/img/seq.png')).mtimeMs, at, 'it is in the cache');
  assert.match(convert('[plantuml,format=svg]\n----\nclass A\n----'), /<img src="img\/diag-plantuml-md5-[0-9a-f]{32}.svg"/);
  assert.match(convert('[plantuml,format=txt]\n----\nA -> B\n----'), /<pre>[\s\S]*┌/);
  writeFileSync(join(dir, 'a.puml'), 'A -> B\n');
  assert.match(convert('plantuml::a.puml[format=svg]'), /src="img\/a.svg"/);
  assert.match(convert('see plantuml:a.puml[format=svg].'), /<span class="image"><img src="img\/a.svg"/);
  assert.match(convert('[salt]\n----\n{ [OK] }\n----'), /salt-md5/);
  assert.deepEqual(log, []);
  assert.match(convert('[plantuml]\n----\nnonsense here\n----'), /<pre>Failed to generate image: PlantUML image generation failed/);
  assert.match(log[0], /^ERROR .*Failed to generate image/);
}));

test('graphviz', { skip: !has('dot') }, () => inDir(convert => {
  assert.match(convert('[graphviz,g,svg]\n----\ndigraph { a -> b }\n----'), /<img src="img\/g.svg" alt="g" width="\d+" height="\d+">/);
}));

test('mermaid by mmdc, which is told what to do', () => inDir((convert, dir, log) => {
  // Stands for mmdc: writes what it was called with into the drawing.
  const mmdc = join(dir, 'mmdc.sh');
  writeFileSync(mmdc, `#!/bin/sh\nwhile [ $# -gt 0 ]; do case "$1" in -i) in="$2";; -o) out="$2";; esac; all="$all $1"; shift; done\n`
    + `printf '<svg width="40" height="20"><!--%s-->' "$all" > "$out"; cat "$in" >> "$out"; echo '</svg>' >> "$out"\n`, { mode: 0o755 });
  assert.match(convert('[mermaid,m,svg,theme=dark,scale=2,nooptimise-option=]\n----\ngraph TD; A-->B\n----', { mmdc }),
    /<img src="img\/m.svg" alt="m" width="40" height="20">/);
  const svg = readFileSync(join(dir, 'out/img/m.svg'), 'utf8');
  assert.match(svg, /graph TD; A-->B/);
  assert.deepEqual(log, []);
  assert.match(convert('[mermaid]\n----\na\n----', { mmdc: join(dir, 'gone'), }, {}),
    has('mmdc') ? /./ : /Could not find the &#39;mmdc&#39;|Could not find the 'mmdc' executable/);
}));

test('mermaid in the page', () => inDir((convert, dir, log) => {
  const page = convert('.T\n[mermaid#i,format=client]\n----\ngraph TD; A-->B\n----', {}, { standalone: true, safe: 'safe' });
  assert.match(page, /<div id="i" class="imageblock mermaid-diagram">\n<div class="content">\n<pre class="mermaid">\ngraph TD; A--&gt;B\n<\/pre>\n<\/div>\n<div class="title">T<\/div>/);
  assert.match(page, /<script type="module">\nimport mermaid from 'https:\/\/cdn.jsdelivr.net/);
  assert.match(convert('[mermaid]\n----\nx\n----', { 'mermaid-format': 'client', 'mermaid-url': './m.mjs' }, { standalone: true, safe: 'safe' }),
    /import mermaid from '.\/m.mjs'/);
  assert.doesNotMatch(convert('x', {}, { standalone: true }), /mermaid/);
}));

test('a Kroki server', () => inDir(convert => {
  const html = convert('[mermaid]\n----\ngraph TD; A-->B\n----', { 'kroki-server-url': 'https://kroki.example' });
  const [, encoded] = html.match(/<img src="https:\/\/kroki.example\/mermaid\/svg\/([\w-]+=*)" alt="Diagram">/);
  assert.equal(createRequire(import.meta.url)('node:zlib').inflateSync(Buffer.from(encoded, 'base64url')).toString(), 'graph TD; A-->B');
}));

test('functions that draw', () => inDir((convert, dir) => {
  const calls = [];
  const drawers = { mermaid: (code, format, type) => { calls.push([code, format, type]); return SVG; }, plantuml: () => null };
  assert.match(convert('[mermaid,m]\n----\na\n----', {}, { diagrams: drawers }), /src="img\/m.svg" alt="m" width="40" height="20"/);
  assert.deepEqual(calls, [['a', 'svg', 'mermaid']]);
  assert.match(convert('[plantuml]\n----\na\n----', {}, { diagrams: drawers }), /nothing was drawn/);
}));

test('what is included notices changes, and an untrusted document does not draw', () => inDir((convert, dir, log) => {
  let drawn = 0;
  const diagrams = { mermaid: () => { drawn++; return SVG; } };
  writeFileSync(join(dir, 'a.mmd'), 'a');
  convert('mermaid::a.mmd[]', {}, { diagrams });
  convert('mermaid::a.mmd[]', {}, { diagrams });
  assert.equal(drawn, 1);
  utimesSync(join(dir, 'a.mmd'), new Date(), new Date(Date.now() + 60000));
  convert('mermaid::a.mmd[]', {}, { diagrams });
  assert.equal(drawn, 2);
  assert.match(convert('[mermaid]\n----\na\n----', {}, { diagrams, safe: 'secure' }), /not trusted to draw/);
  assert.equal(drawn, 2);
}));
