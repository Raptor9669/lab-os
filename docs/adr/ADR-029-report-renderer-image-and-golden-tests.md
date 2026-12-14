# ADR-029: The report renderer's image, and how golden tests compare reports

- **Status:** Proposed
- **Date:** 2026-12-14
- **Changes:** implementation guide §10.3 (rendering and golden tests); records the Phase 0.5 Hindi spike (guide §17, §18)

## Context

Guide §10.3 renders reports with Gotenberg's Chromium, from our own image with Noto fonts, and
compares fixture reports with approved baselines as text and as page images "within a small
tolerance". Guide §17 asks for the Hindi rendering spike before any template is built, because
fonts and shaping must work first. The spike rendered a two-page fixture report with a Hindi
patient summary through the image (`infra/gotenberg/`), and built the golden tests
(`server/src/test/kotlin/com/labos/test/golden/`).

What it found:

- Upstream Gotenberg 8.40.0 already carries Debian's Noto packages: Noto Sans and Noto Serif for
  Latin and for Devanagari, Bengali, Gurmukhi, Gujarati, Tamil, Telugu, Kannada and Malayalam.
  Odia has Noto Sans only.
- Chromium shapes Hindi correctly: conjuncts, the reph, pre-base vowel signs, nukta, chandrabindu
  and Devanagari digits. The PDF maps each conjunct glyph to its characters, so text extracts in
  logical order.
- PDFBox's text extraction adds a space inside a few Devanagari words ("के वल" for "केवल"),
  where Chromium positions a vowel sign apart from its consonant.
- Chromium lays out a running header or footer's top-level elements itself: styling the body
  does nothing, and two top-level elements sit side by side. "Page x of y" works.
- Chromium rounds the printable width, so a border drawn exactly on the right margin is clipped.
- Rendering the same report twice gives identical pixels. A one-word change of font, with the
  text unchanged, moves 0.4% of the page's pixels; a misplaced mark would move far fewer.

## Decision

- **The image** is upstream Gotenberg pinned by the digest of its multi-architecture index. Its
  build fails if any font family reports use is missing, rather than let Chromium fall back to
  another font. We add no fonts while upstream carries them; Odia summaries use Noto Sans Oriya
  until an Odia serif is needed.
- **Updates** come by moving to a new upstream release, through the golden tests. Unlike the
  server's image (ADR-027), this one doesn't apply the OS's updates when it is built: that would
  change how reports look from one build to the next. Gotenberg is reachable only inside the
  private network and renders only our own HTML.
- **Templates** style one top-level element in the header and footer templates, keep borders
  0.5 mm inside the page margins, and name the Noto family for each script with `lang`.
- **Golden tests** compare a page image in blocks of 16×16 pixels (at 96 dpi): a page matches
  when no block holds more than 8 pixels whose colour moved by more than 64 of 255. Thin
  anti-aliasing differences pass; a change dense in one place, like a misplaced vowel sign, fails.
  A whole-page tolerance would let a broken conjunct through.
- **Text baselines** record PDFBox's extraction as it is. Tests don't assert exact Hindi strings
  through PDFBox; the page images show the shaping.
- **Approving** a baseline is a person's act: `-Plabos.golden.approve` rewrites the baselines in
  place for review in the diff, and is refused in CI. A failure leaves the new pages and images
  marking what changed in `server/build/golden/`.
- Golden tests run in `./gradlew check`, building the image from `infra/gotenberg/`.

## Consequences

- A change of base image, fonts or template shows in the golden tests before any report goes out.
- Baselines were approved on macOS (arm64), and CI runs on Linux (amd64). If the first CI run
  differs, render the page images inside the container too, or keep baselines per architecture.
  The block tolerance stays as it is unless a measured difference says otherwise.
- Searching or copying Hindi from reports depends on the viewer. No requirement depends on it yet.
- The first `./gradlew check` on a machine builds the image, which takes a little longer.

**If accepted:** update guide §10.3 with the tolerance, the template rules and the approval step,
and note this image's exception in ADR-027.
