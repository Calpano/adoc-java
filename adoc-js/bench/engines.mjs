// The engines that are compared, each as convert(source, options) and log(), in the terms of the corpus.
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';

const require = createRequire(import.meta.url);
const LABELS = { WARN: 'WARNING', FATAL: 'FAILED' };
const line = (severity, location, text) =>
  `${LABELS[severity] || severity}: ${location ? location + ': ' : ''}${text}`;

function adoc(version) {
  return async () => {
    require(fileURLToPath(new URL('../target/js/adoc.js', import.meta.url)));
    const engine = globalThis.adoc;
    let messages = [];
    const log = (severity, location, text) => messages.push(line(severity, location, text));
    return {
      name: `adoc.js (${version})`,
      formats: ['html', 'docbook', 'manpage'],
      convert: (source, o, quiet) => {
        messages = [];
        return engine.convert(source, {
          version, safe: o.safe, standalone: o.standalone, baseDir: o.baseDir, doctype: o.doctype, backend: o.backend,
          attributes: o.attributes, now: 0, log: quiet ? null : log,
        });
      },
      log: () => messages,
    };
  };
}

function asciidoctorOptions(o) {
  const options = { safe: o.safe, standalone: o.standalone, attributes: { ...o.attributes } };
  if (o.baseDir) options.base_dir = o.baseDir;
  if (o.doctype) options.doctype = o.doctype;
  if (o.backend) options.backend = o.backend;
  return options;
}

function messagesOf(logger) {
  return logger.getMessages().map(it => {
    const at = it.getSourceLocation();
    const path = at && (at.getPath ? at.getPath() : at.path);
    const lineno = at && (at.getLineNumber ? at.getLineNumber() : at.lineno);
    return line(it.getSeverity(), at ? (lineno === undefined || lineno === null ? path : `${path}: line ${lineno}`) : null,
      it.getText());
  });
}

export const ENGINES = {
  'adoc': adoc('main'),
  'adoc-2.0': adoc('2.0'),
  // Asciidoctor 2.0.20, from Ruby by Opal.
  'asciidoctor3': async () => {
    const asciidoctor = (await import('asciidoctor-opal')).default();
    let logger = asciidoctor.MemoryLogger.create();
    return {
      name: 'Asciidoctor.js 3.0.4 (Opal)',
      // DocBook is in a package of its own.
      formats: ['html'],
      convert: (source, o, quiet) => {
        logger = quiet ? asciidoctor.NullLogger.create() : asciidoctor.MemoryLogger.create();
        asciidoctor.LoggerManager.setLogger(logger);
        return asciidoctor.convert(source, asciidoctorOptions(o));
      },
      log: () => messagesOf(logger),
    };
  },
  // Asciidoctor 2.1.0.alpha.0, rewritten in JavaScript.
  'asciidoctor4': async () => {
    const asciidoctor = await import('@asciidoctor/core');
    let logger;
    return {
      name: 'Asciidoctor.js 4.3.0 (native)',
      formats: ['html', 'docbook', 'manpage'],
      convert: (source, o, quiet) => {
        logger = quiet ? new asciidoctor.NullLogger() : new asciidoctor.MemoryLogger();
        asciidoctor.LoggerManager.logger = logger;
        return asciidoctor.convert(source, asciidoctorOptions(o));
      },
      log: () => messagesOf(logger),
    };
  },
};
