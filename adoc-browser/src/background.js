/** The service worker: fetches, converts, and answers the pages. */
import './lib/engine-before.js';
import './vendor/adoc.js';
import './lib/engine-after.js';
import { createHighlighter } from './vendor/highlight.js';
import { FEATURES, STYLES } from './vendor/features.js';
import { EMOJIS } from './vendor/emojis.js';
import { Highlighting, convert } from './lib/convert.js';
import { fetchFile, fetchSource } from './lib/fetch.js';
import { render } from './lib/reload.js';
import { FONTS } from './vendor/fonts.js';
import { THEMES, normalize, themeOf } from './lib/settings.js';
import { exportName, isAsciiDoc, matchPatterns, withoutFragment } from './lib/urls.js';

const NAME = 'adoc Browser Preview';
const THEME = 'theme:';
const SCRIPT = 'script:';

// What the options have is nothing for the pages, which may be anybody's.
chrome.storage.local.setAccessLevel({ accessLevel: 'TRUSTED_CONTEXTS' });

const memory = new Map();
const texts = new Map();

/** A file of the extension, as text. */
async function own(path) {
  if (!texts.has(path)) {
    texts.set(path, await (await fetch(chrome.runtime.getURL(path))).text());
  }
  return texts.get(path);
}

async function ownBytes(path) {
  return (await fetch(chrome.runtime.getURL(path))).arrayBuffer();
}

const highlighting = FEATURES.highlighting ? new Highlighting(async options => createHighlighter({
  ...options,
  wasm: await ownBytes('vendor/onig.wasm'),
  read: (name, binary) => (binary ? ownBytes(`vendor/${name}`) : own(`vendor/${name}`)),
})) : null;

const features = {
  fontAwesome: FEATURES.fontAwesome, emojis: FEATURES.emojis ? EMOJIS : null, highlighting, styles: STYLES,
};

async function settings() {
  return normalize((await chrome.storage.local.get('settings')).settings);
}

async function customThemes() {
  return (await chrome.storage.local.getKeys()).filter(it => it.startsWith(THEME)).map(it => it.slice(THEME.length));
}

// -------------------------------------------------------------------------------------------- what pages ask for

/** The style sheets of a page, in order. */
async function styles(info, chosen) {
  const custom = await customThemes();
  const theme = themeOf(info.stylesheet, chosen, custom);
  const sheets = [];
  let dark = true;
  if (custom.includes(theme)) {
    sheets.push((await chrome.storage.local.get(THEME + theme))[THEME + theme]);
    dark = false;
  } else {
    const name = THEMES.includes(theme) ? theme : THEMES[0];
    sheets.push(await own('css/asciidoctor.css'));
    if (name !== 'asciidoctor') {
      sheets.push(await own(`css/${name}.css`));
    }
    const night = await own('css/dark.css');
    sheets.push(name === 'night' ? night : `@media screen and (prefers-color-scheme: dark) {\n${night}\n}`);
  }
  sheets.push(await own('css/page.css'));
  if (info.highlightCss) {
    sheets.push(info.highlightCss.light);
    if (info.highlightCss.dark && dark) {
      sheets.push(theme === 'night' ? info.highlightCss.dark
        : `@media screen and (prefers-color-scheme: dark) {\n${info.highlightCss.dark}\n}`);
    }
  }
  if (info.fontIcons && FEATURES.fontAwesome) {
    sheets.push(await own('vendor/font-awesome.css'));
  }
  return sheets;
}

async function hasAsciidoctorFonts(info, chosen) {
  return ['asciidoctor', 'night'].includes(themeOf(info.stylesheet, chosen, await customThemes()));
}

const engineOptions = { features, engine: globalThis.adoc };

async function answer(result, chosen) {
  return {
    html: result.html,
    fingerprint: result.fingerprint,
    messages: result.messages,
    styles: await styles(result.info, chosen),
    fontIcons: result.info.fontIcons && FEATURES.fontAwesome,
    // Those of Asciidoctor, which its pages get from Google.
    fonts: result.info.webFonts && await hasAsciidoctorFonts(result.info, chosen) ? FONTS : [],
    stem: result.info.stem && FEATURES.math,
    eqnums: result.info.eqnums,
    script: chosen.script ? chosen.scriptWhen : null,
  };
}

async function renderTab(sender, request) {
  const chosen = await settings();
  const url = withoutFragment(sender.url);
  if (!chosen.enabled || !isAsciiDoc(url, chosen)) {
    return { off: true };
  }
  const result = await render({
    url,
    known: request.fingerprint || null,
    memory,
    key: `${sender.tab.id} ${sender.frameId}`,
    // Style sheets and scripts too, which can be replaced by others of the same name.
    settings: await chrome.storage.local.get(null),
    fetchSource,
    fetchFile,
    convert: it => convert({ ...engineOptions, ...it, url, settings: chosen, fetchFile }),
  });
  if (result.gone || result.unchanged) {
    return result;
  }
  return { ...await answer(result, chosen), poll: url.startsWith('file:') ? chosen.pollLocal : chosen.pollRemote };
}

/** Text that was selected in some page. It is shown in a page of ours, and reads no files. */
async function renderSelection(id) {
  const key = `selection:${id}`;
  const { text, url } = (await chrome.storage.session.get(key))[key] ?? {};
  if (text === undefined) {
    return { gone: true };
  }
  const chosen = await settings();
  const address = /^(https?|file):/.test(url) ? url : 'https://selection.invalid/selection.adoc';
  const result = await convert({
    ...engineOptions, source: text, url: address, settings: chosen, fetchFile: async () => null,
  });
  return { ...await answer(result, chosen), base: address, script: null };
}

async function runScript(sender) {
  const chosen = await settings();
  const key = SCRIPT + chosen.script;
  const code = (await chrome.storage.local.get(key))[key];
  if (!code) {
    return {};
  }
  if (!chrome.userScripts?.execute) {
    return { error: `${NAME}: the script "${chosen.script}" did not run, as "Allow User Scripts" is off for this extension` };
  }
  const [result] = await chrome.userScripts.execute({
    target: { tabId: sender.tab.id, frameIds: [sender.frameId] }, js: [{ code }], world: 'USER_SCRIPT', injectImmediately: true,
  });
  return result?.error ? { error: String(result.error) } : {};
}

async function loadMath(sender) {
  await chrome.scripting.executeScript({
    target: { tabId: sender.tab.id, frameIds: [sender.frameId] },
    files: ['vendor/mathjax/tex-svg-full.js', 'vendor/mathjax/asciimath.js', 'vendor/mathjax/safe.js'],
  });
  return {};
}

async function iconFont() {
  return { font: await base64('vendor/fontawesome-webfont.woff2') };
}

async function font(file) {
  if (!FONTS.some(it => it.file === file)) {
    throw new Error('no such font');
  }
  return { font: await base64(`vendor/fonts/${file}`) };
}

async function base64(file) {
  const bytes = new Uint8Array(await ownBytes(file));
  let text = '';
  for (let at = 0; at < bytes.length; at += 8192) {
    text += String.fromCharCode(...bytes.subarray(at, at + 8192));
  }
  return btoa(text);
}

const ANSWERS = {
  render: renderTab,
  selection: (sender, request) => renderSelection(request.id),
  script: runScript,
  math: loadMath,
  icons: iconFont,
  font: (sender, request) => font(request.file),
};

chrome.runtime.onMessage.addListener((request, sender, respond) => {
  const ours = sender.url?.startsWith(chrome.runtime.getURL(''));
  const allowed = sender.id === chrome.runtime.id && Object.hasOwn(ANSWERS, request?.type)
    && (ours || (sender.tab && sender.frameId === 0 && request.type !== 'selection'));
  if (!allowed) {
    return false;
  }
  ANSWERS[request.type](sender, request)
    .then(respond, error => respond({ error: `${error.name}: ${error.message}` }));
  return true;
});

chrome.tabs.onRemoved.addListener(tab => memory.delete(`${tab} 0`));

// -------------------------------------------------------------------------------------------- what people ask for

async function showState() {
  const { enabled } = await settings();
  await chrome.action.setBadgeText({ text: enabled ? '' : 'off' });
  await chrome.action.setBadgeBackgroundColor({ color: '#444444' });
  await chrome.action.setTitle({ title: `${NAME}: ${enabled ? 'on' : 'off'}` });
}

async function tellTabs(message) {
  for (const tab of await chrome.tabs.query({ url: matchPatterns() })) {
    chrome.tabs.sendMessage(tab.id, message).catch(() => {});
  }
}

chrome.storage.onChanged.addListener(async (changes, area) => {
  if (area === 'local') {
    await showState();
    await tellTabs({ type: 'settings' });
  }
});

chrome.action.onClicked.addListener(async () => {
  const stored = (await chrome.storage.local.get('settings')).settings;
  const { enabled } = normalize(stored);
  await chrome.storage.local.set({ settings: { ...stored, enabled: !enabled } });
});

async function exportTab(tab) {
  if (!tab?.url || !isAsciiDoc(tab.url, { allowAd: true, allowAsc: true, allowTxt: true })) {
    return;
  }
  const url = withoutFragment(tab.url);
  const source = await fetchSource(url);
  if (source !== null) {
    const result = await convert({ ...engineOptions, source, url, settings: await settings(), fetchFile, standalone: true });
    await chrome.tabs.sendMessage(tab.id, { type: 'download', html: result.html, name: exportName(url) });
  }
}

async function previewSelection(tab) {
  const results = await chrome.scripting.executeScript({
    target: { tabId: tab.id, allFrames: true },
    func: () => {
      const field = document.activeElement;
      const within = field && /^(textarea|input)$/i.test(field.localName) && typeof field.selectionStart === 'number'
        ? field.value.slice(field.selectionStart, field.selectionEnd) : '';
      return within || String(getSelection());
    },
  });
  const text = results.map(it => it.result).find(it => it);
  if (text) {
    const id = crypto.randomUUID();
    await chrome.storage.session.set({ [`selection:${id}`]: { text, url: tab.url } });
    await chrome.tabs.create({ url: chrome.runtime.getURL(`preview.html#${id}`), index: tab.index + 1 });
  }
}

chrome.contextMenus.onClicked.addListener((info, tab) =>
  (info.menuItemId === 'selection' ? previewSelection(tab) : exportTab(tab)).catch(console.error));

chrome.commands.onCommand.addListener((command, tab) => {
  if (command === 'export-html') {
    exportTab(tab).catch(console.error);
  }
});

chrome.runtime.onInstalled.addListener(async ({ reason }) => {
  await chrome.contextMenus.removeAll();
  chrome.contextMenus.create({ id: 'selection', title: 'Render selection as AsciiDoc', contexts: ['selection'] });
  chrome.contextMenus.create({
    id: 'export', title: 'Export as HTML', contexts: ['page'], documentUrlPatterns: matchPatterns(),
  });
  await showState();
  if (reason === 'install') {
    chrome.runtime.openOptionsPage();
  }
});

chrome.runtime.onStartup.addListener(showState);

// For the smoke test, which has no other way to choose from a menu.
globalThis.adocBrowser = { exportTab, previewSelection };
