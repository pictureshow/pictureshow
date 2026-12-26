import { defineConfig } from "vitest/config";
export default defineConfig({
    base: "./",
    server: {
        port: 4174,
        strictPort: true,
        fs: { allow: [".", "../spec"] },
    },
    // The track names' worker fetches its language as a file of its own.
    worker: { format: "es" },
    test: {
        include: ["core/**/*.test.ts", "src/**/*.test.ts"],
        exclude: ["core/src/vectors.test.ts"],
    },
});
