import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

/**
 * The server from `./gradlew :server:bootRun`, on the ops console's local host (ADR-035): another
 * site than the staff web's localhost, so the two never share cookies.
 */
const server = 'http://127.0.0.1:8080';
const serverPaths = ['/ops', '/oauth2', '/login', '/logout'];

export default defineConfig({
  plugins: [react(), tailwindcss()],
  server: {
    host: '127.0.0.1',
    port: 5174,
    strictPort: true,
    // The Host header stays 127.0.0.1:5174 and X-Forwarded-* says so too, so the server treats the
    // request as the ops console's and sends sign-in back here rather than to its own port.
    proxy: Object.fromEntries(serverPaths.map((path) => [path, { target: server, xfwd: true }])),
  },
  build: {
    target: 'es2023',
    rolldownOptions: {
      output: {
        // Libraries change far less often than the app, so their chunks stay cached across releases.
        codeSplitting: {
          groups: [
            {
              name: 'react',
              test: /[\\/]node_modules[\\/](?:\.pnpm[\\/][^\\/]+[\\/]node_modules[\\/])?(?:react|react-dom|scheduler)[\\/]/,
            },
            { name: 'libraries', test: /[\\/]node_modules[\\/]/ },
          ],
        },
      },
    },
  },
  test: {
    environment: 'jsdom',
    globals: true,
    setupFiles: ['./vitest.setup.ts'],
    restoreMocks: true,
    unstubGlobals: true,
  },
});
