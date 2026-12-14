import { render } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App } from '../app/app';
import { browser } from '../app/browser';

/** Opens the whole app at [path], as a browser would, with leaving the app and printing recorded instead. */
export function renderApp(path = '/') {
  window.history.replaceState(null, '', path);
  const leaveFor = vi.spyOn(browser, 'leaveFor').mockImplementation(() => undefined);
  const print = vi.spyOn(browser, 'print').mockImplementation(() => undefined);
  const user = userEvent.setup();
  const view = render(<App />);
  return { ...view, user, leaveFor, print };
}
