# Wingmate website

The site at <https://jdreioe.github.io/Wingmate/>. It is plain HTML and CSS with relative paths, its
own font, and no trackers or outside requests.

- `stage/index.html`: the English front page.
- `stage/da/index.html`: the Danish front page.
- `stage/assets/site.css` and `stage/assets/site.js`: the look and motion both front pages share. Each page
  sets its own words in the `site` object at the bottom. `site.core` is the Home Page of the 8×8 starter
  vocabulary in `starter-screens/`; keep them the same.
- `stage/manual/`: the Danish manuals for iPhone/iPad/Mac and Android, generated from `docs/`.
- `stage/manual/en/`: the English manuals for iPhone/iPad/Mac and Android, generated from `docs/`.
- `build-manual.mjs`: the script that generates both manual editions.

Every page is still for visitors who ask their device for reduced motion.

## Update the manual

Edit `docs/MANUAL-ios.md`, `docs/MANUAL-android.md`, `docs/MANUAL-ios-en.md`, or `docs/MANUAL-android-en.md`, then run this from the repository root. It needs
ImageMagick.

```sh
npm install --prefix website --no-save marked
node website/build-manual.mjs
```

Do not edit the generated HTML. Styling is in `stage/manual/manual.css`. If a screenshot changed, delete
its copy in `stage/manual/images/` first.

## Preview

```sh
npx serve website/stage
```

## Publish

GitHub Pages serves the root of the `gh-pages` branch, which holds a copy of `stage/`. Merging to `main`
does not publish anything. To publish what is committed on `main`:

```sh
git fetch origin
git worktree add ../wingmate-pages gh-pages
rsync -a --delete --exclude .git website/stage/ ../wingmate-pages/
cd ../wingmate-pages
git add -A && git commit -m "Update the website" && git push origin gh-pages
```

## Credits

- Logo by Anna Thaulov, redrawn here as SVG from the app icon.
- Pictograms by Sergio Palao, [ARASAAC](https://arasaac.org) (Government of Aragón),
  [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/). Keep the credit in the page
  footers.
- Font: Atkinson Hyperlegible Next, SIL OFL 1.1.
