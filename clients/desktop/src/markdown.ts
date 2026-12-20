import type { MarkdownBlock, MarkdownInline } from "@crawdad/shared";

/**
 * A parsed answer as elements of the page (`STYLE-5`): built one by one, never from a string of HTML
 * (`MD-16`). The elements carry no class and no style, so their look is the style's alone; a link has only
 * what makes it open in a new tab without access to the page, and its address follows it as text (`MD-10`).
 */
export function answerNodes(doc: Document, blocks: readonly MarkdownBlock[]): Node[] {
  return blocks.map((block) => blockElement(doc, block));
}

function blockElement(doc: Document, block: MarkdownBlock): HTMLElement {
  switch (block.kind) {
    case "paragraph":
      return withChildren(doc.createElement("p"), inlineNodes(doc, block.children));
    case "heading":
      return withChildren(doc.createElement(`h${block.level}`), inlineNodes(doc, block.children));
    case "code": {
      const pre = doc.createElement("pre");
      const code = doc.createElement("code");
      code.textContent = block.text;
      pre.append(code);
      return pre;
    }
    case "quote":
      return withChildren(doc.createElement("blockquote"), answerNodes(doc, block.children));
    case "list": {
      const list = doc.createElement(block.ordered ? "ol" : "ul");
      if (block.ordered && block.start !== 1) list.setAttribute("start", String(block.start));
      for (const item of block.items) {
        list.append(withChildren(doc.createElement("li"), answerNodes(doc, item)));
      }
      return list;
    }
  }
}

function inlineNodes(doc: Document, inlines: readonly MarkdownInline[]): Node[] {
  return inlines.flatMap((inline): Node[] => {
    switch (inline.kind) {
      case "text":
        return [doc.createTextNode(inline.text)];
      case "code": {
        const code = doc.createElement("code");
        code.textContent = inline.text;
        return [code];
      }
      case "emphasis":
        return [withChildren(doc.createElement("em"), inlineNodes(doc, inline.children))];
      case "strong":
        return [withChildren(doc.createElement("strong"), inlineNodes(doc, inline.children))];
      case "link": {
        const link = withChildren(doc.createElement("a"), inlineNodes(doc, inline.children));
        link.setAttribute("href", inline.href);
        link.setAttribute("target", "_blank");
        link.setAttribute("rel", "noopener noreferrer");
        return [link, doc.createTextNode(` (${inline.href})`)];
      }
    }
  });
}

function withChildren<T extends HTMLElement>(element: T, children: readonly Node[]): T {
  element.append(...children);
  return element;
}
