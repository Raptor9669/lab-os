/**
 * What the app asks of the browser itself: leaving for another address, such as Keycloak, and
 * printing
 * and saving a file made here. Tests replace them, because jsdom can do none of them.
 */
export const browser = {
  leaveFor(url: string): void {
    window.location.assign(url);
  },
  print(): void {
    window.print();
  },
  /** Saves [content] as a file named [name]; it never leaves the computer. */
  download(name: string, content: string | Uint8Array<ArrayBuffer>, type: string): void {
    const url = URL.createObjectURL(new Blob([content], { type }));
    const link = document.createElement('a');
    link.href = url;
    link.download = name;
    link.click();
    URL.revokeObjectURL(url);
  },
};
