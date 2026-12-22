import type { Layout } from "./format";

/**
 * The layout built into the client, which is the layout of `default` (`PAGE-6`, `UIPKG-9`): the title of
 * the chat and the state of the connection; New chat and the list of chats; the conversation; and at the bottom the
 * mode of the chat with the message field; a request to confirm a new device comes above the conversation. The
 * pairing screen has the name of the application instead.
 */
export const BUILTIN_LAYOUT: Layout = {
  format: 1,
  variants: [
    {
      root: {
        region: "app",
        slots: [
          {
            slot: "head",
            screens: { pairing: ["title", "status"], chat: ["chat-name", "status"] },
          },
          { slot: "side", widgets: ["new-chat", "chat-list"] },
          {
            slot: "main",
            screens: { pairing: ["pairing"], chat: ["pairing-request", "conversation"] },
          },
          { slot: "foot", widgets: ["mode", "composer"] },
        ],
      },
    },
  ],
};
