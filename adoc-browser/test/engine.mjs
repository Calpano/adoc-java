/** adoc.js as it runs in a browser: without Node.js, and with the files of files.js. */
import { existsSync, readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import vm from 'node:vm';
import { PROCESS } from '../src/lib/files.js';
import { normalize } from '../src/lib/settings.js';
import { convert } from '../src/lib/convert.js';

const file = fileURLToPath(new URL('../../adoc-js/target/js/adoc.js', import.meta.url));
if (!existsSync(file)) {
  throw new Error('there is no adoc.js: run "mvn -Pjs -pl adoc-js -am package" first');
}
const context = vm.createContext({ process: PROCESS, TextDecoder, TextEncoder, btoa, atob, console });
vm.runInContext(readFileSync(file, 'utf8'), context);
delete context.process;

export const engine = context.adoc;

/** Converts a document of a site that is made of texts by address. */
export async function run(url, site, settings = {}, more = {}) {
  const fetched = [];
  const result = await convert({
    source: site[url], url, engine,
    settings: normalize(settings),
    features: { fontAwesome: true, emojis: { heart: '❤️' }, highlighting: null, styles: [], ...more.features },
    fetchFile: async (it, own) => {
      fetched.push([it, own]);
      return it in site ? new TextEncoder().encode(site[it]) : null;
    },
    ...more.options,
  });
  return { ...result, fetched, body: /<body[^]*<\/body>/.exec(result.html)[0] };
}
