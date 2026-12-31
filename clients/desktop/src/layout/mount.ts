import {
  appTitle,
  textsOf,
  type Changes,
  type ChatList,
  type Conversation,
  type PairFetch,
  type Texts,
} from "@crawdad/shared";
import { newsOf } from "../changes-news";
import { browserPictures, type PictureTools } from "../pictures/tools";
import { Dictation, isMicrophoneOn } from "../voice/dictation";
import { ButtonGuard } from "../widgets/guard";
import { defineWidgets, WIDGETS } from "../widgets/registry";
import {
  PAIRING_STATES,
  type ChatConnection,
  type Widget,
  type WidgetContext,
} from "../widgets/widget";
import { Columns } from "./columns";
import type { ColumnId, Layout, Region, WidgetId } from "./format";
import { ChangesPanel } from "./panel";

/** What the page needs; everything but the connection defaults to the browser's own. */
export interface PageOptions {
  readonly connection: ChatConnection;
  readonly fetch?: PairFetch;
  /** Loads the page again once the device is paired (`SCREEN-4`); `location.reload()` by default. */
  readonly reload?: () => void;
  /** Evaluates the media of a variant (`LAYOUT-4`); `window.matchMedia` by default. */
  readonly matchMedia?: (query: string) => MediaQueryList;
  /** The dictation of the page; one that uses the browser's microphone by default. */
  readonly dictation?: Dictation;
  /** What prepares and draws pasted pictures; the browser by default. */
  readonly pictures?: PictureTools;
  /** How long a new or moved button does nothing (`UI-39`); half a second by default. */
  readonly buttonPauseMs?: number;
  /** Everything the page says; in English by default. */
  readonly texts?: Texts;
}

/** The containers of one slot with sub-screens, and the widgets of each (`LAYOUT-5`). */
interface ScreenSlot {
  readonly pairing: HTMLElement;
  readonly chat: HTMLElement;
  readonly pairingWidgets: readonly WidgetId[];
  readonly chatWidgets: readonly WidgetId[];
}

/**
 * Puts the page together in `root` by `layout`: regions and slots as containers with `data-region` and
 * `data-slot`, the widgets the layout places and no other (`PAGE-3`), each created once and moved when
 * the variant or the sub-screen changes (`PAGE-4`, `LAYOUT-4`, `LAYOUT-5`). Names of the layout reach
 * the page only as values of `data-region`, `data-slot` and `data-widget` (`LAYOUT-6`).
 */
export function mountPage(root: HTMLElement, layout: Layout, options: PageOptions): void {
  const doc = root.ownerDocument;
  const view = doc.defaultView;
  if (view) defineWidgets(view.customElements);

  const { connection } = options;
  const texts = options.texts ?? textsOf("en");
  doc.documentElement.lang = texts.language;
  const dictation = options.dictation ?? new Dictation(connection);
  // The title of the tab and of the app's window says that the microphone is on (VOICE-5).
  const showTitle = (): void => {
    const title = appTitle("desktop");
    doc.title = isMicrophoneOn(dictation.state)
      ? texts.say("title.microphone-on", { title })
      : title;
  };
  dictation.subscribe(showTitle);
  showTitle();
  const guard = new ButtonGuard(view ?? window, options.buttonPauseMs);
  const panel = new ChangesPanel(doc, texts, () => {
    guard.changed();
    checkSight();
  });
  const context: WidgetContext = {
    connection,
    dictation,
    fetch: options.fetch,
    guard,
    panel,
    pictures: options.pictures ?? browserPictures(doc),
    reload: options.reload ?? (() => view?.location.reload()),
    texts,
  };

  // Whatever moves a button changes the size of a widget or of the window.
  const resized =
    view && "ResizeObserver" in view ? new view.ResizeObserver(() => guard.changed()) : undefined;
  resized?.observe(root);
  view?.addEventListener("resize", () => guard.changed());
  // The microphone goes off with the page, and the service hears of it.
  view?.addEventListener("pagehide", () => dictation.drop());

  const made = new Map<WidgetId, Widget>();
  const widget = (id: WidgetId): Widget => {
    let element = made.get(id);
    if (!element) {
      element = doc.createElement(WIDGETS[id].tag) as Widget;
      element.context = context;
      element.dataset["widget"] = id;
      made.set(id, element);
      resized?.observe(element);
    }
    return element;
  };

  const matchMedia =
    options.matchMedia ??
    (view && typeof view.matchMedia === "function"
      ? (query: string) => view.matchMedia(query)
      : undefined);
  const queries = layout.variants.map((variant) =>
    variant.media === undefined ? undefined : matchMedia?.(variant.media),
  );
  // The last variant has no media, so one always matches.
  const pick = (): number =>
    layout.variants.findIndex(
      (variant, index) => variant.media === undefined || queries[index]?.matches === true,
    );

  let pairingShown = PAIRING_STATES.has(connection.conversation.state);
  let screenSlots: ScreenSlot[] = [];

  const showScreens = (): void => {
    for (const screens of screenSlots) {
      screens.pairing.hidden = !pairingShown;
      screens.chat.hidden = pairingShown;
      // A widget on both sub-screens is one element: it goes to the one shown.
      const [shown, ids] = pairingShown
        ? [screens.pairing, screens.pairingWidgets]
        : [screens.chat, screens.chatWidgets];
      shown.append(...ids.map(widget));
    }
  };

  const columns = new Columns(doc, texts, () => {
    guard.changed();
    checkSight();
  });

  const container = (key: "region" | "slot" | "screen", name: string): HTMLDivElement => {
    const element = doc.createElement("div");
    element.dataset[key] = name;
    return element;
  };

  const region = (item: Region): HTMLElement => {
    const element = container("region", item.region);
    for (const held of item.slots) {
      const slot = container("slot", held.slot);
      const room = held.column ? columns.add(slot, held.column, held.folded === true) : slot;
      if ("widgets" in held) room.append(...held.widgets.map(widget));
      else if ("regions" in held) room.append(...held.regions.map(region));
      else {
        const pairing = container("screen", "pairing");
        const chat = container("screen", "chat");
        pairing.append(...held.screens.pairing.map(widget));
        chat.append(...held.screens.chat.map(widget));
        room.append(pairing, chat);
        screenSlots.push({
          pairing,
          chat,
          pairingWidgets: held.screens.pairing,
          chatWidgets: held.screens.chat,
        });
      }
      element.append(slot);
    }
    return element;
  };

  const isInSight = (id: WidgetId): boolean => {
    const element = made.get(id);
    return element?.isConnected === true && !element.closest("[hidden]");
  };
  // A widget that only moves is back in the page by now, so this is asked after the move.
  const checkSight = (): void => {
    if (!isInSight("composer")) dictation.drop(); // VOICE-9
    const seesChanges = isInSight("changes") || isInSight("change");
    connection.changes.watch(seesChanges && doc.visibilityState !== "hidden"); // VIEW-2
  };

  const showWaiting = (): void => {
    columns.wait(waitingColumns(connection.conversation, connection.chats.list));
    panel.wait(isShownWaiting(connection.chats.list));
  };

  let choices = connection.changes.changes.choices;
  const showChanges = (changes: Changes): void => {
    columns.tell({
      ...newsOf(changes),
      hasFile: changes.chosen !== undefined,
    });
    if (changes.choices === choices) return;
    choices = changes.choices;
    columns.open("file");
    panel.openCode();
  };

  /** What the variant has of the changes outside its columns, and the conversation in whose place it is shown. */
  const placePanel = (tree: HTMLElement): void => {
    const placed = (id: WidgetId): Widget | undefined => {
      const element = made.get(id);
      return element && tree.contains(element) ? element : undefined;
    };
    const free = (id: WidgetId): Widget | undefined => {
      const element = placed(id);
      return element?.closest("[data-column]") ? undefined : element;
    };
    panel.place({
      files: free("changes"),
      code: free("change"),
      conversation: placed("conversation"),
    });
  };

  let current = -1;
  const build = (): void => {
    const index = pick();
    const variant = layout.variants[index];
    if (index === current || !variant) return;
    current = index;
    screenSlots = [];
    columns.start(variant.one_of);
    const tree = region(variant.root);
    showScreens();
    // Folded before it is in the page: a widget looks there for its place as soon as it is connected.
    columns.show(!pairingShown);
    placePanel(tree);
    root.replaceChildren(tree);
    checkSight();
  };

  showWaiting();
  // Before the widgets: the code comes into a column that is unfolded already.
  connection.changes.subscribe(showChanges);
  // Before the conversation, too: another chat begins in sight, where the panel was.
  let { visit } = connection.conversation;
  connection.subscribe((conversation) => {
    if (conversation.visit !== visit || PAIRING_STATES.has(conversation.state)) panel.close();
    visit = conversation.visit;
  });
  build();
  doc.addEventListener("visibilitychange", checkSight);
  connection.chats.subscribe(showWaiting);
  for (const query of queries) query?.addEventListener("change", build);
  connection.subscribe((conversation) => {
    guard.changed();
    showWaiting();
    const shown = PAIRING_STATES.has(conversation.state);
    if (shown === pairingShown) return;
    pairingShown = shown;
    showScreens();
    columns.show(!pairingShown);
    checkSight();
  });
}

/** Whether the chat that is shown waits for the answer to a request of its agent. */
function isShownWaiting({ chats, archive, current }: ChatList): boolean {
  return [...chats, ...archive].some(
    ({ session_id, state }) => session_id === current && state === "waiting",
  );
}

/** The columns in which something waits for the owner's answer: the chat that is shown, or another one (`LAYOUT-10`). */
function waitingColumns(shown: Conversation, list: ChatList): ReadonlySet<ColumnId> {
  const waiting = [...list.chats, ...list.archive].filter(({ state }) => state === "waiting");
  const columns = new Set<ColumnId>();
  if (isShownWaiting(list) || shown.trust || shown.pairingRequest?.state === "open") {
    columns.add("chat");
  }
  if (waiting.some(({ session_id }) => session_id !== list.current)) columns.add("chats");
  return columns;
}
