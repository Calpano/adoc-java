/** The entry with Portable Text: adds it to what entry.js publishes. */
goog.module('adocjs.portableText');

const Adoc = goog.require('adocjs.Adoc');
const PortableTextApi = goog.require('adocjs.PortableTextApi');
const {arguments_} = goog.require('adocjs.entry');

const text = it => it === undefined || it === null ? null : String(it);
const json = it => it === undefined || it === null ? null : JSON.stringify(it);
const listener = it => it ? text => it(JSON.parse(text)) : null;
const reading = o => [json(o['schema']), o['keyGenerator'] || null, o['inlineHtml'] || 'object', o['typography'] || 'source'];
const asciidoctor = o => Adoc.options(...arguments_(o['asciidoctor'] || {}));

/**
 * AsciiDoc to Portable Text.
 *
 * Options: schema (as defineSchema of @portabletext/schema has it), keyGenerator, inlineHtml ('object', 'skip' or
 * 'text'), typography ('source' or 'unicode'), onDegradation, which is told once what got lost, when something did,
 * and asciidoctor, the options of convert.
 */
function toPortableText(source, options) {
  const o = options || {};
  const [schema, keys, html, typography] = reading(o);
  return JSON.parse(PortableTextApi.read(String(source), schema, keys, html, typography, listener(o['onDegradation']),
      asciidoctor(o)));
}

/**
 * Portable Text to AsciiDoc.
 *
 * Options: schema, types, styles, marks, listItem (functions by name), unknownType, hardBreak, and onDegradation.
 * A function is given an object: value, children (as AsciiDoc), isInline, renderNodes(nodes), text, depth and index,
 * as far as there are.
 */
function fromPortableText(nodes, options) {
  const o = options || {};
  const functions = {'type': o['types'] || {}, 'style': o['styles'] || {}, 'mark': o['marks'] || {},
    'listItem': o['listItem'] || {}, 'unknownType': o['unknownType'] ? {'': o['unknownType']} : {}};
  const names = [];
  for (const kind of Object.keys(functions)) {
    Object.keys(functions[kind]).forEach(name => names.push(kind, name));
  }
  const render = (kind, name, data, nested) => {
    const given = JSON.parse(data);
    given['renderNodes'] = it => nested(JSON.stringify(it || []));
    return String(functions[kind][name](given));
  };
  return PortableTextApi.write(JSON.stringify(nodes), json(o['schema']), names, render, text(o['hardBreak']),
      listener(o['onDegradation']));
}

/**
 * The stored Portable Text after its AsciiDoc, as fromPortableText wrote it, was edited: what is the same keeps its
 * keys and what AsciiDoc does not show. Options: those of toPortableText, and onReconciliation.
 */
function editPortableText(stored, source, options) {
  const o = options || {};
  const [schema, keys, html, typography] = reading(o);
  return JSON.parse(PortableTextApi.edit(JSON.stringify(stored), String(source), schema, keys, html, typography,
      asciidoctor(o), listener(o['onReconciliation'])));
}

Object.assign(globalThis['adoc'], {
  'toPortableText': toPortableText,
  'fromPortableText': fromPortableText,
  'editPortableText': editPortableText,
  'portableText': {
    'schema': () => JSON.parse(PortableTextApi.defaultSchema()),
    'validate': (nodes, schema) => JSON.parse(PortableTextApi.validate(JSON.stringify(nodes), json(schema))),
    'toPlainText': nodes => PortableTextApi.toPlainText(JSON.stringify(nodes)),
  },
});
