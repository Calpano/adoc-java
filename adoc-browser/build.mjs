/**
 * Writes the extension to dist/: {@code node build.mjs}. It needs adoc-js/target/js, and takes what there is of the
 * optional packages; nothing of them is run, but copied.
 */
import { cpSync, existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { dirname, join } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { icon } from './icon.mjs';
import { matchPatterns } from './src/lib/urls.js';

const HERE = dirname(fileURLToPath(import.meta.url));

export function manifest(version) {
  return {
    manifest_version: 3,
    name: 'adoc Browser Preview',
    version,
    description: 'Shows AsciiDoc® files (.adoc, .asciidoc, .ad, .asc, .txt) as HTML, rendered as Asciidoctor does.',
    minimum_chrome_version: '130',
    icons: Object.fromEntries([16, 32, 48, 128].map(it => [it, `icons/${it}.png`])),
    action: { default_title: 'adoc Browser Preview: on', default_icon: { 16: 'icons/16.png', 32: 'icons/32.png' } },
    background: { service_worker: 'background.js', type: 'module' },
    options_ui: { page: 'options.html', open_in_tab: true },
    content_scripts: [{ matches: matchPatterns(), js: ['content.js'], run_at: 'document_start' }],
    commands: {
      _execute_action: {
        suggested_key: { default: 'Alt+Shift+R' },
        description: 'Switch between the rendered document and its source',
      },
      'export-html': { suggested_key: { default: 'Alt+Shift+E' }, description: 'Export the document as an HTML file' },
    },
    permissions: ['activeTab', 'contextMenus', 'scripting', 'storage', 'userScripts'],
    // Includes are read by the service worker, and can have any name.
    host_permissions: ['http://*/*', 'https://*/*', 'file:///*'],
    content_security_policy: {
      extension_pages: "default-src 'self'; script-src 'self' 'wasm-unsafe-eval'; object-src 'none'; base-uri 'none'; "
        + "form-action 'none'; style-src 'self' 'unsafe-inline'; img-src * data:; media-src *; font-src 'self' data:; "
        + "connect-src * file:; frame-src https://www.youtube.com https://www.youtube-nocookie.com https://player.vimeo.com "
        + 'https://fast.wistia.com',
    },
  };
}

/**
 * Joins modules into one script, which a content script has to be: their imports, which have to be in the list, and
 * the word export go, and the rest goes into a function. No two of them may have a name in common.
 */
export function joined(files, read) {
  const names = new Map();
  const parts = files.map(file => {
    const source = read(file)
      .replace(/^import \{[^}]*\} from '([^']+)';\n/gm, (all, from) => {
        const target = join(dirname(file), from);
        if (files.indexOf(target) < 0 || files.indexOf(target) > files.indexOf(file)) {
          throw new Error(`${file} imports ${target}, which does not come before it`);
        }
        return '';
      })
      .replace(/^export (?=(async )?(function|const|class) )/gm, '');
    const left = /^(import|export)\b.*/m.exec(source);
    if (left) {
      throw new Error(`${file}: ${left[0]}`);
    }
    for (const [, name] of source.matchAll(/^(?:async )?(?:function|const|let|class) (\w+)/gm)) {
      if (names.has(name)) {
        throw new Error(`${name} is in ${names.get(name)} and ${file}`);
      }
      names.set(name, file);
    }
    return `// ${file}\n${source}`;
  });
  return `(() => {\n'use strict';\n${parts.join('\n')}})();\n`;
}

/** A module of a script for Node.js that requires nothing. */
export function asModule(source) {
  return `const module = { exports: {} };\n(function (module, exports) {\n${source}\n}).call({}, module, module.exports);\n`
    + 'export default module.exports;\n';
}

/** The emojis by name, read off the source of gemoji, which is data in the form of a program. */
export function emojisOf(source) {
  const emojis = {};
  for (const [, emoji, names] of source.matchAll(/emoji: '([^']+)',\s*names: \[([^\]]*)\]/g)) {
    for (const [, name] of names.matchAll(/'([^']+)'/g)) {
      emojis[name] = emoji;
    }
  }
  return emojis;
}

/** The style sheet that the engine puts into pages. */
export function defaultStylesheet(engine) {
  const page = engine.convert('', { standalone: true, safe: 'safe', attributes: { 'webfonts!': '' } });
  return /<style>\n([^]*?)\n?<\/style>/.exec(page)[1];
}

/** Without the font, which the page gets in another way. */
export function withoutFonts(css) {
  return css.replace(/@font-face\s*\{[^}]*\}/g, '');
}

/** The faces in a style sheet of Fontsource: what is in a family, by which letters. */
export function facesOf(css, family) {
  return [...css.matchAll(/@font-face\s*\{([^}]*)\}/g)].map(([, face]) => {
    const value = name => new RegExp(`${name}:\\s*([^;]+);`).exec(face)[1].trim();
    return {
      family, style: value('font-style'), weight: value('font-weight'), range: value('unicode-range'),
      file: /url\(\.\/files\/([^)]+)\)/.exec(face)[1],
    };
  });
}

/** The fonts that the style sheet of Asciidoctor is made for. */
const FONTS = { 'noto-serif': 'Noto Serif', 'open-sans': 'Open Sans', 'noto-sans-mono': 'Noto Sans Mono' };

function build() {
  const engineDir = join(HERE, '../adoc-js/target/js');
  const modules = join(HERE, 'node_modules');
  const dist = join(HERE, 'dist');
  const src = join(HERE, 'src');
  if (!existsSync(join(engineDir, 'adoc.js'))) {
    throw new Error('there is no adoc.js: run "mvn -Pjs -pl adoc-js -am package" in the directory above first');
  }
  rmSync(dist, { recursive: true, force: true });
  mkdirSync(join(dist, 'vendor'), { recursive: true });
  const text = file => readFileSync(file, 'utf8');
  const write = (name, content) => {
    mkdirSync(dirname(join(dist, name)), { recursive: true });
    writeFileSync(join(dist, name), content);
  };
  const copy = (from, to) => cpSync(from, join(dist, to), { recursive: true });
  const has = (...names) => names.every(it => existsSync(join(modules, it, 'package.json')));

  const { version } = JSON.parse(text(join(HERE, 'package.json')));
  write('manifest.json', JSON.stringify(manifest(version), null, 2));
  [16, 32, 48, 128].forEach(it => write(`icons/${it}.png`, icon(it)));
  copy(join(src, 'lib'), 'lib');
  copy(join(src, 'css'), 'css');
  ['background.js', 'options.html', 'preview.html'].forEach(it => copy(join(src, it), it));
  write('content.js', joined(['lib/urls.js', 'lib/fonts.js', 'page/sanitize.js', 'page/show.js', 'page/content.js'], it => text(join(src, it))));
  for (const name of ['sanitize', 'show', 'preview', 'options']) {
    write(`${name}.js`, text(join(src, `page/${name}.js`)).replaceAll("'../lib/", "'./lib/"));
  }

  copy(join(engineDir, 'adoc.js'), 'vendor/adoc.js');
  createRequire(import.meta.url)(join(engineDir, 'adoc.js'));
  write('css/asciidoctor.css', defaultStylesheet(globalThis.adoc));

  const features = {
    highlighting: has('vscode-textmate', 'vscode-oniguruma'), math: has('mathjax'), fontAwesome: has('font-awesome'),
    fonts: has(...Object.keys(FONTS).map(it => `@fontsource-variable/${it}`)), emojis: has('gemoji'),
  };
  if (features.highlighting) {
    for (const name of ['vscode-textmate', 'vscode-oniguruma']) {
      write(`vendor/${name}.js`, asModule(text(join(modules, name, 'release/main.js'))));
    }
    copy(join(modules, 'vscode-oniguruma/release/onig.wasm'), 'vendor/onig.wasm');
    write('vendor/highlight.js', text(join(engineDir, 'highlight.mjs'))
      .replace("from 'vscode-textmate'", "from './vscode-textmate.js'").replace("from 'vscode-oniguruma'", "from './vscode-oniguruma.js'")
      .replace("from './scopes.mjs'", "from './scopes.js'"));
    copy(join(engineDir, 'scopes.mjs'), 'vendor/scopes.js');
    ['grammars', 'styles', 'languages.tsv', 'styles.txt'].forEach(it => copy(join(engineDir, it), `vendor/${it}`));
    copy(join(engineDir, 'NOTICE'), 'vendor/licenses/grammars.txt');
    copy(join(modules, 'vscode-textmate/LICENSE.md'), 'vendor/licenses/vscode-textmate.txt');
    copy(join(modules, 'vscode-oniguruma/LICENSE.txt'), 'vendor/licenses/vscode-oniguruma.txt');
  } else {
    write('vendor/highlight.js', 'export const createHighlighter = null;\n');
  }
  if (features.math) {
    copy(join(modules, 'mathjax/es5/tex-svg-full.js'), 'vendor/mathjax/tex-svg-full.js');
    copy(join(modules, 'mathjax/es5/input/asciimath.js'), 'vendor/mathjax/asciimath.js');
    copy(join(modules, 'mathjax/es5/ui/safe.js'), 'vendor/mathjax/safe.js');
    copy(join(modules, 'mathjax/LICENSE'), 'vendor/licenses/mathjax.txt');
  }
  if (features.fontAwesome) {
    write('vendor/font-awesome.css', withoutFonts(text(join(modules, 'font-awesome/css/font-awesome.min.css'))));
    copy(join(modules, 'font-awesome/fonts/fontawesome-webfont.woff2'), 'vendor/fontawesome-webfont.woff2');
    copy(join(modules, 'font-awesome/README.md'), 'vendor/licenses/font-awesome.txt');
  }
  const faces = [];
  if (features.fonts) {
    for (const [name, family] of Object.entries(FONTS)) {
      const dir = join(modules, '@fontsource-variable', name);
      for (const sheet of ['wght.css', 'wght-italic.css'].filter(it => existsSync(join(dir, it)))) {
        faces.push(...facesOf(text(join(dir, sheet)), family));
      }
      copy(join(dir, 'LICENSE'), `vendor/licenses/${name}.txt`);
    }
    faces.forEach(({ family, file }) => {
      const name = Object.keys(FONTS).find(it => FONTS[it] === family);
      copy(join(modules, '@fontsource-variable', name, 'files', file), `vendor/fonts/${file}`);
    });
  }
  write('vendor/fonts.js', `export const FONTS = ${JSON.stringify(faces)};\n`);
  if (features.emojis) {
    copy(join(modules, 'gemoji/license'), 'vendor/licenses/gemoji.txt');
  }
  const emojis = features.emojis ? emojisOf(text(join(modules, 'gemoji/index.js'))) : {};
  write('vendor/emojis.js', `export const EMOJIS = ${JSON.stringify(emojis)};\n`);
  const styles = features.highlighting ? text(join(engineDir, 'styles.txt')).trim().split('\n') : [];
  write('vendor/features.js', `export const FEATURES = ${JSON.stringify(features)};\nexport const STYLES = ${JSON.stringify(styles)};\n`);
  console.log(`${dist}: version ${version}`);
  for (const [name, there] of Object.entries(features)) {
    console.log(`  ${there ? 'with' : 'without'} ${name}`);
  }
}

if (import.meta.url === pathToFileURL(process.argv[1]).href) {
  build();
}
