// Builds stage/manual/ (Danish) and stage/manual/en/ (English) from docs/MANUAL-*.md.
// Needs ImageMagick and the "marked" package:
//   npm install --no-save marked && node website/build-manual.mjs [docs folder]
import { execFileSync } from 'node:child_process';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { basename, dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const docs = resolve(process.argv[2] ?? join(here, '../docs'));
const out = join(here, 'stage/manual');
const { Marked } = await import(process.env.MARKED ? pathToFileURL(process.env.MARKED) : 'marked');
const blob = 'https://github.com/Jdreioe/Wingmate/blob/main/';

const locales = [
  {
    lang: 'da',
    dir: '',
    otherLang: 'en',
    otherLabel: 'English',
    homeSub: 'da/',
    fileSuffix: '',
    tocHeading: /^## Indhold\n[\s\S]*?(?=^## )/m,
    author: 'Jonas Dreiøe har lavet Wingmate. Han har selv cerebral parese og bruger den slags hjælpemidler hver dag.',
    authorOnSite: 'Wingmate er udviklet af en superbruger af ASK.',
    notes: { NOTE: 'Bemærk', TIP: 'Tip', IMPORTANT: 'Vigtigt', WARNING: 'Advarsel', CAUTION: 'Pas på' },
    skip: 'Gå til manualen',
    manualNav: 'Manual',
    getApp: 'Hent appen',
    tocLabel: 'Indhold',
    tableLabel: 'Tabel',
    guideTitle: name => `Wingmate til ${name}: manual`,
    guideDesc: name => `Sådan bruger du Wingmate på ${name}.`,
    indexTitle: 'Wingmate: manual på dansk',
    indexDesc: 'Manual til Wingmate på iPhone, iPad, Mac og Android.',
    indexHeading: 'Hvad bruger du Wingmate på?',
    indexLead: 'Manualen er til både dig, der bruger Wingmate i hverdagen, og til familie, hjælpere, lærere og terapeuter, der hjælper med opsætningen.',
    linuxMore: `Bruger du KDE Plasma på Linux? <a href="${blob}docs/MANUAL-qt.md">Læs den engelske manual på GitHub</a>.`,
    footerHelp: 'Fejl eller spørgsmål? Skriv til <a href="mailto:wingmate@dreioe.dk">wingmate@dreioe.dk</a>.',
    footerCredits: 'Logo af Anna Thaulov. Piktogrammer af Sergio Palao fra <a href="https://arasaac.org">ARASAAC</a> (Aragoniens regering), licens <a href="https://creativecommons.org/licenses/by-nc-sa/4.0/deed.da">CC BY-NC-SA 4.0</a>.',
    editions: [
      { id: 'ios', name: 'iPhone, iPad og Mac', cover: 'images/ios/iphone-skaerm-kommunikation.png' },
      { id: 'android', name: 'Android', cover: 'images/skaerm-kommunikation.png' },
    ],
  },
  {
    lang: 'en',
    dir: 'en',
    otherLang: 'da',
    otherLabel: 'Dansk',
    homeSub: '',
    fileSuffix: '-en',
    tocHeading: /^## Contents\n[\s\S]*?(?=^## )/m,
    author: 'Wingmate is developed by Jonas Dreiøe, who has cerebral palsy and uses communication tools every day.',
    authorOnSite: 'Wingmate is developed by a power user of AAC.',
    notes: { NOTE: 'Note', TIP: 'Tip', IMPORTANT: 'Important', WARNING: 'Warning', CAUTION: 'Caution' },
    skip: 'Skip to manual',
    manualNav: 'Manual',
    getApp: 'Get the app',
    tocLabel: 'Contents',
    tableLabel: 'Table',
    guideTitle: name => `Wingmate for ${name}: User Manual`,
    guideDesc: name => `How to use Wingmate on ${name}.`,
    indexTitle: 'Wingmate: User Manual',
    indexDesc: 'User manual for Wingmate on iPhone, iPad, Mac, and Android.',
    indexHeading: 'Which device do you use?',
    indexLead: 'Written for everyday Wingmate users as well as family, supporters, teachers, and therapists helping set it up.',
    linuxMore: `Using KDE Plasma on Linux? <a href="${blob}docs/MANUAL-qt.md">Read the KDE Plasma manual on GitHub</a>.`,
    footerHelp: 'Questions or issues? Write to <a href="mailto:wingmate@dreioe.dk">wingmate@dreioe.dk</a>.',
    footerCredits: 'Logo by Anna Thaulov. Pictograms by Sergio Palao, from <a href="https://arasaac.org">ARASAAC</a> (Government of Aragón), licensed <a href="https://creativecommons.org/licenses/by-nc-sa/4.0/">CC BY-NC-SA 4.0</a>.',
    editions: [
      { id: 'ios', name: 'iPhone, iPad, and Mac', cover: 'images/ios/iphone-skaerm-kommunikation.png' },
      { id: 'android', name: 'Android', cover: 'images/skaerm-kommunikation.png' },
    ],
  },
];

const slug = s => s.toLowerCase().replace(/[^\p{L}\p{N}\- _]/gu, '').replace(/ /g, '-'); // same anchors as GitHub
const attr = s => s.replace(/&(?!\w+;|#)/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;');

function image(src, alt, toManual) {
  const from = join(docs, src), name = (src.includes('/ios/') ? 'ios-' : 'android-') + basename(src, '.png') + '.webp';
  const to = join(out, 'images', name);
  const size = f => execFileSync('magick', ['identify', '-format', '%w %h', f]).toString().split(' ').map(Number);
  const [w, h] = size(from);
  if (!existsSync(to)) execFileSync('magick', [from, '-resize', `${w > h ? 1440 : 640}x>`, '-quality', '80', to]);
  const [tw, th] = size(to);
  return `<img class="${w > h ? 'wide' : w / h > 0.6 ? 'mid' : 'tall'}" src="${toManual}images/${name}" alt="${attr(alt)}" width="${tw}" height="${th}" loading="lazy">`;
}

function link(href, fileSuffix) {
  if (/^(#|https?:|mailto:)/.test(href)) return href;
  const [file, hash] = href.split('#');
  const edition = file.match(new RegExp(`^MANUAL-(ios|android)${fileSuffix}\\.md$`));
  if (edition) return `../${edition[1]}/${hash ? '#' + hash : ''}`;
  return blob + (file.startsWith('../') ? file.slice(3) : 'docs/' + file) + (hash ? '#' + hash : '');
}

const page = ({ loc, title, description, toRoot, toManual, manualHref, otherHref, cls, body, script = '' }) => `<!doctype html>
<html lang="${loc.lang}">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>${title}</title>
<meta name="description" content="${description}">
<meta name="theme-color" content="#000000">
<link rel="icon" href="${toRoot}assets/logo.svg" type="image/svg+xml">
<link rel="alternate" hreflang="${loc.lang}" href="./">
<link rel="alternate" hreflang="${loc.otherLang}" href="${otherHref}">
<link rel="stylesheet" href="${toManual}manual.css">
</head>
<body class="${cls}">
<a class="skip" href="#indhold">${loc.skip}</a>
<header><a class="logo" href="${toRoot}${loc.homeSub}"><img src="${toRoot}assets/logo.svg" alt="">Wingmate</a><a href="${manualHref}">${loc.manualNav}</a><a href="${otherHref}" hreflang="${loc.otherLang}" lang="${loc.otherLang}">${loc.otherLabel}</a><a href="${toRoot}${loc.homeSub}#get">${loc.getApp}</a></header>
${body}
<footer><p>${loc.footerHelp}</p>
<p>${loc.footerCredits}</p></footer>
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
for (const loc of locales) {
  const locOut = loc.dir ? join(out, loc.dir) : out;
  const isNested = Boolean(loc.dir);
  for (const e of loc.editions) {
    const mdName = `MANUAL-${e.id}${loc.fileSuffix}.md`;
    let md = readFileSync(join(docs, mdName), 'utf8');
    if (!md.includes(loc.author)) throw new Error(`${mdName}: the sentence about the developer has changed`);
    md = md.replace(loc.author, loc.authorOnSite).replace(loc.tocHeading, '');
    e.version = md.match(/Wingmate \*\*([\d.]+)\*\*/)[1];
    const toManual = isNested ? '../../' : '../';
    const toRoot = isNested ? '../../../' : '../../';
    const otherHref = isNested ? `../../${e.id}/` : `../en/${e.id}/`;
    const heads = [], ids = new Set();
    const marked = new Marked({ gfm: true, renderer: {
      heading({ tokens, depth }) {
        const html = this.parser.parseInline(tokens), title = this.parser.parseInline(tokens, this.parser.textRenderer), id = slug(title);
        if (depth === 1) return `<h1>${html.split(' – ')[0]}</h1>\n`;
        if (ids.has(id)) throw new Error(`${loc.lang}/${e.id}: two headings share an anchor (#${id})`);
        ids.add(id);
        if (depth <= 3) heads.push({ id, depth, title });
        return `<h${depth} id="${id}">${html}</h${depth}>\n`;
      },
      link({ href, tokens }) { return `<a href="${link(href, loc.fileSuffix)}">${this.parser.parseInline(tokens)}</a>`; },
      image({ href, text }) { return image(href, text, toManual); },
      html({ text }) { return [...text.matchAll(/<img src="([^"]+)" alt="([^"]*)"/g)].map(([, s, a]) => image(s, a, toManual)).join(''); },
      blockquote({ tokens }) {
        const body = this.parser.parse(tokens), kind = body.match(/^<p>\[!(\w+)\]\s*/);
        return kind ? `<aside class="note ${kind[1].toLowerCase()}"><b>${loc.notes[kind[1]]}</b>${body.replace(kind[0], '<p>')}</aside>\n` : `<blockquote>${body}</blockquote>\n`;
      },
      table(token) {
        const row = (cells, tag) => `<tr>${cells.map(c => `<${tag}>${this.parser.parseInline(c.tokens)}</${tag}>`).join('')}</tr>`;
        return `<div class="table" tabindex="0" role="group" aria-label="${loc.tableLabel}"><table><thead>${row(token.header, 'th')}</thead><tbody>${token.rows.map(r => row(r, 'td')).join('')}</tbody></table></div>\n`;
      },
    } });
    const article = marked.parse(md);
    for (const [, id] of article.matchAll(/href="#([^"]+)"/g)) if (!ids.has(decodeURIComponent(id))) throw new Error(`${loc.lang}/${e.id}: no heading for #${id}`);
    let toc = '';
    heads.forEach((h, i) => {
      toc += `<li><a href="#${h.id}">${attr(h.title)}</a>`;
      const next = heads[i + 1]?.depth ?? 2;
      toc += next > h.depth ? '<ul>' : next < h.depth ? '</li></ul></li>' : '</li>';
    });
    const other = loc.editions.map(o => `<a href="../${o.id}/"${o === e ? ' aria-current="page"' : ''}>${o.name}</a>`).join('');
    mkdirSync(join(locOut, e.id), { recursive: true });
    writeFileSync(join(locOut, e.id, 'index.html'), page({
      loc,
      title: loc.guideTitle(e.name),
      description: loc.guideDesc(e.name),
      toRoot,
      toManual,
      manualHref: '../',
      otherHref,
      cls: 'guide',
      script: spy,
      body: `<div class="cols"><nav class="toc" aria-label="${loc.tocLabel}"><div class="pick">${other}</div><details open><summary>${loc.tocLabel}</summary><ul>${toc}</ul></details></nav>
<main id="indhold"><article>
${article}</article></main></div>`,
    }));
    console.log(`${loc.lang}/${e.id}`, e.version, heads.length, 'headings', (article.match(/<img/g) ?? []).length, 'images');
  }

  const idxToManual = isNested ? '../' : './';
  const idxToRoot = isNested ? '../../' : '../';
  const idxOtherHref = isNested ? '../' : 'en/';
  mkdirSync(locOut, { recursive: true });
  writeFileSync(join(locOut, 'index.html'), page({
    loc,
    title: loc.indexTitle,
    description: loc.indexDesc,
    toRoot: idxToRoot,
    toManual: idxToManual,
    manualHref: './',
    otherHref: idxOtherHref,
    cls: 'choose',
    body: `<main id="indhold"><h1>${loc.indexHeading}</h1>
<p>${loc.indexLead}</p>
<div class="cards">${loc.editions.map(e => `<a href="${e.id}/"><h2>${e.name}</h2><span>Wingmate ${e.version}</span>${image(e.cover, '', idxToManual)}</a>`).join('')}</div>
<p class="more">${loc.linuxMore}</p></main>`,
  }));
}
