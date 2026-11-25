// How many documents an engine converts as Asciidoctor (Ruby) does, of any documents:
//   node documents.mjs ENGINE DOCUMENTS EXPECTED [--show N]
// DOCUMENTS has {"source": ...} on each line, and EXPECTED {"html": ...}, embedded and at secure, with the clock at 0.
import { readFileSync } from 'node:fs';
import { ENGINES } from './engines.mjs';

process.env.SOURCE_DATE_EPOCH = '0';
process.env.TZ = 'UTC';
const [name, documents, expected, , show = '0'] = process.argv.slice(2);
const engine = await ENGINES[name]();
const read = file => readFileSync(file, 'utf8').trimEnd().split('\n').map(it => JSON.parse(it));
const sources = read(documents), htmls = read(expected);
const result = { documents: 0, same: 0, crashed: 0 };
for (let i = 0; i < sources.length; i++) {
  if (htmls[i].html === null) continue;
  result.documents++;
  let html;
  try {
    html = await engine.convert(sources[i].source, { safe: 20, standalone: false, attributes: {} }, true);
  } catch (e) {
    result.crashed++;
    if (result.crashed <= +show) console.log('CRASH', i, String(e.stack ?? e).slice(0, 500));
    continue;
  }
  if (html === htmls[i].html) result.same++;
  else if (result.documents - result.same - result.crashed <= +show) {
    const a = htmls[i].html.split('\n'), b = String(html).split('\n');
    const at = a.findIndex((l, k) => l !== b[k]);
    console.log('DIFF', i, at, '\n-', a.slice(at, at + 2).join('\n  ').slice(0, 300), '\n+', b.slice(at, at + 2).join('\n  ').slice(0, 300));
  }
}
console.log(JSON.stringify({ engine: engine.name, ...result }));
