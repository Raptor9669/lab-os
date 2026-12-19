/** A tab opened before its address is known, so the browser counts it as the user's own click. */
export interface PendingTab {
  go(url: string): void;
  close(): void;
}

/**
 * Leaving the app for another address, such as Keycloak, and opening a tab for another one, such
 * as a lab's staff web. Tests replace them, because jsdom can do neither.
 */
export const browser = {
  leaveFor(url: string): void {
    window.location.assign(url);
  },
  openTab(): PendingTab | undefined {
    const tab = window.open('', '_blank');
    if (tab === null) return undefined;
    // The lab's staff web must never reach back into the ops console.
    tab.opener = null;
    return {
      go: (url) => {
        tab.location.replace(url);
      },
      close: () => {
        tab.close();
      },
    };
  },
};
