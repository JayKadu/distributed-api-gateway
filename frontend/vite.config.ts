import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// In dev, proxy API calls to the gateway (or the nginx load balancer) and Prometheus,
// mirroring what the production nginx config does.
const gateway = process.env.GATEWAY_URL ?? 'http://localhost:8080';
const prometheus = process.env.PROMETHEUS_URL ?? 'http://localhost:9090';

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      '/api': gateway,
      '/auth': gateway,
      '/admin': gateway,
      '/prometheus': { target: prometheus, rewrite: (p) => p.replace(/^\/prometheus/, '') },
    },
  },
});
