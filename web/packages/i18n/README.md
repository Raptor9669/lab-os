# @labos/i18n

Message catalogues for the staff screens, in English and Hindi, and the Indian formats they use
(implementation guide §9.3): en-IN digit grouping, DD-MM-YYYY dates, and times in India Standard
Time on the lab's 12- or 24-hour clock.

- `src/locales/<language>/<namespace>.json` holds the messages. `common` is the default
  namespace; each module's screens have their own, such as `identity`.
- `errors.json` holds a message for every problem code, under `errors` in `common`, so a
  problem's `i18nKey` (`errors.PLATFORM_NOT_FOUND`) works as a key unchanged.
- The tests fail when a language lacks a message English has, drops a placeholder, or a problem
  code the server defines has no message.
- Every `t()` call is typed against the English catalogue, so a missing key or argument fails the
  build.

## Hindi needs a person's review

The Hindi was written alongside the English and has not yet been reviewed by a fluent Hindi
speaker who knows lab work. A person reviews every Hindi message before a lab uses it (plan §11,
guide §9.3), and again whenever it changes.
