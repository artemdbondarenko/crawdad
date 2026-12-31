import type { Layout, Slot } from "./format";

const HEAD: Slot = {
  slot: "head",
  screens: { pairing: ["title", "status"], chat: ["chat-name", "status"] },
};
const MAIN: Slot = {
  slot: "main",
  screens: { pairing: ["pairing"], chat: ["pairing-request", "conversation"] },
};
const FOOT: Slot = { slot: "foot", widgets: ["composer", "mode"] };
const TALK: Slot = {
  slot: "talk",
  column: "chat",
  regions: [{ region: "talk", slots: [HEAD, MAIN, FOOT] }],
};
const CHATS = { slot: "side", column: "chats", widgets: ["new-chat", "chat-list"] } as const;
const FILES: Slot = { slot: "files", column: "changes", widgets: ["changes"] };
const CODE: Slot = { slot: "code", column: "file", folded: true, widgets: ["change"] };

/**
 * The layout built into the client, which is the layout of `default` (`PAGE-6`, `UIPKG-9`): New chat with the list of
 * chats, and the chat: its title with the state of the connection, the conversation under a request to confirm a new
 * device, and at the bottom the message field with the mode. In a wide window both are columns that fold, with the changed
 * files and the code of one beside them; in one of medium width one of the three is beside the chat. In a narrow one the
 * list is above the conversation, and a button by the title opens the changes in its place. The pairing screen has the
 * name of the application instead.
 */
export const BUILTIN_LAYOUT: Layout = {
  format: 1,
  variants: [
    {
      media: "(min-width: 70rem)",
      root: { region: "app", slots: [CHATS, TALK, FILES, CODE] },
    },
    {
      media: "(min-width: 48rem)",
      one_of: ["chats", "changes", "file"],
      root: { region: "app", slots: [{ ...CHATS, folded: true }, TALK, FILES, CODE] },
    },
    {
      root: {
        region: "app",
        slots: [
          {
            slot: "head",
            screens: {
              pairing: ["title", "status"],
              chat: ["chat-name", "status", "changes-button"],
            },
          },
          { slot: "side", widgets: ["new-chat", "chat-list"] },
          {
            slot: "main",
            screens: {
              pairing: ["pairing"],
              chat: ["pairing-request", "conversation", "changes", "change"],
            },
          },
          FOOT,
        ],
      },
    },
  ],
};
