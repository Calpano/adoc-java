/** The content script: shows the document in the place of its source, and looks whether it has changed. */
import { isSourceType } from '../lib/urls.js';
import { show, showError } from './show.js';

const ask = message => chrome.runtime.sendMessage(message);
const loadMath = async () => {
  const { error } = await ask({ type: 'math' });
  if (error) {
    throw new Error(error);
  }
};

let fingerprint = null;
let timer = null;
let busy = false;
let again = false;

function hide() {
  const sheet = new CSSStyleSheet();
  sheet.replaceSync('html { visibility: hidden }');
  document.adoptedStyleSheets = [sheet];
  return () => {
    document.adoptedStyleSheets = document.adoptedStyleSheets.filter(it => it !== sheet);
  };
}

const ready = () => new Promise(resolve => {
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', resolve, { once: true });
  } else {
    resolve();
  }
});

async function runScript() {
  const { error } = await ask({ type: 'script' });
  if (error) {
    console.error(error);
  }
}

function pollEvery(seconds) {
  clearInterval(timer);
  timer = seconds > 0 ? setInterval(() => {
    if (!document.hidden && !busy) {
      update();
    }
  }, seconds * 1000) : null;
}

/** Asks for the document, and shows it if it is not what is shown already. */
async function update() {
  if (busy) {
    // What is being done may not know yet of what has changed.
    again = true;
    return;
  }
  busy = true;
  try {
    const result = await ask({ type: 'render', fingerprint });
    if (result.off) {
      if (fingerprint) {
        // What was here before comes back.
        location.reload();
      }
    } else if (result.error) {
      console.error(result.error);
      if (!fingerprint) {
        await ready();
        showError(result.error);
      }
    } else if (!result.unchanged && !result.gone) {
      await ready();
      if (result.script === 'before') {
        await runScript();
      }
      await show(result, ask, loadMath);
      if (result.script === 'after') {
        await runScript();
      }
      fingerprint = result.fingerprint;
      pollEvery(result.poll);
    }
  } catch (error) {
    if (!chrome.runtime?.id) {
      // The extension has been removed or updated, and nobody answers any more.
      clearInterval(timer);
    } else {
      console.error(error);
    }
  } finally {
    busy = false;
    if (again) {
      again = false;
      update();
    }
  }
}

function download(html, name) {
  const link = document.createElement('a');
  link.href = URL.createObjectURL(new Blob([html], { type: 'text/html' }));
  link.download = name;
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 10000);
}

// Sites such as GitHub show AsciiDoc themselves, as a page, at an address that looks the same.
if (isSourceType(document.contentType)) {
  const reveal = hide();
  setTimeout(reveal, 3000);
  update().finally(reveal);
  chrome.runtime.onMessage.addListener(message => {
    if (message.type === 'settings') {
      update();
    } else if (message.type === 'download') {
      download(message.html, message.name);
    }
  });
  document.addEventListener('visibilitychange', () => {
    if (!document.hidden && timer) {
      update();
    }
  });
}
