// Builds stage/manual/ from docs/MANUAL-ios.md and docs/MANUAL-android.md.
// Needs ImageMagick and the "marked" package:
//   npm install --prefix website --no-save marked && node website/build-manual.mjs [docs folder]
import { execFileSync } from 'node:child_process';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { basename, dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const docs = resolve(process.argv[2] ?? join(here, '../docs'));
const out = join(here, 'stage/manual');
const { Marked } = await import(process.env.MARKED ? pathToFileURL(process.env.MARKED) : 'marked');
const blob = 'https://github.com/Jdreioe/Wingmate/blob/main/';

// The website describes the developer in its own words.
const author = /^Jonas Dreiøe har lavet Wingmate\..*$/m;
const authorOnSite = 'Wingmate er udviklet af en superbruger af ASK.';

const editions = [
  { id: 'ios', name: 'iPhone og iPad', cover: 'images/ios/iphone-skaerm-kommunikation.png' },
  { id: 'android', name: 'Android', cover: 'images/skaerm-kommunikation.png' },
];
const notes = { NOTE: 'Bemærk', TIP: 'Tip', IMPORTANT: 'Vigtigt', WARNING: 'Advarsel', CAUTION: 'Pas på' };

const slug = s => s.toLowerCase().replace(/[^\p{L}\p{N}\- _]/gu, '').replace(/ /g, '-'); // same anchors as GitHub
const attr = s => s.replace(/&(?!\w+;|#)/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;');

function image(src, alt, up) {
  const from = join(docs, src), name = (src.includes('/ios/') ? 'ios-' : 'android-') + basename(src, '.png') + '.webp';
  const to = join(out, 'images', name);
  const size = f => execFileSync('magick', ['identify', '-format', '%w %h', f]).toString().split(' ').map(Number);
  const [w, h] = size(from);
  if (!existsSync(to)) execFileSync('magick', [from, '-resize', `${w > h ? 1440 : 640}x>`, '-quality', '80', to]);
  const [tw, th] = size(to);
  return `<img class="${w > h ? 'wide' : w / h > 0.6 ? 'mid' : 'tall'}" src="${up}images/${name}" alt="${attr(alt)}" width="${tw}" height="${th}" loading="lazy">`;
}

function link(href) {
  if (/^(#|https?:|mailto:)/.test(href)) return href;
  const [file, hash] = href.split('#'), edition = file.match(/^MANUAL-(ios|android)\.md$/);
  if (edition) return `../${edition[1]}/${hash ? '#' + hash : ''}`;
  return blob + (file.startsWith('../') ? file.slice(3) : 'docs/' + file) + (hash ? '#' + hash : '');
}

const page = ({ title, description, up, cls, body, script = '' }) => `<!doctype html>
<html lang="da">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>${title}</title>
<meta name="description" content="${description}">
<meta name="theme-color" content="#000000">
<link rel="icon" href="${up}../assets/logo.svg" type="image/svg+xml">
<link rel="stylesheet" href="${up}manual.css">
</head>
<body class="${cls}">
<a class="skip" href="#indhold">Gå til manualen</a>
<header><a class="logo" href="${up}../" lang="en"><img src="${up}../assets/logo.svg" alt="">Wingmate</a><a href="${up}">Manual</a><a href="${up}../#get" lang="en">Get the app</a></header>
${body}
<footer><p>Fejl eller spørgsmål? Skriv til <a href="mailto:wingmate@dreioe.dk">wingmate@dreioe.dk</a>.</p>
<p>Logo af Anna Thaulov. Piktogrammer af Sergio Palao fra <a href="https://arasaac.org">ARASAAC</a> (Aragóniens regering), licens <a href="https://creativecommons.org/licenses/by-nc-sa/4.0/deed.da">CC BY-NC-SA 4.0</a>.</p></footer>
${script}</body>
</html>
`;

const spy = `<script>
{
const toc=document.querySelector('.toc details'),wide=matchMedia('(min-width:1000px)'),fit=()=>{toc.open=wide.matches};
fit();wide.addEventListener('change',fit);
toc.addEventListener('click',e=>{if(!wide.matches&&e.target.closest('a'))toc.open=false});
const links=new Map([...toc.querySelectorAll('a')].map(a=>[decodeURIComponent(a.hash.slice(1)),a])),heads=[...document.querySelectorAll('article h2,article h3')];
let due=0,last;
const mark=()=>{due=0;let now=heads[0];for(const h of heads){if(h.getBoundingClientRect().top<140)now=h;else break}
 const a=links.get(now.id);if(a===last)return;last?.removeAttribute('aria-current');a.setAttribute('aria-current','true');last=a;
 if(wide.matches){const box=toc.parentElement,r=a.getBoundingClientRect(),b=box.getBoundingClientRect();if(r.top<b.top+40||r.bottom>b.bottom-40)box.scrollTop+=r.top-b.top-b.height/2}};
addEventListener('scroll',()=>{due||=requestAnimationFrame(mark)},{passive:true});mark();
}
</script>
`;

mkdirSync(join(out, 'images'), { recursive: true });
for (const e of editions) {
  let md = readFileSync(join(docs, `MANUAL-${e.id}.md`), 'utf8');
  if (!author.test(md)) throw new Error(`MANUAL-${e.id}.md: the sentence about the developer has changed`);
  md = md.replace(author, authorOnSite).replace(/^## Indhold\n[\s\S]*?(?=^## )/m, '');
  e.version = md.match(/Wingmate \*\*([\d.]+)\*\*/)[1];
  const heads = [], ids = new Set();
  const marked = new Marked({ gfm: true, renderer: {
    heading({ tokens, depth }) {
      const html = this.parser.parseInline(tokens), title = this.parser.parseInline(tokens, this.parser.textRenderer), id = slug(title);
      if (depth === 1) return `<h1>${html.split(' – ')[0]}</h1>\n`;
      if (ids.has(id)) throw new Error(`${e.id}: two headings share an anchor (#${id})`);
      ids.add(id);
      if (depth <= 3) heads.push({ id, depth, title });
      return `<h${depth} id="${id}">${html}</h${depth}>\n`;
    },
    link({ href, tokens }) { return `<a href="${link(href)}">${this.parser.parseInline(tokens)}</a>`; },
    image({ href, text }) { return image(href, text, '../'); },
    // The only HTML the manuals use is <img>; comments and anything else are left out.
    html({ text }) { return [...text.matchAll(/<img src="([^"]+)" alt="([^"]*)"/g)].map(([, s, a]) => image(s, a, '../')).join(''); },
    blockquote({ tokens }) {
      const body = this.parser.parse(tokens), kind = body.match(/^<p>\[!(\w+)\]\s*/);
      return kind ? `<aside class="note ${kind[1].toLowerCase()}"><b>${notes[kind[1]]}</b>${body.replace(kind[0], '<p>')}</aside>\n` : `<blockquote>${body}</blockquote>\n`;
    },
    table(token) {
      const row = (cells, tag) => `<tr>${cells.map(c => `<${tag}>${this.parser.parseInline(c.tokens)}</${tag}>`).join('')}</tr>`;
      return `<div class="table" tabindex="0" role="group" aria-label="Tabel"><table><thead>${row(token.header, 'th')}</thead><tbody>${token.rows.map(r => row(r, 'td')).join('')}</tbody></table></div>\n`;
    },
  } });
  const article = marked.parse(md);
  for (const [, id] of article.matchAll(/href="#([^"]+)"/g)) if (!ids.has(decodeURIComponent(id))) throw new Error(`${e.id}: no heading for #${id}`);
  let toc = '';
  heads.forEach((h, i) => {
    toc += `<li><a href="#${h.id}">${attr(h.title)}</a>`;
    const next = heads[i + 1]?.depth ?? 2;
    toc += next > h.depth ? '<ul>' : next < h.depth ? '</li></ul></li>' : '</li>';
  });
  const other = editions.map(o => `<a href="../${o.id}/"${o === e ? ' aria-current="page"' : ''}>${o.name}</a>`).join('');
  mkdirSync(join(out, e.id), { recursive: true });
  writeFileSync(join(out, e.id, 'index.html'), page({
    title: `Wingmate til ${e.name}: manual`, description: `Sådan bruger du Wingmate på ${e.name}.`, up: '../', cls: 'guide', script: spy,
    body: `<div class="cols"><nav class="toc" aria-label="Indhold"><div class="pick">${other}</div><details open><summary>Indhold</summary><ul>${toc}</ul></details></nav>
<main id="indhold"><article>
${article}</article></main></div>`,
  }));
  console.log(e.id, e.version, heads.length, 'headings', (article.match(/<img/g) ?? []).length, 'images');
}
writeFileSync(join(out, 'index.html'), page({
  title: 'Wingmate: manual på dansk', description: 'Manual til Wingmate på iPhone, iPad og Android.', up: './', cls: 'choose',
  body: `<main id="indhold"><h1>Hvad bruger du Wingmate på?</h1>
<p>Manualen er til både dig, der bruger Wingmate i hverdagen, og til familie, hjælpere, lærere og terapeuter, der hjælper med opsætningen.</p>
<div class="cards">${editions.map(e => `<a href="${e.id}/"><h2>${e.name}</h2><span>Wingmate ${e.version}</span>${image(e.cover, '', './')}</a>`).join('')}</div>
<p class="more">Bruger du KDE Plasma på Linux? <a href="${blob}docs/MANUAL-qt.md">Læs den engelske manual på GitHub</a>.</p></main>`,
}));
