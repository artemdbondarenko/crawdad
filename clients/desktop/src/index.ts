import { preferredTexts, ServiceConnection, titleOrder } from "@crawdad/shared";
import { loadLayout } from "./layout/load";
import { mountPage } from "./layout/mount";

const root = document.getElementById("app");
if (root) {
  // Chosen once, when the page is loaded (LANG-3).
  const texts = preferredTexts(navigator.languages);
  // The service serves this page, so its WebSocket is on the same host and port.
  const connection = new ServiceConnection(location, { compareTitles: titleOrder(texts) });
  void loadLayout().then((layout) => {
    mountPage(root, layout, { connection, texts });
    connection.start();
  });
}
