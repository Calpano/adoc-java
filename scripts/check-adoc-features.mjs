// Checks that the overview of docs/adoc-features.adoc says what the triples of its features say.
// Usage: node scripts/check-adoc-features.mjs [path of ddot.it-js]   (default: ../ddot.it-js next to this repository)
import { readFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const ddot = resolve(process.argv[2] ?? join(root, '..', 'ddot.it-js'));
const { readAsciiDoc } = await import(pathToFileURL(join(ddot, 'dist', 'index.js')).href);
const text = readFileSync(join(root, 'docs', 'adoc-features.adoc'), 'utf8');

const values = new Map();
readAsciiDoc(text, ({ from, type, to }) => {
  if (from.startsWith('adoc:') && type.startsWith('in ')) {
    values.set(`${from.slice(5)} ${type}`, to);
  }
});

const SYMBOL = { yes: '✓', partly: '◐', no: '–', 'n/a': '' };
const overview = text.slice(text.indexOf('[[overview]]'), text.indexOf('[[vocabulary]]'));
const columns = [...overview.matchAll(/^\|(?!Feature|===)([^|<\n]+)$/gm)].map(it => `in ${it[1].trim()}`).slice(0, 8);
const problems = [];
let rows = 0;
for (const [, id, cells] of overview.matchAll(/^\|<<([\w-]+),[^>]*>> (.*)$/gm)) {
  rows++;
  cells.split('|').slice(1).map(it => it.trim()).forEach((shown, i) => {
    const value = values.get(`${id} ${columns[i]}`);
    if (value === undefined || (SYMBOL[value] ?? value) !== shown) {
      problems.push(`${id}, ${columns[i]}: the overview says "${shown}", the triples "${value}"`);
    }
  });
}
const features = new Set([...values.keys()].map(it => it.split(' ')[0]));
if (features.size !== rows) {
  problems.push(`${features.size} features have triples, and ${rows} are in the overview`);
}
console.log(problems.length ? problems.join('\n') : `${rows} features, ${columns.length} columns: the overview and the triples agree`);
process.exit(problems.length ? 1 : 0);
