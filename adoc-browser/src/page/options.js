/** The options page. */
import { POLL, THEMES, normalize } from '../lib/settings.js';

const $ = id => document.getElementById(id);
const FIELDS = ['attributes', 'safe', 'allowAd', 'allowAsc', 'allowTxt', 'pollRemote', 'pollLocal', 'diagrams', 'krokiServer',
  'theme', 'script', 'scriptWhen'];

function say(text) {
  $('status').textContent = text;
}

function option(value, text) {
  const it = document.createElement('option');
  it.value = value;
  it.textContent = text;
  return it;
}

const stored = async () => normalize((await chrome.storage.local.get('settings')).settings);

function valueOf(field) {
  if (field.type === 'checkbox') {
    return field.checked;
  }
  return field.dataset.seconds === undefined ? field.value : Number(field.value);
}

async function save() {
  const { enabled } = await stored();
  const settings = { enabled };
  for (const name of FIELDS) {
    settings[name] = valueOf($(name));
  }
  if (!$('krokiServer').checkValidity() || normalize(settings).krokiServer !== settings.krokiServer) {
    say('The address of the server is not one, and has not been saved.');
    settings.krokiServer = (await stored()).krokiServer;
  } else {
    say('Saved.');
  }
  await chrome.storage.local.set({ settings });
}

async function names(kind) {
  return (await chrome.storage.local.getKeys()).filter(it => it.startsWith(`${kind}:`)).map(it => it.slice(kind.length + 1)).sort();
}

async function list(kind, chosen) {
  const own = (await names(kind)).map(it => option(it, it));
  if (kind === 'theme') {
    const group = document.createElement('optgroup');
    group.label = 'Your own';
    group.append(...own);
    const ours = document.createElement('optgroup');
    ours.label = 'Of the extension';
    ours.append(...THEMES.filter(it => !own.some(theme => theme.value === it)).map(it => option(it, it)));
    $(kind).replaceChildren(ours, ...(own.length ? [group] : []));
  } else {
    $(kind).replaceChildren(option('', 'none'), ...own);
  }
  $(kind).value = chosen;
  if ($(kind).selectedIndex < 0) {
    $(kind).value = kind === 'theme' ? THEMES[0] : '';
  }
  await showRemove(kind);
}

async function showRemove(kind) {
  $(`remove-${kind}`).hidden = !(await names(kind)).includes($(kind).value);
}

async function show() {
  const settings = await stored();
  for (const name of ['pollRemote', 'pollLocal']) {
    $(name).replaceChildren(...POLL.map(it => option(it, it === 0 ? 'never' : it === 1 ? '1 second' : `${it} seconds`)));
  }
  for (const name of FIELDS) {
    const field = $(name);
    if (field.type === 'checkbox') {
      field.checked = settings[name];
    } else {
      field.value = settings[name];
    }
  }
  await list('theme', settings.theme);
  await list('script', settings.script);
  $('file-access').hidden = await chrome.extension.isAllowedFileSchemeAccess();
  $('user-scripts').hidden = Boolean(chrome.userScripts?.execute);
}

let later;
for (const name of FIELDS) {
  $(name).addEventListener('input', event => {
    clearTimeout(later);
    later = setTimeout(save, event.target.matches('input[type=text], input[type=url]') ? 400 : 0);
  });
}

for (const kind of ['theme', 'script']) {
  $(kind).addEventListener('change', () => showRemove(kind));
  $(`add-${kind}`).addEventListener('change', async event => {
    const [file] = event.target.files;
    if (!file) {
      return;
    }
    const name = file.name.replace(/\.[^.]+$/, '') || file.name;
    const known = (await names(kind)).includes(name);
    await chrome.storage.local.set({ [`${kind}:${name}`]: await file.text() });
    event.target.value = '';
    await list(kind, name);
    await save();
    say(`"${name}" has been ${known ? 'replaced' : 'added'}.`);
  });
  $(`remove-${kind}`).addEventListener('click', async () => {
    const name = $(kind).value;
    await chrome.storage.local.remove(`${kind}:${name}`);
    await list(kind, kind === 'theme' ? THEMES[0] : '');
    await save();
    say(`"${name}" has been removed.`);
  });
}

for (const button of document.querySelectorAll('[data-open=extension]')) {
  button.addEventListener('click', () => chrome.tabs.create({ url: `chrome://extensions/?id=${chrome.runtime.id}` }));
}

await show();
