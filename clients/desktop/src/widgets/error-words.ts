import { ENGLISH, type ServiceError, type Texts } from "@crawdad/shared";
import { detailsPieces } from "../details";
import { mark, pieceNodes } from "./marks";

/** Codes that take more than the text of the page. */
type Said = Exclude<
  NonNullable<ServiceError["code"]>,
  "adapter_message" | "configuration_item_too_long"
>;

/** A code of a newer service may be any text, so only the table itself tells whether there are words for it. */
const isSaid = (code: string | undefined): code is Said =>
  code !== undefined && Object.hasOwn(ENGLISH, `error.${code}`);

const isKind = (kind: string | undefined): kind is NonNullable<ServiceError["itemKind"]> =>
  kind !== undefined && Object.hasOwn(ENGLISH, `item_too_long.${kind}`);

/**
 * An error of the service in the words of the page (`LANG-12`). What the adapter reports is an element of its own
 * under a line that says so (`LANG-13`); an error the page has no words for is shown as the service says it.
 */
export function errorWords(
  doc: Document,
  texts: Texts,
  { code, itemKind, message }: ServiceError,
): Node[] {
  if (code === "adapter_message") {
    const reported = mark(doc, "adapter-message", "");
    reported.lang = "";
    reported.append(...pieceNodes(doc, texts, detailsPieces(message)));
    return [doc.createTextNode(texts.say("error.adapter_message")), reported];
  }
  if (code === "configuration_item_too_long" && isKind(itemKind)) {
    return [doc.createTextNode(texts.say(`item_too_long.${itemKind}`))];
  }
  if (isSaid(code)) return [doc.createTextNode(texts.say(`error.${code}`))];
  return pieceNodes(doc, texts, detailsPieces(message));
}
