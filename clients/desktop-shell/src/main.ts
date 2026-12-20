import { app, dialog } from "electron";
import { VERSION, notReadyText } from "./version.ts";

void app.whenReady().then(() => {
  dialog.showErrorBox("Crawdad", notReadyText(VERSION));
  app.quit();
});
