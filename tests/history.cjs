const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const values = new Map();
const ctx = vm.createContext({ localStorage: {getItem: k => values.get(k), setItem: (k,v) => values.set(k,v)} });
vm.runInContext(fs.readFileSync(__dirname + '/../app/src/main/assets/ui/local-library.js', 'utf8'), ctx);
for (const term of ['one','two','three','four','five','six','TWO']) ctx.rememberQuery(term);
assert.deepEqual(JSON.parse(values.get('recent-searches')), ['TWO','six','five','four','three']);
