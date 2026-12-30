import { describe, expect, it } from "vitest";
import { ChatRegistry, titleOrder, type ChatList } from "./chats";
import type { SessionSummary } from "./index";
import { textsOf } from "./texts/index";

const at = (time: string): string => `2026-12-19T${time}Z`;

function chat(id: string, lastTurn: string, more: Partial<SessionSummary> = {}): SessionSummary {
  return {
    session_id: id,
    title: id,
    created_at: at("08:00:00"),
    last_turn_at: at(lastTurn),
    state: "idle",
    mode_id: "ask",
    pinned: false,
    archived: false,
    can_fork: false,
    ...more,
  };
}

const ids = (registry: ChatRegistry): string[] =>
  registry.list.chats.map((item) => item.session_id);

describe("ChatRegistry", () => {
  it("UI-21: sorts by the last turn, newest first, until the owner chooses another way", () => {
    const registry = new ChatRegistry();
    registry.update(chat("a", "10:00:00", { title: "Chat 10", created_at: at("09:02:00") }));
    registry.update(chat("b", "12:00:00", { title: "Chat 9", created_at: at("09:01:00") }));
    registry.update(chat("c", "11:00:00", { title: "apples", created_at: at("09:03:00") }));
    expect(registry.list.sort).toBe("last_turn");
    expect(ids(registry)).toEqual(["b", "c", "a"]);

    registry.setSort("created");
    expect(ids(registry)).toEqual(["c", "a", "b"]);
    registry.setSort("title");
    expect(ids(registry)).toEqual(["c", "b", "a"]);
  });

  it("SES-6, UI-21: a chat without a title is sorted by the word that is shown for it", () => {
    const registry = new ChatRegistry(titleOrder(textsOf("en")));
    registry.update(chat("none", "10:00:00", { title: "" }));
    registry.update(chat("zebra", "10:00:00"));
    registry.update(chat("apple", "10:00:00"));
    registry.setSort("title");
    expect(ids(registry)).toEqual(["apple", "none", "zebra"]);
  });

  it("UI-21: compares times whose fractions of a second the service wrote shorter or not at all", () => {
    const registry = new ChatRegistry();
    registry.update(chat("whole", "10:00:00"));
    registry.update(chat("nanos", "10:00:00.500000001"));
    registry.update(chat("millis", "10:00:00.5"));
    expect(ids(registry)).toEqual(["nanos", "millis", "whole"]);
  });

  it("UI-21: chats alike keep their places", () => {
    const registry = new ChatRegistry();
    for (const id of ["b", "a", "c"]) registry.update(chat(id, "10:00:00", { title: "same" }));
    expect(ids(registry)).toEqual(["a", "b", "c"]);
    registry.setSort("title");
    registry.update(chat("c", "11:00:00", { title: "same" }));
    expect(ids(registry)).toEqual(["c", "a", "b"]);
  });

  it("UI-21: pinned chats are above the others in every sort, below those that wait while the switch is on", () => {
    const registry = new ChatRegistry();
    registry.update(chat("a", "10:00:00", { pinned: true }));
    registry.update(chat("b", "12:00:00", { pinned: true }));
    registry.update(chat("c", "13:00:00"));
    registry.update(chat("d", "09:00:00", { state: "waiting" }));
    expect(ids(registry)).toEqual(["d", "b", "a", "c"]);
    registry.setSort("title");
    expect(ids(registry)).toEqual(["d", "a", "b", "c"]);
    registry.setWaitingFirst(false);
    expect(ids(registry)).toEqual(["a", "b", "c", "d"]);
    registry.update(chat("b", "12:00:00"));
    registry.setSort("last_turn");
    expect(ids(registry)).toEqual(["a", "c", "b", "d"]);
  });

  it("UI-21: chats that wait for the owner are on top while the switch is on, sorted the same way", () => {
    const registry = new ChatRegistry();
    registry.update(chat("a", "10:00:00", { state: "waiting" }));
    registry.update(chat("b", "12:00:00", { state: "answering" }));
    registry.update(chat("c", "11:00:00", { state: "waiting" }));
    expect(registry.list.waitingFirst).toBe(true);
    expect(ids(registry)).toEqual(["c", "a", "b"]);

    registry.setWaitingFirst(false);
    expect(ids(registry)).toEqual(["b", "c", "a"]);
  });

  it("UI-62: archived chats are apart from the list, sorted as it is, and go there and back", () => {
    const registry = new ChatRegistry();
    const archive = () => registry.list.archive.map((summary) => summary.session_id);
    registry.update(chat("a", "10:00:00"));
    registry.update(chat("b", "11:00:00", { archived: true }));
    registry.update(chat("c", "12:00:00", { archived: true }));
    expect(ids(registry)).toEqual(["a"]);
    expect(archive()).toEqual(["c", "b"]);
    registry.setSort("title");
    expect(archive()).toEqual(["b", "c"]);

    registry.update(chat("b", "11:00:00"));
    registry.update(chat("a", "10:00:00", { archived: true }));
    expect(ids(registry)).toEqual(["b"]);
    expect(archive()).toEqual(["a", "c"]);
    expect(registry.find("a")?.archived).toBe(true);
  });

  it("UI-20: keeps what it knew until the list is read anew, then only what the service has", () => {
    const registry = new ChatRegistry();
    registry.update(chat("gone", "10:00:00"));
    registry.update(chat("a", "09:00:00"));

    registry.read();
    expect(
      registry.page({
        type: "session.list.page",
        sessions: [chat("a", "11:00:00")],
        next_cursor: "1",
      }),
    ).toBe("1");
    expect(ids(registry)).toEqual(["a", "gone"]);
    expect(
      registry.page({
        type: "session.list.page",
        sessions: [chat("b", "12:00:00")],
        next_cursor: null,
      }),
    ).toBeUndefined();
    expect(ids(registry)).toEqual(["b", "a"]);

    // A page nobody asked for changes nothing.
    registry.page({ type: "session.list.page", sessions: [], next_cursor: null });
    expect(ids(registry)).toEqual(["b", "a"]);
  });

  it("UI-65: a page that was on its way does not bring a deleted chat back", () => {
    const registry = new ChatRegistry();
    registry.update(chat("a", "10:00:00"));
    registry.read();
    registry.page({
      type: "session.list.page",
      sessions: [chat("b", "11:00:00")],
      next_cursor: "1",
    });
    registry.remove("a");
    registry.remove("b");
    expect(ids(registry)).toEqual([]);
    registry.page({
      type: "session.list.page",
      sessions: [chat("a", "10:00:00"), chat("c", "12:00:00")],
      next_cursor: null,
    });
    expect(ids(registry)).toEqual(["c"]);
  });

  it("UI-20: a change that came while the list was read is newer than its page", () => {
    const registry = new ChatRegistry();
    registry.read();
    registry.update(chat("a", "12:00:00", { state: "waiting" }));
    registry.update(chat("new", "11:00:00"));
    registry.page({
      type: "session.list.page",
      sessions: [chat("a", "10:00:00")],
      next_cursor: null,
    });

    expect(registry.find("a")?.state).toBe("waiting");
    expect(ids(registry)).toEqual(["a", "new"]);

    // What was told during one reading does not hold for the next.
    registry.read();
    registry.page({
      type: "session.list.page",
      sessions: [chat("a", "13:00:00")],
      next_cursor: null,
    });
    expect(registry.find("a")?.state).toBe("idle");
    expect(registry.find("new")).toBeUndefined();
  });

  it("tells its subscribers of changes only, until they leave", () => {
    const registry = new ChatRegistry();
    const seen: ChatList[] = [];
    const leave = registry.subscribe((list) => seen.push(list));
    registry.setSort("last_turn");
    registry.setWaitingFirst(true);
    registry.show(undefined);
    expect(seen).toEqual([]);

    registry.setSort("title");
    registry.setWaitingFirst(false);
    registry.show("a");
    registry.update(chat("a", "10:00:00"));
    expect(seen).toHaveLength(4);
    expect(seen.at(-1)).toMatchObject({ sort: "title", waitingFirst: false, current: "a" });
    expect(seen[0]?.chats).toEqual([]);

    leave();
    registry.show("b");
    expect(seen).toHaveLength(4);
  });
});
