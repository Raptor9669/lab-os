# ADR-161: Problems shown in a browser tab

- **Status:** Proposed
- **Date:** 2026-12-25
- **Changes:** ADR-013, implementation guide §7.2 and §9.1. Requirement REQ-PLAT-035

## Context

The staff app opens a report's PDF, a prescription or a send-out list as a link in a new tab. When the server couldn't give it, because
the PDF renderer was down or the session had ended, the tab showed the problem details as JSON.

## Decision

1. **A `GET` whose `Accept` names `text/html` gets a problem as a page.** Browsers send that when they open a tab. The apps ask
   for JSON, and every other client gets problem details as before, with the same status.
2. **The page says what happened and what to do next**, for being signed out, not allowed, not found, unavailable, and anything else.
   It quotes the request ID, and never the problem's code or the path.
3. **It uses the patient pages' frame**, with no script, in English or Hindi by the browser's language.

## Alternatives considered

- **Fetching each file in the app and showing the problem there.** Every link would need it, the file would be held in memory, and a
  pop-up blocker stops a tab opened after a fetch.
