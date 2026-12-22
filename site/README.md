# Project site

The project site at https://ctrimble.github.io/chlorine/, built with
[Astro Starlight](https://starlight.astro.build/). The
[Project site workflow](../.github/workflows/site.yml) builds it with the
Javadoc of `core`, `asm` and `agent` under `/apidocs/`, and deploys it to GitHub
Pages on pushes to `develop`.

## Working on it

Needs Node 22.23.4 or later.

```sh
cd site
npm install
npm run dev        # http://localhost:4321/chlorine/
npm run build      # into site/dist
```

Pages are in `src/content/docs`, as Markdown or MDX. The sidebar is in
`astro.config.mjs`.

The code on the pages is written by hand. The Getting started example was run
against the build when it was written; check any sample you change the same way.
The landing page counts the sandbox's attacks: keep it in step with the list in
`asm/src/test/java/com/xiantrimble/chlorine/sandbox/SandboxTest.java`.

## Logo and link previews

The logo, `src/assets/logo.svg`, is a periodic table tile, and
`public/favicon.svg` is a copy of it. Each page's preview title and description
come from its frontmatter. The preview image and the Apple touch icon,
`public/og.png` and `public/apple-touch-icon.png`, are drawn by
`scripts/share-image.mjs` in the site's colours. The text is set in Inter and
DejaVu Sans Mono, so install both before redrawing them:

```sh
cd site && npm run share-image
```

The image tags themselves are in the `head` setting of `astro.config.mjs`.

## Javadoc locally

From the repository root, with JDK 25 or later:

```sh
mvn -DskipTests install
mvn javadoc:aggregate
cp -R target/reports/apidocs site/public/apidocs
```

`site/public/apidocs` is ignored by git.
