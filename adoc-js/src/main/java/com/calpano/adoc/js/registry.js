/** Extensions as JavaScript writes them, in the way of Asciidoctor.js. */
goog.module('adocjs.registry');

const Registry = goog.require('adocjs.Registry');
const Views = goog.require('adocjs.Views');
const {wrap, unwrap, reader, flat, object, lines} = goog.require('adocjs.nodes');

const BLOCK_CONTEXTS = {'paragraphs': 'paragraph', 'listings': 'listing', 'literals': 'literal', 'examples': 'example'};
const strings = values => values.flat().map(String);

/** What a processor's definition is called on, and what its process is called on. */
function dsl(config) {
  const self = {
    'named': name => { config.name = name; return self; },
    'onContext': (...contexts) => { config.contexts = strings(contexts).map(it => BLOCK_CONTEXTS[it] || it); return self; },
    'onContexts': (...contexts) => self['onContext'](...contexts),
    'contentModel': model => { config.model = model; return self; },
    'parseContentAs': model => { config.model = model; return self; },
    'positionalAttributes': (...names) => { config.positional = strings(names); return self; },
    'positionAttributes': (...names) => { config.positional = strings(names); return self; },
    'defaultAttributes': values => { config.defaults = values; return self; },
    'format': format => { config.format = format; return self; },
    'match': pattern => { config.pattern = pattern; return self; },
    'atLocation': location => { config.location = location; return self; },
    'handles': handles => { config.handles = handles; return self; },
    'prepend': () => self,
    'process': process => { config.process = process; return self; },

    'createBlock': (parent, context, source, attributes, options) => wrap(Views.createBlock(unwrap(parent), context,
        lines(source), flat(attributes), options && options['content_model'] || null)),
    'createParagraph': (parent, source, attributes) => self['createBlock'](parent, 'paragraph', source, attributes),
    'createOpenBlock': (parent, source, attributes) => self['createBlock'](parent, 'open', source, attributes),
    'createExampleBlock': (parent, source, attributes) => self['createBlock'](parent, 'example', source, attributes),
    'createPassBlock': (parent, source, attributes) => self['createBlock'](parent, 'pass', source, attributes),
    'createListingBlock': (parent, source, attributes) => self['createBlock'](parent, 'listing', source, attributes),
    'createLiteralBlock': (parent, source, attributes) => self['createBlock'](parent, 'literal', source, attributes),
    'createImageBlock': (parent, attributes) => wrap(Views.createImage(unwrap(parent), flat(attributes))),
    'createSection': (parent, title, attributes) => wrap(Views.createSection(unwrap(parent), title, flat(attributes))),
    'createList': (parent, context) => wrap(Views.createList(unwrap(parent), context)),
    'createListItem': (list, text) => wrap(Views.createItem(unwrap(list), text === undefined ? null : text)),
    'createInline': (parent, context, text, options) => {
      const o = options || {};
      const attributes = flat(o['attributes']);
      if (context === 'image') {
        return wrap(Views.createInlineImage(unwrap(parent), o['target'], attributes));
      }
      if (context === 'anchor') {
        return wrap(Views.createLink(unwrap(parent), o['target'], text, attributes));
      }
      return wrap(Views.createQuoted(unwrap(parent), o['type'] || 'unquoted', text, attributes));
    },
    'createInlinePass': (parent, text, options) => wrap(Views.createQuoted(unwrap(parent), 'unquoted', text,
        flat(options && options['attributes']))),
    'createAnchor': (parent, text, options) => self['createInline'](parent, 'anchor', text, options),
    'parseContent': (parent, content) => wrap(Views.parse(unwrap(parent), lines(content))),
  };
  return self;
}

/** A definition is a function that is called on the above, or an object with the same properties. */
function define(kind, name, definition) {
  const config = {name, contexts: [], positional: [], defaults: {}, model: null};
  const self = dsl(config);
  if (typeof definition === 'function') {
    definition.call(self, self);
  } else {
    Object.keys(definition).forEach(it => {
      const value = definition[it];
      if (typeof self[it] === 'function') {
        self[it](value);
      } else if (it === 'name') {
        config.name = value;
      }
    });
  }
  if (!config.process) {
    throw new Error('the ' + kind + ' has no process');
  }
  return {config, self};
}

class Extensions {
  constructor() {
    this.registry = new Registry();
  }
}

const proto = Extensions.prototype;
const defaults = config => flat(config.defaults);

function registerBlock(method, kind) {
  proto[method] = function(name, definition) {
    const {config, self} = define(kind, definition === undefined ? null : name, definition === undefined ? name : definition);
    const run = (a, b, c) => unwrap(config.process.call(self, wrap(a), kind === 'block' ? reader(b) : b, object(c)));
    if (kind === 'block') {
      this.registry.block(config.name, run, config.contexts, config.model, config.positional, defaults(config));
    } else if (kind === 'block macro') {
      this.registry.blockMacro(config.name, run, config.model, config.positional, defaults(config));
    } else {
      const inline = (a, b, c) => {
        const result = config.process.call(self, wrap(a), b === null ? undefined : b, object(c));
        return unwrap(typeof result === 'string' ? self['createInlinePass'](wrap(a), result) : result);
      };
      this.registry.inlineMacro(config.name, inline, config.model, config.positional, defaults(config),
          config.format === 'short', config.pattern ? config.pattern.source || String(config.pattern) : null);
    }
    return this;
  };
}

registerBlock('block', 'block');
registerBlock('blockMacro', 'block macro');
registerBlock('inlineMacro', 'inline macro');

proto['preprocessor'] = function(definition) {
  const {config, self} = define('preprocessor', null, definition);
  this.registry.preprocessor((document, lines) => { config.process.call(self, wrap(document), reader(lines)); return null; });
  return this;
};

proto['treeProcessor'] = function(definition) {
  const {config, self} = define('tree processor', null, definition);
  this.registry.treeProcessor(document => { config.process.call(self, wrap(document)); return null; });
  return this;
};

proto['postprocessor'] = function(definition) {
  const {config, self} = define('postprocessor', null, definition);
  this.registry.postprocessor((document, output) => config.process.call(self, wrap(document), output));
  return this;
};

proto['docinfoProcessor'] = function(definition) {
  const {config, self} = define('docinfo processor', null, definition);
  this.registry.docinfo(config.location || 'head', document => {
    const result = config.process.call(self, wrap(document));
    return result === undefined ? null : result;
  });
  return this;
};

proto['includeProcessor'] = function(definition) {
  const {config, self} = define('include processor', null, definition);
  this.registry.include(target => !config.handles || !!config.handles.call(self, target),
      (both, target, attributes) => {
        config.process.call(self, wrap(both[0]), reader(both[1]), target, object(attributes));
        return null;
      });
  return this;
};

/** Diagrams: plantuml, salt, graphviz and mermaid; with functions that draw, by type, for those that have one. */
proto['diagrams'] = function(drawers) {
  this.registry.diagrams();
  for (const type of Object.keys(drawers || {})) {
    this.registry.drawer(type, drawers[type]);
  }
  return this;
};

/** A highlighter, with tokens(source, language) and stylesheet(style), for source-highlighter. */
proto['highlighter'] = function(highlighter, names) {
  for (const name of names || ['rouge', 'textmate']) {
    this.registry.highlighter(name,
        (source, language) => highlighter['tokens'](source, language === null ? undefined : language),
        style => { const css = highlighter['stylesheet'](style); return css === undefined ? null : css; });
  }
  return this;
};

proto['register'] = function(extension) {
  if (typeof extension === 'function') {
    extension.call(this, this);
  } else {
    (extension['register'] || extension['default']).call(extension, this);
  }
  return this;
};

exports = {Extensions};
