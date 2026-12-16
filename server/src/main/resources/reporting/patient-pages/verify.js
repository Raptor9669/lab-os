// Checks a report's PDF against the signed version's SHA-256 in the browser (implementation guide
// §10.6, ADR-048). The file is read here and never sent anywhere: the page's policy allows no
// connections at all.
"use strict";

(function () {
  const input = document.querySelector("[data-verify-file]");
  const result = document.getElementById("check-result");
  if (!input || !result) return;

  const hex = (buffer) => Array.from(new Uint8Array(buffer), (byte) => byte.toString(16).padStart(2, "0")).join("");

  const show = (message, matches) => {
    result.textContent = message;
    result.className = matches === undefined ? "" : matches ? "alert success" : "alert error";
  };

  input.addEventListener("change", async () => {
    const file = input.files && input.files[0];
    if (!file) return show("");
    // SubtleCrypto exists only on secure pages: over https, or on this machine.
    if (!window.crypto || !window.crypto.subtle) return show(input.dataset.unavailable);
    const digest = await window.crypto.subtle.digest("SHA-256", await file.arrayBuffer());
    const matches = hex(digest) === input.dataset.sha256;
    show(matches ? input.dataset.match : input.dataset.mismatch, matches);
  });
})();
