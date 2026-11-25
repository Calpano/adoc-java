/** Starts a Chrome of its own, with a profile of its own, and talks to it by the DevTools protocol. */
import { spawn } from 'node:child_process';
import { existsSync, globSync, readFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';



/** Chrome itself ignores --load-extension, so this is Chromium, or Chrome for Testing. */
export function findChrome() {
  const candidates = [
    process.env.CHROME,
    ...globSync(join(homedir(), 'Library/Caches/ms-playwright/chromium-*/*/*.app/Contents/MacOS/*')).sort().reverse(),
    ...globSync(join(homedir(), '.cache/ms-playwright/chromium-*/*/chrome')).sort().reverse(),
    '/Applications/Google Chrome for Testing.app/Contents/MacOS/Google Chrome for Testing',
    '/Applications/Chromium.app/Contents/MacOS/Chromium', '/usr/bin/chromium',
  ];
  return candidates.find(it => it && existsSync(it));
}

export async function until(what, action, patience = 8000) {
  const end = Date.now() + patience;
  let last;
  do {
    try {
      last = await action();
      if (last) {
        return last;
      }
    } catch (error) {
      last = error;
    }
    await sleep(50);
  } while (Date.now() < end);
  throw new Error(`waited in vain for: ${what} (${last?.message ?? JSON.stringify(last)})`);
}

export async function start(chrome, profile, extension) {
  const process_ = spawn(chrome, [
    '--headless=new', '--remote-debugging-port=0', `--user-data-dir=${profile}`, `--load-extension=${extension}`,
    `--disable-extensions-except=${extension}`, '--no-first-run', '--no-default-browser-check', '--use-mock-keychain',
    '--password-store=basic', '--disable-background-networking', '--disable-component-update', '--disable-sync',
    '--disable-features=DisableLoadExtensionCommandLineSwitch,HttpsUpgrades', '--window-size=1200,900', 'about:blank',
  ], { stdio: 'ignore' });
  const portFile = join(profile, 'DevToolsActivePort');
  const [port, path] = (await until('Chrome', () => existsSync(portFile) && readFileSync(portFile, 'utf8').includes('/') && readFileSync(portFile, 'utf8'), 20000)).split('\n');
  const socket = new WebSocket(`ws://127.0.0.1:${port}${path}`);
  await new Promise((resolve, reject) => {
    socket.onopen = resolve;
    socket.onerror = reject;
  });
  const waiting = new Map();
  const listeners = new Set();
  let count = 0;
  socket.onmessage = ({ data }) => {
    const message = JSON.parse(data);
    if (message.id) {
      const { resolve, reject } = waiting.get(message.id) ?? {};
      waiting.delete(message.id);
      if (!resolve) {
        return;
      }
      message.error ? reject(new Error(message.error.message)) : resolve(message.result);
    } else {
      listeners.forEach(it => it(message));
    }
  };
  const send = (method, params = {}, sessionId = undefined) => new Promise((resolve, reject) => {
    const id = ++count;
    const timer = setTimeout(() => {
      // What was asked may be gone, such as a service worker.
      waiting.delete(id);
      reject(new Error(`no answer to ${method} ${params.expression ?? ''}`));
    }, 10000);
    waiting.set(id, {
      resolve: it => { clearTimeout(timer); resolve(it); },
      reject: it => { clearTimeout(timer); reject(it); },
    });
    socket.send(JSON.stringify({ id, method, params, sessionId }));
  });

  async function attach(targetId) {
    const { sessionId } = await send('Target.attachToTarget', { targetId, flatten: true });
    const errors = [];
    const logs = [];
    listeners.add(message => {
      if (message.sessionId !== sessionId) {
        return;
      }
      if (message.method === 'Runtime.exceptionThrown') {
        errors.push(message.params.exceptionDetails.exception?.description ?? message.params.exceptionDetails.text);
      } else if (message.method === 'Runtime.consoleAPICalled') {
        logs.push(`${message.params.type}: ${message.params.args.map(it => it.value ?? it.description).join(' ')}`);
      }
    });
    await send('Runtime.enable', {}, sessionId);
    return {
      targetId, errors, logs,
      send: (method, params) => send(method, params, sessionId),
      async run(expression, gesture = false) {
        const { result, exceptionDetails } = await send('Runtime.evaluate', {
          expression: `(async () => (${expression}))()`, awaitPromise: true, returnByValue: true, userGesture: gesture,
        }, sessionId);
        if (exceptionDetails) {
          throw new Error(exceptionDetails.exception?.description ?? exceptionDetails.text);
        }
        return result.value;
      },
      /** The fonts that the text of an element is drawn with, which need not be those that a style sheet names. */
      async drawnWith(selector) {
        await send('DOM.enable', {}, sessionId);
        await send('CSS.enable', {}, sessionId);
        const { root } = await send('DOM.getDocument', {}, sessionId);
        const { nodeId } = await send('DOM.querySelector', { nodeId: root.nodeId, selector }, sessionId);
        const { fonts } = await send('CSS.getPlatformFontsForNode', { nodeId }, sessionId);
        return fonts.map(it => `${it.familyName}${it.isCustomFont ? '' : ' of the system'}`);
      },
      async shot(scheme) {
        await send('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-color-scheme', value: scheme }] }, sessionId);
        await sleep(200);
        return Buffer.from((await send('Page.captureScreenshot', { format: 'png' }, sessionId)).data, 'base64');
      },
      close: () => send('Target.closeTarget', { targetId }),
    };
  }

  return {
    send, attach,
    targets: async () => (await send('Target.getTargets')).targetInfos,
    async open(url) {
      const { targetId } = await send('Target.createTarget', { url: 'about:blank' });
      const page = await attach(targetId);
      await page.send('Page.enable');
      await page.send('Page.navigate', { url });
      return page;
    },
    async stop() {
      await Promise.race([send('Browser.close').catch(() => {}), sleep(3000)]);
      await sleep(300);
      process_.kill('SIGKILL');
    },
  };
}
