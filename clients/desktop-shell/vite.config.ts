import { defineConfig } from "vite";

// The main process becomes one file, so that the app carries no node_modules.
export default defineConfig(({ mode }) => ({
  // `--mode test` makes the test build, which tools can drive (ADR-0015, decision 7).
  define: { __TEST_BUILD__: JSON.stringify(mode === "test") },
  build: {
    ssr: "src/main.ts",
    target: "node24",
    outDir: mode === "test" ? "dist/test/main" : "dist/main",
    rollupOptions: { external: ["electron"], output: { entryFileNames: "main.js" } },
  },
}));
