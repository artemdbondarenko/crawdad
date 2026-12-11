/**
 * Layout format 1 (`LAYOUT-2`, `LAYOUT-3` in specs/client-ui.md): the structure of the page as names
 * only. `checkLayout` takes parsed JSON and returns the layout or the reason it is refused; it has no
 * DOM, so the same rules can be checked anywhere.
 */

/** The widgets the client has (`PAGE-2`). */
export const WIDGET_IDS = [
  "title",
  "status",
  "new-chat",
  "pairing",
  "conversation",
  "composer",
] as const;

export type WidgetId = (typeof WIDGET_IDS)[number];

export interface Layout {
  readonly format: 1;
  readonly variants: readonly Variant[];
}

export interface Variant {
  /** A media query; absent in the last variant (`LAYOUT-4`). */
  readonly media?: string;
  readonly root: Region;
}

export interface Region {
  readonly region: string;
  readonly slots: readonly Slot[];
}

/** A slot holds exactly one of widgets, regions and sub-screens. */
export type Slot =
  | { readonly slot: string; readonly widgets: readonly WidgetId[] }
  | { readonly slot: string; readonly regions: readonly Region[] }
  | { readonly slot: string; readonly screens: Screens };

/** The sub-screens of a slot (`LAYOUT-5`). */
export interface Screens {
  readonly pairing: readonly WidgetId[];
  readonly chat: readonly WidgetId[];
}

export type LayoutCheck =
  | { readonly layout: Layout; readonly refused?: undefined }
  | { readonly refused: string; readonly layout?: undefined };

export const MAX_VARIANTS = 8;
export const MAX_REGION_LEVELS = 4;
export const MAX_REGIONS_AND_SLOTS = 64;
const NAME = /^[a-z][a-z0-9-]{0,31}$/;
const KNOWN_WIDGETS: ReadonlySet<string> = new Set(WIDGET_IDS);

class Refused extends Error {}

function refuse(reason: string): never {
  throw new Refused(reason);
}

type Json = Record<string, unknown>;

function object(value: unknown, where: string, keys: readonly string[]): Json {
  if (typeof value !== "object" || value === null || Array.isArray(value)) {
    refuse(`${where} is not an object`);
  }
  for (const key of Object.keys(value)) {
    if (!keys.includes(key))
      refuse(`${where} has the key "${key}", which the format does not have`);
  }
  return value as Json;
}

function list(value: unknown, where: string): readonly unknown[] {
  if (!Array.isArray(value)) refuse(`${where} is not a list`);
  return value;
}

function name(value: unknown, where: string): string {
  if (typeof value !== "string" || !NAME.test(value)) {
    refuse(`${where} is not a name matching ${NAME.source}`);
  }
  return value;
}

function widgets(value: unknown, where: string): WidgetId[] {
  return list(value, where).map((id) => {
    if (typeof id !== "string" || !KNOWN_WIDGETS.has(id)) {
      refuse(`${where} names a widget the client does not have`);
    }
    return id as WidgetId;
  });
}

/** Counts regions and slots of the whole layout. */
class Counter {
  private count = 0;

  add(): void {
    if (++this.count > MAX_REGIONS_AND_SLOTS) {
      refuse(`the layout has more than ${MAX_REGIONS_AND_SLOTS} regions and slots`);
    }
  }
}

function region(value: unknown, level: number, counter: Counter): Region {
  if (level > MAX_REGION_LEVELS)
    refuse(`regions are nested deeper than ${MAX_REGION_LEVELS} levels`);
  const json = object(value, "a region", ["region", "slots"]);
  const regionName = name(json["region"], "the name of a region");
  counter.add();
  const slots = list(json["slots"], `the slots of region "${regionName}"`).map((item) =>
    slot(item, level, counter),
  );
  return { region: regionName, slots };
}

function slot(value: unknown, level: number, counter: Counter): Slot {
  const json = object(value, "a slot", ["slot", "widgets", "regions", "screens"]);
  const slotName = name(json["slot"], "the name of a slot");
  counter.add();
  const held = ["widgets", "regions", "screens"].filter((key) => key in json);
  if (held.length !== 1)
    refuse(`slot "${slotName}" must have exactly one of widgets, regions and screens`);
  if ("widgets" in json) {
    return { slot: slotName, widgets: widgets(json["widgets"], `slot "${slotName}"`) };
  }
  if ("regions" in json) {
    const regions = list(json["regions"], `the regions of slot "${slotName}"`).map((item) =>
      region(item, level + 1, counter),
    );
    return { slot: slotName, regions };
  }
  const screens = object(json["screens"], `the screens of slot "${slotName}"`, ["pairing", "chat"]);
  return {
    slot: slotName,
    screens: {
      pairing: widgets(screens["pairing"], `the pairing screen of slot "${slotName}"`),
      chat: widgets(screens["chat"], `the chat screen of slot "${slotName}"`),
    },
  };
}

/**
 * The widgets of a variant as they are shown on each sub-screen: those outside sub-screens are on both.
 * A widget may appear once per sub-screen, so it may be in `pairing` and in `chat` of the same slot.
 */
function checkTwice(root: Region): void {
  const outside: WidgetId[] = [];
  const pairing: WidgetId[] = [];
  const chat: WidgetId[] = [];
  const walk = (item: Region): void => {
    for (const held of item.slots) {
      if ("widgets" in held) outside.push(...held.widgets);
      else if ("regions" in held) held.regions.forEach(walk);
      else {
        pairing.push(...held.screens.pairing);
        chat.push(...held.screens.chat);
      }
    }
  };
  walk(root);
  for (const screen of [
    [...outside, ...pairing],
    [...outside, ...chat],
  ]) {
    const seen = new Set<WidgetId>();
    for (const id of screen) {
      if (seen.has(id)) refuse(`the widget "${id}" is placed twice in one variant and sub-screen`);
      seen.add(id);
    }
  }
}

function variant(value: unknown, last: boolean, counter: Counter): Variant {
  const json = object(value, "a variant", ["media", "root"]);
  const root = region(json["root"], 1, counter);
  checkTwice(root);
  if (!("media" in json)) {
    if (!last) refuse("a variant other than the last has no media");
    return { root };
  }
  if (last) refuse("the last variant has media");
  const media = json["media"];
  if (typeof media !== "string" || media.trim() === "")
    refuse("the media of a variant is not a media query");
  return { media, root };
}

/** Checks parsed `layout.json` against `LAYOUT-2` and `LAYOUT-3`. */
export function checkLayout(json: unknown): LayoutCheck {
  try {
    const top = object(json, "the layout", ["format", "variants"]);
    if (top["format"] !== 1) refuse("the format is not 1");
    const items = list(top["variants"], "the variants");
    if (items.length < 1 || items.length > MAX_VARIANTS) {
      refuse(`the layout has ${items.length} variants, not 1 to ${MAX_VARIANTS}`);
    }
    const counter = new Counter();
    const variants = items.map((item, index) => variant(item, index === items.length - 1, counter));
    return { layout: { format: 1, variants } };
  } catch (error) {
    if (error instanceof Refused) return { refused: error.message };
    throw error;
  }
}
