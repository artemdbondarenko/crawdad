import { describe, expect, it } from "vitest";
import { textsOf } from "@crawdad/shared";
import { FILE_TYPES, changeMark, fileIcon, fileType } from "./file-icons";

const texts = textsOf("en");

describe("the icon of a file", () => {
  it.each([
    ["java", "src/OrderService.java"],
    ["javascript", "index.mjs"],
    ["typescript", "a/B.TSX"],
    ["python", "train.py"],
    ["bash", "deploy.sh"],
    ["json", "package.json"],
    ["yaml", "ci.yml"],
    ["diff", "fix.patch"],
    ["markdown", "README.md"],
    ["picture", "logo.PNG"],
    ["settings", ".gitignore"],
    ["settings", "a/.env.local"],
    ["settings", "pyproject.toml"],
    ["json", ".prettierrc.json"],
    ["other", "LICENSE"],
    ["other", "notes.txt"],
    ["other", "java"],
    ["other", "a.py/file"],
  ])("VIEW-3: is %s for %s", (type, path) => {
    expect(fileType({ path, content: "text" })).toBe(type);
  });

  it("VIEW-3: what the content is decides for a link, and where the name says nothing", () => {
    expect(fileType({ path: "a.ts", content: "link" })).toBe("link");
    expect(fileType({ path: "app.wasm", content: "binary" })).toBe("binary");
    expect(fileType({ path: "logo.png", content: "binary" })).toBe("picture");
  });

  it("VIEW-3: every type has a drawing and a word of its own", () => {
    const icons = FILE_TYPES.map((type) => fileIcon(document, texts, type));
    expect(new Set(icons.map((icon) => icon.ariaLabel)).size).toBe(FILE_TYPES.length);
    expect(new Set(icons.map((icon) => icon.innerHTML)).size).toBe(FILE_TYPES.length);
    for (const [index, icon] of icons.entries()) {
      expect(icon.role).toBe("img");
      expect(icon.ariaLabel).not.toBe("");
      expect(icon.dataset["fileType"]).toBe(FILE_TYPES[index]);
      expect(icon.querySelector("svg")?.lastElementChild?.outerHTML).not.toContain('d=""');
    }
  });

  it("VIEW-3: every change has a mark with a word", () => {
    const marks = (["new", "changed", "deleted", "renamed"] as const).map((change) =>
      changeMark(document, texts, change),
    );
    expect(marks.map((mark) => mark.ariaLabel)).toEqual(["New", "Changed", "Deleted", "Renamed"]);
    expect(new Set(marks.map((mark) => mark.innerHTML)).size).toBe(4);
  });
});
