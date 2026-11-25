/** The inline macro {@code emoji:heart[2x]}. */

const SIZES = { '1x': '17px', lg: '24px', '2x': '34px', '3x': '50px', '4x': '68px', '5x': '85px' };

export function sizeOf(given) {
  const size = (given || '').trim();
  return /^\d{1,3}px$/.test(size) ? size : SIZES[size] ?? SIZES.lg;
}

const escape = text => text.replace(/[&<>"]/g, it => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[it]);

/**
 * Emojis are characters, for which no site has to be asked; with the attribute {@code emoji-pattern} they are images.
 *
 * @param {Object<string, string>} emojis characters by name
 */
export function emojiExtension(emojis) {
  return registry => registry.inlineMacro('emoji', function () {
    this.positionalAttributes('size');
    this.match(/emoji:([a-zA-Z0-9_+-]+)\[(.*?)\]/);
    this.process((parent, target, attributes) => {
      const character = Object.hasOwn(emojis, target) ? emojis[target] : null;
      const document = parent.getDocument();
      if (!character) {
        document.log('WARN', `skipping emoji inline macro, ${target} not found`);
        return this.createInlinePass(parent, `emoji:${target}[] unresolved`, {});
      }
      const size = sizeOf(attributes.size);
      const pattern = document.getAttribute('emoji-pattern');
      if (!pattern) {
        return this.createInlinePass(parent,
          `<span class="emoji" title="${escape(target)}" style="font-size:${size}">${character}</span>`, {});
      }
      const codes = [...character].map(it => it.codePointAt(0).toString(16)).filter(it => it !== 'fe0f').join('-');
      return this.createInline(parent, 'image', '', {
        target: pattern.replaceAll('{codepoint}', codes).replaceAll('{CODEPOINT}', codes.toUpperCase())
          .replaceAll('{codepoint_underscore}', codes.replaceAll('-', '_')).replaceAll('{emoji}', encodeURIComponent(character)),
        attributes: { alt: target, height: size, width: size, role: 'emoji' },
      });
    });
  });
}
