import { newsOf, saidOfNews } from "../changes-news";
import type { ChangesPanel } from "../layout/panel";
import { Widget, type WidgetContext } from "./widget";

/** `changes-button`: opens the changes where they have no column, and says how many there are (`VIEW-1`, `VIEW-6`). */
export class ChangesButtonWidget extends Widget {
  private readonly button = this.ownerDocument.createElement("button");
  private readonly count = this.ownerDocument.createElement("span");
  private readonly sign = this.ownerDocument.createElement("span");

  protected build({ connection, panel }: WidgetContext): void {
    const { button, count, sign } = this;
    button.type = "button";
    button.dataset["role"] = "changes-button";
    count.dataset["role"] = "changes-count";
    sign.dataset["role"] = "changes-sign";
    sign.textContent = "!";
    button.append(this.texts.say("column.changes"), count, sign);
    button.addEventListener("click", () => panel.toggle(button));
    this.append(button);

    // Built once and never thrown away, it listens as long as the page lives.
    connection.changes.subscribe(() => this.drawNews(connection));
    panel.subscribe(() => this.drawPanel(panel));
    this.drawNews(connection);
    this.drawPanel(panel);
  }

  private drawPanel({ isOffered, isOpen }: ChangesPanel): void {
    this.button.hidden = !isOffered;
    this.button.ariaExpanded = String(isOpen);
  }

  private drawNews({ changes }: WidgetContext["connection"]): void {
    const news = newsOf(changes.changes);
    this.count.hidden = news.count === undefined;
    this.count.textContent = news.count === undefined ? "" : this.texts.number(news.count);
    this.sign.hidden = !news.recent;
    const said = saidOfNews(this.texts, news);
    this.button.ariaLabel = said ?? null;
    this.button.title = said ?? "";
  }
}
