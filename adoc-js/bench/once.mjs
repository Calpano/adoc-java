// Converts a workload once, and tells the most resident memory, in MB: node once.mjs ENGINE WORKLOAD
import { ENGINES } from './engines.mjs';
import { documents } from './workloads.mjs';

const [name, workload] = process.argv.slice(2);
const engine = await ENGINES[name]();
for (const source of documents(workload)) {
  await engine.convert(source, { safe: 20, standalone: false, attributes: {} }, true);
}
console.log('RSS ' + Math.round(process.resourceUsage().maxRSS / 1024));
