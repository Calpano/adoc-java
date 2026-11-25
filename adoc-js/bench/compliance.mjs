// How much of what Asciidoctor (Ruby) writes for the corpus an engine writes too:
//   node compliance.mjs ENGINE [main|release] [--show N]
// The corpus is ../../upstream/asciidoctor; see there how it was made.
import { readdirSync, readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { ENGINES } from './engines.mjs';

process.env.SOURCE_DATE_EPOCH = '0';
process.env.TZ = 'UTC';
process.env.HOME = '/home/user';
const [name, version = 'main', , show = '0'] = process.argv.slice(2);
// Where else to find what is expected: one JSON object per line, in the order of the corpus.
const other = process.env.EXPECTED ? readFileSync(process.env.EXPECTED, 'utf8').trim().split('\n').map(it => JSON.parse(it)) : null;
const engine = await ENGINES[name]();
const upstream = fileURLToPath(new URL('../../upstream/asciidoctor', import.meta.url));
// Which program it was is no difference.
const named = html => html.replace(/(content="|Generator: )Asciidoctor(?:\.js)? [\w.-]+/g, '$1Asciidoctor');
const text = html => html.replace(/<(style|script)\b.*?<\/\1>/gs, ' ').replace(/<[^>]*>/gs, ' ').replace(/\s+/g, ' ').trim();
const cases = readdirSync(upstream + '/corpus').sort().flatMap(file =>
  JSON.parse(readFileSync(`${upstream}/corpus/${file}`, 'utf8')).map(it => ({ ...it, group: file.replace('.json', '') })))
  .map((it, index) => ({ ...it, index }));
const pick = (it, format, what) => {
  if (other) {
    const own = other[it.index][format === 'html' ? (what ? 'log' : 'html') : what ? `${format}-log` : format];
    return what || !own ? own : own.split('\n');
  }
  const key = (v) => format === 'html' ? (what ? `${v}-log` : v) : what ? `${format}-${v}-log` : v === 'main' ? format : `${format}-${v}`;
  let value = it[key(version)];
  if (value === undefined && version !== 'main') value = it[key('main')];
  // What is logged does not depend on the format, unless it is said.
  if (value === undefined && what) value = it[`${version}-log`] ?? it['main-log'];
  return value;
};
const result = {};
let shown = 0;
for (const format of ['html', 'docbook', 'manpage']) {
  const row = result[format] = { cases: 0, same: 0, sameText: 0, sameLog: 0, crashed: 0 };
  if (!engine.formats.includes(format)) continue;
  for (const it of cases) {
    const expected = pick(it, format, false);
    if (!Array.isArray(expected)) continue;
    row.cases++;
    const o = it.options ?? {};
    const page = !!(o.standalone || o.header_footer);
    const attributes = { ...(o.attributes ?? {}) };
    if (page && !Object.keys(attributes).some(k => k.startsWith('linkcss'))) attributes.linkcss = '';
    let html;
    try {
      html = await engine.convert(it.source.join('\n'), {
        attributes, safe: o.safe ?? 20, standalone: page, baseDir: `${upstream}/${it.dir ?? '.'}`.replace(/\/\.$/, ''),
        doctype: o.doctype, backend: format === 'docbook' ? 'docbook5' : format === 'manpage' ? 'manpage' : o.backend,
      });
    } catch (e) {
      row.crashed++;
      if (shown++ < +show) console.log('CRASH', it.group, it.name, String(e.stack ?? e).slice(0, 600));
      continue;
    }
    const a = named(String(html ?? '').trim()), b = named(expected.join('\n').trim());
    if (a === b) row.same++;
    else if (shown++ < +show && (!process.env.FORMAT || format === process.env.FORMAT)) console.log("----", format, it.group, it.name, JSON.stringify(o), '\n' + it.source.join('\n') + '\n-- expected\n' + b + '\n-- actual\n' + a);
    if (format === 'html' && text(a) === text(b)) row.sameText++;
    const log = engine.log().map(m => m.replaceAll(upstream, '{base}'));
    if (JSON.stringify(log) === JSON.stringify(pick(it, format, true) ?? [])) row.sameLog++;
    else if (a === b && shown++ < +show) console.log('LOG', format, it.group, it.name, log, pick(it, format, true));
  }
}
console.log(JSON.stringify({ engine: engine.name, version, ...result }));
