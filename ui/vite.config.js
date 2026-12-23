import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// In dev, /api is forwarded to the gateway (or to the stub: set API_TARGET=http://localhost:8090).
// Same origin means the browser needs no CORS in dev; the gateway CORS filter is for a UI hosted elsewhere.
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: { '/api': { target: process.env.API_TARGET || 'http://localhost:8080', changeOrigin: true } }
  },
  test: { environment: 'node' }
});
