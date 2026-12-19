import type { Layout } from "./format";

/**
 * The layout built into the client, which is the layout of `default` (`PAGE-6`, `UIPKG-9`): the header
 * with the title, the status and New chat; the list of chats; and the pairing screen or the conversation
 * with the mode of the chat and the message field.
 */
export const BUILTIN_LAYOUT: Layout = {
  format: 1,
  variants: [
    {
      root: {
        region: "app",
        slots: [
          { slot: "head", widgets: ["title", "status", "new-chat"] },
          { slot: "side", widgets: ["chat-list"] },
          {
            slot: "main",
            screens: { pairing: ["pairing"], chat: ["conversation", "mode", "composer"] },
          },
        ],
      },
    },
  ],
};
