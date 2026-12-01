import path from "path";
import { defineConfig } from "vitest/config";

export default defineConfig({
  resolve: {
    alias: {
      "@": path.resolve(__dirname, "frontend/src"),
    },
  },
  test: {
    environment: "jsdom",
    include: ["frontend/src/**/*.test.{ts,tsx}"],
    coverage: {
      provider: "v8",
      reporter: ["text", "html", "json-summary"],
      reportsDirectory: "./frontend/coverage",
      include: [
        "frontend/src/shared/lib/**/*.ts",
        "frontend/src/shared/api/adapters.ts",
        "frontend/src/features/auth/model/**/*.ts",
      ],
      exclude: ["**/*.test.ts", "**/*.test.tsx"],
    },
  },
});
