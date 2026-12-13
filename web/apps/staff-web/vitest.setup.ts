import '@testing-library/jest-dom/vitest';
import { cleanup, configure } from '@testing-library/react';

// jsdom has no layout, so scrolling does nothing; the router restores scroll positions on navigation.
window.scrollTo = () => undefined;

// The likely-duplicate check waits for typing to pause, so screens may take a moment to update.
configure({ asyncUtilTimeout: 3000 });

afterEach(() => {
  cleanup();
  localStorage.clear();
  sessionStorage.clear();
  window.history.replaceState(null, '', '/');
});
