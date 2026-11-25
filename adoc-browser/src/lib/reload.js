/** Whether a document has changed, which is one of its files having changed, or the settings. */

/** Stands for all that a page is made of. */
export async function fingerprint(source, files, settings) {
  const encoder = new TextEncoder();
  const parts = [encoder.encode(JSON.stringify(settings)), encoder.encode(source)];
  for (const [url, bytes] of files) {
    parts.push(encoder.encode(url), bytes ?? encoder.encode('\0none'));
  }
  // Each part is hashed by itself, so that where one ends makes a difference.
  const hashes = await Promise.all(parts.map(it => crypto.subtle.digest('SHA-256', it)));
  const all = await crypto.subtle.digest('SHA-256', await new Blob(hashes).arrayBuffer());
  return Array.from(new Uint8Array(all), it => it.toString(16).padStart(2, '0')).join('');
}

/**
 * Renders a document, unless it is as it was.
 *
 * @param {Object} it
 * @param {string} it.url the address of the document
 * @param {string|null} it.known the fingerprint of what is shown, if something is
 * @param {Map<*, Object>} it.memory what is known of other calls; it may be empty at any time
 * @param {*} it.key says which tab this is in the memory
 * @param {Object} it.settings what the page depends on besides its files
 * @param {function(string): Promise<string|null>} it.fetchSource
 * @param {function(string, boolean): Promise<Uint8Array|null>} it.fetchFile
 * @param {function(Object): Promise<Object>} it.convert see convert.js; is given the source and what is fetched
 * @returns {Promise<Object>} {gone}, {unchanged} or what convert returns, with the source and a fingerprint
 */
export async function render({ url, known, memory, key, settings, fetchSource, fetchFile, convert }) {
  const source = await fetchSource(url);
  if (source === null) {
    return { gone: true };
  }
  const remembered = memory.get(key);
  let content = null;
  if (known && remembered?.url === url && remembered.fingerprint === known) {
    content = new Map(await Promise.all(remembered.files.map(async ([file, own]) => {
      try {
        return [file, await fetchFile(file, own)];
      } catch {
        return [file, null];
      }
    })));
    if (await fingerprint(source, content, settings) === known) {
      return { unchanged: true };
    }
  }
  const result = await convert({ source, content });
  result.source = source;
  result.fingerprint = await fingerprint(source, result.files, settings);
  const site = new URL(url);
  const own = file => new URL(file).protocol === site.protocol && new URL(file).host === site.host;
  memory.set(key, { url, fingerprint: result.fingerprint, files: [...result.files.keys()].map(it => [it, own(it)]) });
  return known === result.fingerprint ? { unchanged: true } : result;
}
