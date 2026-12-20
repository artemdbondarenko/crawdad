import { defineConfig } from "vite";

// The main process becomes one file, so that the app carries no node_modules.
export default defineConfig({
  build: {
    ssr: "src/main.ts",
    target: "node24",
    outDir: "dist/main",
    rollupOptions: { external: ["electron"], output: { entryFileNames: "main.js" } },
  },
});
