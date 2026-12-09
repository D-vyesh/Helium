/**
 * Runs the web app against the mock API, for screenshots and browser tests
 * without the Java backend.
 *
 *   node testing/e2e/dev-with-mock.mjs        # web on :3100, mock API on :8090
 *
 * PORT and MOCK_API_PORT override the ports. Everything shown is synthetic.
 */
import { spawn } from "node:child_process";
import { createRequire } from "node:module";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { startMockApi } from "./mock-api.mjs";

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "../..");
const webDir = path.join(root, "apps", "web");
const apiPort = Number(process.env.MOCK_API_PORT ?? 8090);
const webPort = Number(process.env.PORT ?? 3100);

const api = await startMockApi({ port: apiPort });
const nextBin = createRequire(path.join(webDir, "package.json")).resolve("next/dist/bin/next");

const web = spawn(process.execPath, [nextBin, "dev", "--port", String(webPort)], {
  cwd: webDir,
  stdio: "inherit",
  env: {
    ...process.env,
    NEXT_PUBLIC_HELIUM_API_BASE_URL: `http://localhost:${apiPort}`,
    NEXT_PUBLIC_HELIUM_WS_BASE_URL: `ws://localhost:${apiPort}`,
    // Separate build folder, so this can run alongside `npm run web:dev`.
    NEXT_DIST_DIR: ".next-mock"
  }
});

const stop = async (code = 0) => {
  web.kill();
  await api.close();
  process.exit(code);
};
process.on("SIGINT", () => void stop());
process.on("SIGTERM", () => void stop());
web.on("exit", (code) => void stop(code ?? 0));
