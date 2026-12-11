import { ServiceConnection } from "@crawdad/shared";
import { loadLayout } from "./layout/load";
import { mountPage } from "./layout/mount";

const root = document.getElementById("app");
if (root) {
  // The service serves this page, so its WebSocket is on the same host and port.
  const connection = new ServiceConnection(location);
  void loadLayout().then((layout) => {
    mountPage(root, layout, { connection });
    connection.start();
  });
}
