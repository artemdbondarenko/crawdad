import { ServiceConnection, textsOf } from "@crawdad/shared";
import { loadLayout } from "./layout/load";
import { mountPage } from "./layout/mount";

const root = document.getElementById("app");
if (root) {
  const texts = textsOf("en");
  // The service serves this page, so its WebSocket is on the same host and port.
  const connection = new ServiceConnection(location, { compareTitles: texts.compare });
  void loadLayout().then((layout) => {
    mountPage(root, layout, { connection, texts });
    connection.start();
  });
}
