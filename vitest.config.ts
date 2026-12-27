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
        "frontend/src/shared/**/*.ts",
        "frontend/src/features/**/*.ts",
        "frontend/src/shared/ui/Modal.tsx",
        "frontend/src/shared/ui/Pagination.tsx",
        "frontend/src/shared/ui/SearchInput.tsx",
        "frontend/src/shared/ui/StatusBadge.tsx",
      ],
      exclude: [
        "**/*.test.ts",
        "**/*.test.tsx",
        "**/index.ts",
        "**/types.ts",
        "**/*.d.ts",
      ],
      thresholds: {
        statements: 80,
        branches: 80,
        functions: 80,
        lines: 80,
      },
    },
  },
});
