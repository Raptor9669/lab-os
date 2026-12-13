# ADR-013: Configured report templates and server-rendered patient pages

- **Status:** Accepted
- **Date:** 2026-12-14
- **Decided in:** plan v1.4 §3.5, §3.8, §4.5, §7.3, §11, §12.4; implementation guide v1.0 §2 rows 10 and 15, §9.1, §9.3, §10.1–§10.3

## Context

ISO 15189 validation of report layouts must stay manageable (guide §2 row 10). Reports must carry the contents in plan §3.5, support pre-printed letterhead (plan §3.8), and render Indian scripts correctly (plan §11). Patients open report pages on low-end phones and slow networks, and the browser should hold no tokens (guide §2 row 15, §9.1).

## Decision

- We ship a tested template for each report type. Labs configure them rather than editing HTML: logo, letterhead mode, fonts, signature-block layout, NABL symbol position, footer text and optional fields (guide §2 row 10, §10.2).
- Thymeleaf renders the HTML, and Gotenberg (Chromium) makes the PDF (guide §2 row 10, §10.1; plan §7.3).
- Gotenberg runs as an internal service from our own image, with Noto fonts for English and the Indian scripts (guide §10.3; plan §11).
- Templates hold no logic. The render model is built once with every value formatted, and templates only loop and branch over it (guide §10.2).
- Public patient pages (the report link, verification and consent self-service) are HTML rendered on the server with Thymeleaf, with a little JavaScript where it helps (guide §2 row 15, §9.1).

## Consequences

- Each report version records the template ID, its version and a hash of the lab's configuration, so any report can be reproduced (guide §10.2).
- Tests check the render model against the content rules. Golden tests compare fixture reports as text and page images (guide §10.2, §10.3).
- The PCPNDT fetal-sex block is enforced in the render-model builder, the API serialisers and every export (guide §10.2).
- Labs can change layouts only through the configuration options (guide §10.2).
- Changes that affect reports ship switched off, until each lab's quality manager switches them on (plan §12.4).
- Patient pages load fast on low-end phones and keep no tokens in the browser (guide §2 row 15). They meet WCAG 2.1 AA, checked with axe (guide §9.3; plan §4.5).
