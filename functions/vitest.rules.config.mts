import { defineConfig } from "vitest/config";
export default defineConfig({ test: { include: ["test/rules/**/*.test.ts"], testTimeout: 30000, fileParallelism: false } });
