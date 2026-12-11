import { ServiceConnection } from "@crawdad/shared";
import { BUILTIN_LAYOUT } from "./layout/builtin";
import { mountPage } from "./layout/mount";

const root = document.getElementById("app");
if (root) {
  // The service serves this page, so its WebSocket is on the same host and port.
  const connection = new ServiceConnection(location);
  mountPage(root, BUILTIN_LAYOUT, { connection });
  connection.start();
}
