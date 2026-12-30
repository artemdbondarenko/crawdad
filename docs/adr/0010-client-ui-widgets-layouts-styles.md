# ADR-0010: The client page is built from widgets by a loaded layout and dressed by a loaded style

- **Status:** Accepted; decision 1 refined by [ADR-0015](0015-desktop-app.md),
  decision 3 by [ADR-0028](0028-changes-of-the-working-folder.md) (columns that fold)
- **Date:** 2026-12-10
- **Refines:** decision 3 of [ADR-0002](0002-service-and-thin-clients.md)

## Context

[Issue #92](https://github.com/artemdbondarenko/crawdad/issues/92) asks for an architecture and a working
skeleton of the web client "parameterized from outside": the layout of the page (which regions,
sub-screens and widgets it has, where each one goes and what size it is) and the global style
(background, fonts, colours, radius, spacing, field borders and the look of rendered content such as
code blocks and lists) are loaded, not written into the code. Later features (#85 Markdown, #86 the
message field, #87 the base style, #91 the chat list) build on it and need to know what they own.

Facts that shape the answer:

- Today one function builds the whole page: six elements put straight into the root, no regions.
  One `style.css` holds every rule with literal colours. The page is fine for one look and one
  arrangement and nothing else.
- The page runs under the policy of `HTTP-3`: no inline style or script, nothing from another
  origin. A probe in Chromium showed that the policy blocks `<style>` and the `style` attribute but
  not the CSSOM: `el.style`, `insertRule` and `adoptedStyleSheets` work. So "scripts set no styles"
  does not follow from the policy; it has to be a rule of its own.
- The service serves only the files of the client built into its jar (`HTTP-1`). It reads nothing
  of the owner's for the page.
- Cascade layers (`@layer`) and `@import url(…) layer(…)` are supported by every current engine. A
  file linked with `<link>` cannot be put into a layer; a file brought in by `@import … layer(x)`
  can, whatever it says itself.
- Decision 3 of ADR-0002 left open how each client is packaged and allowed different clients for
  different devices.

## Decision

1. **One page for every shell.** A browser tab, a desktop window and a webview load the same page.
   A phone gets a different arrangement through a variant of the layout, not a different client.
   The page assumes an abstract browser; what a shell may or may not do is decided with that shell.
   This refines decision 3 of ADR-0002: a separate client comes back only when a desktop client
   needs something heavy, such as Monaco, that a phone must not load.

2. **Widgets are custom elements in the light DOM, with no framework.** Each part of the page —
   title, connection status, New chat, pairing, conversation, message field, later the chat list —
   is a custom element `<cd-<id>>` with `data-widget="<id>"`, listed in a registry of the client.
   The element is a mount point: what a feature builds inside it is its own business, and the
   contract covers only the hooks it exposes. There is no shadow root, so a style reaches the
   content of every widget, including code and lists in an answer. A widget is created once and
   moved, never recreated, when the layout switches a variant or a sub-screen.

3. **A layout is data for the structure and CSS for the geometry.** `layout.json` names the
   regions, the slots, the widgets in each slot by their id in the registry, the sub-screens
   switched by state (`pairing`, `chat`) and variants chosen by a media query. It carries no markup,
   no URL and no style, carries a `format` version, and is checked against a schema; a layout that
   does not pass is not used. `layout.css` places the slots by their names. No widget is mandatory.

4. **A style is any CSS.** It sets the values of the shared tokens (`--cd-*`) and may restyle every
   documented hook and every element of rendered content. Rendered Markdown is plain semantic
   elements (`strong`, `em`, `code`, `pre`, lists, headings, …) with no classes or style attributes
   of their own, so what "bold" looks like is decided by the style alone. The client renders one
   common dialect of Markdown for every agent; each agent's adapter converts the forms only that
   agent uses into it. The dialect itself is defined later, with the rendering of Markdown (#85).

5. **The cascade is ordered by layers:** `base`, then `widgets`, then `layout`, then `theme`. The
   files of a package are imported into `layout` and `theme`, so a style is laid over the layout and
   both over the widgets' own rules. Scripts set state only — attributes, `hidden`, text — and never
   write a style through the CSSOM; a test fails on any such write. The policy of `HTTP-3` does not
   change.

6. **The service serves the packages.** A package is a folder with `layout.json`, `layout.css`,
   `style.css` and any files they use, such as fonts and icons. The owner keeps packages in `ui/`
   of the data directory; the active one is `ui/current/` or, without it, the only folder there,
   chosen at start and named in the log. The service serves it at `/ui/<path>` from the same origin,
   to devices paired on that address only; any other request, such as the pairing screen of a new
   device, gets the built-in package `default` from the jar at the same paths. No symbolic link is
   followed and no path leaves the folder of the package; a file is at most a few MiB. Known kinds
   of files (CSS, JSON, fonts, images) are served with their type and any other file as plain bytes,
   so that nothing in a package runs as a page or a script by accident; nothing is cached. The service
   checks `layout.json` of the active package against the schema whenever it serves the package,
   and if it fails, writes a warning and serves `default` instead; the client falls back to its
   built-in layout on any failure of its own and reports nothing.

7. **Every GET checks `Host`.** The page, its files and the packages are served only when `Host`
   matches the site of the address, as `GET /device` already does, so a foreign page reached by DNS
   rebinding cannot read them.

8. **Packages are trusted.** A package is put there by the owner and is treated like the owner's
   own code: nothing in the page defends a request for approval, its Allow and Decline buttons or
   the labels of the conversation against a package that hides or disguises them. **Supporting third-party packages needs a new
   security review** before they are loaded.

## Consequences

- Changing the arrangement or the look of the page means replacing files in `ui/current/`; nothing
  is built.
- The rules of the specification about the look of the page (`UI-12`, `UI-17`, `UI-19`) hold with
  the built-in package; a package of the owner may change them.
- No widget is mandatory: a layout without the conversation is valid, and requests of the agent are
  then not seen until the layout changes.
- Features get a contract: a widget owns its subtree, its behaviour and its base rules on tokens; a
  layout owns where widgets go; a style owns every value. #87 is the first replacement of the style
  `default`, #86 and #85 work inside their widgets, #91 adds a widget and a slot.
- The pairing screen always has the look of `default`.
- The service reads the owner's files for the first time to serve them over the network; that path
  is limited as decision 6 says.
- Tests of the CSS can no longer read rules with a regular expression: they parse the files.

## Alternatives considered

- **The layout as a CSS file only, every widget always in the page.** Not chosen: CSS can hide a
  widget but cannot say which widgets the page has, and hidden widgets still work and hold data.
- **The whole layout in JSON, turned into CSS by the client.** Not chosen: the client would write
  styles from scripts, and every new technique of layout would need the schema extended.
- **A layout as an HTML template from the package.** Not chosen: it puts foreign markup into the page
  where the owner allows the agent's actions; a JSON list of known widgets gives the same without it.
- **Shadow DOM widgets, or a framework such as Lit or Preact.** Not chosen: a shadow root keeps the
  style out of the content of a widget unless every element is exposed as a part, and a framework
  adds a runtime dependency without loading a layout or a style. A feature may still use one inside
  its own widget.
- **Packages from another address.** Not chosen: the policy of `HTTP-3` would have to list that
  address, which leaks the owner's address and lets CSS send attributes of the page to it.
- **A package chosen in the browser and applied through the CSSOM.** Not chosen: scripts would write
  styles, and each address and device would keep its own choice.
- **A layer of invariants that keeps a package from hiding a request.** Not chosen while packages
  are trusted: it has to list every property that can hide text, and a neighbour can still draw
  over the buttons. It comes back with third-party packages and their security review.

## Sources

Checked on 2026-12-10:

- [MDN: `@import`, `layer()`](https://developer.mozilla.org/en-US/docs/Web/CSS/@import/layer_function):
  importing a style sheet into a cascade layer.
- [MDN: `style-src-attr`](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Content-Security-Policy/style-src-attr)
  and [WebKit bug 69433](https://bugs.webkit.org/show_bug.cgi?id=69433): what the policy counts as
  an inline style.
- [Can I use: cascade layers](https://caniuse.com/css-cascade-layers),
  [`@import layer()`](https://caniuse.com/mdn-css_at-rules_import_layer): support in engines.
