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

/**
 * The layout built into the client, which is the layout of `default` (`PAGE-6`, `UIPKG-9`): New chat with the list of
 * chats, and the chat: its title with the state of the connection, the conversation under a request to confirm a new
 * device, and at the bottom the message field with the mode. In a wide window both are columns that fold; in a narrow
 * one the list is above the conversation. The pairing screen has the name of the application instead.
 */
export const BUILTIN_LAYOUT: Layout = {
  format: 1,
  variants: [
    {
      media: "(min-width: 48rem)",
      root: {
        region: "app",
        slots: [
          { slot: "side", column: "chats", widgets: ["new-chat", "chat-list"] },
          {
            slot: "talk",
            column: "chat",
            regions: [{ region: "talk", slots: [HEAD, MAIN, FOOT] }],
          },
        ],
      },
    },
    {
      root: {
        region: "app",
        slots: [HEAD, { slot: "side", widgets: ["new-chat", "chat-list"] }, MAIN, FOOT],
      },
    },
  ],
};
