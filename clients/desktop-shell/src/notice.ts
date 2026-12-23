import type { WebPreferences } from "electron";

/** The app's own texts are drawn without scripts (APP-17). */
export const NOTICE_PREFERENCES: WebPreferences = {
  partition: "notice",
  javascript: false,
  sandbox: true,
  contextIsolation: true,
  nodeIntegration: false,
  devTools: false,
  spellcheck: false,
};

/** A page with a heading and paragraphs, in `language`, as a `data:` address. All of it is shown as text. */
export function noticePage(
  language: string,
  heading: string,
  paragraphs: readonly string[],
): string {
  const html = `<!doctype html>
<html lang="${escapeHtml(language)}">
<head>
<meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'">
<title>Crawdad</title>
<style>
:root { color-scheme: light dark; font: 1rem/1.5 system-ui, sans-serif; }
body { max-width: 40rem; margin: 20vh auto 0; padding: 0 2rem; overflow-wrap: anywhere; }
h1 { font-size: 1.4rem; }
</style>
</head>
<body>
<h1>${escapeHtml(heading)}</h1>
${paragraphs.map((text) => `<p>${escapeHtml(text)}</p>`).join("\n")}
</body>
</html>`;
  return `data:text/html;charset=utf-8,${encodeURIComponent(html)}`;
}

function escapeHtml(text: string): string {
  return text
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;");
}
