import { defineConfig } from "vitest/config";
export default defineConfig({
    base: "./",
    server: {
        port: 4174,
        strictPort: true,
        fs: { allow: [".", "../spec"] },
    },
    test: {
        include: ["core/**/*.test.ts", "src/**/*.test.ts"],
        exclude: ["core/src/vectors.test.ts"],
    },
});
