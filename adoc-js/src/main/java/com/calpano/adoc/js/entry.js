/** The JavaScript entry: publishes globalThis.adoc. Names are quoted, so that Closure keeps them. */
goog.module('adocjs.entry');

const Adoc = goog.require('adocjs.Adoc');

const SAFE = {'unsafe': 0, 'safe': 1, 'server': 10, 'secure': 20};
const number = it => it === undefined || it === null ? NaN : +it;
const text = it => it === undefined || it === null ? null : String(it);

/**
 * Converts AsciiDoc, as Asciidoctor does.
 *
 * Options: attributes (an object), safe ('unsafe', 'safe', 'server' or 'secure', which is the default, or a level),
 * standalone, baseDir, doctype, backend, now and modified (milliseconds), version ('main', '2.0' or 'next'), and
 * log, a function that is given a severity, a location and a text.
 */
function convert(source, options) {
  const o = options || {};
  const attributes = [];
  const given = o['attributes'] || {};
  for (const name of Object.keys(given)) {
    const value = given[name];
    attributes.push(name, value === true ? '' : value === false ? '\0false' : text(value));
  }
  const safe = o['safe'] === undefined ? 20 : typeof o['safe'] === 'number' ? o['safe'] : SAFE[o['safe']];
  return Adoc.convert(String(source), attributes, safe, !!o['standalone'], text(o['baseDir']), text(o['doctype']),
      text(o['backend']), number(o['now']), number(o['modified']), o['version'] || 'main', o['log'] || null);
}

globalThis['adoc'] = {'convert': convert};
