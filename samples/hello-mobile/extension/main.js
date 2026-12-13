const vscode = require('vscode');
exports.activate = context => {
  context.subscriptions.push(vscode.commands.registerCommand('local.hello', () =>
    vscode.window.showInformationMessage('Hello from RSCode Mobile')));
};
