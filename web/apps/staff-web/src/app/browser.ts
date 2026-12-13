/**
 * Leaving the app for another address, such as Keycloak. Tests replace it, because jsdom can't
 * navigate.
 */
export const browser = {
  leaveFor(url: string): void {
    window.location.assign(url);
  },
};
