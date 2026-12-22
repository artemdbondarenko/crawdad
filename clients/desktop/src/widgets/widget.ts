import type { ConnectionState, Conversation, PairFetch, ServiceConnection } from "@crawdad/shared";
import type { Dictation } from "../voice/dictation";
import type { ButtonGuard } from "./guard";

/** The part of the connection the page uses; tests pass a fake one. */
export type ChatConnection = Pick<
  ServiceConnection,
  | "conversation"
  | "subscribe"
  | "send"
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
  | "loadOlder"
  | "chats"
>;

/** What every widget gets from the page instead of reaching for globals. */
export interface WidgetContext {
  readonly connection: ChatConnection;
  /** Whether the microphone is on, and turning it on and off. */
  readonly dictation: Dictation;
  readonly fetch?: PairFetch | undefined;
  /** Holds back buttons that allow, send or stop for a moment (`UI-39`). */
  readonly guard: ButtonGuard;
  /** Loads the page again once the device is paired (`SCREEN-4`). */
  readonly reload: () => void;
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
