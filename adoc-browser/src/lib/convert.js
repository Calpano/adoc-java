/** Converts a document, and fetches on the way what the engine asks for. */
import { Files, fetchWanted, withFiles } from './files.js';
import { documentAttributes } from './urls.js';
import { parseAttributes, queryAttributes } from './settings.js';
import { chartExtension } from './chart.js';
import { emojiExtension } from './emoji.js';
import { compress, krokiExtension } from './kroki.js';

const SECURE = 20;
const LEVELS = { unsafe: 0, safe: 1, server: 10, secure: SECURE };
const EQNUMS = ['none', 'all', 'ams'];

/** How much is fetched at the most for a document. */
export const LIMITS = { files: 500, bytes: 16 * 1024 * 1024, rounds: 80 };

const isSet = value => value !== undefined && value !== null && value !== false;

/** Says what can be highlighted, and notes what else is asked for. */
export class Highlighting {
  /** @param create createHighlighter of highlight.mjs, or null when the libraries it needs are not there */
  constructor(create) {
    this.create = create;
    this.languages = new Set();
    this.styles = new Set();
    this.wanted = false;
    this.highlighter = null;
  }

  want(set, name) {
    if (!set.has(name)) {
      set.add(name);
      this.wanted = true;
    }
  }

  tokens(source, language) {
    if (language) {
      this.want(this.languages, language.split('?')[0].toLowerCase());
    }
    return this.highlighter ? this.highlighter.tokens(source, language)
      : source.split('\n').map(line => (line ? [null, line] : []));
  }

  stylesheet(style) {
    this.want(this.styles, style);
    return this.highlighter?.stylesheet(style) ?? null;
  }

  async load(styles) {
    this.wanted = false;
    this.highlighter = await this.create({
      languages: [...this.languages], styles: [...this.styles].filter(it => styles.includes(it)),
    });
  }
}

/** The attributes of a document, from the least to the most important. */
export function attributesFor(url, settings, features, standalone) {
  const custom = parseAttributes(settings.attributes);
  const attributes = {
    ...(features.fontAwesome ? { icons: 'font@' } : {}),
    env: 'browser',
    'env-browser': '',
    'data-uri': null,
    ...(standalone ? {} : { nofooter: '@' }),
    ...documentAttributes(url),
    ...custom,
    ...queryAttributes(url),
  };
  if (standalone) {
    // In an address, it is the name of a theme, and not a file.
    delete attributes.stylesheet;
    Object.assign(attributes, 'stylesheet' in custom ? { stylesheet: custom.stylesheet } : {});
  } else {
    // The page gets its style from a theme, so that the engine need not read one.
    attributes.linkcss = '';
  }
  if (settings.diagrams) {
    attributes['kroki-server-url'] = settings.krokiServer;
  }
  return { attributes, allowUriRead: isSet(custom['allow-uri-read']) };
}

/**
 * @param {Object} it
 * @param {string} it.source the document
 * @param {string} it.url its address
 * @param {Object} it.settings see settings.js
 * @param {Object} it.features what is there: fontAwesome, and emojis and highlighting or null
 * @param {Object} it.engine adoc.js
 * @param {function(string, boolean): Promise<Uint8Array|null>} it.fetchFile fetches a file, of the same site or not
 * @param {Map<string, Uint8Array|null>} [it.content] what has been fetched already
 * @param {boolean} [it.standalone] whether it is for a file rather than for the page here
 * @returns {Promise<{html: string, info: Object, messages: Object[], files: Map}>}
 */
export async function convert({ source, url, settings, features, engine, fetchFile, content, standalone = false }) {
  const { attributes, allowUriRead } = attributesFor(url, settings, features, standalone);
  const files = new Files(url, allowUriRead);
  attributes.docfile = files.file;
  files.content = new Map(content ?? []);
  const level = LEVELS[settings.safe];
  const highlighting = features.highlighting;
  const readText = (parent, target) => {
    const path = files.pathOfInclude(target) ?? target;
    const bytes = level < SECURE ? files.read(parent.normalizeSystemPath(path)) : null;
    return bytes ? new TextDecoder().decode(bytes) : null;
  };
  let forced = null;
  let result;
  for (let round = 0; round < LIMITS.rounds; round++) {
    const info = {};
    const messages = [];
    const options = {
      safe: settings.safe,
      standalone: true,
      baseDir: files.base,
      attributes: forced ? { ...attributes, 'source-highlighter': forced } : attributes,
      log: (severity, location, text) => messages.push({ severity, location, text }),
      extensions: [
        registry => registry.treeProcessor(function () {
          this.process(document => {
            for (const name of ['stem', 'eqnums', 'stylesheet', 'source-highlighter', 'rouge-style', 'textmate-style', 'icons', 'webfonts']) {
              info[name] = document.getAttribute(name);
            }
          });
        }),
        registry => registry.includeProcessor(function () {
          this.handles(target => level < SECURE && files.pathOfInclude(target) !== null);
          this.process((document, reader, target, given) => {
            // The same include, with a path that the engine reads by itself.
            const list = Object.entries(given).filter(([name]) => !/^\d+$/.test(name) && !name.endsWith('-option'))
              .map(([name, value]) => `${name}="${String(value ?? '').replace(/"/g, '\\"')}"`);
            const directive = `include::${files.pathOfInclude(target)}[${list.join(',')}]`;
            reader.pushInclude([directive], `${files.base}/include.adoc`, target, 1, {});
          });
        }),
        chartExtension(readText),
        ...(features.emojis ? [emojiExtension(features.emojis)] : []),
        ...(settings.diagrams ? [krokiExtension(settings.krokiServer, readText)] : []),
      ],
      diagrams: settings.diagrams,
      highlighter: highlighting ?? undefined,
    };
    files.start();
    const html = withFiles(files, () => engine.convert(source, options));
    result = { html, info, messages };
    let again = await fetchWanted(files, fetchFile, LIMITS);
    const chosen = info['source-highlighter'];
    if (highlighting && isSet(chosen)) {
      if (!['rouge', 'textmate'].includes(chosen) && !forced) {
        // Whichever the document wants, this is the one there is.
        forced = 'rouge';
        again = true;
      } else {
        stylesOf(info).forEach(it => highlighting.want(highlighting.styles, it));
      }
      if (highlighting.wanted) {
        await highlighting.load(features.styles);
        again = true;
      }
    }
    if (!again) {
      break;
    }
  }
  if (settings.diagrams) {
    result.html = await compress(result.html, settings.krokiServer);
  }
  result.files = new Map([...files.used].sort().map(it => [it, files.content.get(it) ?? null]));
  const { info } = result;
  const eqnums = (info.eqnums ?? 'none').toLowerCase();
  result.info = {
    stem: isSet(info.stem),
    eqnums: EQNUMS.includes(eqnums) ? eqnums : 'ams',
    stylesheet: info.stylesheet || null,
    fontIcons: info.icons === 'font',
    webFonts: isSet(info.webfonts),
    highlightCss: highlighting && isSet(info['source-highlighter']) ? highlightCss(highlighting, info) : null,
  };
  return result;
}

const chosenStyle = info => info[`${info['source-highlighter']}-style`] || info['rouge-style'];

/** The styles for the code: the one that the document chooses, or ours for light and for dark. */
function stylesOf(info) {
  const chosen = chosenStyle(info);
  return chosen ? [chosen] : ['github', 'github.dark'];
}

function highlightCss(highlighting, info) {
  const [light, dark] = stylesOf(info).map(it => highlighting.stylesheet(it));
  return { light: light ?? highlighting.stylesheet('github') ?? '', dark: dark ?? null };
}
