// Only this trusted wrapper runs in the page. Extension code runs in a fresh
// dedicated worker (no DOM/navigation); its blob inherits the page's CSP.
(function start(source, command) {
  'use strict';
  function workerMain() {
    'use strict';
    self.onmessage = async function ({data: [source, command]}) {
      self.onmessage = null;
      const send = self.postMessage.bind(self);
      const handlers = new Map();
      const messages = [];
      const vscode = {
        commands: {
          registerCommand(id, callback, receiver) {
            if (typeof id !== 'string' || typeof callback !== 'function' || handlers.has(id))
              throw Error('Invalid command');
            const run = () => callback.call(receiver);
            handlers.set(id, run);
            return {dispose() { if (handlers.get(id) === run) handlers.delete(id); }};
          }
        },
        window: {
          async showInformationMessage(message) {
            if (typeof message === 'string' && messages.length < 4)
              messages.push(message.slice(0, 256));
          }
        }
      };
      try {
        const mod = {exports: {}};
        const require = id => {
          if (id !== 'vscode') throw Error('Only vscode is available');
          return vscode;
        };
        const load = new Function('exports', 'require', 'module', source);
        load.call(mod.exports, mod.exports, require, mod);
        await mod.exports.activate({subscriptions: []});
        await handlers.get(command)();
        send('ok:' + messages.join('\n'));
      } catch (_) {
        send('error');
      }
    };
  }
  let result = '';
  window.readVsixResult = () => result;
  const url = URL.createObjectURL(new Blob(['(', workerMain.toString(), ')()'],
                                          {type: 'text/javascript'}));
  const worker = new Worker(url);
  const timer = setTimeout(() => finish('timeout'), 4000);
  function finish(value) {
    if (result) return;
    clearTimeout(timer);
    worker.terminate();
    URL.revokeObjectURL(url);
    result = value;
  }
  worker.onmessage = ({data}) => {
    // Even a direct worker postMessage is untrusted. Never forward objects,
    // arbitrary lengths, or instructions to the Android side.
    finish(typeof data === 'string' && data.startsWith('ok:') && data.length <= 1030
           ? data : 'error');
  };
  worker.onerror = worker.onmessageerror = () => finish('error');
  worker.postMessage([source, command]);
})
