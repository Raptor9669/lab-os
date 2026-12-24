# Lab OS against current lab software: gap analysis

Done on 23-12-2026, on the working tree of `feat/phase-0-foundation` (uncommitted changes included).
Market presence (customers, brand, sales, funding, reviews as a score) is left out on purpose.

**How the two sides were read.** Lab OS was checked in the code, contracts, requirements, plan and
content folders, not from the README alone. Other products were read from their own public pages in
December 2026; none was tried hands-on. So "offered" below means *the vendor says so*. A dash
means the pages read do not mention it, which is not proof that it is absent.

**Compared with:** CrelioHealth, Flabs, Drlogy, Labsmart, MocDoc, SamLab and ClinikPe (sold to
Indian labs), and OpenELIS Global and Clinisys Orchard (for clinical depth).

**Since then:** the gaps that code alone could close were built the same day; see [section 7](#7-what-was-built-afterwards).
Sections 1 to 6 describe Lab OS as it was when it was read.

## 1. Conclusion

- **At the bench, Lab OS is as deep as or deeper than what the Indian vendors describe.** Results,
  critical calls, QC holds, signing, audit and privacy are its strongest areas.
- **Outside the lab's walls it has almost nothing yet.** There is no login for a doctor, B2B
  client, collection centre or patient, no online booking and no home collection. Most of the
  Indian products read sell several of these.
- **It is an engine without its content.** The reviewed test catalogue has 0 tests, there is no
  driver for a real analyzer, and there is one report layout with no place for the lab's logo.
- **It cannot run in production yet.** Messages, payments and storage are stand-ins, and no hosting
  is set up.
- **The plan's order is the main thing to change.** Doctor portal and autoverification sit in
  Phase 3, though competitors sell both today.

## 2. Features

Size of gap: **Go-live** = a lab cannot run without it. **Expected** = buyers will compare on it.
**Later** = only some labs need it. **None** = level or ahead.

### 2.1 Front desk, billing and network

| Capability | Lab OS today | Market | In our plan | Gap |
|---|---|---|---|---|
| Registration, duplicates, merges, packages, rate cards | Built, with cross-script name search | Standard everywhere | Phase 1 | None |
| Billing, dues, advances, refunds, day close, TDS and cheques | Built | Standard; depth varies | Phase 1 | None |
| Running credit account and combined invoice for a B2B client | Not built; tax invoice not built | [SamLab][samf] has a B2B ledger; [ClinikPe][cpfr] has combined monthly invoices | Phase 1, **left over** | Expected |
| Bill or receipt by WhatsApp or SMS | Print only | [Flabs][flabs] | Not named | Expected |
| B2B client login | None | [CrelioHealth][crprice], [Flabs][flabs], [SamLab][samf] | Phase 2 | Expected |
| Collection-centre login and manifests | None | [CrelioHealth][crprice], [Flabs][flabs], [ClinikPe][cpfr] | Phase 2 | Expected |
| Doctor login | A secure link per report | [CrelioHealth][crdoc], [Flabs][flabs], [Drlogy][drl]; [Labsmart][lsprice] on Premium | Phase 3 | Expected |
| Patient login | A secure link per report | [Flabs][flabs], [Drlogy][drl]; paid add-on at [CrelioHealth][crprice] | Phase 2 | Expected |
| Online booking | None | [CrelioHealth][crhome], [Drlogy][drl] | Phase 2 | Expected |
| Home collection and phlebotomist app | None | [CrelioHealth][crhome]; [Flabs][flphleb], whose app works offline | Phase 2 | Expected |
| Referral-source report | None | [Flabs][flabs], [Drlogy][drl], [SamLab][samf] | Not named | Expected |
| Doctor commission | Excluded for legal reasons | [Flabs][flabs], [Drlogy][drl], [SamLab][samf] | Excluded | Our choice |

### 2.2 Samples, bench and quality

| Capability | Lab OS today | Market | In our plan | Gap |
|---|---|---|---|---|
| Barcodes, rejection, recollection, aliquots, storage, disposal, send-outs | Built | Standard to partial | Phase 1 | None |
| Two-way analyzer protocols (ASTM, HL7 v2) | Built, tested on synthetic analyzers only | Offered by [CrelioHealth][crcomp], [Flabs][flabs] and [MocDoc][mocmi]; [SamLab][samlis] is one-way | Phase 1 | None in design |
| Drivers for real analyzers | 0 models | [SamLab][sam] claims 330+ models, [CrelioHealth][crcomp] 100+ | Phase 1, for the pilot | **Go-live** |
| Analyzers that write files, not messages | None | [SamLab][samf], [OpenELIS][oeroad] | Not named | Expected |
| Images and graphs from analyzers | Dropped on import | [Orchard][orch] | Not named | Expected |
| Delta checks, reflex tests, critical calls, dilutions, calculated values | Built | [CrelioHealth][crprice] sells reflex and critical callouts in its ₹25,000/month plan | Phase 1 | Ahead |
| Autoverification by rules | Staff can validate all-normal results in one batch | [CrelioHealth][crprice] (₹25,000 plan), [MocDoc][mocrm] | Phase 3 | Expected |
| Internal QC (Levey-Jennings, Westgard) that blocks results | Built | Charts at [CrelioHealth][crpath] and [SamLab][samlis]; blocking is not described | Phase 1 | Ahead |
| External QA, CAPA, documents, equipment, competency | None beyond QC actions and staff training | [OpenELIS][oeroad] has EQA and CAPA | Phase 2 | Expected by NABL labs |
| Stock and purchasing | None | [CrelioHealth][crinv] (₹25,000 plan), [SamLab][samf], [OpenELIS][oeroad] | Phase 2 | Expected |
| Microbiology with antibiotic sensitivity | None | [Orchard][orch]; [MocDoc][mocmi]; [OpenELIS][oeroad] in beta; [Labsmart][lsprice] has report formats only | Phase 2 | Later |
| Histopathology and cytology | Free-text results only | [Orchard][orch], [OpenELIS][oeroad] | Phase 3 | Later |
| Radiology reporting | None | [CrelioHealth][crprice], [Drlogy][drl], [Labsmart][lsprice] | Phase 4 | Later |

### 2.3 Reports

| Capability | Lab OS today | Market | In our plan | Gap |
|---|---|---|---|---|
| Interim, amended, cumulative, co-signed reports | Built | Rarely described | Phase 1 | Ahead |
| Certificate-based digital signature | Built | Vendors describe saved or electronic signatures | Phase 1 | Ahead |
| Lab's logo, fonts, signature layout and footer | **Not built.** A lab can change only letterhead margins, department layout and earlier results | Standard: [Flabs][flabs], [SamLab][samr], [Labsmart][ls] | Guide §10.2 promises it | **Go-live** |
| Choice of layouts | One | [SamLab][samr] has 24; [CrelioHealth][crprod] has several | Guide §10.2 | Expected |
| Comment on one patient's report | None; a test has one fixed comment | [Flabs][flabs] | Not named | Expected |
| Comment chosen by the result's flag | None | [SamLab][samf] | Not named | Expected |
| Easy-to-read patient report with trends | Earlier values as numbers | [CrelioHealth][crsmart], [Flabs][flabs], [Drlogy][drl] | Not named | Expected |

### 2.4 Connections, analytics and AI

| Capability | Lab OS today | Market | In our plan | Gap |
|---|---|---|---|---|
| ABDM (health-record linking) | ABHA number stored; exports use FHIR | [Drlogy][drl] claims M1–M3, [Flabs][flabs] ABHA, [SamLab][samc] ABDM | Phase 2 | Expected |
| Public API and webhooks | None | [CrelioHealth][crin], [Flabs][flabs] | Phase 3 | Later |
| Accounts | CSV registers | Tally was not mentioned on any page read | Phase 2 | Small |
| Analytics | Turnaround board and one basic report per site | Dashboards at [CrelioHealth][crprice], [Flabs][flabs]; [Drlogy][drl] claims 1,000+ reports | Phases 2–4 | Expected |
| Excel export | None (CSV only) | [CrelioHealth][crlis] | Not named | Small |
| Mobile app for the owner or staff | None; phone use of the web app is untested | [Flabs][flapp], [SamLab][sam] | Not named | Expected |
| Working without internet | Analyzer results wait safely on the lab PC, and there is a paper downtime kit. The desk needs internet | [SamLab][samc] runs fully offline; [ClinikPe][cplist] claims hybrid | Phase 3 | Later |
| AI interpretation, voice entry, form reading | Excluded | [Flabs][flabs], [CrelioHealth][crin] | Excluded | Our choice |

## 3. Gaps that are not features

| Area | Today | What is needed |
|---|---|---|
| **Test catalogue** | 0 reviewed tests; 24 unreviewed demo tests | Tests, ranges and critical limits for the pilot's menu, approved by a pathologist |
| **Messages and payments** | SMS, WhatsApp and the payment gateway are stand-ins. An email adapter exists | Provider accounts, registered templates and adapters |
| **Hosting** | Files, keys and the audit anchor sit in local folders. No infrastructure code, metrics or deployment pipeline | Object storage, key management, OpenTofu, monitoring, staging |
| **Lab PC program** | No installer, Windows service or auto-update; never run on Windows | All three, tested with a real signing token and printer |
| **Speed** | Load tests exist but have never run on production-sized hosting | Results from staging, including signing 100 reports |
| **Privacy text and erasure** | No approved notice. Erasure and retention delete nothing yet (DEF-010, DEF-015) | Counsel's approval of the notice, periods and erasure rule |
| **Decisions** | 117 of 138 design decisions are still "Proposed". Under the current rule-pack, a lab with one MD Pathology signatory cannot sign biochemistry | Owner, pathologist and CA approvals |
| **Security proof** | Scans are clean; no outside test or certificate | The planned CERT-In audit. ISO 27001 certification is not in the plan; [CrelioHealth][crin] claims it |
| **Set-up** | Our team creates each lab. The only guide is for our staff | Self-serve sign-up (Phase 2), ready-made panels. [Labsmart][ls] offers a 5-day trial, [SamLab][sam] 7 days, [Flabs][flabs] a ₹1 month |
| **Help for users** | No help inside the product, no videos | Short guides in Hindi and English (planned) |
| **Languages** | English and Hindi | More for patient messages and notices. MocDoc claims [multi-language reports][moc] |
| **State rules** | National, Delhi, Haryana and Uttar Pradesh packs | A pack for each new state |

## 4. Where Lab OS is ahead

The first six are not described on the Indian vendors' pages that were read:

1. **Privacy law kit:** notices, consent by code, guardians, withdrawal, rights requests, breach register.
2. **Legal signing:** certificate-based signatures, checked against each signatory's qualification. (A page that verifies a report is not unique: [ClinikPe][cpnabl] has a QR code for it.)
3. **QC that stops results,** not only charts of it.
4. **Careful result rules:** trimester ranges, limit signs such as `>500`, unit checks, and a second alert when a critical value is corrected.
5. **Tamper-evident audit** and database-level separation of labs.
6. **Proof for assessors:** a validation pack linking all 304 requirements to tests, LIS verification, parallel run.
7. **Safety not locked behind a high price.** Reflex tests, critical calls and discount approval are in the lowest LIS plan. CrelioHealth puts them in its [₹25,000/month plan][crprice].

These win assessors and careful pathologists. They are hard to see in a demo, where buyers compare
portals, report looks and machine lists.

## 5. What to do, in order

### Step 1. Needed before the first lab

- **Start now, because other people set the pace:** the pathologist's catalogue and ranges,
  the pilot's analyzer list and recordings, SMS/WhatsApp/payment accounts, counsel's notice text,
  the CA's answers, and approval of the 117 decisions.
- **Code:** report design settings (logo, fonts, signature, footer), drivers from the recordings,
  provider adapters, object storage and key management, infrastructure, the Windows installer. Also
  running credit accounts and the tax invoice, which the plan puts in Phase 1; the CA first says
  whether anything the lab sells is taxable.

### Step 2. Small builds buyers notice

None of these is in the plan by name, so each needs a line there first.

1. A signatory's comment on one patient's report.
2. Comments chosen by the result's flag, approved by the pathologist.
3. A patient-friendly report page with range bars and trend lines, by fixed rules and without AI.
4. Bills and receipts by WhatsApp and SMS, with the patient's consent.
5. Analyzer graphs on blood-count reports, and import from analyzers that write files.
6. Excel export.
7. A count of visits by referring doctor, without revenue. Plan §10.2 bars reports that rank
   doctors by revenue, so ask counsel first.

### Step 3. Change the plan's order

| Item | Now | Suggested | Why |
|---|---|---|---|
| Read-only doctor login | Phase 3 | Start of Phase 2 | Signed reports and access checks already exist |
| B2B and collection-centre login, on top of the credit accounts | Phase 2, second | Phase 2, first | The largest gap against every network product |
| Autoverification by rules | Phase 3 | Phase 2 | Ranges, delta, QC holds and critical limits exist. The CDSCO assessment must come first |
| Basic stock (lots, expiry, use per test) | Phase 2, sixth | Phase 2, second | QC already tracks control lots, and buyers compare on stock |
| ABDM M1 and M2 | Phase 2, seventh | Start its paperwork early | Needs sandbox approval and an outside security test |
| Phone use of the staff web | Not planned | Phase 2 | Cheaper than an owner's app; test it first |

On ABDM, one [integration guide][abdm] says a lab mostly needs M1 and M2, that version 3 of the
interface has been required for incentives since July 2026, and that the incentive terms it found
ran to September 2026. It is a vendor's blog; confirm all three with the National Health Authority.

### Step 4. Leave where they are

Microbiology, histopathology, molecular, radiology, multi-site stock, the public API and full
offline. They matter for bigger labs, not for the first ones.

### Hold the line on two exclusions

- **Commissions.** Competitors sell them, and some buyers will ask. The plan's legal reason stands.
- **AI.** Most of what a patient sees in a "smart report" can be done with fixed rules (Step 2,
  item 3). SamLab also promises that clinical values and ranges are [never AI-generated][sam], so
  "no AI in results" can be sold as a strength.

## 6. Limits of this analysis

- Vendor pages are marketing, and some contradict themselves. CrelioHealth gives both "SOC 2-aligned"
  and "SOC 2 Type II"; ClinikPe claims 150+ analyzers but its list shows about 36.
- Drlogy's details come mostly from a summary of a long page, so check them before quoting them.
- MocDoc, Flabs and Drlogy publish no full price list, so plan-by-plan limits are known only for
  CrelioHealth and Labsmart.
- Birlamedisoft, eLabAssist, Attune and other hospital-scale products were not read in detail.
- The best next check is a trial account of two products (Flabs and SamLab offer one) with
  invented patients.

## 7. What was built afterwards

Added on 23-12-2026. Every decision behind it is **Proposed** and waits for the person named.

| Gap | Now | Decision | Who must approve |
|---|---|---|---|
| Report design | The lab admin sets a logo, a typeface, where signatures and the accreditation symbol go, and a footer, and can open a sample report with the saved settings | ADR-155 | Pathologist; NABL's rules for the symbol |
| Running credit account | Each client's balance, a statement of up to 31 days to print or save, and an optional credit limit that warns and refuses nothing | ADR-156 | CA |
| Comment on one report | The signatory writes it, it is signed with the report, and it must be read again if a test changes after it | ADR-157 | Pathologist |
| Easy-to-read results | The patient's page can show each number against the lab's range, with earlier values. Off until the lab turns it on | ADR-158 | Pathologist and counsel |
| Bill by WhatsApp or SMS | The desk sends the number, total, paid and due, naming no test. It is not the bill itself. It needs a consent of its own, which no approved notice asks for yet | ADR-159 | Counsel; each lab registers the message |
| Excel export | Registers and statements save as CSV or as an Excel workbook | ADR-137 | CA |

**Checked on 24-12-2026:** the server check passed (1,265 tests; 3 skipped, which need a signing token or Windows),
as did the web tests (830). Every browser journey passed over two runs on a separate database: the second reran the report and
privacy journeys after their own steps were corrected. Messages went to a stand-in, and no real lab, analyzer or provider was used.

**Not built, and why:**

- **Comments chosen by a result's flag.** Plan §4.5 bars automatic interpretation until the CDSCO assessment.
- **Analyzer graphs and file import.** They need files from the real analyzers, and so do the drivers.
- **A combined tax invoice.** The CA must first say whether anything the lab sells is taxable.
- **A count of visits by referring doctor.** Counsel must be asked first (plan §10.2).
- **Provider accounts, hosting and the reviewed catalogue.** These need accounts, money or a pathologist, not code.
- **Steps 3 and 4** change the plan's order, which is the owner's decision.

[crprice]: https://creliohealth.com/in/lab-software/lims-pricing/
[crprod]: https://creliohealth.com/products/
[crin]: https://creliohealth.com/in/
[crpath]: https://creliohealth.com/lims/pathology-lab/pathology-lab-software
[crcomp]: https://creliohealth.com/compare/creliohealth-vs-sufalam
[crlis]: https://creliohealth.com/lab-software/lis-system/
[crhome]: https://creliohealth.com/solutions/home-collection/
[crdoc]: https://creliohealth.com/solutions/provider-portal/
[crinv]: https://creliohealth.com/lab-software/inventory-management/
[crsmart]: https://creliohealth.com/ai/smart-reports/
[flabs]: https://flabslis.com/
[flphleb]: https://flabslis.com/phlebotomists-collector
[flapp]: https://flabslis.com/pathology-lab-app
[drl]: https://www.drlogy.com/pathology-lab-software
[ls]: https://www.labsmartlis.com/
[lsprice]: https://www.labsmartlis.com/pricing
[moc]: https://mocdoc.com/lab-management-software
[mocmi]: https://mocdoc.com/lims-machine-interface-integration-system
[mocrm]: https://mocdoc.com/medical-lab-test-results-management-software
[sam]: https://samlab.in/
[samf]: https://samlab.in/features
[samc]: https://samlab.in/compare
[samlis]: https://samlab.in/analyzer-lis
[samr]: https://samlab.in/report-formats
[cpfr]: https://www.clinikpe.com/features/franchise-management/
[cpnabl]: https://www.clinikpe.com/features/nabl-ready-software/
[cplist]: https://www.clinikpe.com/best-lims-for-pathology-labs-india-2026/
[oeroad]: https://uwdigi.atlassian.net/wiki/spaces/oeg/pages/640319495/New+Features+and+Functionality+Roadmap
[orch]: https://www.captodayonline.com/product/orchard-enterprise-lab-lis/
[abdm]: https://verticomply.com/blog/abdm-m1-m2-m3-integration-guide
