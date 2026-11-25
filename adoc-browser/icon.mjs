/** Draws the icon: a page with a heading, as PNG. There is nothing to draw it with but this. */
import { deflateSync, crc32 } from 'node:zlib';

const BACK = [0x1f, 0x7a, 0x74];
const PAGE = [0xfd, 0xfb, 0xf4];
const INK = [0x1c, 0x2b, 0x33];
const ACCENT = [0xe0, 0x7a, 0x3f];

function rounded(x, y, left, top, right, bottom, radius) {
  const dx = Math.max(left + radius - x, x - (right - radius), 0);
  const dy = Math.max(top + radius - y, y - (bottom - radius), 0);
  return x >= left && x <= right && y >= top && y <= bottom && dx * dx + dy * dy <= radius * radius;
}

/** The colour at a place, both from 0 to 1. */
function colorAt(x, y) {
  if (!rounded(x, y, 0.02, 0.02, 0.98, 0.98, 0.2)) {
    return null;
  }
  if (!rounded(x, y, 0.2, 0.13, 0.8, 0.87, 0.05)) {
    return BACK;
  }
  const bar = (left, right, middle, half) => x >= left && x <= right && Math.abs(y - middle) <= half;
  // The sign of a heading.
  if (bar(0.3, 0.52, 0.27, 0.035) || bar(0.3, 0.52, 0.38, 0.035)) {
    return ACCENT;
  }
  return bar(0.3, 0.7, 0.53, 0.028) || bar(0.3, 0.7, 0.64, 0.028) || bar(0.3, 0.58, 0.75, 0.028) ? INK : PAGE;
}

function chunk(type, data) {
  const out = Buffer.alloc(data.length + 12);
  out.writeUInt32BE(data.length, 0);
  out.write(type, 4, 'latin1');
  data.copy(out, 8);
  out.writeUInt32BE(crc32(out.subarray(4, data.length + 8)), data.length + 8);
  return out;
}

export function icon(size) {
  const samples = 8;
  const rows = [];
  for (let row = 0; row < size; row++) {
    const line = Buffer.alloc(1 + size * 4);
    for (let column = 0; column < size; column++) {
      const sum = [0, 0, 0];
      let covered = 0;
      for (let i = 0; i < samples * samples; i++) {
        const color = colorAt((column + (i % samples + 0.5) / samples) / size, (row + (Math.floor(i / samples) + 0.5) / samples) / size);
        if (color) {
          covered++;
          color.forEach((it, at) => { sum[at] += it; });
        }
      }
      if (covered) {
        line.set([...sum.map(it => Math.round(it / covered)), Math.round(255 * covered / samples / samples)], 1 + column * 4);
      }
    }
    rows.push(line);
  }
  const head = Buffer.alloc(13);
  head.writeUInt32BE(size, 0);
  head.writeUInt32BE(size, 4);
  head.set([8, 6, 0, 0, 0], 8);
  return Buffer.concat([
    Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
    chunk('IHDR', head), chunk('IDAT', deflateSync(Buffer.concat(rows), { level: 9 })), chunk('IEND', Buffer.alloc(0)),
  ]);
}
