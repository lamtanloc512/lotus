# Lotuspad website: design

The site uses the Auvyx tokens that `lotus.kit.Theme` ports, so the page and the app share one look. Values live as
CSS variables in `styles.css`; pages name variables, never raw colours.

## Colour

| Token | Light | Dark | Role |
|---|---|---|---|
| `--bg` | `#ffffff` | `#0a0a0a` | page |
| `--card` | `#ffffff` | `#0f0f10` | cards, the diff panel's frame |
| `--muted` | `#f4f4f5` | `#171717` | quiet fills, code blocks, segmented controls |
| `--fg` | `#09090b` | `#fafafa` | text |
| `--fg-muted` | `#6b6b74` | `#8a8a8a` | secondary text (5:1 or better on `--bg`) |
| `--primary` / `--primary-fg` | `#18181b` / `#ffffff` | `#fafafa` / `#18181b` | the one filled button, links on hover |
| `--border` | black 10% | white 10% | every border and divider |
| `--input` | `#d4d4d8` | `#3f3f46` | outline buttons, fields |
| `--ring` | `#71717a` | `#a1a1aa` | focus ring |
| `--add` / `--del` | green / red | green / red | diff counts only |
| `--lotus` | `#e9729f` | `#f29bbd` | the logo's petals and one small mark; never text or fills |

Monochrome by intent: colour comes from the screenshots and the diff, not the chrome.

## Type

- Headlines: Bricolage Grotesque (bundled with `lotus.kit`, OFL), weight 600, tight tracking.
- Text: the platform's UI font (`system-ui`: San Francisco, Segoe UI, the desktop font).
- Code: the platform's monospace (`ui-monospace`: SF Mono, Cascadia Mono, Consolas).
- Scale (px): 13, 15, 17 (body), 20, 26, 36, 52 (h1, 36 on phones). Body line height 1.6, measure 64ch.

## Space and shape

- Spacing unit 4 px; sections 112 px apart (72 on phones); content 1180 px wide, 16 px gutters on phones.
- Radius: sm 4, md 6, lg 10 (controls, cards), 2xl 16 (screenshots).
- One shadow, for the diff panel: `0 24px 60px -24px rgb(0 0 0 / .35)`.

## Components

- Buttons: primary (filled), outline (`--input` border), ghost; 40 px tall, radius 10; hover darkens, focus shows a
  2 px `--ring` outline.
- Segmented control (Unified / Split, themes): a `--muted` track with the chosen item on `--card`.
- Code and the diff use the chosen editor theme's colours; the page chrome stays monochrome.
- A build not yet tested carries a `Preview` badge (an outline pill in `--fg-muted`) in the download table, and a
  warning (`.dl-warn`: a `--muted` box with Lucide's triangle-alert) under the download button when the visitor's
  computer gets it. Linux and Windows are previews until they are tested on real machines.
- The download section has no first-launch steps: the Mac app is signed and notarized, so it opens like any app;
  the README's Install table holds the details for each platform.
- The release list comes from `release.json` beside the page, which the release workflow writes to main once a
  release is published, so no visitor depends on GitHub's API (60 requests an hour per address without an account,
  shared by a whole office). Only when the file is missing does the page ask the API; when both fail, the button and
  a line lead to GitHub Releases, never to a placeholder file name.
- Cloudflare keeps `styles.css`, `app.js` and `lotus.js` for 4 hours (the page and `release.json` it does not keep),
  so `index.html` links them with `?v=<date>`: change that date in the same commit as any change to those files.
- HTML demos of the app (the Review dialog, the session tabs) say so in a caption under them. The session tabs
  demo uses the page's own tokens, so it follows light and dark; a pulsing dot marks a working session, `--add` a
  finished one.

## Imagery

Real Lotuspad screenshots only, taken on macOS, with personal details (host names, spending) painted out. Icons are
inline Lucide paths, as in the app.

The hero's one ornament is a lotus in 3D drawn in monospaced characters (`lotus.js`, a canvas beside the heading):
three rings of petals and a seed pod, seen from the front and a little above, turning on its axis over rippling water.
It lives a 14 s cycle: a bud opens ring by ring from the centre, holds, droops and fades, and a new bud rises. As it
opens, a wave of three `--lotus` rings spreads from its heart over the water.
Each cell is depth-tested; where a nearer petal meets a farther one it is drawn as a stroke (`| - / \`), inside a
petal by a tone ramp (dense for light on a dark page, for shade on a light one). Petals use `--lotus`, the pod `--fg`,
the water `--fg-muted`. It gathers from scattered code glyphs on load and
scrambles under the pointer; it stands still, open, under reduced motion and stops while off screen or in a hidden tab.
On a phone it sits under the call to action.

## Analytics

Umami, self-hosted in the same Railway project (`umami` service, Postgres beside it), at
https://umami-production-d92de200.up.railway.app. It sets no cookies and keeps no personal data, so the page needs no
consent banner. The site is https://lotus.auvyx.org (a CNAME to Railway in Cloudflare's DNS) and still answers at its
Railway address. The script in `<head>` counts page views only on the hosts in its `data-domains` (both of those;
add any further domain there), so local previews count nothing. Events:

- `download`: a press on any link to a release file (`/releases/download/`), with `file`, `build` (the target's id)
  and `from` (the section). These count presses on this page; GitHub's own `download_count` per asset counts every
  download, wherever the link was found.
- `view-source` and `github`: the buttons that lead to the repository.
