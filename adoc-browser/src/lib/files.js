/**
 * Files for an engine that does not wait, in a browser, which reads nothing without waiting.
 *
 * The engine asks for a file, and gets it if it has been fetched already. Otherwise it is told that there is none, and
 * the address is remembered; the file is fetched, and the document converted anew. After some rounds there is nothing
 * left to ask for. That way it is the engine alone that knows about includes: attributes in targets, conditions,
 * tags, lines, nesting and the jail of the safe mode are its own.
 */
import { origin, withoutFragment } from './urls.js';

/** Where in the directory of the document the engine finds what is elsewhere, when allow-uri-read is set. */
const ELSEWHERE = '.uri';

const decodeSegment = text => {
  if (/%(2f|5c|00)/i.test(text)) {
    return text;
  }
  try {
    return decodeURIComponent(text);
  } catch {
    return text;
  }
};

const SCHEME = /^[a-z][a-z0-9+.-]*:/i;

export class Files {
  /**
   * @param {string} url the address of the document
   * @param {boolean} allowUriRead whether files of other sites may be read
   */
  constructor(url, allowUriRead) {
    const parsed = new URL(withoutFragment(url));
    this.origin = origin(url);
    this.allowUriRead = allowUriRead;
    // The path alone, so that {docdir} is good for the address of an image too.
    this.base = parsed.pathname.split('/').slice(0, -1).map(decodeSegment).join('/') || '/';
    this.file = (this.base === '/' ? '' : this.base) + '/' + decodeSegment(parsed.pathname.split('/').pop());
    this.baseUrl = withoutFragment(url).split('?')[0].replace(/[^/]*$/, '');
    /** What has been fetched: the bytes, or null when there is no such file. */
    this.content = new Map();
    this.wanted = new Set();
    /** What the engine has asked for since {@link start}. */
    this.used = new Set();
  }

  /** Before the document is converted, again. */
  start() {
    this.used.clear();
  }

  /** The address of a path, or null when the document may not read it. */
  urlOf(path) {
    const elsewhere = (this.base === '/' ? '' : this.base) + `/${ELSEWHERE}/`;
    if (path.startsWith(elsewhere)) {
      const [, scheme, rest] = /^(https?)\/(.+)$/.exec(path.slice(elsewhere.length)) ?? [];
      return this.allowUriRead && scheme ? `${scheme}://${rest}` : null;
    }
    if (!path.startsWith('/')) {
      return null;
    }
    return this.origin + path.split('/').map(it => encodeURIComponent(it).replace(/%25(2F|5C|00)/gi, '%$1')).join('/');
  }

  /**
   * What an include of an address is turned into: a path that the engine takes for a file.
   *
   * @returns null when the engine has to deal with it, which says that it may not be read
   */
  pathOfInclude(target) {
    if (!SCHEME.test(target)) {
      return null;
    }
    let url;
    try {
      url = new URL(target);
    } catch {
      return null;
    }
    const href = withoutFragment(url.href);
    if (href.startsWith(this.baseUrl)) {
      return href.slice(this.baseUrl.length).split('/').map(decodeSegment).join('/');
    }
    if (!this.allowUriRead || !/^https?:$/.test(url.protocol)) {
      return null;
    }
    return `${ELSEWHERE}/${url.protocol.slice(0, -1)}/${url.host}${url.pathname}${url.search}`;
  }

  /** The bytes of a file that is there already; otherwise null, and it is wanted. */
  read(path) {
    const url = this.urlOf(path);
    if (url === null) {
      return null;
    }
    this.used.add(url);
    const bytes = this.content.get(url);
    if (bytes === undefined) {
      this.wanted.add(url);
      return null;
    }
    return bytes;
  }

  /** Whether an address is of the document's own site, whose cookies may be sent along. */
  isOwn(url) {
    return origin(url) === this.origin;
  }
}

/** Fetches what is wanted. @returns whether there was anything */
export async function fetchWanted(files, fetchFile, limits) {
  const urls = [...files.wanted];
  files.wanted.clear();
  await Promise.all(urls.map(async url => {
    let bytes = null;
    if (files.content.size < limits.files) {
      try {
        bytes = await fetchFile(url, files.isOwn(url));
      } catch {
        // There is no such file.
      }
    }
    files.content.set(url, bytes && bytes.length <= limits.bytes ? bytes : null);
  }));
  return urls.length > 0;
}

// -------------------------------------------------------------------- what the engine takes for Node.js

let current = null;

/** Lets the engine read files while it converts, which it does without waiting. */
export function withFiles(files, action) {
  current = files;
  try {
    return action();
  } finally {
    current = null;
  }
}

function normalized(path) {
  const out = [];
  for (const part of path.split('/')) {
    if (part === '..') {
      out.pop();
    } else if (part && part !== '.') {
      out.push(part);
    }
  }
  return '/' + out.join('/');
}

const PATHS = {
  delimiter: ':',
  resolve: (...parts) => normalized(parts.reduce((all, it) => (it.startsWith('/') ? it : `${all}/${it}`), '/')),
  join: (...parts) => normalized(parts.join('/')),
  dirname: path => path.replace(/\/[^/]*$/, '') || '/',
  relative(from, to) {
    const a = normalized(from).split('/').filter(it => it);
    const b = normalized(to).split('/').filter(it => it);
    let same = 0;
    while (same < a.length && same < b.length && a[same] === b[same]) {
      same++;
    }
    return [...a.slice(same).map(() => '..'), ...b.slice(same)].join('/');
  },
};

const refuse = () => {
  throw new Error('there is nothing to write to in a browser');
};

const FILES = {
  statSync: path => (current && current.read(path) ? { isFile: () => true, mtimeMs: 0 } : undefined),
  readFileSync(path) {
    const bytes = current && current.read(path);
    if (!bytes) {
      throw new Error(`no such file: ${path}`);
    }
    return bytes;
  },
  mkdirSync: refuse, writeFileSync: refuse, copyFileSync: refuse, rmSync: refuse, accessSync: refuse,
};

/** Stands for globalThis.process while adoc.js is loaded, which takes its files from there. */
export const PROCESS = {
  versions: { node: 'none' },
  env: {},
  cwd: () => '/',
  getBuiltinModule: name => ({ 'node:fs': FILES, 'node:path': PATHS })[name],
};
