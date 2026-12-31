import type {
  ConnectionState,
  Conversation,
  PairFetch,
  ServiceConnection,
  Texts,
} from "@crawdad/shared";
import type { ChangesPanel } from "../layout/panel";
import type { PictureTools } from "../pictures/tools";
import type { Dictation } from "../voice/dictation";
import type { ButtonGuard } from "./guard";

/** The part of the connection the page uses; tests pass a fake one. */
export type ChatConnection = Pick<
  ServiceConnection,
  | "conversation"
  | "subscribe"
  | "send"
  | "sendWithPictures"
  | "start"
  | "answer"
  | "answerPairing"
  | "stop"
  | "setMode"
  | "setNewChatMode"
  | "giveTrust"
  | "askAgain"
  | "newChat"
  | "openChat"
  | "renameChat"
  | "pinChat"
  | "archiveChat"
  | "deleteChat"
  | "loadOlder"
  | "chats"
  | "changes"
>;

/** What every widget gets from the page instead of reaching for globals. */
export interface WidgetContext {
  readonly connection: ChatConnection;
  /** Whether the microphone is on, and turning it on and off. */
  readonly dictation: Dictation;
  readonly fetch?: PairFetch | undefined;
  /** Checks, makes smaller and draws pasted pictures. */
  readonly pictures: PictureTools;
  /** Holds back buttons that allow, send or stop for a moment (`UI-39`). */
  readonly guard: ButtonGuard;
  /** The changes in place of the conversation, where they have no column (`VIEW-8`). */
  readonly panel: ChangesPanel;
  /** Loads the page again once the device is paired (`SCREEN-4`). */
  readonly reload: () => void;
  /** Everything the page says, in its language (`LANG-1`). */
  readonly texts: Texts;
}

/** States in which the page shows the pairing screen instead of the chat. */
export const PAIRING_STATES: ReadonlySet<ConnectionState> = new Set(["unpaired", "revoked"]);

/**
 * A widget (`PAGE-2`): a custom element in the light DOM. It builds its content the first time it is
 * connected and follows the conversation while it is connected, so moving it to another slot keeps
 * its content and state (`PAGE-4`). Like every script of the page, it sets state only (`PAGE-5`).
 */
export abstract class Widget extends HTMLElement {
  /** Set by the page before the widget is connected. */
  context: WidgetContext | undefined;
  private built = false;
  private unsubscribe: (() => void) | undefined;

  /** Everything the widget says, in the language of the page (`LANG-1`). */
  protected get texts(): Texts {
    if (!this.context) throw new Error("A widget says nothing before the page gives it a context");
    return this.context.texts;
  }

  connectedCallback(): void {
    const context = this.context;
    if (!context || this.unsubscribe) return;
    if (!this.built) {
      this.built = true;
      this.build(context);
    }
    this.show?.(context.connection.conversation);
    this.unsubscribe = context.connection.subscribe((conversation) => this.show?.(conversation));
  }

  disconnectedCallback(): void {
    this.unsubscribe?.();
    this.unsubscribe = undefined;
  }

  /** Builds the content of the widget, once. */
  protected abstract build(context: WidgetContext): void;

  /** Shows the conversation; called on connect and on every change while connected. */
  protected show?(conversation: Conversation): void;
}
