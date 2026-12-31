import { changedCount, type Changes, type Texts } from "@crawdad/shared";

/** What is said of the changes while the files are not in sight (`VIEW-1`, `VIEW-6`). */
export interface ChangesNews {
  /** The number of changed files; undefined while none is shown. */
  readonly count: number | undefined;
  /** Rules of git or the repository changed a short while ago. */
  readonly recent: boolean;
}

export function newsOf(changes: Changes): ChangesNews {
  return { count: changedCount(changes), recent: (changes.status?.recent ?? 0) > 0 };
}

/** The news in words for a screen reader and as a tooltip; undefined when there are none. */
export function saidOfNews(texts: Texts, { count, recent }: ChangesNews): string | undefined {
  if (count === undefined) return recent ? texts.say("column.changes.recent") : undefined;
  return texts.say(recent ? "column.changes.count_recent" : "column.changes.count", { count });
}
