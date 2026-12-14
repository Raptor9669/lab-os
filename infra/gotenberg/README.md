# Gotenberg

The PDF renderer for reports: [Gotenberg](https://gotenberg.dev)'s Chromium, from our own image
(implementation guide §10.3, ADR-013). Thymeleaf renders a report's HTML; Gotenberg turns it into
a PDF, which the server then signs. It runs inside the private network only and keeps nothing.

## The image

`Dockerfile` pins the upstream image by the digest of its multi-architecture index and checks
that every font family reports use is there: Noto Sans and Noto Serif for English and for the
Indian scripts of patient summaries (plan §11). Upstream's Debian Noto packages have them all
except a serif for Odia, which falls back to Noto Sans Oriya.

## Golden tests

Fonts and Chromium decide how a report looks, so the server's golden tests render fixture
reports through this image and compare them with approved baselines, both as text and as page
images (`server/src/test/kotlin/com/labos/test/golden/`). They run in `./gradlew check`.

To move to a new upstream release:

1. Change `GOTENBERG_IMAGE` to the new version and its index digest
   (`docker buildx imagetools inspect gotenberg/gotenberg:<version>`).
2. Run `./gradlew :server:test --tests 'com.labos.test.golden.*'`. A difference fails the test
   and leaves the new pages, and an image of what changed, in `server/build/golden/`.
3. If the new pages are right, approve them with `-Plabos.golden.approve`, look at every
   changed baseline image, and commit them with the new digest.
