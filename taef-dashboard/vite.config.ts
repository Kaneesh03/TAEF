import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import tailwindcss from "@tailwindcss/vite";

export default defineConfig({
  plugins: [react(), tailwindcss()],
  server: {
    port: 8082,
    host: "127.0.0.1",
    proxy: {"/api/v1/dashboard": "http://127.0.0.1:8080"},
  },
  preview: {
    port: 8082,
    host: "127.0.0.1",
    proxy: {"/api/v1/dashboard": "http://127.0.0.1:8080"},
  },
});

