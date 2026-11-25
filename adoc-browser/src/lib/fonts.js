/** Which of the fonts that Asciidoctor's style sheet is made for a text needs. */

function rangesOf(text) {
  return text.split(',').map(it => {
    const [from, to = from] = it.trim().slice(2).split('-');
    return [parseInt(from, 16), parseInt(to, 16)];
  });
}

/**
 * @param {Array<{file: string, range: string}>} fonts
 * @return those that have any letter of the text
 */
export function neededFonts(fonts, text) {
  const codes = [...new Set(text)].map(it => it.codePointAt(0));
  return fonts.filter(({ range }) => {
    const ranges = rangesOf(range);
    return codes.some(code => ranges.some(([from, to]) => code >= from && code <= to));
  });
}
