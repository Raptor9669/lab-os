# Notice templates

The notices a lab shows patients under DPDP, as counsel approves them (plan §4.2, §9.2;
implementation guide §22.8). A lab publishes its own notice from the latest version of a template,
with its details in place of the placeholders, and patients consent to the purposes it lists.

The server imports every `<template>/<version>.yaml` here at start-up, and refuses to start if one
is invalid, if a version it has already imported has changed, or if one has gone. There are none
until counsel approves the first: the privacy notice for patients, `patient/1.yaml`, in English and
Hindi first (plan §4.6).

## A template

```yaml
template: patient            # which notice: lower-case letters, digits and hyphens
version: 1                   # 1, then 2, and so on
approval:
  approvedBy: The lawyer, and their firm
  approvedOn: 2027-01-20
  reference: The opinion or engagement letter the approval was given in
purposes:                    # the codes consents name, in the order the notice lists them
  - testing-and-reporting
  - report-by-whatsapp
text:                        # the whole notice in each language, in the order they are offered
  en:
    title: Privacy notice
    introduction:            # paragraphs
      - "{fiduciaryName}, {fiduciaryAddress}, uses your personal data as this notice describes."
    purposes:                # every purpose above, each with:
      testing-and-reporting:
        title: Testing your samples and reporting the results
        description: [What it is for, and the service it enables]
        data: [Each item of personal data used for it]
      report-by-whatsapp: …
    sections:                # how to withdraw consent, exercise rights and complain
      - heading: Withdrawing your consent
        paragraphs: [Write to {contactEmail} or call {contactPhone}.]
  hi: …                      # the same purposes and the same number of sections
```

- Languages are ISO 639 codes. Every language lists every purpose, and nothing is left blank.
- Text is kept on one line, trimmed, with single spaces, however the YAML wraps it.
- The placeholders are `{fiduciaryName}`, `{fiduciaryAddress}`, `{contactEmail}` and
  `{contactPhone}`, which the lab fills in when it publishes. A template may contain no other
  braces.

## Changing a template

Add a version; never change or remove a published one. Labs then publish their notice again from
the new version, which is the only one they can publish from. Every change goes through review,
with counsel's approval recorded in the file.

## Locally

`./dev` runs the server with `tools/dev/demo-notices/` instead (application-dev.yaml): a notice
for trying the screens. Counsel has not approved it, its text says so, and none of it is ever
copied here.
