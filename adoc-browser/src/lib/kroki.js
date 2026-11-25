/**
 * Diagrams that a Kroki server draws. The engine does PlantUML, Salt, Graphviz and Mermaid by itself; these are the
 * other ones, done the same way.
 */

export const TYPES = ['actdiag', 'blockdiag', 'bpmn', 'bytefield', 'c4plantuml', 'd2', 'dbml', 'diagramsnet', 'ditaa',
  'erd', 'excalidraw', 'nomnoml', 'nwdiag', 'packetdiag', 'pikchr', 'rackdiag', 'seqdiag', 'structurizr', 'svgbob',
  'symbolator', 'tikz', 'umlet', 'vega', 'vegalite', 'wavedrom', 'wireviz'];

const base64url = bytes => {
  let text = '';
  for (let at = 0; at < bytes.length; at += 8192) {
    text += String.fromCharCode(...bytes.subarray(at, at + 8192));
  }
  return btoa(text).replace(/\+/g, '-').replace(/\//g, '_');
};

const fromBase64url = text => Uint8Array.from(atob(text.replace(/-/g, '+').replace(/_/g, '/')), it => it.charCodeAt(0));

/** In the format of zlib, but not compressed, which would have to be waited for. */
export function stored(bytes) {
  const out = [0x78, 0x01];
  let a = 1;
  let b = 0;
  for (let at = 0; at < bytes.length || at === 0; at += 65535) {
    const part = bytes.subarray(at, at + 65535);
    out.push(at + 65535 >= bytes.length ? 1 : 0, part.length & 255, part.length >> 8, ~part.length & 255, (~part.length >> 8) & 255);
    for (const it of part) {
      out.push(it);
      a = (a + it) % 65521;
      b = (b + a) % 65521;
    }
  }
  return Uint8Array.from([...out, b >> 8, b & 255, a >> 8, a & 255]);
}

export const encode = text => base64url(stored(new TextEncoder().encode(text)));

async function through(stream, bytes) {
  return new Uint8Array(await new Response(new Blob([bytes]).stream().pipeThrough(stream)).arrayBuffer());
}

/** Compresses what is in the addresses of images, as a server does not take long ones. */
export async function compress(html, server) {
  const base = server.replace(/\/$/, '') + '/';
  const found = new Set();
  for (let at = html.indexOf(base); at >= 0; at = html.indexOf(base, at + 1)) {
    const [, encoded] = /^[a-z0-9]+\/[a-z0-9]+\/([\w-]+=*)/.exec(html.slice(at + base.length)) ?? [];
    if (encoded) {
      found.add(encoded);
    }
  }
  const compressed = new Map();
  for (const encoded of found) {
    try {
      const bytes = await through(new DecompressionStream('deflate'), fromBase64url(encoded));
      compressed.set(encoded, base64url(await through(new CompressionStream('deflate'), bytes)));
    } catch {
      // It is not one of ours.
    }
  }
  let out = html;
  for (const [from, to] of compressed) {
    if (to.length < from.length) {
      out = out.replaceAll(`/${from}`, `/${to}`);
    }
  }
  return out;
}

/** The extension, for a server that only the user can choose. */
export function krokiExtension(server, readText) {
  return registry => {
    for (const type of TYPES) {
      const image = (self, parent, code, attributes) => {
        const { format, title, target, subs, 1: style, 2: second, 3: third, ...rest } = attributes;
        const text = /(^|,)\s*(attributes\+?|normal)/.test(subs || '') ? parent.applySubstitutions(code, ['attributes']) : code;
        const chosen = /^[a-z0-9]+$/.test(format || '') ? format : 'svg';
        const block = self.createImageBlock(parent, {
          ...rest, alt: rest.alt || 'Diagram', target: `${server.replace(/\/$/, '')}/${type}/${chosen}/${encode(text)}`,
        });
        if (title) {
          block.setTitle(title);
        }
        return block;
      };
      registry.block(type, function () {
        this.positionalAttributes('target', 'format');
        this.onContext('listing', 'literal', 'open');
        this.contentModel('simple');
        this.process((parent, reader, attributes) => image(this, parent, reader.read(), attributes));
      });
      registry.blockMacro(type, function () {
        this.positionalAttributes('format');
        this.process((parent, target, attributes) => {
          const text = readText(parent, target);
          if (text === null) {
            parent.getDocument().log('ERROR', `diagram file not found: ${target}`);
            return this.createParagraph(parent, `Unresolved diagram - ${type}::${target}[]`, {});
          }
          return image(this, parent, text, attributes);
        });
      });
    }
  };
}
