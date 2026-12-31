import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  ChangesRegistry,
  ChatRegistry,
  textsOf,
  type Conversation,
  type PairingRequestView,
  type Texts,
} from "@crawdad/shared";
import { bracketedTexts } from "@crawdad/shared/test-language";
import { mountPage } from "../layout/mount";
import type { ChatConnection } from "./widget";

class FakeConnection implements ChatConnection {
  readonly sendWithPictures = (): Promise<boolean> => Promise.resolve(true);
  readonly chats = new ChatRegistry();
  readonly changes = new ChangesRegistry();
  conversation: Conversation = {
    visit: 0,
    state: "connected",
    entries: [],
    canSend: true,
    canStop: false,
  };
  readonly pairingAnswers: Array<[string, boolean]> = [];
  readonly listeners = new Set<(conversation: Conversation) => void>();

  subscribe(listener: (conversation: Conversation) => void): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }

  change(update: Partial<Conversation>): void {
    this.conversation = { ...this.conversation, ...update };
    for (const listener of this.listeners) listener(this.conversation);
  }

  answerPairing(requestId: string, confirm: boolean): boolean {
    this.pairingAnswers.push([requestId, confirm]);
    return true;
  }

  send(): boolean {
    return true;
  }
  start(): void {}
  answer(): boolean {
    return true;
  }
  setMode(): boolean {
    return true;
  }
  setNewChatMode(): boolean {
    return true;
  }
  giveTrust(): boolean {
    return true;
  }
  askAgain(): boolean {
    return true;
  }
  openChat(): boolean {
    return true;
  }
  loadOlder(): boolean {
    return true;
  }
  renameChat(): boolean {
    return true;
  }
  pinChat(): boolean {
    return true;
  }
  archiveChat(): boolean {
    return true;
  }
  deleteChat(): boolean {
    return true;
  }
  newChat(): boolean {
    return true;
  }
  stop(): boolean {
    return true;
  }
}

const NOW = Date.parse("2026-12-23T10:00:00Z");

const REQUEST: PairingRequestView = {
  requestId: "p1",
  name: "<b>Chrome</b> on Android",
  address: "100.64.0.7",
  // The service escapes control characters; a direction control it let through is still marked.
  userAgent: 'Mozilla/5.0 <a href="x">link</a> \u202e \\x07',
  check: "KXRT",
  endsAt: NOW + 281_000,
  state: "open",
};

let connection: FakeConnection;
let root: HTMLElement;

function find<T extends Element = HTMLElement>(selector: string): T {
  const element = root.querySelector<T>(selector);
  if (!element) throw new Error(`Nothing matches ${selector}`);
  return element;
}

const request = () => find("[data-role=pairing-request]");
const confirmButton = () => find<HTMLButtonElement>("[data-role=pairing-confirm]");
const declineButton = () => find<HTMLButtonElement>("[data-role=pairing-decline]");
const timeLeft = () => find("[data-role=pairing-time-left]");

beforeEach(() => {
  vi.useFakeTimers();
  vi.setSystemTime(NOW);
  root = document.createElement("div");
  document.body.replaceChildren(root);
  mount();
});

function mount(texts?: Texts): void {
  root.replaceChildren();
  connection = new FakeConnection();
  mountPage(
    root,
    {
      format: 1,
      variants: [
        { root: { region: "app", slots: [{ slot: "main", widgets: ["pairing-request"] }] } },
      ],
    },
    { connection, reload: () => {}, ...(texts && { texts }) },
  );
}

afterEach(() => {
  vi.useRealTimers();
});

describe("the request to confirm a new device", () => {
  it("UI-52: is hidden until a request comes", () => {
    expect(request().hidden).toBe(true);
    expect(find("[data-role=pairing-notice]").hidden).toBe(true);
  });

  it("UI-52, UI-11: shows what the new device sent as text, the address apart, and the check value", () => {
    connection.change({ pairingRequest: REQUEST });

    expect(request().hidden).toBe(false);
    expect(request().querySelector("b, a, img")).toBeNull();
    expect(find("[data-role=pairing-request-name]").textContent).toBe("<b>Chrome</b> on Android");
    const agent = find("[data-role=pairing-request-agent]");
    expect(agent.textContent).toContain('Mozilla/5.0 <a href="x">link</a>');
    // What the service escaped is shown escaped; a direction control is marked, never applied (UI-12).
    expect(agent.textContent).toContain("\\x07");
    expect(agent.textContent).not.toContain("\u202e");
    expect(agent.querySelector("[data-role=direction]")).not.toBeNull();
    expect(find("[data-role=pairing-request-address]").textContent).toContain("100.64.0.7");
    expect(find("[data-role=pairing-request-check]").textContent).toBe("KXRT");
    expect(request().textContent).toContain("only if");
    expect(timeLeft().textContent).toBe("4:41");
    expect(confirmButton().textContent).toBe("Confirm");
    expect(declineButton().textContent).toBe("Decline");
  });

  it("UI-52: a browser that sent no User-Agent says so", () => {
    connection.change({ pairingRequest: { ...REQUEST, userAgent: null } });

    expect(find("[data-role=pairing-request-agent]").textContent).toBe("No browser named");
  });

  it("UI-52, UI-53: counts the time down and disables the buttons when it runs out", () => {
    connection.change({ pairingRequest: REQUEST });

    vi.advanceTimersByTime(61_000);
    expect(timeLeft().textContent).toBe("3:40");
    vi.advanceTimersByTime(220_000);

    expect(timeLeft().textContent).toBe("0:00");
    expect(confirmButton().disabled).toBe(true);
    expect(declineButton().disabled).toBe(true);
  });

  it.each([
    ["confirm", true],
    ["decline", false],
  ] as const)("UI-53: %s sends the answer and disables both buttons", (which, confirm) => {
    connection.change({ pairingRequest: REQUEST });

    (which === "confirm" ? confirmButton() : declineButton()).click();

    expect(connection.pairingAnswers).toEqual([["p1", confirm]]);
    connection.change({ pairingRequest: { ...REQUEST, state: "answered" } });
    expect(confirmButton().disabled).toBe(true);
    expect(declineButton().disabled).toBe(true);
  });

  it.each([
    ["confirmed", "laptop", "Confirmed on laptop"],
    ["declined", "<i>work</i>", "Declined on <i>work</i>"],
    ["expired", undefined, "Time ran out"],
    ["left", undefined, "The new device left"],
    ["no_confirmer", undefined, "No paired device is left to confirm"],
    ["failed", undefined, "Pairing failed"],
    ["refused", undefined, "The request is closed already"],
  ] as const)("UI-53: closed as %s, says how for a moment", (outcome, device, text) => {
    connection.change({ pairingRequest: REQUEST });
    const closed: PairingRequestView = { ...REQUEST, state: "closed", outcome };
    if (device !== undefined) closed.device = device;

    connection.change({ pairingRequest: closed });

    const ended = find("[data-role=pairing-request-outcome]");
    expect(ended.textContent).toBe(text);
    expect(ended.querySelector("i")).toBeNull();
    expect(confirmButton().disabled).toBe(true);
    vi.advanceTimersByTime(10_000);
    expect(request().hidden).toBe(true);
  });

  it("UI-52: a new request replaces the one that was closed", () => {
    connection.change({ pairingRequest: { ...REQUEST, state: "closed", outcome: "expired" } });
    vi.advanceTimersByTime(10_000);

    connection.change({ pairingRequest: { ...REQUEST, requestId: "p2", check: "QWPZ" } });

    expect(request().hidden).toBe(false);
    expect(find("[data-role=pairing-request-check]").textContent).toBe("QWPZ");
    expect(confirmButton().disabled).toBe(false);
    expect(find("[data-role=pairing-request-outcome]").textContent).toBe("");
  });

  it("UI-52: is not shown on the pairing screen", () => {
    connection.change({ pairingRequest: REQUEST, state: "revoked" });

    expect(request().hidden).toBe(true);
  });
});

describe("the notice of a paired device", () => {
  it("UI-54, UI-11: shows the name and the address as text, and the time", () => {
    connection.change({
      pairingNotice: {
        id: 1,
        name: "<b>phone</b>",
        address: "100.64.0.7",
        at: "2026-12-23T10:00:05Z",
      },
    });

    const notice = find("[data-role=pairing-notice]");
    expect(notice.hidden).toBe(false);
    expect(notice.querySelector("b")).toBeNull();
    expect(notice.textContent).toContain("<b>phone</b>");
    expect(notice.textContent).toContain("100.64.0.7");
    expect(notice.textContent).toContain(new Date("2026-12-23T10:00:05Z").toLocaleTimeString());

    find<HTMLButtonElement>("[data-role=pairing-notice] button").click();
    expect(notice.hidden).toBe(true);
    // The same notice does not come back with the next change; a new one does.
    connection.change({ canSend: false });
    expect(notice.hidden).toBe(true);
    connection.change({
      pairingNotice: { id: 2, name: "tablet", address: "100.64.0.8", at: "2026-12-23T10:01:00Z" },
    });
    expect(notice.hidden).toBe(false);
  });
});

describe("the words around a pairing in another language", () => {
  const notice = { id: 1, name: "phone", address: "100.64.0.7", at: "2026-12-23T10:00:05Z" };
  const outside = (element: Element) => element.textContent?.replace(/⟦[^⟦⟧]*⟧/g, "").trim();

  it("LANG-1, LANG-14: every word is from the table", () => {
    mount(bracketedTexts());
    connection.change({
      pairingRequest: { ...REQUEST, name: "", userAgent: null },
      pairingNotice: { ...notice, name: "" },
    });
    expect(outside(request())).toBe("");
    expect(outside(find("[data-role=pairing-notice]"))).toBe("");
    for (const outcome of [
      "confirmed",
      "declined",
      "expired",
      "left",
      "no_confirmer",
      "failed",
      "refused",
    ] as const) {
      const closed = { ...REQUEST, state: "closed", outcome } as const;
      connection.change({ pairingRequest: closed });
      expect(find("[data-role=pairing-request-outcome]").textContent).toMatch(/^⟦[^⟦⟧]+⟧$/);
      connection.change({ pairingRequest: { ...closed, device: "tablet" } });
      expect(find("[data-role=pairing-request-outcome]").textContent).toMatch(/^⟦[^⟦⟧]+⟧$/);
    }
  });

  it("UI-53, UI-11: the direction characters in the name of the answering device are marks", () => {
    connection.change({
      pairingRequest: {
        ...REQUEST,
        state: "closed",
        outcome: "confirmed",
        device: "a\u202eb",
      },
    });
    const outcome = find("[data-role=pairing-request-outcome]");
    expect(outcome.textContent).not.toContain("\u202e");
    expect(outcome.querySelector("[data-role=direction]")).not.toBeNull();
  });

  it("LANG-14: a value stands where the language puts it", () => {
    mount(textsOf("ru", "ru-RU"));
    connection.change({ pairingRequest: REQUEST, pairingNotice: notice });
    expect(find("[data-role=pairing-request-check-line]").textContent).toBe(
      "Контрольное значение: KXRT",
    );
    expect(find("[data-role=pairing-notice]").textContent).toMatch(
      /^Сопряжено устройство phone с адреса 100\.64\.0\.7, время: \d+:00:05 ОК$/,
    );
  });
});
