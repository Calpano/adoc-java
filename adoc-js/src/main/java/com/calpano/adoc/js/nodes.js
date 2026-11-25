/** Nodes as JavaScript sees them, with the names of Asciidoctor.js. */
goog.module('adocjs.nodes');

const Views = goog.require('adocjs.Views');

const views = new WeakMap();
const natives = new WeakMap();

const flat = attributes => {
  const result = [];
  for (const name of Object.keys(attributes || {})) {
    const value = attributes[name];
    result.push(name, value === undefined || value === null ? null : value === true ? '' : typeof value === 'number' ? String(value) : value);
  }
  return result;
};

const object = attributes => {
  const result = {};
  for (let i = 0; i < attributes.length; i += 2) {
    result[attributes[i]] = attributes[i + 1];
  }
  return result;
};

const lines = source => source === undefined || source === null ? []
    : Array.isArray(source) ? source.map(String) : String(source).split('\n');
const unwrap = view => view ? natives.get(view) : null;
const undef = value => value === null ? undefined : value;

/** @param {Object} node @param {Object} methods */
function view(node, methods) {
  const made = Object.create(methods);
  natives.set(made, node);
  views.set(node, made);
  return made;
}

/** The view of a node, the same each time. */
function wrap(node) {
  if (!node) {
    return undefined;
  }
  const known = views.get(node);
  return known || view(node, PROTOTYPES[Views.kind(node)]);
}

const n = it => natives.get(it);

const NODE = {
  'getContext': function() { return Views.context(n(this)); },
  'getNodeName': function() { return Views.context(n(this)); },
  'getParent': function() { return wrap(Views.parent(n(this))); },
  'getDocument': function() { return wrap(Views.document(n(this))); },
  'getId': function() { return undef(Views.id(n(this))); },
  'setId': function(id) { Views.setId(n(this), id); },
  'getRole': function() { return undef(Views.role(n(this))); },
  'getRoles': function() { return (Views.role(n(this)) || '').split(' ').filter(it => it); },
  'getAttribute': function(name, fallback, inherit) {
    const value = Views.attribute(n(this), name, inherit ? inherit === true ? name : inherit : null);
    return value === null || value === undefined ? fallback : value;
  },
  'getAttributes': function() { return object(Views.attributes(n(this))); },
  'hasAttribute': function(name) { return Views.hasAttribute(n(this), name); },
  'setAttribute': function(name, value) { Views.setAttribute(n(this), name, value); },
  'removeAttribute': function(name) { Views.removeAttribute(n(this), name); },
  'isOption': function(name) { return Views.option(n(this), name); },
  'hasOption': function(name) { return Views.option(n(this), name); },
  'applySubstitutions': function(text, subs) { return Views.applySubs(n(this), text, subs ? [].concat(subs) : null); },
  'getImageUri': function(target, key) { return Views.imageUri(n(this), target, key || 'imagesdir'); },
  'normalizeSystemPath': function(target, start) { return Views.systemPath(n(this), target, start || null); },
  'convert': function() { return Views.convert(n(this)); },
  'isBlock': function() { return Views.kind(n(this)) !== 'inline'; },
  'isInline': function() { return Views.kind(n(this)) === 'inline'; },
};

const BLOCK = Object.assign(Object.create(null), NODE, {
  'getStyle': function() { return undef(Views.style(n(this))); },
  'setStyle': function(style) { Views.setStyle(n(this), style); },
  'getLevel': function() { return Views.level(n(this)); },
  'getTitle': function() { return undef(Views.title(n(this))); },
  'getCaptionedTitle': function() { return Views.captionedTitle(n(this)); },
  'setTitle': function(title) { Views.setTitle(n(this), title); },
  'hasTitle': function() { return Views.hasTitle(n(this)); },
  'getSource': function() { return Views.lines(n(this)).join('\n'); },
  'getSourceLines': function() { return Views.lines(n(this)); },
  'getContent': function() { return Views.content(n(this)); },
  'getBlocks': function() { return Views.blocks(n(this)).map(wrap); },
  'hasBlocks': function() { return Views.blocks(n(this)).length > 0; },
  'append': function(child) { Views.append(n(this), unwrap(child)); return this; },
  'replaceBlock': function(at, child) { Views.replace(n(this), at, unwrap(child)); },
  'removeBlock': function(at) { Views.remove(n(this), at); },
  'getSections': function() { return Views.sections(n(this)).map(wrap); },
  'findBy': function(selector, filter) {
    const it = selector || {};
    const found = [];
    const walk = block => {
      if ((!it['context'] || block['getContext']() === it['context']) && (!it['style'] || block['getStyle']() === it['style'])
          && (!it['role'] || block['getRoles']().includes(it['role'])) && (!it['id'] || block['getId']() === it['id'])
          && (!filter || filter(block))) {
        found.push(block);
      }
      block['getBlocks']().forEach(walk);
    };
    walk(this);
    return found;
  },
});

const LIST_ITEM = Object.assign(Object.create(null), BLOCK, {
  'getText': function() { return Views.itemText(n(this)); },
  'setText': function(text) { Views.setItemText(n(this), text); },
});

const LIST = Object.assign(Object.create(null), BLOCK, {
  'getItems': function() { return Views.blocks(n(this)).map(wrap); },
});

const DOCUMENT = Object.assign(Object.create(null), BLOCK, {
  'getBaseDir': function() { return Views.baseDir(n(this)); },
  'getBackend': function() { return Views.backend(n(this)); },
  'getDoctype': function() { return Views.doctype(n(this)); },
  'getSafe': function() { return Views.safe(n(this)); },
  'getDocumentTitle': function() { return undef(Views.doctitle(n(this))); },
  'getDoctitle': function() { return undef(Views.doctitle(n(this))); },
  'getTitle': function() { return undef(Views.doctitle(n(this))); },
  'setAttribute': function(name, value) {
    return undef(Views.setDocumentAttribute(n(this), name, value === undefined || value === null ? '' : String(value)));
  },
  'removeAttribute': function(name) { Views.deleteAttribute(n(this), name); },
  'counter': function(name, seed) { return Views.counter(n(this), name, seed === undefined ? null : String(seed)); },
  'getRef': function(id) { return wrap(Views.reference(n(this), id)); },
  'log': function(severity, text) { Views.log(n(this), severity.toUpperCase(), text); },
});

const INLINE = Object.assign(Object.create(null), NODE, {
  'getText': function() { return undef(Views.inlineText(n(this))); },
  'getType': function() { return undef(Views.inlineType(n(this))); },
  'getTarget': function() { return undef(Views.inlineTarget(n(this))); },
});

const READER = {
  'hasMoreLines': function() { return Views.hasMoreLines(n(this)); },
  'readLine': function() { return undef(Views.readLine(n(this))); },
  'peekLine': function() { return undef(Views.peekLine(n(this))); },
  'readLines': function() { return Views.readLines(n(this)); },
  'read': function() { return Views.readLines(n(this)).join('\n'); },
  'getLines': function() { return Views.readerLines(n(this)); },
  'setLines': function(replacement) { Views.setReaderLines(n(this), lines(replacement)); },
  'getString': function() { return Views.readerLines(n(this)).join('\n'); },
  'pushInclude': function(data, file, path, line, attributes) {
    Views.pushInclude(n(this), lines(data), file === undefined ? null : file, path === undefined ? null : path,
        line === undefined ? 1 : line, flat(attributes));
    return this;
  },
};

const PROTOTYPES = {
  'node': NODE, 'block': BLOCK, 'section': BLOCK, 'list': LIST, 'list_item': LIST_ITEM, 'document': DOCUMENT, 'inline': INLINE,
};

const reader = it => views.get(it) || view(it, READER);

exports = {wrap, unwrap, reader, flat, object, lines};
