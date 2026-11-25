/**
 * Keeps what cannot do harm of the HTML of a document, which is not trusted.
 *
 * It works on nodes that a DOMParser has made, which run nothing, and these nodes are what is shown. They are not
 * written and parsed again, so that there is no text that could mean something else the second time.
 */

const names = text => new Set(text.split(' '));

const HTML = names('a abbr address article aside audio b bdi bdo blockquote br caption center cite code col colgroup data dd del '
  + 'details dfn div dl dt em figcaption figure font footer h1 h2 h3 h4 h5 h6 header hr i img input ins kbd label li main mark '
  + 'meter nav ol p picture pre progress q rp rt ruby s samp section small source span strike strong style sub summary sup '
  + 'table tbody td tfoot th thead time tr track tt u ul var video wbr');
/** Gone with all that is in them. Of any other element, what is in it stays. */
const DROPPED = names('applet base embed frame frameset head link meta noembed noframes noscript option optgroup param plaintext '
  + 'portal script select template textarea title xmp animate animatemotion animatetransform set handler listener');
const SVG = names('svg g path rect circle ellipse line polyline polygon text tspan textpath defs lineargradient radialgradient '
  + 'stop clippath mask pattern marker symbol use title desc image filter switch a style foreignobject feblend fecolormatrix '
  + 'fecomponenttransfer fecomposite feconvolvematrix fediffuselighting fedisplacementmap fedistantlight fedropshadow feflood '
  + 'fefunca fefuncb fefuncg fefuncr fegaussianblur feimage femerge femergenode femorphology feoffset fepointlight '
  + 'fespecularlighting fespotlight fetile feturbulence');
const MATHML = names('math mrow mi mn mo ms mtext mspace mfrac msqrt mroot mstyle merror mpadded mphantom mfenced menclose msub '
  + 'msup msubsup munder mover munderover mmultiscripts mprescripts mtable mtr mtd semantics annotation');

const ATTRIBUTES = names('abbr align allowfullscreen alt aria axis bgcolor border cellpadding cellspacing char charoff checked '
  + 'cite class clear color cols colspan controls controlslist coords crossorigin datetime decoding default dir disabled '
  + 'download end face frame frameborder headers height hidden high href hreflang hspace id itemprop itemscope itemtype kind '
  + 'label lang loading loop low max media min muted nowrap open optimum pattern playsinline poster preload referrerpolicy rel '
  + 'reversed role rowspan rules scope scrolling shape size sizes span src srclang srcset start style summary tabindex target '
  + 'title translate type valign value vspace width');
const URLS = names('href src poster cite');

const XLINK = 'http://www.w3.org/1999/xlink';
const SVG_SPACE = 'http://www.w3.org/2000/svg';
const MATH_SPACE = 'http://www.w3.org/1998/Math/MathML';

/** Sites whose players are let in: those that the video macro knows. */
export const PLAYERS = ['https://www.youtube.com', 'https://www.youtube-nocookie.com', 'https://player.vimeo.com', 'https://fast.wistia.com'];

/** The scheme of an address as a browser reads it, in lower case, or null when it has none. */
export function schemeOf(url) {
  // eslint-disable-next-line no-control-regex
  const clean = url.replace(/^[\u0000- ]+/, '').replace(/[\t\n\r]/g, '');
  return /^([a-z][a-z0-9+.-]*):/i.exec(clean)?.[1].toLowerCase() ?? null;
}

const LINKS = names('http https mailto ftp ftps file tel sms irc ircs news xmpp');
const MEDIA = names('http https file');

export function isSafeLink(url) {
  const scheme = schemeOf(url);
  return scheme === null || LINKS.has(scheme);
}

export function isSafeMedia(url) {
  const scheme = schemeOf(url);
  return scheme === null || MEDIA.has(scheme) || /^\s*data:(image|audio|video)\//i.test(url);
}

export function isPlayer(url) {
  try {
    return PLAYERS.includes(new URL(url).origin);
  } catch {
    return false;
  }
}

function replaceByLink(element, url) {
  const link = element.ownerDocument.createElement('a');
  if (isSafeLink(url)) {
    link.setAttribute('href', url);
  }
  link.textContent = url;
  element.replaceWith(link);
  return link;
}

function cleanAttributes(element, absolute) {
  const foreign = element.namespaceURI === SVG_SPACE || element.namespaceURI === MATH_SPACE;
  const name = element.localName.toLowerCase();
  for (const attribute of [...element.attributes]) {
    const key = attribute.localName.toLowerCase();
    const value = attribute.value;
    if (URLS.has(key)) {
      const isLink = name === 'a' || key === 'cite';
      const internal = value.startsWith('#');
      if (!(isLink ? isSafeLink(value) : name === 'use' ? internal : isSafeMedia(value))) {
        element.removeAttributeNode(attribute);
      } else if (absolute && !internal) {
        attribute.value = absolute(value);
      }
      continue;
    }
    const allowed = foreign
      ? !key.startsWith('on') && (attribute.namespaceURI === null || attribute.namespaceURI === XLINK)
      : ATTRIBUTES.has(key) || /^(data|aria)-[\w-]+$/.test(key);
    if (!allowed || (key === 'srcset' && /(^|[\s,])(?!https?:|file:|data:image\/)[a-z][a-z0-9+.-]*:/i.test(value))) {
      element.removeAttributeNode(attribute);
    } else if (key === 'srcset' && absolute) {
      attribute.value = value.split(/,\s+/).map(it => it.trim().replace(/^\S+/, absolute)).join(', ');
    }
  }
  if (element.hasAttribute('target')) {
    element.setAttribute('rel', [...names(element.getAttribute('rel') || ''), 'noopener'].join(' ').trim());
  }
}

/**
 * @param {Element} root of a document that is not shown; all that is in it is cleaned
 * @param {string} [base] what addresses are relative to, when that is not the address of the page
 */
export function sanitize(root, base) {
  const absolute = base ? url => {
    try {
      return new URL(url, base).href;
    } catch {
      return url;
    }
  } : null;
  const clean = parent => {
    for (const node of [...parent.childNodes]) {
      if (node.nodeType === 3) {
        continue;
      }
      if (node.nodeType !== 1) {
        node.remove();
        continue;
      }
      const name = node.localName.toLowerCase();
      const space = node.namespaceURI;
      if (space === SVG_SPACE || space === MATH_SPACE) {
        if ((space === SVG_SPACE ? SVG : MATHML).has(name)) {
          cleanAttributes(node, absolute);
          clean(node);
        } else {
          node.remove();
        }
      } else if (name === 'iframe') {
        const src = node.getAttribute('src') || '';
        if (isPlayer(src)) {
          const frame = node.ownerDocument.createElement('iframe');
          for (const it of ['src', 'width', 'height', 'class', 'title', 'allowfullscreen', 'frameborder', 'referrerpolicy']) {
            if (node.hasAttribute(it)) {
              frame.setAttribute(it, node.getAttribute(it));
            }
          }
          node.replaceWith(frame);
        } else {
          cleanAttributes(replaceByLink(node, src), absolute);
        }
      } else if (name === 'object') {
        // An SVG that is interactive can have scripts; as an image it has none.
        const data = node.getAttribute('data') || '';
        if (isSafeMedia(data) && data) {
          const image = node.ownerDocument.createElement('img');
          image.setAttribute('src', data);
          image.setAttribute('alt', node.textContent.trim());
          for (const it of ['width', 'height', 'class']) {
            if (node.hasAttribute(it)) {
              image.setAttribute(it, node.getAttribute(it));
            }
          }
          node.replaceWith(image);
          cleanAttributes(image, absolute);
        } else {
          node.remove();
        }
      } else if (DROPPED.has(name)) {
        node.remove();
      } else if (!HTML.has(name)) {
        clean(node);
        node.replaceWith(...node.childNodes);
      } else if (name === 'input' && !/^(checkbox|radio)$/i.test(node.getAttribute('type') || '')) {
        node.remove();
      } else {
        cleanAttributes(node, absolute);
        clean(node);
      }
    }
  };
  cleanAttributes(root, absolute);
  clean(root);
}
