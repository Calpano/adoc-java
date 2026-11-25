// CPU and memory of one engine, in a process of its own:
//   node --expose-gc bench.mjs ENGINE WORKLOAD [SECONDS]
// WORKLOAD is "corpus", the documents of Asciidoctor's tests; "book", one long document made of this project's own;
// "hello", a line; or a file with {"source": ...} on each line. Prints one line of JSON.
import { PerformanceObserver } from 'node:perf_hooks';

const [name, workload, seconds = '8'] = process.argv.slice(2);
const { ENGINES } = await import('./engines.mjs');
const { documents } = await import('./workloads.mjs');

const sources = documents(workload);
const characters = sources.reduce((sum, it) => sum + it.length, 0);
const options = { safe: 20, standalone: false, attributes: {} };
let gcTime = 0;
new PerformanceObserver(list => list.getEntries().forEach(it => { gcTime += it.duration; })).observe({ entryTypes: ['gc'] });
const heap = () => { globalThis.gc(); globalThis.gc(); return process.memoryUsage().heapUsed; };

const heapBefore = heap();
let at = performance.now();
const engine = await ENGINES[name]();
const load = performance.now() - at;
at = performance.now();
await engine.convert('Hello *world*!', options, true);
const first = performance.now() - at;
const heapLoaded = heap() - heapBefore;

const passes = [];
let length = 0;
const cpu = process.cpuUsage();
const start = performance.now();
gcTime = 0;
while (performance.now() - start < seconds * 1000 || passes.length < 3) {
  const from = performance.now();
  length = 0;
  for (const source of sources) {
    length += (await engine.convert(source, options, true)).length;
  }
  passes.push(performance.now() - from);
}
await new Promise(resolve => setTimeout(resolve, 10));
const elapsed = performance.now() - start;
const used = process.cpuUsage(cpu);
const best = passes.reduce((a, b) => Math.min(a, b));
// What a pass allocates, seen as how the heap grows without a collection in between, is not to be had; what is
// left of it after one is.
console.log(JSON.stringify({
  engine: engine.name, workload, documents: sources.length, characters, html: length,
  loadMs: +load.toFixed(1), firstMs: +first.toFixed(1),
  coldMBs: +(characters / passes[0] / 1000).toFixed(2), bestMBs: +(characters / best / 1000).toFixed(2),
  passes: passes.length, cpuPerPassMs: +((used.user + used.system) / 1000 / passes.length).toFixed(1),
  cpuPerWall: +((used.user + used.system) / 1000 / elapsed).toFixed(2), gcShare: +(gcTime / elapsed).toFixed(3),
  heapLoadedMB: +(heapLoaded / 1e6).toFixed(1), heapAfterMB: +((heap() - heapBefore) / 1e6).toFixed(1),
  peakRssMB: +(process.resourceUsage().maxRSS / 1024).toFixed(0),
}));
