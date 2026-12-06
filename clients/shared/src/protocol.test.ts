import { describe, expect, expectTypeOf, it } from "vitest";
import type {
  AgentMessageDelta,
  AgentMessageEnd,
  AgentMessageStart,
  ErrorMessage,
  ProtocolMessage,
  SessionStarted,
  UserMessage,
} from "./index";

// Type-level checks run in `pnpm typecheck`; the runtime part keeps them honest in `pnpm test`.

/** Names a message by its kind; does not compile if a kind is missing or unknown. */
function describeMessage(message: ProtocolMessage): string {
  switch (message.type) {
    case "session.started":
      return `session ${message.session_id}`;
    case "user.message":
      return `user: ${message.text}`;
    case "agent.message.start":
      return `start ${message.message_id}`;
    case "agent.message.delta":
      return `delta ${message.message_id}: ${message.text}`;
    case "agent.message.end":
      return `end ${message.message_id}`;
    case "approval.answer":
      return `answer ${message.request_id}: ${message.option_id}`;
    case "turn.stop":
      return `stop ${message.session_id}`;
    case "agent.message.stopped":
      return `stopped ${message.message_id}`;
    case "agent.tool":
      return `tool ${message.tool_id}: ${message.status}`;
    case "agent.approval.request":
      return `request ${message.request_id}: ${message.options.map((option) => option.id).join("/")}`;
    case "agent.approval.closed":
      return `closed ${message.request_id}`;
    case "error":
      return `error: ${message.message}`;
    default: {
      const unknown: never = message;
      return unknown;
    }
  }
}

describe("protocol types generated from the schema", () => {
  it("describe every message of the contract", () => {
    const messages: ProtocolMessage[] = [
      { type: "session.started", session_id: "s1", can_stop: true } satisfies SessionStarted,
      { type: "user.message", session_id: "s1", text: "hello" } satisfies UserMessage,
      {
        type: "agent.message.start",
        session_id: "s1",
        message_id: "m1",
      } satisfies AgentMessageStart,
      {
        type: "agent.message.delta",
        session_id: "s1",
        message_id: "m1",
        text: "You",
      } satisfies AgentMessageDelta,
      { type: "agent.message.end", session_id: "s1", message_id: "m1" } satisfies AgentMessageEnd,
      { type: "approval.answer", session_id: "s1", request_id: "r1", option_id: "allow" },
      { type: "turn.stop", session_id: "s1" },
      { type: "agent.message.stopped", session_id: "s1", message_id: "m2" },
      {
        type: "agent.tool",
        session_id: "s1",
        message_id: "m2",
        tool_id: "t1",
        kind: "execute",
        title: "echo hello",
        status: "running",
      },
      {
        type: "agent.approval.request",
        session_id: "s1",
        message_id: "m2",
        request_id: "r1",
        tool_id: "t1",
        kind: "execute",
        title: "Run echo hello",
        details: "The fake agent asks to run: echo hello",
        options: [
          { id: "allow", label: "Allow", kind: "allow_once" },
          { id: "decline", label: "Decline", kind: "reject_once" },
        ],
      },
      { type: "agent.approval.closed", session_id: "s1", message_id: "m2", request_id: "r1" },
      { type: "error", session_id: "s1", message: "bad" } satisfies ErrorMessage,
    ];

    expect(messages.map(describeMessage)).toEqual([
      "session s1",
      "user: hello",
      "start m1",
      "delta m1: You",
      "end m1",
      "answer r1: allow",
      "stop s1",
      "stopped m2",
      "tool t1: running",
      "request r1: allow/decline",
      "closed r1",
      "error: bad",
    ]);
  });

  it("are told apart by the type field", () => {
    expectTypeOf<ProtocolMessage["type"]>().toEqualTypeOf<
      | "session.started"
      | "user.message"
      | "agent.message.start"
      | "agent.message.delta"
      | "agent.message.end"
      | "approval.answer"
      | "turn.stop"
      | "agent.message.stopped"
      | "agent.tool"
      | "agent.approval.request"
      | "agent.approval.closed"
      | "error"
    >();
    expectTypeOf<
      Extract<ProtocolMessage, { type: "agent.message.delta" }>
    >().toEqualTypeOf<AgentMessageDelta>();
  });

  it("reject messages outside the contract", () => {
    // @ts-expect-error session_id is required
    const noSession: UserMessage = { type: "user.message", text: "hello" };
    // @ts-expect-error unknown message kind
    const unknownKind: ProtocolMessage = { type: "user.typing", session_id: "s1" };
    const extraField: SessionStarted = {
      type: "session.started",
      session_id: "s1",
      can_stop: false,
      // @ts-expect-error a field the message does not have
      extra: true,
    };

    expect([noSession, unknownKind, extraField]).toHaveLength(3);
  });
});
