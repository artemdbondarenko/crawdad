import { describe, expect, it } from "vitest";
import { NOTICE_PREFERENCES, noticePage } from "./notice.ts";

function html(page: string): string {
  return decodeURIComponent(page.slice(page.indexOf(",") + 1));
}

describe("noticePage", () => {
  it("APP-7: shows the heading and every paragraph", () => {
    const page = html(noticePage("en", "Cannot open http://127.0.0.1:8460/", ["One.", "Two."]));

    expect(page).toContain("<h1>Cannot open http://127.0.0.1:8460/</h1>");
    expect(page).toContain('<html lang="en">');
    expect(page).toContain("<p>One.</p>\n<p>Two.</p>");
  });

  it("APP-17: shows markup in an address as text", () => {
    const page = html(
      noticePage("en", 'https://<script>alert("1")</script>/', ["<img src=x>&amp;"]),
    );

    expect(page).toContain("https://&lt;script&gt;alert(&quot;1&quot;)&lt;/script&gt;/");
    expect(page).toContain("<p>&lt;img src=x&gt;&amp;amp;</p>");
    expect(page).not.toContain("<script");
    expect(page).not.toContain("<img");
  });

  it("APP-17: runs no scripts", () => {
    expect(NOTICE_PREFERENCES.javascript).toBe(false);
    expect(html(noticePage("en", "", []))).toContain("default-src 'none'");
  });
});
