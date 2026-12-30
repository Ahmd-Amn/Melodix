const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const ctx = vm.createContext({ crypto: require('node:crypto') });
vm.runInContext(fs.readFileSync(__dirname + '/../app/src/main/assets/ui/listening.js', 'utf8'), ctx);
const song = { id: 'qwerty12345', title: 'Track', artist: 'Artist', art: '' };
const list = { id: 'old', name: 'Road trip', tracks: [song, song] };
const backup = JSON.stringify({ version: 1, playlists: [list] });
const [copy] = ctx.parseBackup(backup);
assert.notEqual(copy.id, list.id);
assert.notEqual(copy.id, ctx.parseBackup(backup)[0].id);
assert.equal(JSON.stringify(copy.tracks), JSON.stringify(list.tracks));
for (const bad of ['{', '{}', backup.replace('qwerty12345', 'bad'), backup.replace('Road trip', ' '),
  backup.replace('Track', '' ).replace('"title":""', '"title":{}'), backup.replace('"version":1', '"version":2')]) {
  assert.throws(() => ctx.parseBackup(bad));
}
