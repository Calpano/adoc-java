// The documents of a workload; see bench.mjs.
import { readdirSync, readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../..', import.meta.url));

export function documents(workload) {
  if (workload === 'hello') return ['Hello *world*!'];
  if (workload === 'corpus') {
    return readdirSync(root + 'upstream/asciidoctor/corpus').sort().flatMap(file =>
      JSON.parse(readFileSync(`${root}upstream/asciidoctor/corpus/${file}`, 'utf8')).map(it => it.source.join('\n')));
  }
  if (workload === 'book') {
    const own = ['README.adoc', 'plan.adoc', ...readdirSync(root + 'docs').filter(it => it.endsWith('.adoc')).sort().map(it => 'docs/' + it)]
      .map(file => readFileSync(root + file, 'utf8').replace(/^(=+ )/gm, '=$1'));
    const all = own.join('\n\n');
    return ['= Book\n:toc:\n\n' + Array.from({ length: Math.ceil(1.5e6 / all.length) }, () => all).join('\n\n')];
  }
  return readFileSync(workload, 'utf8').trimEnd().split('\n').map(it => JSON.parse(it).source);
}
