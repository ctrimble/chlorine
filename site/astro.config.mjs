// @ts-check
import { defineConfig } from 'astro/config';
import starlight from '@astrojs/starlight';

const site = 'https://ctrimble.github.io';
const base = '/chlorine';

// Link previews. Starlight already writes each page's og:title, og:description,
// og:url, canonical link and a summary_large_image card; these add the picture.
// Redraw the image with `npm run share-image` in site/.
const shareImage = `${site}${base}/og.png`;
const shareImageAlt =
  'Chlorine: rewrite Java method calls as classes load, with a sandbox class loader and a Java agent.';

export default defineConfig({
  site,
  base,
  trailingSlash: 'always',
  integrations: [
    starlight({
      title: 'Chlorine',
      description:
        'Rewrite Java method calls as classes load: find-and-replace rules for bytecode, a sandbox class loader that loaded code can’t escape, and a Java agent.',
      logo: { src: './src/assets/logo.svg', replacesTitle: false },
      favicon: '/favicon.svg',
      head: [
        { tag: 'link', attrs: { rel: 'apple-touch-icon', href: `${base}/apple-touch-icon.png` } },
        { tag: 'meta', attrs: { property: 'og:image', content: shareImage } },
        { tag: 'meta', attrs: { property: 'og:image:type', content: 'image/png' } },
        { tag: 'meta', attrs: { property: 'og:image:width', content: '1200' } },
        { tag: 'meta', attrs: { property: 'og:image:height', content: '630' } },
        { tag: 'meta', attrs: { property: 'og:image:alt', content: shareImageAlt } },
        { tag: 'meta', attrs: { name: 'twitter:image', content: shareImage } },
        { tag: 'meta', attrs: { name: 'twitter:image:alt', content: shareImageAlt } },
      ],
      social: [{ icon: 'github', label: 'GitHub', href: 'https://github.com/ctrimble/chlorine' }],
      editLink: { baseUrl: 'https://github.com/ctrimble/chlorine/edit/develop/site/' },
      customCss: ['./src/styles/theme.css'],
      expressiveCode: { themes: ['github-dark-default', 'github-light-default'] },
      sidebar: [
        {
          label: 'Start here',
          items: [
            { label: 'Getting started', slug: 'getting-started' },
            { label: 'Sandbox or agent', slug: 'choosing' },
            { label: 'How call-site rewriting works', slug: 'how-it-works' },
          ],
        },
        {
          label: 'Class loader version',
          items: [
            { label: 'Rules', slug: 'guides/rules' },
            { label: 'Rewriting class loader', slug: 'guides/rewriting-class-loader' },
            { label: 'Sandbox', slug: 'guides/sandbox' },
            { label: 'Sharing with the sandbox', slug: 'guides/sharing' },
          ],
        },
        {
          label: 'Agent version',
          items: [{ label: 'The agent', slug: 'guides/agent' }],
        },
        {
          label: 'The challenge',
          items: [{ label: 'Make success() run', slug: 'challenge' }],
        },
        {
          label: 'Reference',
          items: [
            {
              label: 'Javadoc',
              link: '/apidocs/',
              attrs: { 'data-external-docs': '' },
            },
            {
              label: 'Source on GitHub',
              link: 'https://github.com/ctrimble/chlorine',
            },
          ],
        },
      ],
    }),
  ],
});
