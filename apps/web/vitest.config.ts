import { fileURLToPath } from "node:url";
import { defineConfig } from "vitest/config";

const root = fileURLToPath(new URL(".", import.meta.url)).replace(/\\/g, "/").replace(/\/?$/, "/");

export default defineConfig({
  resolve: {
    // Mirrors the "@/*" path in tsconfig.json.
    alias: [{ find: /^@\//, replacement: root }]
  },
  test: {
    include: ["tests/unit/**/*.test.ts"],
    environment: "node",
    // Dates are formatted in the local zone; pin it so results don't depend on the machine.
    env: { TZ: "UTC" }
  }
});
