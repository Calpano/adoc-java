/**
 * The extension in a browser: {@code node test/smoke/smoke.mjs [DIRECTORY]}, after a build. The directory is for the
 * profile, what is downloaded and the screenshots, and stays if it is given. CHROME says which browser.
 */
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { createServer } from 'node:http';
import { mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { findChrome, start, until } from './chrome.mjs';

const chrome = findChrome();
if (!chrome) {
  console.log('there is no Chromium or Chrome for Testing; say where one is with CHROME');
  process.exit(process.env.CI ? 1 : 0);
}
const given = process.argv[2];
const dir = given ? mkdtempSync(join(given, 'smoke-')) : mkdtempSync(join(tmpdir(), 'adoc-smoke-'));
const dist = fileURLToPath(new URL('../../dist', import.meta.url));
['profile', 'downloads', 'local', 'shots'].forEach(it => mkdirSync(join(dir, it)));

// ------------------------------------------------------------------------------------------------------- the site

const PNG = readFileSync(join(dist, 'icons/16.png'));
const site = new Map();
const requests = [];
const server = createServer((request, response) => {
  const path = request.url.split('?')[0];
  requests.push({ path: request.url, cookie: request.headers.cookie });
  const it = site.get(path) ?? (path.endsWith('.png') || path.startsWith('/kroki') ? { body: PNG, type: 'image/png' } : null);
  if (!it) {
    response.writeHead(404).end('not found');
  } else if (it.to) {
    response.writeHead(302, { location: it.to }).end();
  } else {
    response.writeHead(200, { 'content-type': it.type ?? 'text/plain', ...it.headers }).end(it.body ?? it);
  }
});
await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
const port = server.address().port;
const SITE = `http://127.0.0.1:${port}`;
const OTHER = `http://localhost:${port}`;

site.set('/d/main.adoc', `= Große Überschrift
Jane Doe <jane@example.org>
v1.0, 2026-01-01
:toc: left
:source-highlighter: highlight.js
:stem:
:favicon: icon.png

A preamble with *bold*, stem:[x^2], latexmath:[\\frac{a}{b}] and emoji:heart[].

== Section

NOTE: A note.

[source,java]
----
public class A { String s = "x"; } // <1>
----
<1> Called out.

image::pic.png[Picture]

[stem]
++++
sum_(i=1)^n i^3=((n(n+1))/2)^2
++++

include::part.adoc[]

xref:other.adoc[other]

.A table
[%header,cols=2*]
|===
|a |b
|1 |2
|===

chart::data.csv[bar,300,200]

[[last]]
== Last

${'Long text.\n\n'.repeat(60)}
`);
site.set('/d/part.adoc', 'Included, first.');
site.set('/d/data.csv', 'a,b,c\n1,2,3\n');
site.set('/d/evil.adoc', `= Evil

+++<script>window.pwned = 'script'</script><img src="/no" onerror="window.pwned = 'onerror'">+++
+++<svg onload="window.pwned='svg'"><script>window.pwned='svg script'</script><a href="javascript:window.pwned='svg link'"><text y="20">svg</text></a></svg>+++
+++<iframe srcdoc="<script>parent.pwned='srcdoc'</script>"></iframe><iframe src="javascript:parent.pwned='iframe'"></iframe>+++
+++<object data="javascript:parent.pwned='object'"></object><embed src="javascript:1"><form action="/x"><input name=password><button>b</button></form>+++
+++<math><annotation-xml encoding="text/html"><img src=/no onerror="window.pwned='math'"></annotation-xml></math><base href="//evil.example/"><meta http-equiv=refresh content="0;url=/d/main.adoc">+++
+++<details open ontoggle="window.pwned='toggle'">d</details><a id=bad href=" java&#10;script:window.pwned='link'">x</a><link rel=stylesheet href="/evil.css">+++

link:javascript:window.pwned='macro'[link]

include::${OTHER}/d/secret.adoc[]

include::redirect.adoc[]

include::file:///etc/hosts[]

The end.
`);
site.set('/d/secret.adoc', 'SECRET');
site.set('/d/secret2.adoc', 'SECRET2');
site.set('/d/redirect.adoc', { to: `${OTHER}/d/secret2.adoc` });
site.set('/d/page.adoc', { type: 'text/html', body: '<h1 id="own">A page of the site</h1>' });
site.set('/d/strict.adoc', {
  body: '= Strict\n\nTIP: On a strict site.\n\nstem:[x]\n:stem:',
  headers: { 'content-security-policy': "default-src 'none'; style-src 'unsafe-inline'; sandbox" },
});
site.set('/d/type.adoc', { type: 'text/asciidoc; charset=utf-8', body: '= Typed' });
site.set('/d/plain.txt', '= Text');
site.set('/d/diagram.adoc', '= D\n\n[plantuml]\n----\nA -> B\n----\n\n[ditaa]\n----\n+-+\n----');
site.set('/d/select.html', { type: 'text/html', body: '<pre id="s">== Chosen\n\n* one\n* two\n\nstem:[y^2]</pre><textarea id="t">= In a field\n\nx</textarea>' });

writeFileSync(join(dir, 'local/a b.adoc'), '= Local\n\ninclude::sub/c.adoc[]\n\nimage::i.png[]\n\nxref:x.adoc[x]');
mkdirSync(join(dir, 'local/sub'));
writeFileSync(join(dir, 'local/sub/c.adoc'), 'Included locally.');
writeFileSync(join(dir, 'local/i.png'), PNG);

// --------------------------------------------------------------------------------------------------------- steps

const failed = [];
let count = 0;
async function step(name, action) {
  count++;
  try {
    await action();
    console.log(`ok    ${name}`);
  } catch (error) {
    failed.push(name);
    console.log(`FAIL  ${name}\n      ${error.message.replace(/\n/g, '\n      ')}`);
  }
}

const browser = await start(chrome, join(dir, 'profile'), dist);
try {
  const { product } = await browser.send('Browser.getVersion');
  console.log(`${product}, ${chrome}\nin ${dir}`);
  // Chrome has extensions of its own, and the name of one that is unpacked comes from its path.
  const id = [...createHash('sha256').update(dist).digest('hex').slice(0, 32)].map(it => 'abcdefghijklmnop'[parseInt(it, 16)]).join('');
  const isWorker = it => it.type === 'service_worker' && it.url === `chrome-extension://${id}/background.js`;
  const found = await until('the service worker', async () => (await browser.targets()).find(isWorker), 15000);
  const worker = await browser.attach(found.targetId);

  await until('the options, the first time', async () => (await browser.targets()).some(it => it.url === `chrome-extension://${id}/options.html`));
  const extensions = await browser.open('chrome://extensions/');
  await until('the extensions page', () => extensions.run('Boolean(chrome.developerPrivate)'));
  await extensions.run('chrome.developerPrivate.updateProfileConfiguration({ inDeveloperMode: true })');
  await extensions.run(`chrome.developerPrivate.updateExtensionConfiguration({ extensionId: '${id}', fileAccess: true })`);
  await extensions.run(`chrome.developerPrivate.updateExtensionConfiguration({ extensionId: '${id}', userScriptsAccess: true })`).catch(error => console.log(error.message));
  await sleep(1500);

  // Access to files makes the extension start again.
  let current = worker;
  const background = async expression => {
    try {
      return await current.run(expression);
    } catch {
      const target = await until('the service worker again', async () => {
        const it = (await browser.targets()).find(isWorker);
        if (!it) {
          await (await browser.open(`chrome-extension://${id}/options.html`)).close();
        }
        return it;
      });
      current = await browser.attach(target.targetId);
      return current.run(expression);
    }
  };
  const set = settings => background(`chrome.storage.local.set({ settings: ${JSON.stringify(settings)} })`);
  const tabOf = url => `(await chrome.tabs.query({})).find(it => it.url?.startsWith(${JSON.stringify(url)}))`;
  const shown = page => until('the document', () => page.run("document.body?.dataset.adocBrowser === 'shown'"));
  const text = (page, selector) => page.run(`document.querySelector(${JSON.stringify(selector)})?.textContent`);

  await step('the extension says no errors', async () => {
    const info = await extensions.run(`chrome.developerPrivate.getExtensionInfo('${id}').then(it => ({ errors: [...it.manifestErrors, ...it.runtimeErrors].map(e => e.message), state: it.state, warnings: it.installWarnings }))`);
    assert.deepEqual(info.errors, []);
    assert.equal(info.state, 'ENABLED');
    assert.deepEqual(info.warnings ?? [], []);
  });

  const main = await browser.open(`${SITE}/d/main.adoc`);
  await step('a document is shown as Asciidoctor would', async () => {
    await shown(main);
    assert.equal(await main.run('document.title'), 'Große Überschrift', 'UTF-8, though the server does not say so');
    assert.equal(await main.run('document.body.className'), 'article toc2 toc-left');
    assert.equal(await text(main, '#author'), 'Jane Doe');
    assert.ok(await main.run("[...document.querySelectorAll('p')].some(it => it.textContent === 'Included, first.')"));
    assert.equal(await main.run("document.querySelector('.admonitionblock i').className"), 'fa icon-note');
    assert.ok(await main.run("document.querySelector('.imageblock img').complete"));
    assert.equal(await main.run("document.querySelectorAll('svg.adoc-chart rect').length"), 3);
    assert.equal(await text(main, '.emoji'), '❤️');
    assert.equal(await main.run("document.querySelector('link[rel=icon]').href"), `${SITE}/d/icon.png`);
    assert.equal(await main.run("document.querySelector('#content .paragraph a').getAttribute('href')"), 'other.adoc');
    assert.ok(await main.run("getComputedStyle(document.body).fontFamily.includes('Noto Serif')"), 'the theme');
    assert.equal(await main.run('document.compatMode'), 'CSS1Compat');
  });
  await step('the fonts of Asciidoctor', async () => {
    assert.match((await main.drawnWith('#content .paragraph p')).join(), /^Noto Serif(,Noto Serif)*(,Apple Color Emoji of the system)?$/);
    assert.match((await main.drawnWith('h1')).join(), /^Open Sans(?!.*system)/);
  });
  await step('code has colours', async () => {
    assert.equal(await text(main, 'pre.rouge .kd, pre.rouge .k, pre.rouge .kc'), 'public');
    assert.notEqual(await main.run("getComputedStyle(document.querySelector('pre.rouge span')).color"), await main.run("getComputedStyle(document.querySelector('pre.rouge')).color"));
  });
  await step('formulas, in AsciiMath and LaTeX', async () => {
    await until('MathJax', () => main.run("document.querySelectorAll('mjx-container svg').length === 3"));
    assert.equal(await main.run("document.querySelectorAll('mjx-container[display=true]').length"), 1);
    assert.doesNotMatch(await main.run("document.querySelector('#content').innerText"), /[$\\]/);
  });
  await step('icons have their font', () => until('the font', () => main.run("document.fonts.check('14px FontAwesome') && [...document.fonts].some(it => it.family === 'FontAwesome' && it.status === 'loaded')")));
  await step('pictures of it', async () => {
    for (const scheme of ['light', 'dark']) {
      writeFileSync(join(dir, `shots/main-${scheme}.png`), await main.shot(scheme));
    }
  });
  await step('the colours of Asciidoctor.js Live Preview', async () => {
    for (const [scheme, colour] of [['dark', 'rgb(226, 119, 95)'], ['light', 'rgb(186, 57, 37)']]) {
      await main.shot(scheme);
      assert.equal(await main.run("getComputedStyle(document.querySelector('#content h2')).color"), colour);
    }
  });
  await step('a change in the document, and in an include, appears by itself; the place in it stays', async () => {
    await main.run('scrollTo(0, 500)');
    const before = requests.length;
    await sleep(2500);
    assert.ok(requests.slice(before).some(it => it.path === '/d/main.adoc'), 'it looks');
    await main.run("document.querySelector('#content').id = 'kept'");
    await sleep(2500);
    assert.ok(await main.run("Boolean(document.querySelector('#kept'))"), 'what has not changed is not touched');
    site.set('/d/part.adoc', 'Included, second.');
    await until('the include', () => main.run("document.body.textContent.includes('Included, second.')"));
    site.set('/d/main.adoc', site.get('/d/main.adoc').replace('A preamble', 'Another preamble'));
    await until('the document', () => main.run("document.body.textContent.includes('Another preamble')"));
    assert.equal(await main.run('scrollY'), 500);
    await until('MathJax again', () => main.run("document.querySelectorAll('mjx-container svg').length === 3"));
  });
  await step('the service worker may stop', async () => {
    for (const it of (await browser.targets()).filter(isWorker)) {
      await browser.send('Target.closeTarget', { targetId: it.targetId });
    }
    site.set('/d/part.adoc', 'Included, third.');
    await until('the include', () => main.run("document.body.textContent.includes('Included, third.')"));
  });
  await step('a link to a place in the document', async () => {
    const page = await browser.open(`${SITE}/d/main.adoc#last`);
    await shown(page);
    await until('the place', () => page.run('scrollY > 300'));
    await page.close();
  });
  await step('the button switches off, and on again', async () => {
    await background('chrome.action.onClicked.dispatch({})');
    await until('the source', () => main.run("document.body.firstElementChild?.localName === 'pre' && document.body.innerText.startsWith('= Gro')"));
    assert.equal(await background('chrome.action.getBadgeText({})'), 'off');
    await background('chrome.action.onClicked.dispatch({})');
    await shown(main);
    assert.equal(await background('chrome.action.getBadgeText({})'), '');
  });
  await step('export', async () => {
    await browser.send('Browser.setDownloadBehavior', { behavior: 'allow', downloadPath: join(dir, 'downloads') });
    await main.send('Page.bringToFront');
    await background(`adocBrowser.exportTab(${tabOf(`${SITE}/d/main.adoc`)})`);
    await until('the file', () => readdirSync(join(dir, 'downloads')).includes('main.html'));
    const html = readFileSync(join(dir, 'downloads/main.html'), 'utf8');
    assert.match(html, /^<!DOCTYPE html>[^]*<title>Große Überschrift<\/title>[^]*Asciidoctor default stylesheet[^]*Included, third[^]*<\/html>\s*$/);
  });

  const evil = await browser.open(`${SITE}/d/evil.adoc`);
  await step('a document runs no scripts', async () => {
    await shown(evil);
    assert.ok(await evil.run("document.querySelectorAll('#content a:not(.include)').length") >= 3);
    await evil.run("document.querySelectorAll('#content a:not(.include)').forEach(it => it.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true })))", true);
    await sleep(500);
    assert.equal(await evil.run('window.pwned'), undefined);
    assert.equal(await evil.run("document.querySelectorAll('#content script, iframe, object, embed, form, base, #content meta, #content link, input, [onerror], [onload], [ontoggle]').length"), 0);
    assert.equal(await evil.run("[...document.querySelectorAll('[href]')].filter(it => /script:/.test(it.getAttribute('href'))).length"), 0);
    assert.ok(await evil.run("document.body.textContent.includes('The end.')"));
    assert.equal(await evil.run('location.href'), `${SITE}/d/evil.adoc`);
  });
  await step('nor would it if it got one past the sanitizer', async () => {
    await evil.run(`document.body.insertAdjacentHTML('beforeend', '<img src="/no2" onerror="window.pwned = 1"><svg onload="window.pwned = 2"></svg>')`);
    await evil.run("(() => { const it = document.createElement('script'); it.textContent = 'window.pwned = 3'; document.body.append(it); })()");
    await sleep(500);
    assert.equal(await evil.run('window.pwned'), undefined);
  });
  await step('a document reads neither other sites nor this computer', async () => {
    const all = await evil.run('document.body.textContent');
    assert.doesNotMatch(all, /SECRET|localhost\s/);
    assert.match(all, /Unresolved directive in evil.adoc - include::redirect.adoc/);
    assert.equal(await evil.run("document.querySelector('a.include').href"), `${OTHER}/d/secret.adoc`);
  });
  await step('with allow-uri-read it reads other sites, without their cookies', async () => {
    const cookies = await browser.open(`${OTHER}/d/select.html`);
    await cookies.run("document.cookie = 'session=1'");
    await set({ attributes: 'allow-uri-read' });
    await until('the other site', () => evil.run("document.body.textContent.includes('SECRET')"));
    assert.doesNotMatch(await evil.run('document.body.textContent'), /SECRET2/);
    assert.doesNotMatch(await evil.run('document.body.textContent'), /broadcasthost/);
    const asked = requests.filter(it => it.path === '/d/secret.adoc');
    assert.ok(asked.length > 0);
    assert.equal(asked[asked.length - 1].cookie, undefined);
    await set({});
    await cookies.close();
  });
  await evil.close();

  await step('pages that a site makes of AsciiDoc are left alone', async () => {
    const page = await browser.open(`${SITE}/d/page.adoc`);
    await sleep(700);
    assert.equal(await text(page, '#own'), 'A page of the site');
    assert.equal(await page.run('document.body.dataset.adocBrowser'), undefined);
    await page.close();
  });
  await step('a site with a strict policy', async () => {
    const page = await browser.open(`${SITE}/d/strict.adoc`);
    await shown(page);
    assert.equal(await text(page, 'h1'), 'Strict');
    assert.match((await page.drawnWith('h1')).join(), /^Open Sans/, 'whatever the policy says of fonts');
    assert.ok(await page.run("getComputedStyle(document.body).fontFamily.includes('Noto Serif')"));
    await until('the font', () => page.run("[...document.fonts].some(it => it.family === 'FontAwesome' && it.status === 'loaded')"));
    await page.close();
  });
  await step('a document of the type text/asciidoc', async () => {
    const page = await browser.open(`${SITE}/d/type.adoc`);
    await shown(page);
    assert.equal(await text(page, 'h1'), 'Typed');
    await page.close();
  });
  await step('.txt only when allowed', async () => {
    const page = await browser.open(`${SITE}/d/plain.txt`);
    await sleep(700);
    assert.equal(await page.run('document.body.innerText.trim()'), '= Text');
    assert.equal(await page.run("getComputedStyle(document.documentElement).visibility"), 'visible');
    await set({ allowTxt: true });
    await shown(page);
    assert.equal(await text(page, 'h1'), 'Text');
    await set({});
    await until('the source', () => page.run("document.body.innerText.trim() === '= Text'"));
    await page.close();
  });
  await step('attributes in the address', async () => {
    const page = await browser.open(`${SITE}/d/type.adoc?stylesheet=plain&doctitle=Other`);
    await shown(page);
    assert.ok(await page.run("getComputedStyle(document.body).fontFamily.includes('system-ui')"));
    await page.close();
  });
  await step('diagrams, by a Kroki server, when switched on', async () => {
    const page = await browser.open(`${SITE}/d/diagram.adoc`);
    await shown(page);
    assert.equal(await page.run("document.querySelectorAll('img').length"), 0);
    await set({ diagrams: true, krokiServer: `${SITE}/kroki` });
    await until('diagrams', () => page.run("document.querySelectorAll('img').length === 2 && [...document.images].every(it => it.complete && it.naturalWidth)"));
    assert.ok(requests.some(it => it.path.startsWith('/kroki/plantuml/svg/eJ')));
    assert.ok(requests.some(it => it.path.startsWith('/kroki/ditaa/svg/eJ')));
    await set({});
    await page.close();
  });
  await step('a theme and a script of one\'s own', async () => {
    await background("chrome.storage.local.set({ 'theme:mine': 'body { background: rgb(1, 2, 3) }', 'script:mine': \"document.body.dataset.mine = document.querySelector('h1')?.textContent ?? 'before'\" })");
    // At once, while the pages are still busy with the former.
    await set({ theme: 'mine', script: 'mine', scriptWhen: 'after' });
    await until('the theme', () => main.run("getComputedStyle(document.body).backgroundColor === 'rgb(1, 2, 3)'"));
    assert.ok(await main.run("!getComputedStyle(document.body).fontFamily.includes('Noto Serif')"), 'in the place of the other');
    await until('the script', () => main.run("document.body.dataset.mine === 'Große Überschrift'"));
    await set({});
    await until('the theme', () => main.run("getComputedStyle(document.body).fontFamily.includes('Noto Serif')"));
    await main.run('void delete document.body.dataset.mine');
  });
  await step('the themes', async () => {
    for (const theme of ['plain', 'serif', 'night']) {
      const sheets = await main.run('document.adoptedStyleSheets.length');
      await set({ theme });
      await until(theme, () => main.run(`document.adoptedStyleSheets.length !== ${sheets} || ${theme !== 'plain'}`));
      await sleep(400);
      writeFileSync(join(dir, `shots/${theme}.png`), await main.shot('light'));
    }
    assert.equal(await main.run('getComputedStyle(document.body).backgroundColor'), 'rgb(30, 30, 30)');
    await set({});
  });
  await step('what is selected, in a page or in a field', async () => {
    const page = await browser.open(`${SITE}/d/select.html`);
    await until('the page', () => page.run("Boolean(document.querySelector('#s'))"));
    const preview = async select => {
      await page.run(select);
      await background(`adocBrowser.previewSelection(${tabOf(`${SITE}/d/select.html`)})`);
      const target = await until('the preview', async () => (await browser.targets()).find(it => it.url.includes('/preview.html#')));
      const it = await browser.attach(target.targetId);
      await shown(it);
      return it;
    };
    const first = await preview("getSelection().selectAllChildren(document.querySelector('#s'))");
    assert.equal(await text(first, 'h2'), 'Chosen');
    assert.equal(await first.run("document.querySelectorAll('li').length"), 2);
    await first.close();
    await until('it is closed', async () => !(await browser.targets()).some(it => it.url.includes('/preview.html#')));
    await page.run('getSelection().empty()');
    const second = await preview("(() => { const it = document.querySelector('#t'); it.focus(); it.select(); })()");
    assert.equal(await text(second, 'h1'), 'In a field');
    await second.close();
    await page.close();
  });
  await step('formulas in what is selected', async () => {
    site.set('/d/select2.html', { type: 'text/html', body: '<pre id="s">:stem:\n\nstem:[y^2]</pre>' });
    const page = await browser.open(`${SITE}/d/select2.html`);
    await until('the page', () => page.run("Boolean(document.querySelector('#s'))"));
    await page.run("getSelection().selectAllChildren(document.querySelector('#s'))");
    await background(`adocBrowser.previewSelection(${tabOf(`${SITE}/d/select2.html`)})`);
    const target = await until('the preview', async () => (await browser.targets()).find(it => it.url.includes('/preview.html#')));
    const preview = await browser.attach(target.targetId);
    await until('MathJax', () => preview.run("Boolean(document.querySelector('mjx-container svg'))"));
    await preview.close();
    await page.close();
  });

  await step('local files', async () => {
    const page = await browser.open(pathToFileURL(join(dir, 'local/a b.adoc')).href);
    await shown(page);
    assert.equal(await text(page, 'h1'), 'Local');
    assert.ok(await page.run("document.body.textContent.includes('Included locally.')"));
    await until('the image', () => page.run('document.images[0].naturalWidth > 0'));
    writeFileSync(join(dir, 'local/sub/c.adoc'), 'Changed locally.');
    await until('the change', () => page.run("document.body.textContent.includes('Changed locally.')"));
    await page.run("location.hash = '#x'");
    writeFileSync(join(dir, 'local/sub/c.adoc'), 'Changed with a fragment.');
    await until('the change', () => page.run("document.body.textContent.includes('Changed with a fragment.')"));
    await page.close();
  });

  await step('the options', async () => {
    const page = await browser.open(`chrome-extension://${id}/options.html`);
    await until('the options', () => page.run("document.querySelector('#theme')?.value === 'asciidoctor'"));
    assert.equal(await page.run("document.querySelector('#file-access').hidden"), true);
    assert.equal(await page.run("document.querySelector('#user-scripts').hidden"), true);
    writeFileSync(join(dir, 'shots/options.png'), await page.shot('light'));
    await page.run(`(() => {
      const set = (id, value) => { const it = document.getElementById(id); it[it.type === 'checkbox' ? 'checked' : 'value'] = value; it.dispatchEvent(new Event('input')); };
      set('attributes', 'toc=right sectnums'); set('safe', 'server'); set('allowAd', true); set('pollLocal', '5'); set('theme', 'serif');
    })()`);
    const settings = await until('what is saved', () => background("chrome.storage.local.get('settings').then(it => it.settings?.theme === 'serif' && it.settings)"));
    assert.deepEqual([settings.attributes, settings.safe, settings.allowAd, settings.pollLocal, settings.enabled], ['toc=right sectnums', 'server', true, 5, true]);
    await until('it applies', () => main.run("document.body.className === 'article toc2 toc-right' && document.querySelector('h2').textContent.startsWith('1. ')"));
    assert.deepEqual(page.errors, []);
    const upload = async (input, name, content) => page.run(`(async () => {
      const it = document.querySelector('${input}');
      const data = new DataTransfer();
      data.items.add(new File([${JSON.stringify(content)}], '${name}'));
      it.files = data.files;
      it.dispatchEvent(new Event('change'));
    })()`);
    await upload('#add-theme', 'pink.css', 'body { background: pink }');
    await until('the theme', () => main.run("getComputedStyle(document.body).backgroundColor === 'rgb(255, 192, 203)'"));
    await upload('#add-theme', 'pink.css', 'body { background: tan }');
    await until('another one of the same name', () => main.run("getComputedStyle(document.body).backgroundColor === 'rgb(210, 180, 140)'"));
    await page.run("document.querySelector('#remove-theme').click()");
    await until('the theme is gone', () => main.run("getComputedStyle(document.body).backgroundColor !== 'rgb(210, 180, 140)'"));
    assert.equal(await page.run("document.querySelector('#theme').value"), 'asciidoctor');
    assert.deepEqual(page.errors, []);
  });
  await step('nothing went wrong unnoticed', async () => {
    const { errors, warnings } = await extensions.run(`chrome.developerPrivate.getExtensionInfo('${id}').then(it => ({ errors: [...it.manifestErrors, ...it.runtimeErrors].map(e => e.message + ' ' + e.source) }))`);
    assert.deepEqual(errors, [], String(warnings));
    assert.deepEqual(main.errors, []);
  });
} finally {
  await browser.stop();
  server.close();
  if (!given) {
    await sleep(300);
    rmSync(dir, { recursive: true, force: true, maxRetries: 5 });
  }
}
console.log(`${count - failed.length} of ${count} are ok`);
process.exit(failed.length ? 1 : 0);
