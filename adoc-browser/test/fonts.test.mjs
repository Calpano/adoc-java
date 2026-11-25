import { test } from 'node:test';
import assert from 'node:assert/strict';
import { facesOf } from '../build.mjs';
import { neededFonts } from '../src/lib/fonts.js';

const CSS = `@font-face {
  font-family: 'X Variable';
  font-style: normal;
  font-weight: 300 800;
  src: url(./files/x-greek.woff2) format('woff2-variations');
  unicode-range: U+0370-03FF,U+2126;
}
@font-face {
  font-style: italic;
  font-weight: 300 800;
  src: url(./files/x-latin.woff2) format('woff2-variations');
  unicode-range: U+0000-00FF;
}`;

test('only the fonts for the letters of a text', () => {
  const faces = facesOf(CSS, 'X');
  assert.deepEqual(faces[0], { family: 'X', style: 'normal', weight: '300 800', range: 'U+0370-03FF,U+2126', file: 'x-greek.woff2' });
  const files = text => neededFonts(faces, text).map(it => it.file);
  assert.deepEqual(files('abc'), ['x-latin.woff2']);
  assert.deepEqual(files('Ω'), ['x-greek.woff2']);
  assert.deepEqual(files('aλ'), ['x-greek.woff2', 'x-latin.woff2']);
  assert.deepEqual(files('😀'), []);
});
