# syntax=docker/dockerfile:1

# The PDF renderer: Gotenberg's Chromium, with the fonts reports are set in (implementation guide
# §10.3, ADR-013). Reports reach it only inside the private network; it keeps nothing.
#
# The base image is pinned by the digest of its multi-architecture index. Rendering changes with
# it, so a new base goes through the golden tests (server: com.labos.test.golden) like any change.

ARG GOTENBERG_IMAGE=gotenberg/gotenberg:8.40.0@sha256:53073e798c8ef39ea2187e44cb67bab77894ea2509100b94c4fe3b461f7b2996
FROM ${GOTENBERG_IMAGE}

# English, and the summary scripts plan §11 needs: Devanagari (Hindi, Marathi), Bengali,
# Gurmukhi, Gujarati, Odia, Tamil, Telugu, Kannada and Malayalam. The base image's Debian Noto
# packages carry them all, except a serif for Odia, which falls back to Noto Sans Oriya. The
# build fails rather than let Chromium silently pick another font if a later base drops one.
RUN set -eu; \
    missing=''; \
    for family in \
      'Noto Sans' 'Noto Serif' \
      'Noto Sans Devanagari' 'Noto Serif Devanagari' \
      'Noto Sans Bengali' 'Noto Serif Bengali' \
      'Noto Sans Gurmukhi' 'Noto Serif Gurmukhi' \
      'Noto Sans Gujarati' 'Noto Serif Gujarati' \
      'Noto Sans Oriya' \
      'Noto Sans Tamil' 'Noto Serif Tamil' \
      'Noto Sans Telugu' 'Noto Serif Telugu' \
      'Noto Sans Kannada' 'Noto Serif Kannada' \
      'Noto Sans Malayalam' 'Noto Serif Malayalam'; \
    do \
      fc-list ":family=${family}" | grep -q . || missing="${missing}  ${family}\n"; \
    done; \
    if [ -n "${missing}" ]; then printf 'Fonts missing from the base image:\n%b' "${missing}" >&2; exit 1; fi
