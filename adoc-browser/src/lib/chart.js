/** Charts of comma-separated values: the first line has the labels, and each other line is a series. */

const COLORS = ['#3778a8', '#7a9a2e', '#b5651d', '#8a5a9e', '#a83250', '#2e8b83'];
const escape = text => String(text).replace(/[&<>"]/g, it => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[it]);
const number = value => +(+value).toFixed(2);

export function parse(text) {
  const rows = text.split(/\r?\n/).filter(it => it.trim()).map(it => it.split(',').map(cell => cell.trim()));
  return { labels: rows[0] ?? [], series: rows.slice(1).map(row => row.map(it => (it === '' || isNaN(it) ? null : +it))) };
}

/** Steps for an axis that are easy to read, and enclose both ends. */
export function scale(low, high, count = 5) {
  if (low === high) {
    [low, high] = low === 0 ? [0, 1] : [Math.min(0, low), Math.max(0, high)];
  }
  const rough = (high - low) / count;
  const magnitude = 10 ** Math.floor(Math.log10(rough));
  const step = [1, 2, 5, 10].map(it => it * magnitude).find(it => it >= rough);
  const steps = [];
  for (let at = Math.floor(low / step); at <= Math.ceil(high / step); at++) {
    steps.push(+(at * step).toPrecision(12));
  }
  return steps;
}

function size(value, fallback) {
  const it = parseInt(value, 10);
  return it >= 50 && it <= 5000 ? it : fallback;
}

/** @param {string} type line or bar */
export function svg(text, type, givenWidth, givenHeight) {
  const { labels, series } = parse(text);
  const width = size(givenWidth, 600);
  const height = size(givenHeight, 400);
  const values = series.flat().filter(it => it !== null);
  const bars = type === 'bar';
  const steps = scale(Math.min(bars ? 0 : Infinity, ...values, ...(values.length ? [] : [0])),
    Math.max(bars ? 0 : -Infinity, ...values, ...(values.length ? [] : [0])));
  const left = 12 + 7 * Math.max(...steps.map(it => String(it).length));
  const [top, right, bottom] = [10, 15, 28];
  const y = value => number(top + (height - top - bottom) * (1 - (value - steps[0]) / (steps[steps.length - 1] - steps[0])));
  const slots = Math.max(labels.length, 1);
  const slot = (width - left - right) / (bars ? slots : Math.max(slots - 1, 1));
  const x = at => number(left + slot * (bars ? at + 0.5 : at));
  const out = [`<svg class="adoc-chart" xmlns="http://www.w3.org/2000/svg" role="img" viewBox="0 0 ${width} ${height}" width="${width}" height="${height}">`];
  for (const step of steps) {
    out.push(`<line class="grid" x1="${left}" y1="${y(step)}" x2="${width - right}" y2="${y(step)}" stroke="#8886"></line>`,
      `<text x="${left - 6}" y="${y(step) + 4}" text-anchor="end" font-size="12" fill="currentColor">${step}</text>`);
  }
  labels.forEach((label, at) => out.push(
    `<text x="${x(at)}" y="${height - 8}" text-anchor="middle" font-size="12" fill="currentColor">${escape(label)}</text>`));
  series.forEach((row, index) => {
    const color = COLORS[index % COLORS.length];
    if (bars) {
      const each = slot * 0.8 / series.length;
      row.forEach((value, at) => value !== null && out.push(`<rect x="${number(left + slot * (at + 0.1) + each * index)}" y="${
        Math.min(y(value), y(0))}" width="${number(each * 0.9)}" height="${number(Math.abs(y(value) - y(0)))}" fill="${color}"></rect>`));
      return;
    }
    let path = '';
    row.forEach((value, at) => {
      if (value !== null) {
        path += `${path && row[at - 1] !== null ? 'L' : 'M'}${x(at)} ${y(value)}`;
        out.push(`<circle cx="${x(at)}" cy="${y(value)}" r="3" fill="${color}"></circle>`);
      }
    });
    out.push(`<path d="${path}" fill="none" stroke="${color}" stroke-width="2"></path>`);
  });
  return out.join('') + '</svg>';
}

/** The extension: the block macro {@code chart::data.csv[line,600,400]}, and the block {@code [chart,bar]}. */
export function chartExtension(readText) {
  return registry => {
    const positional = ['type', 'width', 'height'];
    const block = (self, parent, text, attributes) => self.createPassBlock(parent, [
      '<div class="openblock chart">',
      ...(attributes.title ? [`<div class="title">${escape(attributes.title)}</div>`] : []),
      `<div class="content">${svg(text, attributes.type, attributes.width, attributes.height)}</div>`,
      '</div>',
    ], {});
    registry.blockMacro('chart', function () {
      this.positionalAttributes(...positional);
      this.process((parent, target, attributes) => {
        const text = readText(parent, target);
        if (text === null) {
          parent.getDocument().log('WARN', `chart file not found: ${target}`);
          return this.createParagraph(parent, `Unresolved chart - chart::${target}[]`, {});
        }
        return block(this, parent, text, attributes);
      });
    });
    registry.block('chart', function () {
      this.positionalAttributes(...positional);
      this.onContext('literal', 'listing');
      this.contentModel('raw');
      this.process((parent, reader, attributes) => block(this, parent, reader.read(), attributes));
    });
  };
}
