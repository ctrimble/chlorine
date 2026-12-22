// Draws the link preview image (public/og.png, 1200x630) and the Apple touch
// icon (public/apple-touch-icon.png, 180x180) in the site's colours.
//
// Run from site/ with `npm run share-image`, then commit the PNGs. The text is
// set in Inter and DejaVu Sans Mono, so both need to be installed where it runs;
// without them the text falls back to whatever fonts the system has.
import sharp from 'sharp';

const W = 1200;
const H = 630;

const colors = {
  bg: '#16191b',
  panel: '#1e2326',
  border: '#383e43',
  text: '#eceef0',
  muted: '#c4c8cc',
  faint: '#8c9399',
  accent: '#a6d94e',
  accentHigh: '#e3f4c4',
  tile: '#1d2a12',
  tileText: '#eef7dd',
  removed: '#ff7b72',
};

const esc = (s) => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');

// The logo: a periodic table tile, drawn at any size from the 32-unit design.
function tile(x, y, size) {
  const s = size / 32;
  return `<rect x="${x + 1.5 * s}" y="${y + 1.5 * s}" width="${29 * s}" height="${29 * s}" rx="${4 * s}" ` +
    `fill="${colors.tile}" stroke="${colors.accent}" stroke-width="${2 * s}"/>` +
    `<text x="${x + 5 * s}" y="${y + 10 * s}" font-family="Inter" font-weight="600" font-size="${7 * s}" fill="${colors.accent}">17</text>` +
    `<text x="${x + 16 * s}" y="${y + 25 * s}" text-anchor="middle" font-family="Inter" font-weight="800" font-size="${14 * s}" fill="${colors.tileText}">Cl</text>`;
}

// A call before and after a rule rewrites it.
function rewritePanel(x, y) {
  const width = 520;
  const height = 300;
  const mono = 'DejaVu Sans Mono, monospace';
  let out = `<rect x="${x}" y="${y}" width="${width}" height="${height}" rx="20" fill="${colors.panel}" stroke="${colors.border}" stroke-width="2"/>`;
  out += `<text x="${x + 32}" y="${y + 44}" font-family="Inter" font-weight="500" font-size="18" fill="${colors.faint}">As the class loads</text>`;
  out += `<line x1="${x}" x2="${x + width}" y1="${y + 66}" y2="${y + 66}" stroke="${colors.border}" stroke-width="2"/>`;
  const line = (ty, text, color, weight = 400) =>
    `<text x="${x + 32}" y="${ty}" font-family="${mono}" font-size="21" font-weight="${weight}" fill="${color}">${esc(text)}</text>`;
  out += line(y + 112, 'invokestatic', colors.faint);
  out += line(y + 142, '  System.currentTimeMillis()J', colors.removed);
  out += `<line x1="${x + 58}" x2="${x + 384}" y1="${y + 135}" y2="${y + 135}" stroke="${colors.removed}" stroke-width="2"/>`;
  out += line(y + 196, 'invokestatic', colors.faint);
  out += line(y + 226, '  FixedClock.millis()J', colors.accent, 700);
  out += `<text x="${x + 32}" y="${y + 272}" font-family="Inter" font-size="17" fill="${colors.faint}">Reflection, handles and new loaders land there too.</text>`;
  return out;
}

const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="${W}" height="${H}" viewBox="0 0 ${W} ${H}">
  <defs>
    <radialGradient id="glow" cx="0.1" cy="0.05" r="0.75">
      <stop offset="0" stop-color="${colors.accent}" stop-opacity="0.22"/>
      <stop offset="1" stop-color="${colors.accent}" stop-opacity="0"/>
    </radialGradient>
    <linearGradient id="title" x1="0" y1="0" x2="1" y2="0.2">
      <stop offset="0" stop-color="${colors.accentHigh}"/>
      <stop offset="1" stop-color="${colors.accent}"/>
    </linearGradient>
  </defs>
  <rect width="${W}" height="${H}" fill="${colors.bg}"/>
  <rect width="${W}" height="${H}" fill="url(#glow)"/>
  ${tile(80, 86, 96)}
  <text x="80" y="300" font-family="Inter" font-weight="800" font-size="84" letter-spacing="-1.5" fill="url(#title)">Chlorine</text>
  <text font-family="Inter" font-size="29" fill="${colors.muted}">
    <tspan x="80" y="372">Rewrite Java method calls</tspan>
    <tspan x="80" y="412">as classes load, with a sandbox</tspan>
    <tspan x="80" y="452">loaded code can’t escape.</tspan>
  </text>
  <text x="80" y="550" font-family="Inter" font-weight="500" font-size="22" fill="${colors.faint}">ctrimble.github.io/chlorine</text>
  ${rewritePanel(W - 80 - 520, Math.round((H - 300) / 2))}
</svg>`;

const out = new URL('../public/', import.meta.url);
await sharp(Buffer.from(svg)).png({ compressionLevel: 9 }).toFile(new URL('og.png', out).pathname);

// Apple touch icon: the tile on the site's dark background.
const icon = `<svg xmlns="http://www.w3.org/2000/svg" width="180" height="180" viewBox="0 0 180 180">
  <rect width="180" height="180" fill="${colors.bg}"/>
  ${tile(22, 22, 136)}
</svg>`;
await sharp(Buffer.from(icon)).png({ compressionLevel: 9 }).toFile(new URL('apple-touch-icon.png', out).pathname);

console.log('Wrote public/og.png and public/apple-touch-icon.png');
