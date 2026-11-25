/** The JavaScript entry: publishes globalThis.adoc. Names are quoted, so that Closure keeps them. */
goog.module('adocjs.entry');

const Adoc = goog.require('adocjs.Adoc');
const Registry = goog.require('adocjs.Registry');
const {Extensions} = goog.require('adocjs.registry');

const SAFE = {'unsafe': 0, 'safe': 1, 'server': 10, 'secure': 20};
const number = it => it === undefined || it === null ? NaN : +it;
const text = it => it === undefined || it === null ? null : String(it);

/**
 * Converts AsciiDoc, as Asciidoctor does.
 *
 * Options: attributes (an object), safe ('unsafe', 'safe', 'server' or 'secure', which is the default, or a level),
 * standalone, baseDir, doctype, backend, now and modified (milliseconds), version ('main', '2.0' or 'next'), and
 * log, a function that is given a severity, a location and a text; and extensions, highlighter and diagrams.
 *
 * extensions is what create() has made, or a function or an array of functions that are given one. highlighter has
 * tokens(source, language) and stylesheet(style). diagrams is true, or has functions by type that draw.
 */
function convert(source, options) {
  return Adoc.convert(String(source), ...arguments_(options || {}));
}

/** What an object of options is for Java. */
function arguments_(o) {
  const attributes = [];
  const given = o['attributes'] || {};
  for (const name of Object.keys(given)) {
    const value = given[name];
    attributes.push(name, value === true ? '' : value === false ? '\0false' : text(value));
  }
  let extensions = o['extensions'] instanceof Extensions ? o['extensions'] : null;
  if (!extensions && (o['extensions'] || o['highlighter'] || o['diagrams'])) {
    extensions = new Extensions();
    [].concat(o['extensions'] || []).forEach(it => extensions['register'](it));
    if (o['highlighter']) {
      extensions['highlighter'](o['highlighter']);
    }
    if (o['diagrams']) {
      extensions['diagrams'](o['diagrams'] === true ? null : o['diagrams']);
    }
  }
  const safe = o['safe'] === undefined ? 20 : typeof o['safe'] === 'number' ? o['safe'] : SAFE[o['safe']];
  return [attributes, safe, !!o['standalone'], text(o['baseDir']), text(o['doctype']), text(o['backend']),
      number(o['now']), number(o['modified']), o['version'] || 'main', o['log'] || null,
      extensions ? extensions.registry : null];
}

globalThis['adoc'] = {
  'convert': convert,
  'Extensions': {'create': () => new Extensions()},
  'scopeKind': scopes => Registry.scopeKind(scopes),
};

exports = {arguments_};
