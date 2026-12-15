import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

/**
 * The server from `./gradlew :server:bootRun`, which answers everything but the app itself; `/connect`
 * is where a Lab Connect PC enrols with the address the Lab Connect screen shows.
 */
const server = 'http://localhost:8080';
const serverPaths = ['/api', '/connect', '/oauth2', '/login', '/logout'];

export default defineConfig({
  plugins: [react(), tailwindcss()],
  server: {
    port: 5173,
    strictPort: true,
    // The Host header stays localhost:5173 and X-Forwarded-* says so too, so the server sends
    // sign-in back here rather than to its own port.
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
