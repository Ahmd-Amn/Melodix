const assert = require('node:assert/strict');
const fs = require('node:fs');
const css = fs.readFileSync(__dirname + '/../app/src/main/assets/ui/glass.css', 'utf8');
const palette = Object.fromEntries([...css.matchAll(/--([\w-]+):\s*(#[\da-f]{6});/gi)].map(([, key, value]) => [key, value.toUpperCase()]));

const expected = {
  ink: '#0B0C0C', panel: '#123321', text: '#E6E9E6', muted: '#86B8A4',
  accent: '#2FA36A', 'accent-hover': '#50C878',
};
for (const [key, value] of Object.entries(expected)) assert.equal(palette[key], value, key);

function luminance(hex) {
  const channels = hex.slice(1).match(/../g).map(value => parseInt(value, 16) / 255);
  return channels.map(value => value <= 0.04045 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4)
    .reduce((sum, value, index) => sum + value * [0.2126, 0.7152, 0.0722][index], 0);
}

function contrast(foreground, background, minimum) {
  const values = [luminance(palette[foreground]), luminance(palette[background])].sort((a, b) => b - a);
  const ratio = (values[0] + 0.05) / (values[1] + 0.05);
  assert.ok(ratio >= minimum, `${foreground} on ${background}: ${ratio.toFixed(2)} < ${minimum}`);
  console.log(`${foreground} on ${background}: ${ratio.toFixed(2)}:1`);
}

for (const background of ['ink', 'panel', 'surface', 'active-surface']) {
  contrast('text', background, 4.5);
  contrast('muted', background, 4.5);
  contrast('accent-hover', background, 4.5);
}
contrast('accent-ink', 'accent', 4.5);
contrast('accent-ink', 'accent-hover', 4.5);
contrast('accent', 'panel', 3);
