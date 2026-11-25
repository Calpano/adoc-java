/** Reads documents and their files, on behalf of a document that is not trusted. */
import { isSourceType, origin, withoutFragment } from './urls.js';

async function get(url, own) {
  const address = withoutFragment(url);
  const response = await fetch(address, {
    cache: 'no-store',
    // Another site is asked as anybody would ask it: a document must not read what only its reader may.
    credentials: own ? 'include' : 'omit',
    headers: address.startsWith('file:') ? {} : { Accept: 'text/plain, text/asciidoc, */*;q=0.8' },
  });
  // Local files have no status.
  if (!response.ok && response.status !== 0) {
    return null;
  }
  if (own && response.url && origin(response.url) !== origin(address)) {
    // The site has sent us to another one, with that one's cookies.
    return null;
  }
  if (!own && !/^https?:/.test(response.url || address)) {
    return null;
  }
  return response;
}

/** @returns {Promise<Uint8Array|null>} */
export async function fetchFile(url, own) {
  const response = await get(url, own);
  return response && new Uint8Array(await response.arrayBuffer());
}

/** The text of a document, or null when it is a page, or is not there. */
export async function fetchSource(url) {
  const response = await get(url, true);
  if (!response || !isSourceType(response.headers.get('content-type'))) {
    return null;
  }
  const bytes = new Uint8Array(await response.arrayBuffer());
  // AsciiDoc is UTF-8, whatever the server says, unless it starts with the mark of UTF-16.
  const utf16 = bytes[0] === 0xff && bytes[1] === 0xfe ? 'utf-16le' : bytes[0] === 0xfe && bytes[1] === 0xff ? 'utf-16be' : 'utf-8';
  return new TextDecoder(utf16).decode(bytes);
}
