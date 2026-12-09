import type { NextConfig } from "next";

const nextConfig: NextConfig = {
  // The mock-API dev server (testing/e2e/dev-with-mock.mjs) builds into its own
  // folder so it can run next to `npm run web:dev` without the two corrupting
  // each other's cache.
  distDir: process.env.NEXT_DIST_DIR || ".next",
  output: "standalone",
  reactStrictMode: true,
  // The floating dev badge covers the mobile tab bar; build errors still show in the overlay.
  devIndicators: false
};

export default nextConfig;
