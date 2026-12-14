/**
 * What the app asks of the browser itself: leaving for another address, such as Keycloak, and
 * printing. Tests replace them, because jsdom can do neither.
 */
export const browser = {
  leaveFor(url: string): void {
    window.location.assign(url);
  },
  print(): void {
    window.print();
  },
};
