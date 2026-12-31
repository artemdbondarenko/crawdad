import { describe, expect, expectTypeOf, it } from "vitest";
import type {
  AgentMessageDelta,
  AgentMessageEnd,
  AgentMessageStart,
  ChangesEntry,
  ErrorMessage,
  Mode,
  ProtocolMessage,
  SessionHistoryPage,
  SessionSummary,
  TimelineEntry,
  TrustItem,
  UserMessage,
} from "./index";

// Type-level checks run in `pnpm typecheck`; the runtime part keeps them honest in `pnpm test`.

/** Names a message by its kind; does not compile if a kind is missing or unknown. */
function describeMessage(message: ProtocolMessage): string {
  switch (message.type) {
    case "user.message":
      return `user: ${message.text}`;
    case "user.pictures.unseen":
      return `unseen ${message.session_id}`;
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
    case "agent.picture":
      return `picture ${message.place ?? "of the adapter"}: ${message.picture?.id ?? message.problem ?? "shown"}`;
    case "agent.approval.request":
      return `request ${message.request_id}: ${message.options.map((option) => option.id).join("/")}`;
    case "agent.approval.closed":
      return `closed ${message.request_id}`;
    case "error":
      return `error: ${message.message}`;
    case "service.ready":
      return `ready ${message.markdown_version}`;
    case "session.list":
      return `list ${message.cursor ?? "first"}`;
    case "session.list.page":
      return `page of ${message.sessions.length}, next ${message.next_cursor ?? "none"}`;
    case "session.open":
      return `open ${message.session_id}`;
    case "session.opened":
      return `opened ${message.session_id} from ${message.draft_id ?? "list"}: ${message.summary.title}`;
    case "session.close":
      return `close ${message.session_id}`;
    case "session.history":
      return `history ${message.session_id} before ${message.before ?? "end"}`;
    case "session.history.page":
      return `history page: ${message.entries.map(describeEntry).join(", ")}`;
    case "session.changed":
      return `changed ${message.summary.session_id}: ${message.summary.state}`;
    case "session.busy":
      return `busy ${message.session_id}`;
    case "session.mode.set":
      return `mode of ${message.session_id}: ${message.mode_id}`;
    case "session.rename":
      return `name of ${message.session_id}: ${message.title}`;
    case "session.pin.set":
      return `pin ${message.session_id}: ${message.pinned}`;
    case "session.archive.set":
      return `archive ${message.session_id}: ${message.archived}`;
    case "session.delete":
      return `delete ${message.session_id} shown ${message.state} at ${message.last_turn_at}`;
    case "session.deleted":
      return `deleted ${message.session_id}, record left: ${message.agent_record_left}`;
    case "settings.new_chat_mode.set":
      return `set new chats: ${message.mode_id}`;
    case "settings.changed":
      return `new chats: ${message.new_chat_mode}`;
    case "folder.trust.get":
      return `trust ${message.cursor ?? "first"}`;
    case "folder.trust.page":
      return `trust page: ${message.items.map((item) => `${item.change} ${item.path}`).join(", ")}, ${message.unchanged} others`;
    case "folder.trust.give":
      return `trust ${message.adapter} in ${message.folder} at ${message.fingerprint}`;
    case "folder.trust.changed":
      return `trusted ${message.trusted}`;
    case "changes.changed":
      return `${message.state}: ${message.files} files at ${message.revision ?? "nothing"}`;
    case "changes.watch":
      return `watch ${message.open}`;
    case "changes.list":
      return `list ${message.revision} from ${message.cursor ?? "first"}`;
    case "changes.page":
      return `changes of ${message.revision}: ${message.entries.map(describeChange).join(", ")}`;
    case "changes.file":
      return `file ${message.file_id} of ${message.revision} from ${message.cursor ?? "first"}`;
    case "changes.file.page":
      return `file ${message.file_id}: ${message.lines.map((line) => `${line.change} ${line.text}`).join(", ")}`;
    case "pairing.request":
      return `confirm ${message.name} from ${message.address} (${message.user_agent ?? "no browser"}) ${message.check}, ${message.expires_in}s`;
    case "pairing.answer":
      return `answer ${message.request_id}: ${message.confirm}`;
    case "pairing.closed":
      return `pairing ${message.request_id} ${message.outcome}${message.device === undefined ? "" : ` on ${message.device}`}`;
    case "pairing.notice":
      return `paired ${message.name} from ${message.address} at ${message.at}`;
    default: {
      const unknown: never = message;
      return unknown;
    }
  }
}

/** Names what a revision lists; does not compile if a kind is missing or unknown. */
function describeChange(entry: ChangesEntry): string {
  switch (entry.kind) {
    case "file":
      return `${entry.change} ${entry.path}`;
    case "nested":
      return `nested ${entry.path}`;
    case "recent":
      return `${entry.what} at ${entry.changed_at}`;
    default: {
      const unknown: never = entry;
      return unknown;
    }
  }
}

/** Names an entry of a timeline by what it records; does not compile if one is missing or unknown. */
function describeEntry(entry: TimelineEntry): string {
  switch (entry.entry) {
    case "user":
      return `user ${entry.text}`;
    case "agent":
      return `agent ${entry.text} (${entry.end ?? "under way"})`;
    case "picture":
      return `picture ${entry.picture?.id ?? entry.problem ?? "none"}`;
    case "tool":
      return `tool ${entry.kind} ${entry.status}`;
    case "approval":
      return `approval ${entry.kind} ${entry.outcome ?? "open"}`;
    case "note":
      return `note ${entry.note}`;
    case "mode":
      return `mode ${entry.mode_id} by ${entry.by} (${entry.device ?? "no device"})`;
    default: {
      const unknown: never = entry;
      return unknown;
    }
  }
}

const SUMMARY: SessionSummary = {
  session_id: "s1",
  title: "hello world",
  created_at: "2026-12-12T10:00:00Z",
  last_turn_at: "2026-12-12T10:00:00Z",
  state: "idle",
  mode_id: "ask",
  pinned: false,
  archived: false,
  can_fork: false,
};

const UNKNOWN_MODE: Mode = {
  id: "default",
  label: "Default",
  description: "What the agent itself is set to.",
  unasked: null,
  decides: null,
  bounded_by: null,
  safe: false,
  hides_paths: true,
  available: true,
};

describe("protocol types generated from the schema", () => {
  it("describe every message of the contract", () => {
    const messages: ProtocolMessage[] = [
      {
        type: "user.message",
        session_id: "s1",
        text: "hello",
        mode_id: "ask",
      } satisfies UserMessage,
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
        type: "agent.picture",
        session_id: "s1",
        message_id: "m2",
        place: 1,
        source: "a.png",
        problem: "missing",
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
      {
        type: "error",
        session_id: "s1",
        code: "invalid_message",
        message: "bad",
      } satisfies ErrorMessage,
      {
        type: "user.message",
        draft_id: "d1",
        text: "hello world",
        mode_id: "ask",
      } satisfies UserMessage,
      { type: "error", code: "invalid_message", message: "not a message" } satisfies ErrorMessage,
      { type: "session.list" },
      { type: "session.list.page", sessions: [SUMMARY], next_cursor: null },
      { type: "session.open", session_id: "s1" },
      { type: "session.opened", session_id: "s1", draft_id: "d1", summary: SUMMARY },
      { type: "session.close", session_id: "s1" },
      { type: "session.history", session_id: "s1", before: "12:0" },
      {
        type: "session.history.page",
        session_id: "s1",
        entries: [
          { entry: "note", note: "context_lost", at: "2026-12-12T10:00:00Z" },
          { entry: "user", text: "approve: hello", at: "2026-12-12T10:00:00Z" },
          {
            entry: "tool",
            message_id: "m1",
            tool_id: "t1",
            kind: "execute",
            title: "echo hello",
            status: "done",
          },
          {
            entry: "approval",
            message_id: "m1",
            request_id: "r1",
            kind: "execute",
            title: "Run echo hello",
            details: "",
            options: [{ id: "allow", label: "Allow", kind: "allow_once" }],
            outcome: null,
          },
          {
            entry: "agent",
            message_id: "m1",
            text: "You said",
            end: null,
            at: "2026-12-12T10:00:01Z",
          },
        ],
        before: null,
      } satisfies SessionHistoryPage,
      { type: "session.changed", summary: { ...SUMMARY, state: "waiting" } },
      { type: "session.busy", session_id: "s1" },
      { type: "session.mode.set", session_id: "s1", mode_id: "ask" },
      { type: "session.rename", session_id: "s1", title: "Release notes" },
      { type: "session.pin.set", session_id: "s1", pinned: true },
      { type: "session.archive.set", session_id: "s1", archived: true },
      {
        type: "session.delete",
        session_id: "s1",
        state: "idle",
        last_turn_at: "2026-12-12T10:00:00Z",
        subchats: [{ session_id: "s2", state: "waiting", last_turn_at: "2026-12-12T10:00:00Z" }],
      },
      { type: "session.deleted", session_id: "s1", agent_record_left: false },
      { type: "settings.new_chat_mode.set", mode_id: "ask" },
      { type: "settings.changed", new_chat_mode: "ask", mode_reset_id: "r1" },
      { type: "folder.trust.get" },
      {
        type: "folder.trust.page",
        adapter: "fake",
        folder: "/src",
        fingerprint: "9c1e",
        unchanged: 2,
        items: [
          { path: "FAKE.md", kind: "instructions", change: "new", checked: true, diff: "+a" },
        ],
        next_cursor: null,
      },
      { type: "folder.trust.give", adapter: "fake", folder: "/src", fingerprint: "9c1e" },
      { type: "folder.trust.changed", trusted: true },
      {
        type: "service.ready",
        can_stop: true,
        markdown_version: "1.1",
        modes: [UNKNOWN_MODE],
        new_chat_mode: "default",
        mode_reset_id: "r1",
        folder_trusted: false,
      },
      {
        type: "session.history.page",
        session_id: "s1",
        entries: [{ entry: "mode", mode_id: "ask", by: "reset", at: "2026-12-12T10:00:00Z" }],
        before: null,
      },
      {
        type: "pairing.request",
        request_id: "p1",
        name: "phone",
        address: "100.64.0.7",
        user_agent: null,
        check: "KXRT",
        expires_in: 281,
      },
      { type: "pairing.answer", request_id: "p1", confirm: true },
      { type: "pairing.closed", request_id: "p1", outcome: "declined", device: "laptop" },
      { type: "pairing.closed", request_id: "p1", outcome: "expired" },
      { type: "pairing.notice", name: "phone", address: "100.64.0.7", at: "2026-12-22T10:15:30Z" },
      {
        type: "changes.changed",
        revision: "r1",
        state: "ready",
        files: 2,
        untracked: 1,
        hidden_files: 0,
        hidden_folders: 0,
        closed_folders: 0,
        nested: 1,
        recent: 1,
      },
      { type: "changes.watch", open: true },
      { type: "changes.list", revision: "r1" },
      {
        type: "changes.page",
        revision: "r1",
        entries: [
          { kind: "file", path: "a", file_id: "0", change: "new", content: "text", size: 1 },
          { kind: "nested", path: "lib" },
          { kind: "recent", path: null, what: "global", changed_at: "2026-12-31T10:15:30Z" },
        ],
        next_cursor: null,
      },
      { type: "changes.file", revision: "r1", file_id: "0", cursor: "1" },
      {
        type: "changes.file.page",
        revision: "r1",
        file_id: "0",
        lines: [{ change: "added", text: "a" }],
        next_cursor: null,
      },
    ];

    expect(messages.map(describeMessage)).toEqual([
      "user: hello",
      "start m1",
      "delta m1: You",
      "end m1",
      "answer r1: allow",
      "stop s1",
      "stopped m2",
      "tool t1: running",
      "picture 1: missing",
      "request r1: allow/decline",
      "closed r1",
      "error: bad",
      "user: hello world",
      "error: not a message",
      "list first",
      "page of 1, next none",
      "open s1",
      "opened s1 from d1: hello world",
      "close s1",
      "history s1 before 12:0",
      "history page: note context_lost, user approve: hello, tool execute done, approval execute open, agent You said (under way)",
      "changed s1: waiting",
      "busy s1",
      "mode of s1: ask",
      "name of s1: Release notes",
      "pin s1: true",
      "archive s1: true",
      "delete s1 shown idle at 2026-12-12T10:00:00Z",
      "deleted s1, record left: false",
      "set new chats: ask",
      "new chats: ask",
      "trust first",
      "trust page: new FAKE.md, 2 others",
      "trust fake in /src at 9c1e",
      "trusted true",
      "ready 1.1",
      "history page: mode ask by reset (no device)",
      "confirm phone from 100.64.0.7 (no browser) KXRT, 281s",
      "answer p1: true",
      "pairing p1 declined on laptop",
      "pairing p1 expired",
      "paired phone from 100.64.0.7 at 2026-12-22T10:15:30Z",
      "ready: 2 files at r1",
      "watch true",
      "list r1 from first",
      "changes of r1: new a, nested lib, global at 2026-12-31T10:15:30Z",
      "file 0 of r1 from 1",
      "file 0: added a",
    ]);
  });

  it("are told apart by the type field", () => {
    expectTypeOf<ProtocolMessage["type"]>().toEqualTypeOf<
      | "user.message"
      | "user.pictures.unseen"
      | "agent.message.start"
      | "agent.message.delta"
      | "agent.message.end"
      | "approval.answer"
      | "turn.stop"
      | "agent.message.stopped"
      | "agent.tool"
      | "agent.picture"
      | "agent.approval.request"
      | "agent.approval.closed"
      | "error"
      | "service.ready"
      | "session.list"
      | "session.list.page"
      | "session.open"
      | "session.opened"
      | "session.close"
      | "session.history"
      | "session.history.page"
      | "session.changed"
      | "session.busy"
      | "session.mode.set"
      | "session.rename"
      | "session.pin.set"
      | "session.archive.set"
      | "session.delete"
      | "session.deleted"
      | "settings.new_chat_mode.set"
      | "settings.changed"
      | "folder.trust.get"
      | "folder.trust.page"
      | "folder.trust.give"
      | "folder.trust.changed"
      | "pairing.request"
      | "pairing.answer"
      | "pairing.closed"
      | "pairing.notice"
      | "changes.changed"
      | "changes.watch"
      | "changes.list"
      | "changes.page"
      | "changes.file"
      | "changes.file.page"
    >();
    expectTypeOf<
      Extract<ProtocolMessage, { type: "agent.message.delta" }>
    >().toEqualTypeOf<AgentMessageDelta>();
  });

  it("reject messages outside the contract", () => {
    // @ts-expect-error a text names its chat or a new chat
    const noSession: UserMessage = { type: "user.message", text: "hello", mode_id: "ask" };
    // @ts-expect-error a text names the mode its client showed
    const noMode: UserMessage = { type: "user.message", session_id: "s1", text: "hello" };
    // @ts-expect-error unknown message kind
    const unknownKind: ProtocolMessage = { type: "user.typing", session_id: "s1" };
    const extraField: AgentMessageEnd = {
      type: "agent.message.end",
      session_id: "s1",
      message_id: "m1",
      // @ts-expect-error a field the message does not have
      extra: true,
    };

    // @ts-expect-error an entry names what it records
    const noEntry: TimelineEntry = { text: "hello", at: "2026-12-12T10:00:00Z" };
    const unknownState: SessionSummary = {
      ...SUMMARY,
      // @ts-expect-error a chat is idle, answering, waiting or interrupted
      state: "busy",
    };

    const { unasked, ...rest } = UNKNOWN_MODE;
    // @ts-expect-error what is not known of a mode is null, not absent
    const noProperty: Mode = rest;
    const itemFingerprint: TrustItem = {
      path: "FAKE.md",
      kind: "instructions",
      change: "new",
      checked: true,
      // @ts-expect-error the fingerprint of a single item stays in the service
      fingerprint: "9c1e",
    };

    expect(unasked).toBeNull();
    expect([
      noSession,
      noMode,
      unknownKind,
      extraField,
      noEntry,
      unknownState,
      noProperty,
      itemFingerprint,
    ]).toHaveLength(8);
  });
});
