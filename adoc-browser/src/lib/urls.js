/** Which addresses are AsciiDoc, and what can be told from an address. */

/** The file extensions that can be shown; those with a setting are only shown when it is on. */
export const EXTENSIONS = { adoc: null, asciidoc: null, ad: 'allowAd', asc: 'allowAsc', txt: 'allowTxt' };

/** The match patterns for the manifest. */
export function matchPatterns() {
  const patterns = [];
  for (const scheme of ['*', 'file']) {
    for (const extension of Object.keys(EXTENSIONS)) {
      const path = `${scheme}://*/*.${extension}`;
      patterns.push(path, `${path}?*`, `${path}.*`);
    }
  }
  return patterns;
}

export function withoutFragment(url) {
  const at = url.indexOf('#');
  return at < 0 ? url : url.slice(0, at);
}

/** Whether an address is one to show as AsciiDoc, given which extensions are allowed. */
export function isAsciiDoc(url, settings = {}) {
  let parsed;
  try {
    parsed = new URL(url);
  } catch {
    return false;
  }
  if (!/^(https?|file):$/.test(parsed.protocol)) {
    return false;
  }
  const path = parsed.pathname + parsed.search;
  return Object.entries(EXTENSIONS).some(([extension, setting]) =>
    (setting === null || settings[setting]) && new RegExp(`\\.${extension}(?:[.?]|$)`, 'i').test(path));
}

/** Whether what the server sent is source to convert, and not a page, as on sites that show AsciiDoc themselves. */
export function isSourceType(type) {
  const name = (type || '').split(';')[0].trim().toLowerCase();
  if (name === '' || name === 'application/octet-stream' || name === 'application/asciidoc') {
    return true;
  }
  return name.startsWith('text/') && !/^text\/(html|xml|css|javascript|ecmascript|x-component)$/.test(name);
}

export function origin(url) {
  const parsed = new URL(url);
  return parsed.protocol === 'file:' ? 'file://' + parsed.host : parsed.origin;
}

const decode = text => {
  try {
    return decodeURIComponent(text);
  } catch {
    return text;
  }
};

/** The attributes that say what the document is, as Asciidoctor sets them for a file. The engine sets docdir. */
export function documentAttributes(url) {
  const file = decode(new URL(url).pathname.split('/').pop());
  const suffix = /\.[^.]+$/.exec(file)?.[0] ?? '';
  const attributes = {
    docname: suffix ? file.slice(0, -suffix.length) : file,
    // What a reference to another document links to is a source file too.
    outfilesuffix: Object.hasOwn(EXTENSIONS, suffix.slice(1)) ? suffix : '.adoc',
  };
  if (suffix) {
    attributes.docfilesuffix = suffix;
  }
  return attributes;
}

/** A name for the exported file. */
export function exportName(url) {
  const name = decode(new URL(url).pathname.split('/').pop());
  return (name.replace(/\.[^.]+$/, '') || 'document') + '.html';
}
