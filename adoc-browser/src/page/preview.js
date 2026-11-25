/** The page that shows AsciiDoc that was selected in another one. */
import { show, showError } from './show.js';

const ask = message => chrome.runtime.sendMessage(message);

async function loadMath() {
  for (const name of ['tex-svg-full', 'asciimath', 'safe']) {
    await new Promise((resolve, reject) => {
      const script = document.createElement('script');
      script.src = `vendor/mathjax/${name}.js`;
      script.onload = resolve;
      script.onerror = reject;
      document.head.append(script);
    });
  }
}

const result = await ask({ type: 'selection', id: location.hash.slice(1) });
if (result.gone) {
  showError('The selected text is gone. Select it again, and choose "Render selection as AsciiDoc".');
} else if (result.error) {
  showError(result.error);
} else {
  await show(result, ask, loadMath);
  if (document.title === 'Untitled') {
    document.title = 'Selection';
  }
}
