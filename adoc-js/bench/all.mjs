// All of the benchmark: node all.mjs [WORKLOAD...]. Three runs of each, of which the one in the middle is told.
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const bench = fileURLToPath(new URL('bench.mjs', import.meta.url));
const workloads = process.argv.length > 2 ? process.argv.slice(2) : ['hello', 'corpus', 'book'];
const engines = ['adoc', 'asciidoctor4', 'asciidoctor3'];
const run = (engine, workload, ...flags) => {
  const out = execFileSync(process.execPath, ['--expose-gc', ...flags, bench, engine, workload, '5'],
    { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] });
  return JSON.parse(out.trim().split('\n').pop());
};
const once = (engine, workload, ...flags) => execFileSync(process.execPath,
  [...flags, fileURLToPath(new URL('once.mjs', import.meta.url)), engine, workload],
  { encoding: 'utf8', maxBuffer: 1 << 28, stdio: ['ignore', 'pipe', 'ignore'] });
const fits = (engine, workload, size) => {
  try {
    execFileSync(process.execPath, ['--expose-gc', `--max-old-space-size=${size}`, bench, engine, workload, '1'],
      { stdio: 'ignore', timeout: 120000 });
    return true;
  } catch (e) {
    return false;
  }
};
for (const workload of workloads) {
  for (const engine of engines) {
    const runs = [1, 2, 3].map(() => run(engine, workload)).sort((a, b) => a.bestMBs - b.bestMBs);
    const result = runs[1];
    // The least old space, in steps of four megabytes, with which it gets through.
    let low = 4, high = 256;
    while (high - low > 4) {
      const middle = Math.floor((low + high) / 8) * 4;
      if (fits(engine, workload, middle)) high = middle; else low = middle;
    }
    const rssOnce = [1, 2, 3].map(() => +once(engine, workload).match(/RSS (\d+)/)[1]).sort((a, b) => a - b)[1];
    // Each collection is a whole one here, so what is left is what is needed.
    const trace = once(engine, workload, '--gc-global', '--max-semi-space-size=1', '--trace-gc');
    let live = 0, allocated = 0, last = 0;
    for (const [, before, after] of trace.matchAll(/ ([\d.]+) \([\d.]+\) -> ([\d.]+) \([\d.]+\) MB/g)) {
      live = Math.max(live, +after);
      allocated += before - last;
      last = +after;
    }
    console.log(JSON.stringify({ ...result, leastOldSpaceMB: high, rssOnceMB: rssOnce, peakLiveMB: live,
      allocatedMB: Math.round(allocated) }));
  }
}
