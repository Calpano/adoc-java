/** Puts what the service worker has converted into a page. */
import { neededFonts } from '../lib/fonts.js';
import { PLAYERS, isSafeMedia, sanitize } from './sanitize.js';

const sheets = new Map();
let imported = [];
let fontLoaded = false;
const fontsLoaded = new Set();
let mathLoaded = null;

/** Nothing in the page may run, not even what sanitize has missed. What belongs to the extension runs elsewhere. */
export function forbidScripts() {
  if (document.querySelector('meta[data-adoc-browser]')) {
    return;
  }
  const meta = document.createElement('meta');
  meta.httpEquiv = 'Content-Security-Policy';
  // A page of the extension loads MathJax as one of its own scripts.
  const own = location.protocol === 'chrome-extension:' ? "'self'" : "'none'";
  meta.content = `script-src ${own}; object-src 'none'; base-uri 'none'; form-action 'none'; frame-src ${PLAYERS.join(' ')}`;
  meta.dataset.adocBrowser = 'policy';
  document.head.append(meta);
}

export function setStyles(texts) {
  const chosen = [];
  imported.forEach(it => it.remove());
  imported = [];
  for (const text of texts) {
    if (/@import/.test(text.replace(/\/\*[^]*?\*\//g, ''))) {
      // A sheet that is made by a script cannot import another one.
      const style = document.createElement('style');
      style.textContent = text;
      document.head.append(style);
      imported.push(style);
      continue;
    }
    if (!sheets.has(text)) {
      const sheet = new CSSStyleSheet();
      sheet.replaceSync(text);
      sheets.set(text, sheet);
    }
    chosen.push(sheets.get(text));
  }
  document.adoptedStyleSheets = chosen;
}

function setHead(page) {
  document.title = page.title;
  document.documentElement.lang = page.documentElement.lang;
  for (const old of document.querySelectorAll('meta[name=viewport], link[data-adoc-browser]')) {
    old.remove();
  }
  const viewport = document.createElement('meta');
  viewport.name = 'viewport';
  viewport.content = 'width=device-width, initial-scale=1.0';
  document.head.append(viewport);
  const href = page.querySelector('link[rel~=icon]')?.getAttribute('href');
  if (href && isSafeMedia(href)) {
    const icon = document.createElement('link');
    icon.rel = 'icon';
    icon.href = href;
    icon.dataset.adocBrowser = 'icon';
    document.head.append(icon);
  }
}

async function loadIcons(ask) {
  if (!fontLoaded) {
    fontLoaded = true;
    const { font } = await ask({ type: 'icons' });
    // A font that a script has is no matter of the site's policy.
    document.fonts.add(new FontFace('FontAwesome', bytesOf(font)));
  }
}

const bytesOf = base64 => Uint8Array.from(atob(base64), it => it.charCodeAt(0));

/** Loads those fonts that the text needs. */
async function loadFonts(fonts, text, ask) {
  await Promise.all(neededFonts(fonts, text).filter(it => !fontsLoaded.has(it.file)).map(async it => {
    fontsLoaded.add(it.file);
    const { font, error } = await ask({ type: 'font', file: it.file });
    if (error) {
      throw new Error(error);
    }
    const { family, style, weight, range } = it;
    document.fonts.add(new FontFace(family, bytesOf(font), { style, weight, unicodeRange: range }));
  }));
}

async function typeset(eqnums, loadMath) {
  if (!mathLoaded) {
    globalThis.MathJax = {
      loader: { load: [], ready() {} },
      startup: { typeset: false },
      tex: {
        inlineMath: [['\\(', '\\)']], displayMath: [['\\[', '\\]']], tags: eqnums,
        // It would take the delimiter of AsciiMath for one.
        processEscapes: false,
        packages: { '[-]': ['html', 'require', 'autoload'] },
      },
      asciimath: { delimiters: [['\\$', '\\$']] },
      svg: { fontCache: 'local' },
      options: {
        enableMenu: false,
        ignoreHtmlClass: 'nostem',
        renderActions: {
          // AsciiMath has no other sign of being a block.
          block: [25, doc => {
            for (const math of doc.math) {
              if (math.inputJax.name === 'AsciiMath' && math.start.node.parentNode?.closest?.('.stemblock')) {
                math.display = true;
                math.root.attributes.set('display', 'block');
              }
            }
          }, () => {}],
        },
      },
    };
    mathLoaded = loadMath().then(() => {
      globalThis.MathJax.startup.defaultReady();
      return globalThis.MathJax.startup.promise;
    });
    await mathLoaded;
  } else {
    await mathLoaded;
    globalThis.MathJax.typesetClear();
    globalThis.MathJax.texReset();
  }
  await globalThis.MathJax.typesetPromise([document.body]);
}

/**
 * @param {Object} result what the service worker has answered
 * @param {function(Object): Promise<Object>} ask asks the service worker
 * @param {function(): Promise} loadMath loads MathJax, next to this script
 */
export async function show(result, ask, loadMath) {
  for (const { severity, location, text } of result.messages) {
    const level = { ERROR: 'error', FATAL: 'error', WARN: 'warn' }[severity] ?? 'info';
    console[level](`adoc: ${location ? location + ': ' : ''}${text}`);
  }
  const page = new DOMParser().parseFromString(result.html, 'text/html');
  sanitize(page.body, result.base);
  forbidScripts();
  setHead(page);
  if (result.fonts?.length) {
    // Before the text is there, so that it does not change when they come.
    await Promise.race([loadFonts(result.fonts, page.body.textContent, ask).catch(console.error),
      new Promise(resolve => setTimeout(resolve, 1000))]);
  }
  setStyles(result.styles);
  const { scrollX, scrollY } = globalThis;
  const again = document.body.dataset.adocBrowser === 'shown';
  for (const { name } of [...document.body.attributes]) {
    document.body.removeAttribute(name);
  }
  for (const { name, value } of [...page.body.attributes]) {
    document.body.setAttribute(name, value);
  }
  document.body.dataset.adocBrowser = 'shown';
  document.body.replaceChildren(...page.body.childNodes);
  if (result.fontIcons) {
    loadIcons(ask).catch(console.error);
  }
  if (result.stem) {
    await typeset(result.eqnums, loadMath).catch(console.error);
  }
  if (again) {
    scrollTo(scrollX, scrollY);
  } else if (location.hash.length > 1) {
    let id = location.hash.slice(1);
    try {
      id = decodeURIComponent(id);
    } catch {
      // It is not encoded.
    }
    document.getElementById(id)?.scrollIntoView();
  }
}

export function showError(text) {
  const box = document.createElement('pre');
  box.textContent = text;
  box.style.cssText = 'white-space: pre-wrap; padding: 1em; border: 2px solid #c22; color: #a00; background: #fff';
  document.body.replaceChildren(box);
}
