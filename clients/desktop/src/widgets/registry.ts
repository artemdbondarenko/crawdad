import type { WidgetId } from "../layout/format";
import { ChangeWidget } from "./change";
import { ChangesButtonWidget } from "./changes-button";
import { ChangesWidget } from "./changes";
import { ChatListWidget } from "./chat-list";
import { ChatNameWidget } from "./chat-name";
import { ComposerWidget } from "./composer";
import { ConversationWidget } from "./conversation";
import { ModeWidget } from "./mode";
import { NewChatWidget } from "./new-chat";
import { PairingWidget } from "./pairing";
import { PairingRequestWidget } from "./pairing-request";
import { StatusWidget } from "./status";
import { TitleWidget } from "./title";
import type { Widget } from "./widget";

/** Every widget of the client by its id (`PAGE-2`); a new widget is added here and to the spec. */
export const WIDGETS: Readonly<Record<WidgetId, { tag: string; type: new () => Widget }>> = {
  title: { tag: "cd-title", type: TitleWidget },
  status: { tag: "cd-status", type: StatusWidget },
  "new-chat": { tag: "cd-new-chat", type: NewChatWidget },
  pairing: { tag: "cd-pairing", type: PairingWidget },
  conversation: { tag: "cd-conversation", type: ConversationWidget },
  mode: { tag: "cd-mode", type: ModeWidget },
  composer: { tag: "cd-composer", type: ComposerWidget },
  "chat-list": { tag: "cd-chat-list", type: ChatListWidget },
  "chat-name": { tag: "cd-chat-name", type: ChatNameWidget },
  "pairing-request": { tag: "cd-pairing-request", type: PairingRequestWidget },
  changes: { tag: "cd-changes", type: ChangesWidget },
  change: { tag: "cd-change", type: ChangeWidget },
  "changes-button": { tag: "cd-changes-button", type: ChangesButtonWidget },
};

/** Defines the custom elements of all widgets in `registry`, once. */
export function defineWidgets(registry: CustomElementRegistry): void {
  for (const { tag, type } of Object.values(WIDGETS)) {
    if (!registry.get(tag)) registry.define(tag, type);
  }
}
