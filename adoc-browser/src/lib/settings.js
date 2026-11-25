/** The settings, and the attributes that they and an address set. */

export const DEFAULTS = Object.freeze({
  enabled: true,
  attributes: '',
  safe: 'safe',
  allowAd: false,
  allowAsc: false,
  allowTxt: false,
  pollRemote: 2,
  pollLocal: 2,
  diagrams: false,
  krokiServer: 'https://kroki.io',
  theme: 'asciidoctor',
  script: '',
  scriptWhen: 'after',
});

export const THEMES = Object.freeze(['asciidoctor', 'plain', 'serif', 'night']);
export const SAFE_MODES = Object.freeze(['unsafe', 'safe', 'server', 'secure']);
export const POLL = Object.freeze([0, 1, 2, 3, 5, 8]);

/** Settings with all of their values, and none that makes no sense. */
export function normalize(stored) {
  const settings = { ...DEFAULTS };
  for (const [name, value] of Object.entries(stored || {})) {
    if (name in DEFAULTS && typeof value === typeof DEFAULTS[name]) {
      settings[name] = value;
    }
  }
  if (!SAFE_MODES.includes(settings.safe)) {
    settings.safe = DEFAULTS.safe;
  }
  for (const name of ['pollRemote', 'pollLocal']) {
    if (!POLL.includes(settings[name])) {
      settings[name] = DEFAULTS[name];
    }
  }
  if (!['before', 'after'].includes(settings.scriptWhen)) {
    settings.scriptWhen = DEFAULTS.scriptWhen;
  }
  if (!/^https?:\/\/[^\s"'<>]+$/.test(settings.krokiServer)) {
    settings.krokiServer = DEFAULTS.krokiServer;
  }
  return settings;
}

/**
 * Attributes as they are written in one line, separated by spaces: {@code toc icons=font name!}. A space that belongs
 * to a value has a backslash before it, or the value is in double quotes.
 */
export function parseAttributes(text) {
  const attributes = {};
  for (const [item] of (text || '').matchAll(/(?:\\.|"(?:\\.|[^"\\])*"|[^\s"\\])+/g)) {
    const at = item.indexOf('=');
    const name = at < 0 ? item : item.slice(0, at);
    const value = at < 0 ? '' : item.slice(at + 1).replace(/\\([\s"\\])|"/g, (all, escaped) => escaped ?? '');
    setAttribute(attributes, name, value);
  }
  return attributes;
}

/** Sets an attribute as the command line does, where {@code name!} and {@code !name} unset it. */
export function setAttribute(attributes, name, value) {
  const unset = name.startsWith('!') || name.endsWith('!') || name.endsWith('!@');
  const soft = name.endsWith('@') || (!unset && value.endsWith('@'));
  const bare = name.replace(/^!/, '').replace(/[!@]+$/, '').toLowerCase();
  if (!/^\w[\w-]*$/.test(bare)) {
    return;
  }
  if (unset) {
    // Softly unset is {@code false}, and unset for good is {@code null}.
    attributes[bare] = soft ? false : null;
  } else {
    attributes[bare] = value.replace(/@$/, '') + (soft ? '@' : '');
  }
}

/**
 * Attributes that whoever made a link may not set, as they say what is read, where data is sent, or what the document
 * is. The user may set them, in the options.
 */
const RESERVED = /^(allow-uri-read|safe-mode.*|kroki-.*|plantuml-.*|mermaid-.*|diagram-.*|doc(dir|file|name|filesuffix|info.*)|outfilesuffix|relfilesuffix|env.*|backend.*|basebackend|copycss|linkcss|stylesdir|data-uri|cache-uri|user-home|max-.*|.*-option|highlightjs.*|prettify.*|webfonts|iconfont-.*|emoji-.*)$/;

/** Attributes in the query of an address: {@code doc.adoc?toc=left&icons!}. */
export function queryAttributes(url) {
  const attributes = {};
  for (const part of new URL(url).search.slice(1).split('&')) {
    if (!part) {
      continue;
    }
    const at = part.indexOf('=');
    const decode = text => {
      try {
        return decodeURIComponent(text.replace(/\+/g, ' '));
      } catch {
        return text;
      }
    };
    const name = decode(at < 0 ? part : part.slice(0, at));
    if (!RESERVED.test(name.replace(/^!|[!@]+$/g, '').toLowerCase())) {
      // The value is never soft: it has no say over what the options have set for good.
      setAttribute(attributes, name, at < 0 ? '' : decode(part.slice(at + 1)).replace(/@$/, ''));
    }
  }
  return attributes;
}

/** Which theme a document wants with {@code :stylesheet:} or {@code ?stylesheet=}, if there is one of that name. */
export function themeOf(stylesheet, settings, customThemes) {
  const wanted = (stylesheet || '').replace(/\.css$/, '');
  return wanted && (customThemes.includes(wanted) || THEMES.includes(wanted)) ? wanted : settings.theme;
}
