# Lab OS — Product & Technical Plan

> **Status:** v1.4 (plan of record) · **Date:** 3 Nov 2026 · Change it through Architecture Decision Records (ADRs), see §12.
>
> Lab OS ("Laboratory OS" in the SaaS lineup) is multi-tenant SaaS for Indian diagnostic (pathology) laboratories of every size, from a one-room lab to a national chain or a hospital lab. It must comply with Indian law and follow how Indian labs actually work. It is one product with the full feature set, sold in plans that unlock features by lab size (§5.2). One developer builds it, starting with a pilot lab in Delhi NCR. It is one product in a family that our company owns: doctors using Clinic-OS, our clinic software, order tests through it, and a patient super app that we launch later plugs into it (§10). The super app itself is not built now. Lab OS is built to stay scalable and maintainable over the long run (§6.7).

## Contents

1. [Summary](#1-summary)
2. [Scope and assumptions](#2-scope-and-assumptions)
3. [How an Indian lab runs](#3-how-an-indian-lab-runs)
4. [Regulatory and compliance requirements](#4-regulatory-and-compliance-requirements)
5. [SaaS model and plans](#5-saas-model-and-plans)
6. [Architecture](#6-architecture)
7. [Technology stack](#7-technology-stack)
8. [Module map](#8-module-map)
9. [Roadmap](#9-roadmap)
10. [Clinic-OS and the patient super app](#10-clinic-os-and-the-patient-super-app)
11. [India-specific design rules](#11-india-specific-design-rules)
12. [Working solo: people and ways of working](#12-working-solo-people-and-ways-of-working)
13. [Risks and mitigations](#13-risks-and-mitigations)
14. [Open questions](#14-open-questions)
15. [Next steps](#15-next-steps)
16. [Glossary](#16-glossary)
17. [References](#17-references)

---

## 1. Summary

**Build now: Lab OS, sold as SaaS to labs of every size.** It has these parts:
- the core LIS, from front desk to signed report
- a compliance and trust layer
- integrations: WhatsApp/SMS, payments, e-signature, ABDM, Tally
- **Lab Connect**, a small agent installed on a PC in each lab that talks to analyzers and printers
- web portals for lab staff, collection centres, B2B clients and patients
- a home-collection Android app (Phase 2)

**Connect to Clinic-OS.** Doctors using Clinic-OS, our clinic software, order tests and get status updates and results back through Lab OS's public API, the same way any other clinic system would (Phase 3, §10.2).

**Build later: the patient super app (APK).** Our company will own it and launch it later. We build the hooks it needs now, so it plugs in as one more client and the core never needs reworking. Those hooks are public APIs, patient identity, consent artefacts, events and ABDM (§10.3).

**Plans from solo labs to enterprise.** One codebase carries every feature. Five plans (Comply, Solo, Lab, Chain and Enterprise) unlock features and limits by lab size, and everything a lab needs to stay legal is in every LIS plan, from Solo up (§5.2–5.3).

**One developer builds it.** The scope is cut to fit:
- managed cloud services instead of self-run infrastructure
- a thin in-lab agent instead of a full server in every lab
- one pilot lab first, then other labs in small batches
- features arrive in plan order: Solo and Lab first, then Chain, then Enterprise (§9.1)

### Key decisions

| Area | Decision |
|---|---|
| Product | Multi-tenant SaaS for labs of every size, from a one-room lab to an enterprise. One design-partner lab in Delhi NCR pilots it, then we sell to other labs |
| Plans | Comply (privacy kit only), Solo, Lab, Chain and Enterprise. One codebase carries every feature, and plans unlock features and limits. Everything a lab needs to stay legal is in every LIS plan, from Solo up (§5.2) |
| Builder | One developer, using AI coding tools, with part-time clinical and quality advisers (§12) |
| Backend and in-lab agent | Kotlin on the JVM: Spring Boot plus Spring Modulith (a modular monolith). Lab Connect is Kotlin too |
| Web | TypeScript + React |
| Android | Native Kotlin (Jetpack Compose) with a shared Kotlin module that becomes Kotlin Multiplatform (KMP) when iOS arrives |
| In the lab | Lab Connect runs on an existing lab PC and handles analyzers, label and report printers, and a local buffer. A full edge server comes later, only for large labs that must run fully offline (§6.3) |
| AI/ML | **None for now.** All automation is deterministic and rule-based (delta checks, reflex rules, Westgard rules, autoverification), and the lab configures and validates every rule. Bringing in AI/ML requires a new ADR |
| Data and standards | PostgreSQL. FHIR R4 with ABDM/NRCeS profiles at every external boundary. LOINC, UCUM and SNOMED CT for coding |
| Hosting | Managed services in an Indian cloud region, with disaster recovery in a second Indian region |
| Data roles | Each lab is the data fiduciary for its patients, and our company is its data processor under a written agreement. Our company owns the future patient super app and is its data fiduciary. Lab data reaches the app only with the patient's consent, never through our role as processor (§10.1) |
| Product family | Lab OS, Clinic-OS and the patient super app are separate products. They talk only through published contracts (OpenAPI, FHIR, events) and share only versioned libraries, never a database. Data walls keep each product's data apart (§10) |
| Scale | A modular monolith first. Then split out the heavy parts, and later run identical "cells" of tenants as the platform grows (§6.7) |

---

## 2. Scope and assumptions

### In scope

- The full feature set for every lab size, from a solo lab to an enterprise, unlocked by plan (§5.2–5.3)
- Patient registration, billing, sample management, analyzer integration, results, validation, signed reports and report delivery
- Departments: clinical biochemistry, haematology, clinical pathology, serology and immunology, immunoassay, microbiology, histopathology and cytology, and molecular diagnostics
- Later add-ons: radiology reporting, digital pathology (slide images, no AI) and genomics workflows
- Quality management for ISO 15189 and NABL (NABL 112A)
- Collection centres, franchises, hub-and-spoke chains, B2B clients, corporate camps, and home collection, including the phlebotomist Android app
- Inventory, procurement, finance, statutory reporting and biomedical waste
- ABDM integration, with each lab as a Health Information Provider
- Enterprise needs: HIS integration, SSO, several legal entities, APIs and dedicated hosting
- SaaS operations: plans and entitlements, tenant onboarding, subscriptions, support access and tenant exit (§5)
- Integration with Clinic-OS, and with other clinic and hospital systems through the same public API (§10.2)
- The public APIs, consent artefacts and identity the future patient super app will need (§10.3)

### Out of scope for now

- The patient super app itself: its UI, mini-app shell and consumer features. It launches later (§10.3)
- Clinic-OS itself, which is a separate product
- Teleconsultation, pharmacy and insurance distribution, which belong to the super app or your other products, such as Pharmacy-OS
- **Any AI/ML feature:** OCR, prediction or forecasting, chatbots, LLM-generated text, machine translation, AI interpretation of results. These stay excluded unless a future ADR brings them in
- Radiology image storage and viewing (PACS). Radiology *reporting* is a later add-on (§5.3), and it brings PCPNDT Form F for ultrasound and AERB rules for X-ray and CT
- Blood-centre (blood bank) management, which needs its own licence under the drug rules

### Assumptions (confirm in §14)

- Customers are clinical diagnostic (pathology) labs, not food, pharma or environmental testing labs. Those need ISO 17025, FSSAI rules or Schedule M instead.
- Lab OS serves every size, but sells in order: Comply first, then Solo and Lab, then Chain, then Enterprise (§9.1). The first customers are standalone labs and small chains: one processing lab, a few collection centres, home collection and some B2B clients.
- The pilot lab is in Delhi NCR, which spans three regulatory regimes: Delhi, Haryana and Uttar Pradesh (§4.6).
- Customers may or may not hold NABL accreditation. Lab OS works for both, and helps smaller labs get there, starting with NABL's entry-level programme for medical labs, M(EL)T.
- One developer works on Lab OS close to full time. If it shares that time with other products, stretch the roadmap (§9).

If an assumption turns out wrong, the stack stays the same. What changes is the module order and the compliance scope.

---

## 3. How an Indian lab runs

The software must follow the lab's real day. This section is also the checklist for shadowing the pilot lab in Phase 0 (§9.2). Every step records who did it, when and where, and those timestamps feed turnaround time (TAT) and the NABL quality indicators.

### 3.1 How orders arrive

| Channel | What happens | What Lab OS needs |
|---|---|---|
| Walk-in with a doctor's slip | The front desk registers, bills and collects the sample | Fast keyboard and barcode entry, a photo of the prescription, the referring doctor (for the report copy only) |
| Walk-in without a prescription | The patient picks tests or a health package | Package catalogue, patient-friendly test names, preparation instructions |
| Home collection | Booked by phone or WhatsApp. The phlebotomist visits, mostly 6–10 am for fasting tests, and some patients ask for a female phlebotomist | Slots by pincode, assignment and routing, tube scanning, payment collection (the Phase 2 app) |
| Collection centre (own or franchise) | Registers and bills locally, then sends samples in batches | Centre login, batch manifests, cold-box temperature, handover times |
| B2B client (hospital, nursing home, clinic, smaller lab) | A rider picks up samples; billing is on credit | Client rate cards, a client portal, monthly statements, TDS tracking |
| Corporate check-ups and camps | Bulk registration, on-site collection, consolidated reports | Spreadsheet import, a camp mode that copes with poor internet, and the employer sees fitness outcomes only |
| Schemes and insurers (CGHS, ECHS, TPAs) | Scheme rates, credit billing, claim papers | Scheme rate cards, beneficiary IDs, claim exports |
| Send-out tests | The lab sends tests it does not run to a reference lab | Send-out tracking, the reference lab's report attached, and disclosure on our report (§3.5) |
| Clinic and hospital software, including your Clinic-OS and Hospitals-OS (Phase 3) | The doctor orders electronically from a clinic connected to the lab, and status updates and results flow back | A tenant connection between the clinic and the lab; FHIR ServiceRequest in; status events and DiagnosticReport out; all through the same public API the super app will use (§10.2) |

### 3.2 The sample journey

```
Ordered → Collected → In transit → Received → Accepted → In process → Resulted
   → Technically validated → Authorised (signed) → Released → Delivered
Side paths: Rejected → Recollected · Amended (new version) · Sent out → Result received
```

- Each step stores the user, time, site and device.
- Three turnaround clocks run: transport (collected → received), lab (received → authorised) and patient (ordered → delivered).
- TAT targets live in the catalogue for each test and priority (routine, urgent), and breaches raise alerts.

### 3.3 Before testing (pre-analytical)

- **Patient preparation** comes from the catalogue: fasting hours, timing (post-prandial, early morning, trough levels) and medicines to note. It shows at booking and prints on the patient's slip.
- **Tubes and order of draw** follow CLSI GP41: blood culture → citrate (light blue) → serum (red/gold) → heparin (green) → EDTA (lavender) → fluoride (grey). Lab OS prints one barcode label per tube, grouped by tube type, with the tube type on the label.
- **Labelling** happens at collection, in front of the patient, with at least two identifiers (name plus age or date of birth, and the sample ID).
- **Stability and transport limits** (maximum time, and room temperature, 2–8 °C or frozen) are set for each test. At receipt, Lab OS warns when a sample is outside them.
- **Acceptance or rejection** uses coded reasons: unlabelled or mislabelled, haemolysed, clotted, too little sample, wrong tube, leaked, or past its stability limit. A rejection creates a recollection task, notifies the patient or centre, and counts as a quality indicator.
- **Batch receipt** reconciles the manifest against what arrived and flags missing samples the same day.

### 3.4 Testing (analytical)

- **Start of day:** maintenance, calibration where due, then internal QC at the levels the lab defines (usually two) before patient samples. A Westgard rule violation blocks release of that test on that analyzer until someone resolves and documents it.
- **Worklists** by department and analyzer. Analyzers either ask Lab OS for a barcode's orders (host query) or receive a batch download.
- **Results** import from analyzers. Manual methods (ESR, peripheral smear, urine microscopy, Widal, rapid cards) get entry screens built for speed.
- **Reruns and dilutions** keep the original value, the repeat value and the reason.
- **Calculated tests** (for example LDL, eGFR, A/G ratio) use versioned formulas.
- **Delta checks** compare each result with the patient's previous one.
- **Reflex and add-on tests** (for example FT4 when TSH is abnormal) run only within sample stability, with approval and billing.
- **Catalogue changes** (reference ranges, formulas, methods, units) carry effective dates, and each result stores the version used, so an old report always shows what was true when it was issued.

### 3.5 Reporting and after (post-analytical)

- **Two-step release:** a technologist validates technically, then an eligible signatory authorises (the signatory engine, §11). Normal results can be signed in batches; flagged results need individual review.
- **Critical values:** a list per test and age group raises an alert. Staff phone the doctor or patient within the time the lab sets, and the call log records who was told, when, and their read-back.
- **Report contents** (ISO 15189:2022 §7.4, plus Indian practice):
  - the lab's name and address, and its registration and accreditation numbers
  - the patient's name, age, sex and unique ID, and the referring doctor
  - the sample type, and the collection, receipt and report times
  - for each test: method, result, unit, reference interval, flags, and any interpretive comment the lab has defined
  - a mark on tests outside the NABL scope, and the name of any referral lab that did a test
  - the signatory's name, qualification and council registration number, with an electronic signature
  - "Page x of y", "End of report", and a QR code for verification
- **Sensitive tests** (HIV, genetic, PCPNDT-flagged) follow their own release policy: no automatic WhatsApp or SMS, and restricted viewing (§4.4).
- **Delivery:** a WhatsApp secure link, SMS, email, print (with or without letterhead, for pre-printed stationery), a patient report page, a copy for the doctor, the B2B portal, and ABDM when the patient has an ABHA.
- **Interim and final reports**, for example a culture's preliminary report and the final one with antibiotic sensitivity.
- **Amendments** create a new version marked "Amended", with the reason. The original is kept, and everyone who received it is notified.
- **Cumulative reports** show trends for repeat patients (for example HbA1c or creatinine).
- **Dues:** a lab may hold a report until the bill is paid, but critical results are never held back.

### 3.6 Sample storage and disposal

- After testing, samples go to a rack and position, so they can be found by barcode for repeats and add-on tests.
- The lab sets how long each sample type is kept (for example, serum for a few days in the fridge).
- Disposal follows the biomedical waste categories. Laboratory and microbiology waste is pre-treated on site before it goes to the treatment facility (§4.4).
- Records follow the retention schedule (§4.7).

### 3.7 Daily, monthly and yearly routines

| When | Routine |
|---|---|
| Daily | Day-end close for each counter and user: cash, UPI, card, dues, refunds and discounts, with a reason for any mismatch. Review of unreleased reports, samples not received and TAT breaches. QC review sign-off. Fridge, freezer and room temperature logs. Biomedical waste register |
| Monthly | Quality indicators, B2B statements, the biomedical waste monthly record, and the PCPNDT report by the 5th if applicable |
| Every six months | LIS verification: NABL 112A requires checking, for at least 10 test types, that what the analyzer produced is what Lab OS stored and printed |
| Yearly | Proficiency testing (PT/EQA) under NABL's PT policy (NABL 163), the biomedical waste annual report (Form IV) by 30 June, internal audit, management review |

### 3.8 Seasonal and local realities

- **Fever season.** The monsoon and post-monsoon months (roughly July to November; in Delhi, dengue usually peaks from September to November) bring surges in CBC, dengue NS1/IgM, malaria and typhoid tests. Lab OS needs reagent-stock alerts and extra home-collection slots, and we schedule no go-lives in this window.
- **Units and formats.** Many labs report platelets in "lakhs/cumm" and counts in "cells/cumm". Display units and number formats are set per lab, while UCUM stays the internal unit.
- **Pre-printed letterhead.** Print layouts support "no header or footer" with adjustable margins.
- **Part payments and dues** are routine, so billing supports advances, part payments and dues collection.

### 3.9 When the system is down

ISO 15189 requires a downtime plan. Lab OS ships a downtime kit:
- rolls of pre-printed, unassigned barcode labels and paper downtime forms
- a back-entry mode for entering downtime work later, with the real collection and result times
- Lab Connect buffering of analyzer results and print jobs (§6.4)
- an onboarding requirement for two internet links (broadband plus 4G failover)

### 3.10 How needs change with lab size

| Size | Typical set-up | What matters most | Plan |
|---|---|---|---|
| Solo lab | One site, 1–5 staff, one or two analyzers, specialised tests sent out, roughly 20–100 patients a day | Fast billing and reports, WhatsApp delivery, low price, simple set-up | Solo |
| Single processing lab | 5–30 staff, several analyzers, a few collection centres, home collection and B2B clients, often NABL-accredited | Analyzer interfacing, QC and NABL evidence, signatory rules, home collection, a B2B portal | Lab |
| Chain | One or more hub labs, many collection centres or franchises, rider logistics, a central call centre | Many sites, hub-and-spoke routing, manifests, franchise payouts, central MIS, stock transfers | Chain |
| Enterprise | National chains, reference labs, hospital labs | HIS integration, SSO, contractual SLAs, dedicated hosting, APIs, a data warehouse, histopathology and molecular work at scale | Enterprise |

---

## 4. Regulatory and compliance requirements

> This is a planning map, not legal advice. In Phase 0 a healthcare/tech lawyer signs off the data roles (each lab as data fiduciary, our company as its processor), the processing agreement, the DPDP artefacts, the PCPNDT/HIV flows and the retention schedule. Re-check every dated item against the Gazette before go-live.

### 4.1 Key dates

| When | What | Our action |
|---|---|---|
| Since 31 Dec 2025 | NABL 112A applies to all NABL-accredited medical labs | Build against NABL 112A and its guidance document, NABL 112B |
| 13 Nov 2026 | DPDP: only consent-manager registration (Rule 4) starts. Labs get no new duties that day | Track it; consider integrating a registered consent manager later |
| Apr 2027 | Our target for Release 1a (the "privacy kit"): live at the pilot lab and on sale to other labs | Notices, consent capture, rights workflow, breach runbook |
| 13 May 2027 | DPDP core obligations and penalties take effect, and IT Act §43A is repealed. In Jan–Feb 2026 MeitY proposed bringing this forward to 13 Nov 2026, but no amendment had been notified as of Oct 2026. Watch MeitY and the Gazette | Every lab must comply whether or not Lab OS is live |
| Not yet open | NCAHP registration of lab technologists. The regulations were notified in Sep 2026; registration starts once the boards are set up | The staff registry records registration numbers, expiry and CPD hours |
| Pending in court | Supreme Court challenge to Clinical Establishments Rule 9(ii), which requires charging within government-set rate ranges | Price-range fields in the rule-packs stay empty until ranges are notified |
| Monthly, by the 5th | PCPNDT monthly report, if prenatal or genetic tests are offered | Generated by the `statutory` module |
| Every six months | NABL 112A LIS verification (at least 10 test types) | Generated by the `quality` module |
| Yearly, by 30 June | Biomedical waste annual report (Form IV) | Generated by the `statutory` module |
| Yearly | CERT-In-empanelled security audit; NABL surveillance assessment; PT/EQA | Evidence packs from CI and the quality system |

### 4.2 Data protection, security and evidence

| Law / standard | What the software must do | Phase |
|---|---|---|
| **DPDP Act 2023 + DPDP Rules 2025** | Give an itemised notice in English or any of the 22 scheduled languages. Take consent for each specific purpose, and make withdrawing it as easy as giving it. Provide request workflows for access, correction, erasure, nomination and grievances. If there is a breach, tell affected patients and the Data Protection Board without delay, and send the Board a detailed report within 72 h. Apply security safeguards, including keeping logs for 1 year. Erase data once its purpose is served, unless another law requires keeping it (§4.7). For children there is a limited healthcare exception, but no tracking or targeted ads. Significant Data Fiduciary duties (a DPO, a yearly DPIA and audit, possibly keeping data in India) apply only if the government names a large tenant, or our future super app, as one. Penalties go up to ₹250 crore | 1a, 1, 3 |
| **DPDP: our role as processor** | Sign a data processing agreement (DPA) with every lab. We process data only on the lab's instructions and apply the safeguards. We list our sub-processors (cloud, WhatsApp/SMS providers, eSign, payments). We tell the lab about a breach fast enough for it to meet its own deadlines, help it answer rights requests, and return or delete its data when the contract ends. The lab stays answerable to its patients and the Board | 0–1 |
| **DPDP: one company, several roles** | Our company is the processor for every lab (Lab OS) and every clinic (Clinic-OS), and the data fiduciary for the patient super app. Data we hold as a processor is never used for the super app's own purposes. The products keep separate cloud accounts, databases and keys, and the super app gets lab or clinic data only with the patient's consent (§10.1) | 0, then Later |
| IT Act §43A + SPDI Rules 2011 | These apply until 13 May 2027, when §43A is repealed. Health data counts as "sensitive personal data". Controls follow ISO 27001 | 0–1 |
| **CERT-In Directions (Apr 2022)** + Cyber Security Audit Guidelines (Jul 2025) | These bind our company as the service provider. Report incidents to CERT-In within 6 h. Keep ICT logs for 180 days inside India. Sync clocks to NIC/NPL time servers. Name a point of contact. Have a yearly audit by a CERT-In-empanelled auditor | 1 |
| IT Act: electronic signatures | Each report is signed with the signer's own DSC (Class 3 on a USB token, with batch signing) or Aadhaar eSign. A pasted signature image does not count as an electronic signature | 1 |
| Bharatiya Sakshya Adhiniyam 2023 §63 | Store a SHA-256 hash of every issued report, and produce the data for a §63 certificate on request. This is the medico-legal defence | 1 |
| Aadhaar Act | Never store Aadhaar numbers. Use ABHA, masked Aadhaar, or offline/QR verification instead | 1 |

### 4.3 Medical practice and laboratory quality

| Law / standard | What the software must do | Phase |
|---|---|---|
| Clinical Establishments Act 2010 (adopted by Haryana, Uttar Pradesh and other states, and in force in the UTs except Delhi), or the state's own act (e.g. KPME, WB, Kerala, TN, Gujarat, Punjab) | Registration details on reports and bills. Rule 9(i): display rates for every service. Rule 9(ii): charge within ranges the government sets; this is being challenged in the Supreme Court, and most states have set no ranges. Minimum standards and record keeping, including the draft standards for collection centres, which make the parent lab responsible for them. All of this is handled through state rule-packs | 1 |
| **Delhi** | No lab-registration law is in force yet. The central Act is blocked by its saving clause for the Delhi Nursing Home Registration Act 1953. Delhi asked the Centre in Nov 2024 to amend the Act's schedule, and the Delhi Health Bill is not in force (latest reports found: Dec 2024). Labs run under the Shops and Establishments Act and need biomedical waste authorisation from the DPCC. The Delhi rule-pack starts from national rules and switches to Clinical Establishments rules when they are notified | 0 |
| **Report signatories:** Supreme Court 2017, MCI 2019, NMC RTI reply Feb 2025 | Only a registered postgraduate in Pathology, Microbiology or Biochemistry may sign, and only within their own specialty. The system checks their state medical council registration. No remote sign-off without being present or supervising. Eligibility rules stay configurable because the 2020 Clinical Establishments amendment is being challenged in court. See the signatory engine in §11 | 1 |
| IMC/NMC ethics (no fee-splitting) + Supreme Court *Apex Laboratories* (2022) | No doctor-commission feature. Payouts to partners (collection centres, franchises, B2B) run on contracts and are invoiced with GST. Orders from doctors' systems never steer patients to a lab for money: the patient chooses the lab, and no report ranks doctors by revenue (§10.2) | 1–3 |
| **ISO 15189:2022 + NABL 112A** (specific criteria, Dec 2024) and **NABL 112B** (guidance) | The LIS itself is validated and under change control, and LIS verification runs at least every six months across at least 10 test types. Validate every analyzer interface. Log critical-result phone calls with read-back. Keep amended reports as versions, and keep the original. Support internal QC (Levey-Jennings charts, Westgard rules), external quality schemes (NABL 163), measurement uncertainty and quality indicators. Cover documents, corrective actions, the risk register, internal audits and complaints. Have a downtime procedure (§3.9). Print the NABL symbol only on tests inside the valid scope, and disclose when a referral lab did the test. Record which collection centres the lab has declared to NABL and had recognised (NABL 111). Smaller labs can start with NABL's entry-level programme, M(EL)T | 1–2 |
| **ABDM**: ABHA, HFR, HPR, consent manager, NRCeS FHIR R4 profiles, Health Data Management Policy | Each lab acts as HIP (milestones M1/M2) now, and as HIU later. Pass the sandbox and a security audit before production. Not yet mandatory for private labs, but NMC already requires ABDM integration of medical colleges, and government empanelment increasingly expects it | 2 |
| NCAHP Act 2021 + registration regulations (Sep 2026) | Lab technologists must register once registration opens. Registration lasts 5 years and needs 15 h of continuing professional development (CPD) a year. Keep each technologist's registration number, expiry and CPD hours, and warn before expiry | 1 |
| Telemedicine Practice Guidelines 2020 | Apply only once consultation features arrive in the super app | Later |

### 4.4 Rules for specific tests (driven by flags on each test)

| Law / standard | What the software must do | Phase |
|---|---|---|
| **PCPNDT Act 1994 + Rules 1996** (NIPT, maternal serum screening, prenatal karyotype) | Registration details on file. Form E records, kept for 2 years. Monthly report by the 5th. A **hard block on revealing fetal sex** across reports, APIs, exports and any future app; breaking this is a criminal offence | 2, if applicable |
| **HIV/AIDS (Prevention and Control) Act 2017** | Informed consent. Results released only with counselling. Data-protection measures under §11 of the Act. HIV status is never disclosed to employers, including in corporate checkups | 1 (access controls), 2 (workflows) |
| TB notification (2018 Gazette) to Ni-kshay | Notify TB-positive results automatically | 2 |
| IDSP/IHIP + state lists of notifiable diseases | Rule-driven reporting. Disclosure required by law counts as a legitimate use under DPDP §7(d), so no consent is needed | 2 |
| Biomedical Waste Management Rules 2016 | Daily register by waste category, barcoded bags, and records of handover to the treatment facility (CBWTF). Pre-treatment of laboratory and microbiology waste on site. The monthly record, shown on the lab's website where required. Annual Form IV by 30 June. Staff training and immunisation records | 2 |
| PCPNDT Form F + AERB (radiology reporting add-on) | Ultrasound reports keep Form F records and the same fetal-sex block. X-ray and CT centres keep their AERB licence details on file | 4 |
| ART Act 2021, blood-centre rules | Only if those services are added | Later |

### 4.5 Commercial, financial and communication

| Law / standard | What the software must do | Phase |
|---|---|---|
| GST | Diagnostic services are GST-exempt, so issue a Bill of Supply, not a tax invoice. Each site has its own serial series, unique per financial year and at most 16 characters. Keep taxable lines (franchise fees, products) separate. Reagent cost includes GST, because no input tax credit is available. **For our own company:** the Lab OS subscription is a taxable service (18% GST), and most labs cannot claim that GST back, so pricing must allow for it (§5.2) | 1 |
| Income-tax Act 2025 (in force 1 Apr 2026) | Block cash receipts of ₹2 lakh or more. Track TDS on B2B receivables. Keep tax rules configurable, since section numbers have changed | 1 |
| Companies Act + Companies (Accounts) Rules | The audit trail on the books must not be switchable off. Back up the books daily to servers in India. Keep them 8 years | 1 |
| Consumer Protection Act 2019 + E-Commerce Rules 2020 + Dark Patterns Guidelines 2023 | Show transparent, all-inclusive prices. No drip pricing, false urgency or forced action. Appoint a grievance officer for online booking | 2–3 |
| TRAI TCCCPR | SMS headers and templates registered on DLT. Only whitelisted URLs inside SMS | 1 |
| RBI | Use a licensed payment aggregator. Any wallet must be closed-loop, usable only for our own services | 1 / Later |
| IRDAI | Don't sell membership plans that pay for future illness unless they go through an IRDAI-approved route | Later |
| CDSCO Medical Device Software guidance (final, 21 Jul 2026) | The guidance excludes laboratory information systems whose functions do not independently serve a medical purpose, and it judges each function separately. Keeping AI/ML out of scope keeps us clear of SaMD. Guardrail: before building autoverification, automatic interpretive comments or any feature that interprets results, assess it against this guidance | Guardrail |
| Accessibility (RPwD Act 2016; IS 17802) | Patient-facing screens aim for WCAG 2.1 AA | 1 (report page) |

### 4.6 State rule-packs for the Delhi NCR pilot

| Area | Regime today | Rule-pack at launch |
|---|---|---|
| Delhi | No Clinical Establishments Act yet (§4.3) | National rules (signatories, NABL, DPDP, PCPNDT/HIV, TB/IDSP) and DPCC waste authorisation. Switch to Clinical Establishments rules when notified |
| Gurugram and Faridabad (Haryana) | Clinical Establishments Act 2010 adopted | Registration number on reports and bills, rate display, minimum standards including collection centres, HSPCB waste authorisation |
| Noida and Ghaziabad (Uttar Pradesh) | Clinical Establishments Act 2010 adopted | As for Haryana, with UPPCB waste authorisation |
| All three | — | Notices in English and Hindi first, state notifiable-disease lists, PCPNDT authority by district |

Confirm each pack with the local registering authority in Phase 0. NCR alone shows why state names never appear in code (§4.8).

### 4.7 Retention schedule

| Record | Keep for (proposed default) | Basis |
|---|---|---|
| Signed reports and result data | 10 years | NABL 112A minimum (confirm) and medico-legal defence |
| Requisitions, prescriptions, consent forms | As long as the report | Evidence behind the report |
| Histopathology blocks and slides | 10 years | NABL 112A and professional guidance (confirm) |
| QC, calibration, maintenance, PT and competency records | As NABL 112A requires (confirm) | NABL 112A |
| PCPNDT records (Form E and related) | 2 years, or until any case ends | PCPNDT Rules |
| Biomedical waste register and handover records | 5 years (confirm against the authorisation) | BMW Rules 2016 |
| Bills and books of account | 8 years; GST records 72 months from the annual return's due date | Companies Act §128; CGST Act §36 |
| Personal-data access logs | At least 1 year, and as long as the record they cover | DPDP Rules |
| ICT and system logs | 180 days, inside India | CERT-In Directions |
| Samples | Per lab policy for each sample type | NABL 112A and the lab's SOPs |

- The retention engine applies these per record type and per tenant, supports legal holds, and deletes or anonymises records when their period ends.
- An erasure request cannot remove a record another law requires us to keep. The system logs the reason and tells the patient.
- Before go-live, the lawyer confirms the legal basis under DPDP for each period (required by law, or still needed for the patient's care), and the quality manager confirms the NABL 112A minimums.

### 4.8 How compliance is implemented

- **State rule-packs.** Versioned configuration for each state: registration format, rate display, notifiable diseases, price caps and signatory eligibility. State names never appear in code.
- **Flags on each test** in the catalog: `pcpndt`, `hiv`, `notifiable`, `nablScope(site, validity)`, `consentForm`, `releasePolicy`.
- **Policy layer.** Access is decided by purpose. For example, corporate users see fitness summaries and never HIV status.
- **Retention rules** for each record type, with legal holds (§4.7).
- **Evidence by default.** Every compliance-relevant action writes an audit event. Statutory reports are generated by the system, never assembled by hand.
- **Quarterly regulatory review.** Update the rule-packs and record each change as an ADR.

---

## 5. SaaS model and plans

### 5.1 Data roles and trust

- Each lab (a tenant) is the data fiduciary for its patients. Our company is its processor under the DPA (§4.2).
- An Enterprise group with several companies gets one tenant per company. Group dashboards use only the data each company is allowed to share.
- We never use a lab's identifiable data for our own purposes, and never move it between tenants. Cross-tenant statistics, if we ever offer them, use only anonymised aggregates that the contract allows.
- **Support access.** We see a lab's data only through a support session that the lab's admin approves. Sessions are time-limited, limited in scope and fully audited.
- **Tenant exit.** A lab can export everything at any time: FHIR bulk data, CSV, the signed PDFs and the audit log. When the contract ends we delete its data, destroy its encryption keys and give it a deletion certificate.
- **The future patient super app** is owned by our company, which is its data fiduciary. Each lab decides whether to be listed in it, and the app sees lab data only with the patient's consent (§10).

### 5.2 Plans

One codebase carries every feature. A plan is a set of features and limits switched on for a tenant, so a lab can move up a plan at any time without migrating data (§6.1).

Prices are launch hypotheses to test with the pilot and early labs (§14). They exclude 18% GST. Most labs cannot claim that GST back because their own services are exempt, so the GST-inclusive price is what they compare.

| Plan | For | Included limits | Launch price (excl. GST) | With GST |
|---|---|---|---|---|
| **Comply** | Any lab that keeps its current LIS but needs DPDP compliance | The privacy kit for one site | ₹999/month per site | ₹1,179/month |
| **Solo** | One-site labs, roughly 20–100 patients a day | 1 site, 1 collection centre, 3 users, 1 analyzer interface, 3,000 patient visits a month | ₹1,499/month, or ₹14,999/year | ₹1,769/month, or ₹17,699/year |
| **Lab** | Single processing labs, NABL-accredited or working towards it | 1 processing site, 5 collection centres, 10 users, 5 analyzer interfaces, 5 phlebotomists, 25 B2B clients, 15,000 visits a month | ₹5,999/month, or ₹59,999/year | ₹7,079/month, or ₹70,799/year |
| **Chain** | Multi-branch labs, hub-and-spoke networks, franchise chains | 3 processing sites, 25 collection centres, 30 users, 15 analyzer interfaces, 25 phlebotomists, unlimited B2B clients, 60,000 visits a month | ₹14,999/month, or ₹1,49,999/year | ₹17,699/month, or ₹1,76,999/year |
| **Enterprise** | National chains, reference labs, hospital labs | Set by contract | Quoted, from about ₹4 lakh/year | From about ₹4.72 lakh/year |

**How these compare** (checked 25 Oct 2026; sources in §17):
- **Solo** sits near Drlogy (about ₹15,000–20,000 a year) and above Labsmart (₹5,000–10,000 a year), but includes analyzer interfacing and full legal compliance.
- **Lab** undercuts CrelioHealth Standard (₹8,000 a month plus ₹10,000 set-up, for 6 users and 3 analyzers), and includes the home collection and QC tools that CrelioHealth keeps for its ₹15,000-a-month Advanced plan, plus up to five collection centres.
- **Chain** sits near CrelioHealth Advanced and the ₹1–4 lakh a year that mid-market vendors are estimated to charge.
- **Enterprise** is quoted, like the hospital and enterprise systems estimated at ₹2–8 lakh a year and up.

**Rules**
- **Compliance is never a paid upgrade.** Everything a lab needs to stay legal is in every LIS plan, Solo included (§5.3).
- Upgrades take effect at once; downgrades at renewal. Data in a module a lab stops paying for becomes read-only, and exports always work.
- Yearly billing gives about two months free. Comply fees count towards a Solo or Lab plan bought within 12 months.
- Above a plan's monthly visit limit, each extra visit costs ₹1, or the lab moves up a plan.
- Enterprise is sold only once a support team can cover its SLA (§12.1).

### 5.3 Features by plan

**In every LIS plan, from Solo to Enterprise** (the compliance and safety baseline; Comply includes only the privacy kit):
- the DPDP privacy kit: notices, consent, rights requests, breach register
- the hash-chained audit trail, report hashing and QR verification
- the signatory engine with council-registration checks, and DSC or Aadhaar eSign signing
- the PCPNDT fetal-sex block, and HIV and sensitive-test restrictions
- Ni-kshay and notifiable-disease reporting
- the biomedical waste register, monthly record and Form IV
- state rule-packs: registration details on reports, rate display
- Bill of Supply, the cash cap and day-end close
- internal QC (Levey-Jennings charts, Westgard rules), the critical-value call log and NABL symbol control
- the retention engine and legal holds
- Lab Connect, the downtime kit and full data export
- the security baseline: MFA, encryption, purpose-based access
- ABDM (HIP), from Phase 2

**Everything else, by plan** (✓ included · + paid add-on · — not offered):

| Area | Feature | Solo | Lab | Chain | Enterprise |
|---|---|---|---|---|---|
| Front desk | Registration, billing, packages, rate cards, discounts and coupons, advances and dues | ✓ | ✓ | ✓ | ✓ |
| Front desk | Queue tokens and a waiting-room display | ✓ | ✓ | ✓ | ✓ |
| Front desk | Lab-branded booking page and patient portal | Report page only | ✓ | ✓ | ✓ |
| Front desk | Own domain and full white-labelling | — | — | ✓ | ✓ |
| Front desk | Call-centre booking desk | — | ✓ | ✓ | ✓ |
| Front desk | Scheme and TPA billing (CGHS, ECHS, insurers) | + | ✓ | ✓ | ✓ |
| Samples | Barcodes, tracking, rejection and recollection, storage | ✓ | ✓ | ✓ | ✓ |
| Samples | Send-outs to reference labs | ✓ | ✓ | ✓ | ✓ |
| Samples | Medico-legal chain of custody (drug and alcohol tests) | — | + | + | ✓ |
| Samples | Hub-and-spoke routing and inter-lab transfers | — | — | ✓ | ✓ |
| Testing | Analyzer interfaces (one- and two-way) | 1 | 5 | 15 | By contract |
| Testing | Calculations, delta checks, reflex rules, TAT boards | ✓ | ✓ | ✓ | ✓ |
| Testing | Rule-based autoverification | — | ✓ | ✓ | ✓ |
| Departments | Biochemistry, haematology, clinical pathology, serology, immunoassay | ✓ | ✓ | ✓ | ✓ |
| Departments | Microbiology (culture, AST, WHONET) | + | ✓ | ✓ | ✓ |
| Departments | Histopathology and cytology | + | + | ✓ | ✓ |
| Departments | Molecular diagnostics (PCR runs, viral loads) | + | + | ✓ | ✓ |
| Departments | Radiology reporting | + | + | + | ✓ |
| Departments | Digital pathology and genomics workflows (no AI) | — | — | — | + |
| Departments | Clinical-trial and research sample tracking | — | — | — | + |
| Reports | Templates, letterhead printing, amendments, interim and cumulative reports | ✓ | ✓ | ✓ | ✓ |
| Reports | WhatsApp, SMS and email delivery (messages at cost) | ✓ | ✓ | ✓ | ✓ |
| Reports | Doctor portal | ✓ | ✓ | ✓ | ✓ |
| Reports | B2B client portal | + | 25 clients | ✓ | ✓ |
| Reports | Corporate portal and camps | — | ✓ | ✓ | ✓ |
| Quality | Entry-level pack for NABL M(EL)T: SOP library, temperature and maintenance logs, basic quality indicators | ✓ | ✓ | ✓ | ✓ |
| Quality | Full NABL quality system: EQAS, documents, CAPA, risk, audits, competency, measurement uncertainty, LIS verification | + | ✓ | ✓ | ✓ |
| Quality | Cross-site quality dashboards | — | — | ✓ | ✓ |
| Network | Collection centres | 1 | 5 | 25 | By contract |
| Network | Home collection with the phlebotomist and rider app | + | 5 phlebotomists | 25 | By contract |
| Network | Franchise contracts and payouts | — | — | ✓ | ✓ |
| Network | Field-sales CRM for B2B clients and doctor relations (no commissions) | — | + | ✓ | ✓ |
| Stock | Stock, lots and expiry | Basic | ✓ | ✓ | ✓ |
| Stock | Purchase orders, vendors, reagent-rental contracts | — | ✓ | ✓ | ✓ |
| Stock | Multi-site stock and transfers | — | — | ✓ | ✓ |
| Finance | Expenses, receivables, partner payouts | Basic | ✓ | ✓ | ✓ |
| Finance | Tally or other accounting export | CSV | ✓ | ✓ | ✓ |
| Finance | Cost per test and site P&L | — | — | ✓ | ✓ |
| Patients | Consented reminders (for example, repeat HbA1c) and feedback | — | ✓ | ✓ | ✓ |
| Patients | Lab-branded patient app (Android first) | — | — | + | + |
| Analytics | Operational MIS and scheduled owner reports | ✓ | ✓ | ✓ | ✓ |
| Analytics | Central MIS and branch comparison | — | — | ✓ | ✓ |
| Analytics | Data warehouse and custom reports | — | — | — | ✓ |
| Platform | Interface in English and Hindi | ✓ | ✓ | ✓ | ✓ |
| Platform | Ordering connections with Clinic-OS and other clinic systems (§10.2) | ✓ | ✓ | ✓ | ✓ |
| Platform | Listing in the patient super app, if the lab chooses (§10.3) | ✓ | ✓ | ✓ | ✓ |
| Platform | Public API and webhooks | — | — | ✓ (rate-limited) | ✓ |
| Platform | HIS/EMR integration (HL7 v2, FHIR) | — | — | + | ✓ |
| Platform | SSO (SAML/OIDC), custom roles, several legal entities, sandbox tenant | — | — | — | ✓ |
| Hosting | Shared cloud with Lab Connect | ✓ | ✓ | ✓ | ✓ |
| Hosting | Edge server for full offline operation | — | — | + | ✓ |
| Hosting | Dedicated database or dedicated instance | — | — | — | + |
| Hosting | On-premise install (on demand, later) | — | — | — | + |
| Support | In-app help and WhatsApp support in business hours | ✓ | ✓ | ✓ | ✓ |
| Support | Phone support and assisted onboarding | — | ✓ | ✓ | ✓ |
| Support | Named onboarding manager | — | — | ✓ | ✓ |
| Support | 24×7 support with a contractual SLA | — | — | — | ✓ |

When each feature arrives is in §9.1.

### 5.4 Add-ons, limits and fees

| Add-on (excl. GST) | Price |
|---|---|
| Extra user | ₹199/month |
| Extra analyzer interface, for a model already in our driver library | ₹499/month (a new model's driver is quoted once) |
| Extra collection centre | ₹499/month |
| Extra phlebotomist or rider app seat | ₹299/month |
| Extra processing site (Chain) | ₹2,999/month |
| Microbiology, for Solo | ₹999/month per site |
| Histopathology and cytology, for Solo and Lab | ₹1,999/month per site |
| Molecular diagnostics, for Solo and Lab | ₹1,999/month per site |
| Radiology reporting, for Solo, Lab and Chain | ₹1,499/month per site |
| Full NABL quality system, for Solo | ₹1,499/month |
| B2B client portal, for Solo | ₹499/month |
| Home collection, for Solo (2 phlebotomists) | ₹999/month |
| Scheme and TPA billing, for Solo | ₹499/month |
| Chain of custody, for Lab and Chain | ₹499/month |
| Field-sales CRM, for Lab | ₹999/month |
| Edge server, for Chain | Hardware at cost plus ₹2,999/month for management |
| HIS/EMR integration, for Chain | Quoted |
| Lab-branded patient app, for Chain and Enterprise | Quoted |
| Dedicated database, dedicated instance, on-premise, digital pathology, genomics and research tracking (Enterprise) | Quoted |
| WhatsApp and SMS | Passed through at cost plus a small handling fee, or as prepaid credit packs |
| Patient visits above the plan's limit | ₹1 per visit |

| One-time onboarding (excl. GST) | Fee |
|---|---|
| Comply and Solo | Free self-serve; assisted set-up ₹2,999 |
| Lab | ₹14,999: catalogue import, up to 5 analyzer interfaces, training, parallel-run support |
| Chain | From ₹49,999 |
| Enterprise | Quoted |

- Use a subscription-billing service for our own invoices; don't build one.
- A chartered accountant confirms the GST treatment and our invoicing set-up in Phase 0.

### 5.5 Onboarding a lab

The plan decides who does the work: self-serve for Comply and Solo, assisted for Lab, a named onboarding manager for Chain, and a project plan for Enterprise.

1. Contract, DPA, and the lab's registration and waste-authorisation details.
2. Catalogue: start from our **India base catalogue** (common Indian tests mapped to LOINC/UCUM once and reused by every tenant), then import the lab's own test names, prices and rate cards.
3. Signatories: qualifications, council registrations and DSC tokens.
4. Letterheads and report templates.
5. Analyzers: take the inventory, then use Lab Connect drivers from our library. Write a new driver only for a new model.
6. Staff accounts, roles and training (short videos in Hindi and English).
7. A parallel run of 2–4 weeks, and the lab's ISO 15189 verification pack.
8. Go-live outside the fever season (§3.8).

### 5.6 Support when you are one person

- Support levels by plan are in §5.3. For every plan: in-app guides, a help centre, and a WhatsApp support line with set hours.
- A public status page and a ready incident-message template.
- Onboard labs in small batches (one or two a month), so support never swamps development.
- When revenue allows, hire a support and onboarding person first, then an integration engineer (§12.1).

---

## 6. Architecture

### 6.1 Principles

1. **Separate data owners.** Each lab is a data fiduciary and our company is its processor. The future patient super app is a separate data fiduciary, even though our company owns it, and walls keep processor data out of it (§10.1). Data moves from a lab to the app only with a patient consent record, following the ABDM HIP → PHR pattern.
2. **No back doors.** Every client uses the same versioned, consent-gated public APIs. That covers our portals, the phlebotomist app, Clinic-OS, the future super app and partners.
3. **Modular monolith first.** One deployable unit with enforced module boundaries. Extract a module into its own service only when scale or team ownership demands it.
4. **Relational inside, FHIR outside.** The internal data model is built for lab workflows. Every external boundary speaks FHIR R4 with ABDM/NRCeS profiles.
5. **The cloud is the system of record.** Lab Connect owns nothing permanently: it buffers and forwards. A full edge server, added later for large labs only, would own its site's work as §6.4 describes.
6. **Compliance as configuration.** State rule-packs and per-test flags (§4.8).
7. **Multi-tenant from day one.** A tenant is a legal entity (data fiduciary), and sites belong to a tenant. PostgreSQL row-level security acts as a safety net. Each tenant has its own keys for sensitive fields. An Enterprise organisation can hold several tenants, one per legal entity.
8. **Evidence by default.** The audit log is append-only and hash-chained. Signed reports go into write-once (WORM) storage, and every report is hashed.
9. **India-only hosting.** Primary and disaster recovery run in two Indian regions.
10. **Deterministic automation only.** No AI/ML. Every automated step follows explicit rules the lab can read, configure and validate under ISO 15189. That covers delta checks, reflex tests, Westgard rules, autoverification, and patient matching (similarity thresholds plus human review of merges).
11. **Managed before self-run.** One developer can't run infrastructure by hand. Use managed PostgreSQL, containers, storage and messaging providers, and self-host only what has to be (Keycloak).
12. **One product, every plan.** Every plan runs the same build and the same data model. A plan is only a set of entitlements: feature flags plus limits on sites, users, analyzers, collection centres and visits. Even a Solo lab has an organisation, a legal entity and a site, so growing into Chain is a configuration change, not a migration. Compliance features are never behind a plan.
13. **Products are peers.** Lab OS, Clinic-OS and the super app each have their own deployment, database and keys. They talk only through published, versioned contracts and share only versioned libraries (§10, §12.2).
14. **Cell-ready.** No query in the core spans tenants, every request resolves its tenant first, and shared reference data ships as versioned packages. That lets the platform later run as several identical cells of tenants (§6.7).

**Get these right in Phase 0, because they are expensive to change later:**
- the patient identity model, including the rule that Lab OS never links patients across labs (§10.3)
- the practitioner identity model, anchored on HPR ID and council registration (§10.2)
- the data-role, consent and support-access model, including the consent artefact format (§10.3)
- the data walls between our products (§10.1)
- cell readiness: no cross-tenant queries, reference data as packages (§6.7)
- catalog coding
- the tenancy model
- the plan and entitlement model
- FHIR and event contracts
- the audit, signature and hash scheme
- the hosting jurisdiction

### 6.2 Logical layers

```
  Clients: portals + phlebotomist app + Clinic-OS · super app + partners LATER
         │  the same consent-gated FHIR APIs + events for every client
┌────────▼───────────── Platform / Integration ──────────────────────┐
│ API gateway · FHIR R4 facade · event bus · ABDM · NHCX · partners  │
├──────────────── Trust & Compliance (cross-cutting) ────────────────┤
│ consent ledger · policy engine · hash-chained audit · e-sign       │
│ retention rules · statutory reporting · state rule-packs           │
├─────────────────── Lab Core (system of record) ────────────────────┤
│ registration · billing · samples · analyzers · results · reports   │
│ QC/QMS · inventory · logistics · biomedical waste                  │
└────────▲───────────────────────────────────────────────────────────┘
         │  outbound-only link · mTLS · resumable
  Lab Connect in each lab: analyzer drivers · printers · local buffer
```

### 6.3 Deployment: cloud + Lab Connect

```
                               ┌─ Cloud · India region (managed services) ────┐
Lab staff (browser)        ──► │ Lab OS core (modular monolith, multi-tenant) │
Collection centres / B2B   ──► │ Document service: PDF render + e-sign        │
Phlebotomist app (Phase 2) ──► │ Integrations: ABDM · WhatsApp/SMS ·          │
Patient report page        ──► │   payments · eSign · Tally                   │
Clinic-OS (Phase 3)        ──► │ Public API v1 · FHIR R4 · events             │
LATER: super app, partners ──► │ PostgreSQL · WORM storage · audit chain      │
                               └──────────────────────────────────────▲───────┘
                                     outbound only · mTLS · resumable │
                               ┌─ Lab Connect · on a lab PC ──────────▼───────┐
Analyzers (serial/TCP)     ──► │ ASTM/HL7 drivers · host-query cache          │
Label & report printers    ◄── │ print service · DSC signing helper           │
                               │ buffers results and print jobs when offline  │
                               └──────────────────────────────────────────────┘
```

| Tier | For | What runs in the lab | When the internet drops |
|---|---|---|---|
| **Lab Connect** (default, Phase 1) | Most labs | An agent on an existing Windows or Linux PC; no server to buy | Analyzers keep sending results into the buffer, host query uses cached orders, and the front desk uses the downtime kit (§3.9). Everything syncs on reconnect |
| **Edge server** (later, on demand) | Large labs, or hubs with unreliable internet | v1.1's edge node: the same Lab OS build with a "site" profile, local PostgreSQL and two-way sync, on a Linux mini-server with a UPS | The whole lab keeps working, and data syncs on reconnect |

Choices made now keep the edge server possible later without rework: UUIDv7 IDs everywhere, per-site bill series, outbox events, idempotent APIs, and the ownership split in §6.4.

**Hosting options by plan**

| Option | Plans | What it means |
|---|---|---|
| Shared cloud | All | Tenants share the platform; row-level security and per-tenant keys keep their data apart |
| Dedicated database | Enterprise | The tenant's data sits in its own database on the shared platform |
| Dedicated instance | Enterprise | A separate deployment of the same build in an Indian region, upgraded on its own schedule within a support window |
| On-premise | Enterprise, on demand, later | The same build in the customer's data centre, priced to cover the support it needs |

### 6.4 Data ownership and offline behaviour

**With Lab Connect (Phase 1):**
- The cloud owns every record.
- Lab Connect keeps only an encrypted buffer, which it deletes once forwarded, and a cache of pending orders for its analyzers, so host query still works for samples registered before an outage.
- Report authorisation and delivery wait for the connection. A signatory can sign from any PC that has the signing helper and their DSC token.
- Work done on paper during downtime is back-entered with the real times and flagged for review.

**With an edge server (later), ownership splits like this:**

| Owned by the cloud | Owned by each edge server |
|---|---|
| Test catalogue, prices, rate cards | Sample receipt, worklists, aliquots, storage |
| Users, roles, signatory registry | Analyzer results, QC runs |
| Patient master record, consents | Validation, sign-off, report generation |
| B2B accounts; collection-centre orders until handed to a lab | Stock consumption at the site |
| Configuration and state rule-packs | The site's bill series and payments taken at the site |

- **IDs** use UUIDv7, which is time-ordered, can be generated anywhere, and is native in PostgreSQL 18.
- **Bill numbers** come from each site's own GST series, unique per financial year and at most 16 characters, so billing can work offline without collisions.
- **Sync** (edge server only) is store-and-forward over mTLS. Each side keeps an outbox, messages are idempotent, batches can resume, and the protocol stays compatible one version back. DSC-token signing works offline. Aadhaar eSign, WhatsApp and SMS wait in a queue. Patients registered offline are marked provisional and merged centrally later, with an audit trail.
- **Remote clients.** Collection centres, the phlebotomist app, Clinic-OS and the future super app always talk to the cloud, through the public API.

### 6.5 Security baseline

- Staff log in through Keycloak with MFA. Sessions time out on shared lab PCs.
- Access combines roles with purpose-based rules in the policy layer. Emergency ("break-glass") access requires a reason and is reviewed afterwards.
- Our own support reaches a lab's data only through lab-approved support sessions (§5.1).
- TLS 1.2+ everywhere and encryption at rest. Field-level encryption for HIV, genetic and PCPNDT data, with per-tenant keys held in a cloud KMS/HSM in India.
- Automated tests prove tenant isolation on every query path.
- Every view of a sensitive result is audited. Bulk exports need approval and are watermarked.
- Immutable 3-2-1 backups with point-in-time recovery, and a restore drill every quarter.
- Every build produces an SBOM and runs dependency and container scans, plus static and dynamic security testing (SAST/DAST). A CERT-In-empanelled auditor runs a yearly audit and penetration test (VAPT).
- Incident runbook:
  - Tell CERT-In within 6 h.
  - Tell the affected labs at once, so each can tell the DPDP Board and its patients without delay.
  - Help each lab send the Board its detailed report within 72 h.
- Clocks sync to NIC/NPL time servers. ICT logs stay 180 days in India; personal-data access logs are kept at least 1 year.
- **Lab Connect:**
  - runs as a restricted service with no inbound ports
  - takes signed, staged auto-updates
  - wipes its encrypted buffer once data is forwarded
  - uses a per-device certificate that the lab admin can revoke
- **Edge servers (later):** full-disk encryption, a locked-down operating system, remote management, and no local admin rights for staff.

### 6.6 Non-functional targets (proposed; confirm in Phase 0)

| Target | Proposed value |
|---|---|
| Cloud availability | 99.9% per month; a contractual SLA only on Enterprise |
| Internet outage at a lab | Analyzers and printing keep working through Lab Connect, and the desk uses the downtime kit. Full offline operation needs the edge-server tier |
| Cloud data-loss limit (RPO) / recovery time (RTO) | ≤ 5 min / ≤ 4 h, by failing over to the DR region |
| Lab Connect buffer | At least 72 h of analyzer results, with nothing lost on reconnect |
| Barcode scan to screen | < 500 ms over the internet |
| Render and sign one report | < 5 s; a batch of 100 in under 2 min |
| Capacity before splitting out services | About 200 labs and 50,000 samples a day across the platform; beyond that, follow the scaling path in §6.7 |

### 6.7 Scaling and long-term maintainability

Lab OS must stay fast as labs join, and stay easy to change as the product family grows. The modular monolith (§6.1) is the right start. It grows in this order, and each step happens only when measurements call for it:

| Step | What changes | When |
|---|---|---|
| 1. Scale up | A larger database, read replicas for reports and MIS, and the high-volume tables (results, audit events, outbox) partitioned by month | First, as volume grows |
| 2. Split out the heavy parts | PDF rendering and signing, the Lab Connect gateway (many long-lived connections), notifications and integrations, and analytics (moved into a warehouse) run as separate services built from the same codebase. The clinical core stays one unit | When one of them starts to limit the rest |
| 3. Cells | Several identical copies of the platform, each serving a group of tenants, with a small directory that routes each tenant to its cell. Capacity grows by adding cells, and an outage touches only one cell. An Enterprise dedicated instance (§6.3) is a cell with one tenant | Beyond about 200 labs, or for the first dedicated instance |

**Rules that keep cells possible (from Phase 0)**
- No query in the core spans tenants. Row-level security and one schema per module already push this way.
- Every API call and every Lab Connect device resolves its tenant first, so routing to a cell is one lookup.
- Shared reference data (the India base catalogue, the analyzer driver library, rule-packs, code maps) is published as versioned packages that each cell imports, not read live from a central database.
- Truly global functions (the tenant directory, our own subscription billing, public report verification) live in a small separate service.

**Rules that keep the product maintainable**
- One version for every tenant. Differences between labs live in configuration, rule-packs and flags, never in per-tenant code or forks.
- Contracts are the only coupling between modules and between products, and each contract is versioned with a deprecation window (§12.2).
- Java LTS releases, ADRs, validation as code and record/replay tests (§12.2) keep a system built by one person understandable to the people who join later.
- Module boundaries let a future hire own a module, or let a module become its own service, without a rewrite.

---

## 7. Technology stack

The stack is the one you confirmed in v1.1 and v1.2: Kotlin on the JVM for the backend and Lab Connect, TypeScript + React for the web, and native Kotlin for Android.

### 7.1 Why Kotlin on the JVM

- **One language for one developer.** The server, Lab Connect and the Android app are all Kotlin. Only the web UI is TypeScript, which you already use.
- **The best health-IT libraries are on the JVM.**
  - HAPI FHIR is the reference FHIR library and validator, so ABDM profile checks can run in CI.
  - HAPI HL7v2, EU DSS (signed PDFs that stay verifiable long term) and Keycloak are all JVM-native.
  - NHA's own ABDM wrapper for HIP/HIU flows is a Spring Boot application.
- **It stays maintainable as the product grows.**
  - Static types, null-safety and sealed classes let the compiler check the sample and report lifecycles as state machines.
  - Spring Modulith fails the build if one module reaches into another's internals.
- **It scales.** Stateless JVM services scale horizontally, and virtual threads handle thousands of simultaneous API and Lab Connect connections.
- **It is stable enough for a validated system.** ISO 15189 requires re-verification after every platform upgrade. Java's long-term-support (LTS) releases and Spring's long support windows mean far fewer forced upgrades than fast-moving ecosystems.
- **It is easy to hire for in India** when you add people. Java has the largest enterprise talent pool and Kotlin is the Android standard.
- **Code is shared from the analyzer bench to the phone.**
  - Lab Connect shares the ASTM/HL7 parsers and models with the server, and a future edge server runs the same build as the cloud.
  - The Android app shares a Kotlin module that the patient super app will reuse.

### 7.2 Options considered and rejected

| Option | Why not |
|---|---|
| TypeScript/Node for the backend | Your usual stack and the fastest start for you, but weaker for the core: types disappear at runtime, npm churn widens the supply-chain attack surface, and HL7/FHIR/signing libraries are thinner. Reconfirmed in v1.2 |
| Go | Great for small agents but thin for a large domain model. It would also force a second copy of the lab logic in the agent |
| Python | Too loose for the transactional core, and with AI/ML out of scope there's no need for a second backend language |
| C#/.NET | Technically solid, but its health-IT ecosystem and talent pool in India are smaller than the JVM's |
| Flutter / React Native | You know Flutter, but native Kotlin gives smaller APKs on low-end phones, better camera, scanner and offline handling, and code shared with the backend. Reconfirmed in v1.2 (native apps). iOS can come later through Compose Multiplatform |
| A full edge server in every lab from day one (v1.1) | Too much hardware cost for small SaaS customers, and too much sync work for one developer. Kept as a later tier (§6.3) |

### 7.3 Stack by layer

| Layer | Choice | Notes |
|---|---|---|
| Language and runtime | Kotlin on the current Java LTS (Temurin or Corretto) | Java code can be mixed in freely |
| Framework | Spring Boot + Spring Modulith, Spring Security | Module boundaries checked in tests; built-in event publication registry (outbox) |
| Build and repository | Gradle (Kotlin DSL) multi-module; one monorepo, with a pnpm workspace for the web apps | Shared API contracts generated in CI |
| Database | Managed PostgreSQL (+ pg_trgm), Flyway, jOOQ | UUIDv7 IDs; row-level security as a tenancy safety net |
| Events | Transactional outbox; webhooks in a CloudEvents envelope for outside consumers and our other products (Phase 3) | Add Kafka only if volume ever demands it |
| Jobs and timers | A scheduler backed by PostgreSQL | Turnaround-time alarms, retries, deliveries |
| Health standards | HAPI FHIR (models + validator with ABDM/NRCeS profiles), HAPI HL7v2, an in-house ASTM parser | The ASTM parser is shared with Lab Connect |
| Documents | HTML templates rendered by headless Chromium, then signed with EU DSS (PAdES-B-LTA) | Indian scripts render correctly with Noto fonts; signatures stay verifiable long term |
| Signing | Class 3 DSC on USB tokens through the Lab Connect signing helper (PKCS#11, batch signing); Aadhaar eSign through a licensed provider for low-volume signers | The server prepares the document and embeds the signature; the private key never leaves the token |
| Identity and access | Keycloak (one container; staff single sign-on with MFA; a patient realm in Phase 3; enterprise SSO through SAML/OIDC brokering) plus the policy layer | Access decided by purpose |
| Plans and entitlements | An entitlement service in the `saas` module: feature flags plus limits, checked in one place by the API and the UI | Upgrades apply at once; no code checks a plan's name directly |
| Web | React + TypeScript (Vite single-page app), TanStack Query/Table, API clients generated from OpenAPI | Front desk built for keyboard and barcode-scanner use |
| Android | Kotlin, Jetpack Compose, a shared Kotlin module (Ktor, SQLDelight, kotlinx.serialization) | Offline-first; becomes KMP when iOS arrives; the patient super app reuses it |
| Lab Connect | Kotlin/JVM service packaged with jpackage and run as a Windows service or systemd unit, jSerialComm for RS-232, TCP sockets, ZPL/TSPL label printing, an encrypted SQLite buffer | Signed auto-updates, staged lab by lab; serial-to-Ethernet converters optional |
| Edge server (later) | The same Lab OS build with a "site" profile and local PostgreSQL, on a Linux mini-server with a UPS | Only for labs that need full offline operation |
| Infrastructure | Docker; a managed container service and managed PostgreSQL in an Indian region; OpenTofu; S3-compatible storage with object lock | Disaster recovery in a second Indian region |
| Observability | OpenTelemetry; logs, metrics and traces kept in the Indian region (managed cloud monitoring or a Grafana stack) | Log retention follows CERT-In and DPDP |
| CI/CD and testing | GitHub Actions or GitLab CI; CycloneDX SBOM; JUnit 5/Kotest, Testcontainers, contract tests (including consumer-driven tests from Clinic-OS), analyzer record/replay, Playwright | Every release produces a validation report |

---

## 8. Module map

Each module is a Spring Modulith application module. Modules talk to each other only through public interfaces and events. Phases refer to §9, and §5.3 shows which plans include each feature.

| Module | Responsibility | Phase |
|---|---|---|
| `platform` | Tenancy and sites, configuration, state rule-packs, audit chain, policy layer, retention engine, notifications, files, users and roles, staff registry (council and NCAHP registrations) | 0–1 |
| `saas` | Plans, entitlements and limits, usage metering, upgrades and downgrades, tenant onboarding, support sessions, tenant export and exit | 1 (basic), 2 |
| `identity` | Patient master index for each tenant (never linked across labs), fuzzy matching and merges, ABHA linkage, family and guardian relationships; practitioner index anchored on HPR ID and council registration, for referring and ordering doctors | 1a–1 |
| `consent` | Multilingual notices, consent ledger by purpose, consent artefacts for sharing with doctors and the super app (modelled on ABDM's), withdrawal, rights requests, breach register | 1a |
| `catalog` | The India base catalogue and each tenant's catalogue: tests, panels and packages, LOINC/UCUM/SNOMED codes, specimen and stability rules, versioned reference ranges and formulas, turnaround times, per-test compliance flags | 1 |
| `pricing` | Rate cards (walk-in, CGHS/ECHS, corporate, B2B, camp), discounts with approval, state price caps | 1 |
| `orders` | Visits, test orders, prescription capture, bookings, B2B orders, electronic orders from connected clinic systems, send-outs | 1 (clinic orders: 3) |
| `billing` | Bill of Supply and tax invoice, per-site series, payments (UPI, card, cash cap), advances and dues, refunds, credit accounts, day-end close, Tally export | 1 (Tally: 2) |
| `specimen` | Barcodes and labels, collection, accessioning, rejection and recollection, aliquots, storage and retrieval, disposal | 1 |
| `instruments` | Analyzer registry, ASTM/HL7 drivers, host query, result import, interface validation | 1 |
| `connect` | The Lab Connect agent: device registration, buffering, printing, signing helper, updates | 1 |
| `results` | Entry, calculations, reference ranges, flags, delta checks, reflex rules, critical values with call log, technical validation; rule-based autoverification later | 1 (autoverification: 3) |
| `reporting` | Templates, signatory engine, e-signature, amendments and versions, QR verification, delivery orchestration | 1 |
| `quality` | Internal QC (Levey-Jennings, Westgard), LIS verification, external quality schemes, documents, corrective actions, equipment, competency, quality indicators, risk register, audits, complaints | 1 (IQC, LIS verification), 2 |
| `partners` | Collection centres, franchises, B2B and corporate accounts, camps, contracts, franchise payouts, clinic connections (Clinic-OS and other clinic systems), field-sales CRM (no doctor commissions) | 2–3 |
| `logistics` | Home-collection slots, phlebotomist and rider assignment and routing, sample transit and manifests, temperature logs, hub-and-spoke routing and inter-lab transfers | 2–3 |
| `inventory` | Items, lots and expiry, stock movements, reagent cost per test, procurement, vendors, reagent-rental contracts, multi-site transfers, cold chain | 2–3 |
| `statutory` | Ni-kshay, IDSP/IHIP and state notifications, PCPNDT forms and monthly report, biomedical waste register, monthly record and Form IV | 2 |
| `finance` | Expenses, receivables, partner payouts, cost per test, site P&L, accounting export | 2–3 |
| `engagement` | Lab-branded booking page and patient portal, consented reminders, feedback; a lab-branded patient app later | 2–4 |
| `microbiology` | Culture workflow, organism identification, antibiotic sensitivity testing (AST), WHONET export, antibiograms | 2 |
| `integration` | ABDM (HIP now, HIU later), WhatsApp/SMS/email, payment gateway, eSign/DSC, Tally, FHIR order intake and result return for clinic systems, NHCX later, webhooks | 1–3 |
| `histopathology` | Histopathology and cytology: grossing, cassettes, blocks, slides, special stains/IHC, frozen sections, Pap smears and FNAC, synoptic reports, block and slide loans | 3 |
| `molecular` | PCR run set-up, plate layouts, controls, Ct values, viral loads, kit lots | 3 |
| `enterprise` | SSO, custom roles, several legal entities per organisation, API keys, sandbox tenants, dedicated-hosting tools | 3–4 |
| `radiology` | Radiology reporting: worklists, templates for USG, X-ray, CT and MRI, signing, PCPNDT Form F for ultrasound | 4 |
| `digipath` | Digital pathology: whole-slide image storage, viewing and sharing, with no AI | Later |
| `genomics` | Genomics workflows: sample and run tracking, report sign-off, PCPNDT checks, with no AI | Later |
| `analytics` | Operational MIS and dashboards, central MIS for chains, data warehouse for Enterprise | 1, 3, 4 |

---

## 9. Roadmap

### 9.1 Timeline

| Phase | Window | Outcome |
|---|---|---|
| 0: Foundations | Nov 2026–Jan 2027 | Pilot lab signed, data roles and DPA agreed, base catalogue mapped, plan prices tested with labs, skeleton running in staging |
| 1a: Privacy kit | Feb–Apr 2027 | The pilot lab is DPDP-ready before 13 May 2027. The **Comply** plan goes on sale for labs that keep their current LIS |
| 1: Core LIS (MVP) | May–Nov 2027 build, Dec 2027 parallel run | The pilot lab goes live in Jan 2028, after the fever season. **Solo** and **Lab** go on sale from Feb 2028 |
| 2: SaaS launch and network | Feb–Dec 2028 | 5–10 paying labs. The Lab plan is complete (quality system, home collection, B2B, statutory reporting, ABDM, microbiology), and **Chain** basics arrive |
| 3: Platform and chains | 2029 | The Chain plan is complete. **Enterprise** foundations: public API v1, SSO, HIS integration, the edge server. Histopathology, cytology, molecular diagnostics and autoverification. Orders from Clinic-OS and Hospitals-OS |
| 4: Enterprise | 2030 | Dedicated hosting, several legal entities, the data warehouse, radiology reporting, a lab-branded patient app, and 24×7 support under contract |
| Later | From 2030, as the team grows | Patient super app; digital pathology and genomics (no AI); research tracking; on-premise installs on demand |

**When each plan can be sold**

| Plan | First sale | Feature-complete |
|---|---|---|
| Comply | Apr 2027 | Apr 2027 |
| Solo | Feb 2028 | Mid 2028 |
| Lab | Feb 2028 | Dec 2028 |
| Chain | Late 2028, with several collection centres and franchise basics | End 2029, with several processing sites, hub-and-spoke routing, multi-site stock and finance, and central MIS |
| Enterprise | 2029, with one design-partner customer | 2030 onwards |

These windows assume one developer working close to full time with AI coding tools, plus the part-time advisers in §12.1. If Lab OS shares your time with other products, stretch them. Every feature in §5.3 is on this path: with one developer the full catalogue lands around 2030, and each hire in §12.1 pulls it forward. The MVP stays as narrow as in v1.2.

### 9.2 Phase 0: Foundations (Nov 2026–Jan 2027)

**Deliverables**
- A signed design-partner agreement with one pilot lab in Delhi NCR, plus a backup lab. The pilot gets low-cost use in return for time from its pathologist, quality manager and front desk
- At least a week of shadowing at the pilot lab across all shifts and departments, using §3 as the checklist, then event-storming workshops on the sample journey with the staff
- Lawyer sign-off on the compliance matrix, the data roles, the DPA template, the privacy-notice templates, the PCPNDT/HIV flows and the retention basis (§4.7)
- The India base catalogue: common tests mapped to LOINC/UCUM and reviewed by the pathologist, highest-volume tests first
- Analyzer inventory at the pilot lab (make, model, port, protocol, daily volume), plus interface documents from the vendors
- A data profile of the pilot's current system, if there is one, for migration
- Plan and price interviews with 10–15 labs of different sizes (solo, single lab, chain), to test §5.2–5.4
- A skeleton in staging:
  - monorepo
  - CI/CD with SBOM
  - infrastructure as code
  - Keycloak
  - tenancy and row-level security
  - audit chain
  - module boundaries
  - design system
- ADR-001 to ADR-008 and ADR-016 to ADR-021 written (§15), and the Phase 1 backlog estimated. ADR-009 to ADR-015 come from the implementation guide

**Exit criteria**
- Counsel has signed off the compliance matrix and the DPA template
- The hard-to-reverse decisions in §6.1 are recorded as ADRs
- The base catalogue covers at least 95% of the pilot lab's test volume over the last year
- Every merge to the main branch deploys the skeleton to staging automatically

### 9.3 Release 1a: Privacy kit (Feb–Apr 2027)

**Deliverables**
- Multilingual notices, starting with English and Hindi
- Consent capture at registration, on a tablet, the web, or a QR code the patient scans
- Consent purposes and an artefact format that also cover sharing with doctors and the future super app (§10.3), even before those are used
- A rights-request workflow with SLA tracking
- A breach runbook covering CERT-In within 6 h and the DPDP Board and patients
- Records of processing
- It works on its own next to any existing LIS, with tenants set up by us, so it can be sold before the full product exists. It also lays down the `identity` and `consent` modules

**Exit criteria**
- Consent is captured for 100% of registrations at the pilot lab
- A tabletop breach drill has been completed
- At least one rights request has been handled end to end
- At least one lab besides the pilot uses the kit (target: three)

### 9.4 Phase 1: Core LIS for the pilot lab (May–Dec 2027)

**Deliverables**
- **Front desk:**
  - registration (patient index, optional ABHA)
  - billing (Bill of Supply, rate cards, approvals, UPI QR, cash cap, advances and dues, day-end close)
  - barcode labels
- **Sample processing:**
  - accessioning, rejection and recollection, worklists
  - Lab Connect with drivers for the pilot's highest-volume analyzers, plus manual entry
  - calculations, versioned reference ranges, delta checks
  - critical-value call log
- **Reports:**
  - two-level validation
  - signatory engine
  - report templates rendered with Chromium, PAdES signing through the DSC helper, QR verification
  - amended reports
- **Delivery:** WhatsApp, DLT-registered SMS and email, and a patient report page behind a DOB/OTP check
- **Quality:** internal QC (Levey-Jennings charts, Westgard rules), NABL symbol control, the six-monthly LIS verification report, basic MIS
- **SaaS basics:** tenant setup by us, support sessions, tenant export
- **Go-live:** the downtime kit, migration of history, a parallel run with the old system, and the ISO 15189 validation pack

**Exit criteria**
- A parallel run of at least 4 weeks with no unexplained differences in results, flags or report content
- Interfaced analyzers cover at least 90% of the pilot's test volume
- Downtime drill passed: internet cut for a full shift, analyzer results buffered and forwarded, and the downtime work back-entered cleanly
- Restore drill meets the RPO/RTO targets in §6.6
- Penetration test (VAPT) by a CERT-In-empanelled auditor with no open high or critical findings
- The validation pack is approved by the pilot lab's quality manager and pathologist

### 9.5 Phase 2: SaaS launch and network (Feb–Dec 2028)

**Deliverables, in priority order** (the last items may slip into Phase 3):
1. **Self-serve SaaS:** tenant onboarding tools, plans and usage metering, and our subscription billing
2. **Network:** a portal for collection centres and B2B clients, with manifests and turnaround-time tracking
3. **Statutory reporting:** Ni-kshay, IDSP/IHIP and state notifiable diseases; the biomedical waste register, monthly record and Form IV; PCPNDT and HIV workflows if applicable
4. **Home collection:** booking by call centre or WhatsApp, slots, routing, and the phlebotomist Android app (offline, GPS, tube scanning, temperature, UPI)
5. **Quality system:** external quality schemes, documents, corrective actions, equipment, competency, quality indicators, risk register
6. **Inventory and procurement**
7. **Integrations:** ABDM M1/M2 certification, then Tally
8. **Microbiology**, and more analyzer drivers as customers need them
9. **Chain basics:** several collection centres per lab, franchise contracts and payouts, cross-site dashboards
10. **Engagement and finance:** the lab-branded booking page and patient portal, consented reminders, expenses, receivables and payouts

**Exit criteria**
- 5–10 paying labs, onboarded in small batches
- ABDM HIP is live in production
- At least one lab has a full month of system-generated statutory reports
- An accredited customer has produced its NABL assessment evidence from Lab OS
- At least one lab runs all its home collections through the app
- The first Chain customer runs at least five collection centres on Lab OS

### 9.6 Phase 3: Platform and chains (2029)

**Deliverables**
- **Chain plan complete:** several processing sites, hub-and-spoke routing and inter-lab transfers, multi-site stock and finance, central MIS and branch comparison
- **Public platform:** public API v1 frozen, with documentation and contract tests; a patient OAuth realm; webhooks for outside consumers
- **Clinic-OS and other clinic systems:** tenant connections between clinics and labs, electronic orders, status events, critical-value notices and results through the public API. Clinic-OS is its first outside consumer, and its contract tests run in our CI (§10.2). Hospitals-OS follows on the same API
- **Enterprise foundations:** SSO, custom roles, HIS/EMR integration (HL7 v2 and FHIR), sandbox tenants
- **Portals:** doctor and corporate portals, where corporates see fitness summaries only
- **Partners:** a partner/aggregator API, readiness for NHCX cashless claims, and the field-sales CRM
- **Departments:** histopathology and cytology, and molecular diagnostics
- **Automation:** a rule-based autoverification engine (rules configured by the lab, no ML, checked against the CDSCO guidance)
- **The edge-server tier** for labs that need full offline operation
- Significant Data Fiduciary tooling (DPIA, DPO dashboard), only if a tenant or the super app is named an SDF

**Exit criteria**
- A new test tenant can be onboarded in under a day
- A client built like an outside partner completes the booking-to-report flow using only public APIs
- Clinic-OS ordering and results run in production for at least one clinic
- A Chain customer runs at least three processing sites with hub-and-spoke routing

### 9.7 Phase 4: Enterprise (2030)

**Deliverables**
- Dedicated database and dedicated instance options (§6.3)
- Several legal entities per organisation, with group dashboards
- The data warehouse and custom reports
- Radiology reporting, with PCPNDT Form F for ultrasound and AERB details on file
- A lab-branded patient app (Android first) for Chain and Enterprise customers
- 24×7 support under a contractual SLA, once at least three people share on-call (§12.1)

**Exit criteria**
- One Enterprise customer is live under its SLA
- A dedicated instance has been upgraded, and restored in a drill, without data loss

### 9.8 Later (from 2030, as the team grows)

- The patient super app (§10.3)
- Digital pathology and genomics, as non-AI workflows only
- Clinical-trial and research sample tracking
- On-premise installs for Enterprise customers who insist, priced to cover their support
- AI/ML stays out of scope. Bringing it in requires a new ADR, plus a CDSCO assessment if the feature interprets results
- Optional: government PPP tenders

---

## 10. Clinic-OS and the patient super app

Lab OS is one product in a family that our company owns:
- **Clinic-OS**, our clinic software. Doctors in it order tests from labs on Lab OS and get the results back (Phase 3).
- **A patient super app**, launched later. Patients book tests, see reports from all their labs, and manage their family's health records.

Each is a separate product. This section sets out how they stay apart and how they connect. Every hook is built now, and our own clients use it first.

### 10.1 One company, separate data

| Product | Data fiduciary | Our company's role |
|---|---|---|
| Lab OS | Each lab | Processor |
| Clinic-OS | Each clinic | Processor |
| Patient super app | Our company | Fiduciary |

Owning all three makes the walls between them more important, not less. Data we hold as a lab's or clinic's processor is never used for the super app's own purposes, including to pre-fill a patient's profile. Breaking this would breach every DPA we sign and give labs a reason not to trust us.

- **Separate cloud accounts, databases and encryption keys** for each product.
- **No shared data warehouse** joins one product's data with another's. Analytics across products use only consented or anonymised data.
- **Staff access is split.** People working on the super app have no route into lab or clinic tenants. Our support reaches tenant data only through support sessions (§5.1).
- **The super app sees lab and clinic data only with the patient's consent,** exactly as a third-party app would.
- **Room for a separate legal entity.** The design lets the super app move into its own subsidiary. If it is ever named a Significant Data Fiduciary, those duties then stay with it. The lawyer advises before launch (§14).

### 10.2 Clinic-OS and other clinic systems

**Peers, not one system.** Clinic-OS talks to Lab OS only through the public API, as any other clinic or hospital system would. There is no shared database and no internal shortcut. So any clinic system can integrate the same way, either product can change inside without breaking the other, and each is free to use its own stack.

**Tenant connections.** A clinic tenant and a lab tenant are linked by an explicit connection that either side can end, for example "Clinic X sends orders to Lab Y". It records the commercial terms (walk-in or B2B rates), the tests that can be ordered and where results go. A clinic can connect to several labs, and the patient chooses the lab for each order.

**The order loop**

```
Clinic-OS: doctor orders ──FHIR ServiceRequest──► Lab OS: order reaches the connected lab
                                                    │ patient matched in that lab's own index
                                                    │ (ABHA if present, else demographics + review)
Clinic-OS ◄── status events: collected · partly resulted · final · amended · critical ──┘
Clinic-OS ◄── DiagnosticReport + signed PDF, linked to the original order and consultation
```

- **Doctors' identity.** Both products recognise a doctor by their HPR ID (ABDM's Health Professional Registry) plus their council registration. Each product keeps its own practitioner record and links through that ID, not through a shared user table.
- **Critical values** go to the ordering doctor's system electronically, in addition to the phone call and call log, which stay mandatory (§3.5).
- **Cumulative results** reach the doctor only from labs the patient has agreed to share with that doctor.
- **Contract tests across products.** What Clinic-OS expects of the Lab OS API runs as automated consumer-driven contract tests in Lab OS's CI, so a change that would break Clinic-OS fails the build.
- **Guardrails.** No commissions or referral payouts, no report that ranks doctors by revenue, and the patient chooses the lab (§4.3). The PCPNDT fetal-sex block and the release policy for HIV and other sensitive tests apply on every doctor interface.

### 10.3 The patient super app (later)

**Hooks built now**

| Hook | Used now by |
|---|---|
| Patient identity, family links, OTP login | Front desk, patient report page |
| Consent ledger and consent artefacts, with purposes for sharing with doctors and with the super app | Registration, from Release 1a |
| Practitioner identity (HPR ID plus council registration) | Referring doctors now; Clinic-OS orders in Phase 3 |
| Public API v1 (OpenAPI) + FHIR R4 endpoints | Our portals, then Clinic-OS and Hospitals-OS in Phase 3, all using the contract the app will use |
| Domain events (collected → received → validated → reported → amended) | WhatsApp/SMS status updates; push notifications later |
| Catalogue, prices, pincode coverage, slot capacity, booking API | Call-centre and WhatsApp booking |
| Lab directory: each lab's profile, services, hours, accreditation and coverage | Each lab's own booking page |
| Payment service | UPI links and QR codes at the desk and during home collection; in-app payments later |
| Signed PDF + LOINC-coded results + verification endpoint | Every report |
| ABDM HIP | Any personal health record app, including our future one, can fetch reports with the patient's consent |
| Shared Kotlin module (models, API client, offline sync) | The phlebotomist app first; the super app reuses it |

**How the app reaches lab data.** Two routes share one consent mechanism:
- **ABDM:** the lab acts as a Health Information Provider and the app as a PHR app. This route also covers labs that do not use Lab OS.
- **Direct:** for labs on Lab OS that chose to be listed, the patient grants the app a consent artefact, and Lab OS checks it before serving data through the public API. The artefact follows ABDM's model (purpose, data types, date range, expiry, revocation), so Lab OS runs one consent engine, not two.

**Linking a patient across labs.** Lab OS keeps one patient record per lab and never links patients across labs. The super app, as the fiduciary, does the linking with the patient's help: through ABHA, or by the patient proving to each lab who they are (OTP plus date of birth), backed by a consent record.

**Rules**
- Nothing in the core is specific to the super app. The app gets no special access, so building it never requires rewriting the core.
- The app reaches lab data only through patient consent, exactly as a third-party app would.
- Each lab chooses whether it is listed in the super app. A lab that opts out stays invisible to the app, except through the patient's own ABDM consent.
- Listing is open to labs on every plan.
- The app's view across labs is built only from each patient's consented records, never from our access as a processor.

**One patient app codebase.** The lab-branded patient app (Phase 4) and the super app share one codebase with two modes:
- **Lab-branded:** a single lab, where the lab is the fiduciary and we are its processor
- **Super app:** many labs, where our company is the fiduciary

They ship under different names and legal set-ups, so the screens are built once.

**When the app starts**
- **Reuse:**
  - public API v1
  - the patient OAuth realm
  - the consent ledger
  - events and webhooks
  - the shared Kotlin module, made multiplatform for iOS
  - design tokens
- **Decide then:**
  - how mini-apps are hosted (native modules or web mini-apps)
  - when to add iOS
  - which consumer features to offer
  - how bookings are routed between listed labs
- **Compliance to add then:**
  - e-commerce marketplace duties: the lab's (seller's) details, a grievance officer, a self-audit for dark patterns
  - split settlements to labs through an RBI-authorised payment aggregator
  - telemedicine rules, if it offers consultations
  - Play Store health-app declarations
  - IRDAI/RBI rules for insurance or wallets
  - DPDP children's-data rules for family profiles

---

## 11. India-specific design rules

- **Identity.**
  - Problems to expect:
    - one mobile number often covers a whole family
    - many people have single names
    - spellings vary across scripts
    - dates of birth are often unknown ("45Y")
  - Use a master patient index with fuzzy matching (pg_trgm plus names normalised across scripts), with ABHA as an optional anchor.
  - Never use the mobile number as a key.
  - Never link one patient across labs inside Lab OS. Each lab keeps its own index (§10.3).
  - Identify doctors by HPR ID plus council registration, not by name alone (§10.2).
- **Connectivity and power.** Labs must keep working through outages. Lab Connect buffers analyzers and printing, the downtime kit covers the desk (§3.9), every lab has two internet links, and labs that need full offline operation get the edge server later. Keep immutable backups and rehearse restores; the AIIMS ransomware attack in 2022 is the reference case.
- **Analyzers.**
  - The problem: mixed fleets speak ASTM or HL7 v2, often over RS-232. Typical brands are Sysmex, Mindray, Roche, Abbott, Beckman, Siemens, Erba-Transasia, Agappe and Molbio Truenat.
  - The approach: serial-to-Ethernet converters, a driver library and record/replay tests. Each driver is written once and reused by every tenant, which makes the library a core SaaS asset.
  - Mirth Connect is commercial-only from v4.6, so don't plan around a free integration engine.
- **Test catalogue.**
  - Map local test names to LOINC, UCUM and SNOMED CT; SNOMED CT is free in India through NRCeS.
  - Keep one India base catalogue for all tenants, and map each lab's own names onto it.
  - Support reference ranges by age, sex and pregnancy trimester.
  - This mapping is what later makes trends across labs possible.
- **Signatory engine.**
  - Map each signatory's qualification to the departments they may sign for.
  - Check their state medical council registration.
  - Revoke signing rights automatically when someone leaves or dies.
  - Require a personal e-signature (DSC through the Lab Connect helper, or Aadhaar eSign), with batch approval so a pathologist can sign hundreds a day.
  - Record evidence of presence (an on-site network or device), with the exact rule set per state rule-pack.
  - Never put signature images in templates.
- **Referral economy.** Support legitimate B2B and franchise payouts. Record the referring doctor only for report copies and service analytics. No per-doctor commissions. Doctors' systems may order tests but never steer the patient to a lab for money (§10.2).
- **Fake reports.** Put a QR code on every report that links to a public verification page backed by the stored hash.
- **Delivery.** WhatsApp is the main channel. Send a secure link protected by a DOB/OTP check, never a bare PDF, and record the patient's consent for the channel.
- **Language.** The English report is the legal record. Add a patient summary in the local language, built from pre-translated templates that a person has reviewed (no machine translation), using Noto fonts and Chromium rendering.
- **Rate cards.** Walk-in, CGHS/ECHS, corporate, B2B transfer price and camp rates. State price caps live in rule-packs.
- **Corporate checkups.** The employer sees only the fitness outcome. HIV status and raw values never go to employers.
- **Local conventions.** Units such as "lakhs/cumm", pre-printed letterhead, part payments and fever-season surges are covered in §3.8.

---

## 12. Working solo: people and ways of working

### 12.1 People

| Role | Who | When |
|---|---|---|
| Product, architecture, all code, first-line support | You | Throughout |
| Pathologist adviser: clinical sign-off, catalogue review, report templates | The pilot lab's pathologist, part-time | From Phase 0 |
| Quality adviser: NABL, validation packs | The pilot lab's quality manager or a NABL consultant, part-time | From Phase 0 |
| Pilot users: front desk, phlebotomy, technologists | Pilot lab staff | Shadowing, testing, parallel run |
| Healthcare/tech lawyer | External | Phase 0, then before each launch |
| Chartered accountant (GST, pricing, our own accounts) | External | Phase 0 and Phase 2 |
| CERT-In-empanelled auditor | External | Before go-live, then yearly |
| Analyzer vendors' service engineers | Vendors | For each new driver |
| First hire: support and onboarding | Hire when revenue allows | Phase 2 |
| Integration engineer | Hire | Phase 2–3 |
| One or two developers and a QA/validation engineer, for the Chain and Enterprise features | Hires | Phase 3 |
| Enough people for a 24×7 on-call rota (at least three) | Hires | Before the first Enterprise SLA |

v1.1's warning still holds: teams most often regret skipping integration and validation work. Working solo, protect time for both. Don't sign an Enterprise SLA until at least three people share on-call.

### 12.2 Engineering rules

1. Modules talk to each other only through public interfaces and events, and tests enforce this.
2. Every architectural decision gets an ADR in `docs/adr/`, so future developers (including a future you) know *why*.
3. Contracts come first. OpenAPI is used internally and FHIR profiles externally. Both are validated in CI, versioned, and given deprecation windows.
4. **Validation as code.** Every requirement has an ID that links it to automated tests. Each release generates a traceability matrix and test evidence automatically, which serves as ISO 15189 change control and NABL audit evidence.
5. Record real analyzer traffic once, then replay it in CI on every driver change.
6. Lab Connect releases go to the pilot lab first. The agent protocol stays compatible one version back.
7. Compliance lives in configuration: state rule-packs and per-test flags. Never write `if state == "MH"` in code.
8. Use Java LTS releases only. Generate an SBOM and scan dependencies on every build. Have a CERT-In-empanelled audit every year.
9. Automate everything you would otherwise do by hand (deployments, infrastructure, validation reports, tenant setup), because there is no one else to do it.
10. AI coding tools may help write the code, but every change still passes the same tests, review checklist and validation evidence. The product itself contains no AI/ML.
11. Our products integrate only through published, versioned contracts (OpenAPI, FHIR profiles, CloudEvents), never through each other's databases. Consumer-driven contract tests from Clinic-OS run in Lab OS's CI.
12. Code shared across products is versioned libraries, which each product upgrades on its own schedule: auth integration, the audit format, tenancy helpers, FHIR/ABDM models, the design system and the shared Kotlin module.
13. No query in the core spans tenants, and shared reference data ships as versioned packages (§6.7).

### 12.3 Definition of done

- Linked to a requirement ID, with automated tests passing (unit, integration, contract, tenant isolation)
- Permissions and purpose rules defined, and audit events emitted
- Personal-data impact noted: new data, new purpose, retention
- Strings externalised for translation, and the UI accessible
- API, FHIR and event contract changes versioned, documented and passing the consumer contract tests
- Docs and runbooks updated, and an ADR written if a decision was made

### 12.4 Release and validation process

- **Environments:** dev → staging → pilot lab → all labs.
- **Cloud releases:** weekly, behind feature flags. All tenants run the same version.
- **Changes that affect results or reports** (calculations, reference ranges, report layout, signing) ship switched off for each tenant. Each lab's quality manager reviews the release notes and validation report, then switches them on. This is how ISO 15189 change control works in SaaS.
- **Lab Connect releases:** monthly, rolled out in stages starting with the pilot lab, with automatic rollback.
- **Every release** publishes release notes and a validation report (traceability matrix plus evidence).
- **Quarterly:** restore drill, downtime drill and access review.
- **Yearly:** CERT-In-empanelled audit, and a DPIA if we are ever named a Significant Data Fiduciary.

---

## 13. Risks and mitigations

| Risk | Mitigation |
|---|---|
| One developer: limited bandwidth, illness, burnout, or time pulled away by other products | Narrow MVP, managed services, ADRs and runbooks, automation, onboarding in batches. Hire support first when revenue allows. Every customer can export its data at any time |
| The pilot lab loses interest or capacity | A written design-partner agreement with time commitments, and a backup lab |
| Analyzer integration takes longer than planned | Inventory in Phase 0; start with the highest-volume analyzers; record/replay harness; serial-to-Ethernet converters; involve vendors early; reuse drivers across tenants |
| LOINC mapping drags on | Start in Phase 0, owned by the pathologist, highest-volume tests first, mapped once into the base catalogue |
| Scope creep (microbiology, histopathology and the quality system are each a product) | Hard phase gates with exit criteria (§9) |
| Building every feature at once | The plan ladder sets the order (§9.1). Features for bigger plans wait until the smaller plans are solid, and each phase has exit criteria |
| Enterprise buyers want SLAs, security questionnaires, on-premise installs and custom work before the team exists | Sell Enterprise only from Phase 3, starting with one design partner. Offer dedicated hosting before on-premise, and price custom work so it funds hires |
| Too many plans and add-ons confuse buyers | Four plans plus Comply, published prices for all but Enterprise, and a plan finder on the website |
| Regulations change (the DPDP date is pulled forward, Delhi brings in the Clinical Establishments Act, SDF designation, state rules) | Rule-packs, a quarterly legal review, and shipping the privacy kit early |
| Go-live collides with the fever-season peak | Go-live windows from December to June only |
| Support load grows faster than revenue | Self-serve help, in-app guides, set support hours, batch onboarding, and a support person as the first hire |
| Price pressure, made worse by GST that labs cannot claim back | Plans by size, transparent messaging costs, and clear value: compliance, NABL evidence, downtime resilience |
| A Lab Connect PC fails | Reinstall on any PC in minutes. It holds only a buffer, and its configuration comes from the cloud |
| An edge server fails (later tier) | Specified hardware, RAID-1, UPS, nightly images, a cloud-fallback runbook, and a spare box for multi-site customers |
| Migrating data from the current system | Profile the data in Phase 0. Migrate the history that delta checks and cumulative reports need, and reconcile during the parallel run |
| Data we hold as a processor leaks into the super app, because one company owns both | Separate accounts, databases and keys; no shared warehouse; split staff access; data flows only with consent; room for a separate subsidiary (§10.1) |
| Clinic-OS and Lab OS break each other as both change | Integration only through the public API, versioned contracts with deprecation windows, and consumer-driven contract tests in CI (§10.2) |
| The platform outgrows one deployment | The scaling path in §6.7: partitioning and replicas, then splitting out the heavy parts, then cells |
| Security incident or ransomware | Immutable backups, restore drills, least privilege, MFA, the 6-hour CERT-In runbook, and support sessions instead of standing access |

---

## 14. Open questions

Answered so far: who builds it (one developer), the stack (Kotlin/JVM, React, native Android) and the business model (SaaS for many labs, with a pilot in Delhi NCR) in v1.2; plans for every lab size, with every feature in the product, in v1.3; the product family in v1.4 (Clinic-OS integrates through the public API, and our company owns the patient super app and launches it later).

Still open:
1. **Pilot lab:** which lab, and is it in Delhi, Haryana or Uttar Pradesh? Its NABL status and daily volume? Does it run microbiology or histopathology in-house, or send them out?
2. **Analyzers at the pilot:** makes, models, ports and protocols.
3. **Current system at the pilot:** is there one, and how much history would need to migrate?
4. **Super app entity:** our company owns the super app (decided in v1.4). Should it sit in a separate subsidiary (§10.1)? Ask the lawyer. Health only, or other services too?
5. **Signing:** DSC tokens for every signatory, or Aadhaar eSign for some?
6. **Hosting provider:** which cloud, judged on two Indian regions, managed PostgreSQL, object lock and cost?
7. **Pricing:** do the plan prices, limits, add-ons and onboarding fees in §5.2–5.4 hold up with real labs of each size?
8. **Your time:** full time on Lab OS, or shared with Clinic-OS and the other products? The answer changes every window in §9.
9. **Retention:** the NABL 112A minimums and the DPDP legal basis for each period in §4.7.
10. **Radiology reporting:** how many target labs are diagnostic centres (pathology plus imaging) that would want it before 2030?
11. **Enterprise:** will enterprise customers insist on on-premise installs, or accept a dedicated instance in an Indian cloud region?
12. **Clinic-OS:** what stack is it on, and is it live with clinics? Should staff who use both products have one login? Do clinics register patients with ABHA? That decides how easily orders match patients at the lab.

---

## 15. Next steps

- [ ] Shortlist 2–3 pilot labs in Delhi NCR and sign one as design partner, with a backup
- [ ] Book at least a week of shadowing at the pilot lab, using §3 as the checklist
- [ ] Brief a healthcare/tech lawyer on the data roles, the DPA, the privacy kit, the PCPNDT/HIV flows and the retention basis, plus the data walls between Lab OS, Clinic-OS and the super app, and whether the super app needs its own subsidiary (§10.1)
- [ ] List what Clinic-OS needs from the Lab OS ordering API, as the first consumer contract (§10.2)
- [ ] Ask a chartered accountant about GST on the subscription and our invoicing
- [ ] Interview 10–15 labs of different sizes to test the plan ladder and prices (§5.2–5.4)
- [ ] Analyzer inventory at the pilot: make, model, port (RS-232/TCP), protocol, daily volume, vendor contact
- [ ] Export the pilot's test master, price lists, and 5–10 sample reports per department
- [ ] Choose the hosting provider, then create the repository, CI and staging
- [ ] Write the first ADRs:
  - ADR-001: language and framework
  - ADR-002: modular monolith
  - ADR-003: the cloud as system of record, with Lab Connect at the edge
  - ADR-004: FHIR at the boundary
  - ADR-005: tenancy and per-tenant keys
  - ADR-006: data roles, the DPA and support access
  - ADR-007: report signing (DSC helper and eSign)
  - ADR-008: plans and entitlements
  - ADR-016: data walls between our products (§10.1)
  - ADR-017: products integrate as peers: public API only, tenant connections, contract tests across products (§10.2)
  - ADR-018: practitioner identity anchored on HPR ID and council registration
  - ADR-019: consent artefacts modelled on ABDM's, with purposes for doctors and the super app
  - ADR-020: cell-ready architecture: no cross-tenant queries, reference data as packages, a tenant directory (§6.7)
  - ADR-021: one patient app codebase for the lab-branded app and the super app
  - (ADR-009 to ADR-015 come from the implementation guide, §2)
- [ ] Start the India base catalogue with the pathologist

---

## 16. Glossary

| Term | Meaning |
|---|---|
| ABDM / ABHA | Ayushman Bharat Digital Mission / the patient's national health account |
| ADR | Architecture Decision Record: a short note of a decision and the reason for it |
| AST | Antimicrobial susceptibility testing |
| CAPA | Corrective and preventive action |
| CBWTF | Common Bio-medical Waste Treatment Facility |
| Cell | One complete copy of the platform serving a group of tenants; the platform scales by adding cells (§6.7) |
| Clinic-OS | Our clinic software; it orders tests from labs on Lab OS through the public API |
| Consent artefact | A machine-readable record of a patient's consent: who may receive which data, for what purpose and until when. Modelled on ABDM's |
| Consumer-driven contract test | A test written from a consumer's expectations of an API (for example Clinic-OS's), which runs in the provider's CI |
| CPD | Continuing professional development: training hours needed to renew a professional registration |
| Data fiduciary / data processor | Under DPDP: the party that decides why and how personal data is processed (the lab) / the party that processes it on the fiduciary's behalf (our company) |
| DPA | Data processing agreement between a lab and our company |
| DSC / eSign | Digital Signature Certificate / Aadhaar-based e-signature from a licensed provider |
| DPIA | Data Protection Impact Assessment |
| Entitlement | The features and limits a tenant's plan switches on |
| EQAS | External quality assessment scheme (proficiency testing) |
| FHIR | HL7 standard for exchanging health data; ABDM uses FHIR R4 |
| HIP / HIU | ABDM Health Information Provider / Health Information User |
| HPR | ABDM's Health Professional Registry; its ID identifies a doctor across our products |
| Hub and spoke | A network in which collection points send samples to one or more central processing labs |
| IQC | Internal quality control |
| KMP | Kotlin Multiplatform: Kotlin code shared across backend, Android and iOS |
| Lab Connect | Our agent on a lab PC: analyzer drivers, printing, the signing helper and an offline buffer |
| LIS / LIMS | Laboratory Information System / Laboratory Information Management System |
| LOINC / UCUM / SNOMED CT | Code systems for lab tests / units / clinical terms |
| M(EL)T | NABL's entry-level programme for medical testing labs |
| NCAHP | National Commission for Allied and Healthcare Professions, which will register lab technologists |
| PAdES | PDF Advanced Electronic Signatures, used for signed PDFs that stay verifiable long term |
| PHR | Personal health record, controlled by the patient |
| Plan | A named bundle of entitlements with a price: Comply, Solo, Lab, Chain or Enterprise |
| PT | Proficiency testing: the lab tests unknown samples sent by an external scheme |
| Rule-pack | Versioned configuration of one state's rules |
| SaMD | Software as a Medical Device |
| SBOM | Software bill of materials |
| SDF | Significant Data Fiduciary (under DPDP) |
| Send-out | A test the lab sends to a reference lab |
| Super app | Our future patient app: booking, reports from every lab, family health records. Our company is its data fiduciary |
| TAT | Turnaround time |
| Tenant | One lab business (a legal entity) using Lab OS, with its own sites, data and configuration |
| Tenant connection | An explicit link, which either side can end, between a clinic tenant and a lab tenant, so the clinic can send orders and receive results |
| WORM | Write once, read many: storage that cannot be altered |

---

## 17. References

**Status checks (searched 25 Oct 2026; verify against primary sources before go-live)**

- DPDP timeline:
  - [Mondaq](https://www.mondaq.com/dpdp-act-and-rules-2025-the-2026-compliance-milestones-businesses-cant-afford-to-miss/1830402)
  - [Taxmann](https://www.taxmann.com/post/blog/analysis-indias-dpdp-act-and-rules/)
  - [Ampcus](https://www.ampcuscyber.com/blogs/dpdp-consent-managers-go-live-in-november-what-data-fiduciaries-should-do-now/)
  - [The Privacy Labs: what starts on 13 Nov 2026 (Oct 2026)](https://theprivacylabs.com/blogs/dpdp-13-november-2026-what-starts)
  - [S.S. Rana: MeitY's proposal to shorten the timeline (Feb 2026)](https://ssrana.in/articles/meity-plans-to-cut-short-dpdp-compliance-timeline-and-notify-cross-border-restrictions-for-sdfs/)
- NABL:
  - [NABL documents for medical labs: NABL 112A, 112B and 111, and the 31 Dec 2025 deadline](https://nabl-india.org/?p=737)
  - [Journal of Laboratory Physicians (2026): NABL 112 and LIS verification](https://jlabphy.org/translating-global-standards-to-local-practice-comparing-international-organization-for-standardization-151892012-and-2022-with-implementation-insights-from-the-national-accreditation-board-for-test/)
- CDSCO Medical Device Software guidance:
  - [Emergo by UL](https://www.emergobyul.com/news/india-cdsco-finalizes-guidance-medical-device-software)
  - [BioSpectrum](https://biospectrumindia.com/news/16/28210/cdsco-releases-guidance-document-on-medical-device-software.html)
  - [Nishith Desai Associates: analysis of the final guidance](https://nishithdesai.com/research-and-articles/hotline/pharma-healthcare-update/from-code-to-compliance-decoding-indias-medical-device-software-guidance-15623)
  - [CDSCO: the guidance document](https://www.cdsco.gov.in/opencms/export/sites/CDSCO_WEB/Pdf-documents/Guidance-document-on-Medical-Device-Software-under-MDR-2017.pdf)
- Clinical Establishments Act:
  - [States that adopted the Act (Wikipedia)](https://en.wikipedia.org/wiki/Clinical_Establishments_(Registration_and_Regulation)_Act,_2010)
  - [Medical Dialogues: adopted by all UTs except Delhi](https://medicaldialogues.in/11-states-all-uts-except-delhi-have-adopted-clinical-establishment-act-government)
  - [LiveLaw: Rule 9(ii) rate ranges in the Supreme Court (Aug 2026)](https://www.livelaw.in/top-stories/centre-defends-clinical-establishment-rule-in-supreme-court-says-it-curbs-excessive-pricing-of-medical-services-545337)
  - [MoHFW: draft minimum standards for collection centres](https://clinicalestablishments.mohfw.gov.in/sites/default/files/2022-06/2271.pdf)
- Delhi:
  - [ThePrint: why Delhi sought an amendment to the Clinical Establishments Act (Dec 2024)](https://theprint.in/judiciary/why-delhi-has-sought-amendment-to-centres-clinical-establishments-act-to-regulate-its-pathology-labs/2386593/)
  - [Outlook: Delhi High Court on applying the central law](https://www.outlookindia.com/national/hc-happy-over-delhi-govts-decision-to-implement-centres-law-to-regulate-clinical-establishments)
- NCAHP registration:
  - [Careers360: registration regulations (Sep 2026)](https://news.careers360.com/ncahp-new-rules-allied-health-sciences-paramedical-healthcare-courses-council-registration-medical-training-physiotherapy-nmc-ahp/amp)
- ABDM adoption:
  - [HMPI (2026)](https://hmpi.org/2026/07/09/from-infrastructure-to-impact-operationalizing-indias-ayushman-bharat-digital-mission/)
  - [Medical Dialogues: NMC and ABDM](https://medicaldialogues.in/health-news/nmc/nmc-flags-non-compliant-medical-colleges-over-mandatory-abdm-hmis-integration-warns-of-action-175264)
- Report signing:
  - [Supreme Court 2017](https://medicaldialogues.in/amp/only-mci-registered-pg-pathology-can-sign-laboratory-report-supreme-court)
  - [MCI clarification](https://medicaldialogues.in/amp/mci-board-of-governors-clarify-on-who-can-sign-laboratory-reports)
  - [Bombay HC (2026)](https://medicaldialogues.in/amp/news/health/hospital-diagnostics/dead-doctors-signature-on-pathology-reports-bombay-hc-takes-cognizance-seeks-govts-response-178548)
  - [Delhi HC challenge](https://www.deccanherald.com/amp/story/india%2Fdelhi-hc-seeks-govt-stand-on-non-medical-persons-signing-lab-reports-928344.html)
  - [NMC RTI reply, Feb 2025](https://medicaldialogues.in/mdtv/health-news-today/health-bulletin-12-february-2025-143135)
- CERT-In audit guidelines (Jul 2025):
  - [AZB & Partners](https://www.azbpartners.com/?p=87284)
  - [Lawrbit](https://www.lawrbit.com/article/comprehensive-cyber-security-audit-policy-guidelines/)
- ABDM implementation references:
  - [NHA ABDM wrapper (Spring Boot, HIP/HIU)](https://github-wiki-see.page/m/NHA-ABDM/ABDM-wrapper/wiki/ABDM-Wrapper)
  - [Bahmni ABDM integration](https://bahmni.atlassian.net/wiki/spaces/BAH/pages/2901114904)

**Market pricing checks (25 Oct 2026; prices exclude GST unless stated)**

- [CrelioHealth India pricing](https://creliohealth.com/in/lab-software/lims-pricing/)
- [Labsmart pricing](https://www.labsmartlis.com/pricing)
- [Labsmart: lab software prices in India, 2026 (vendor-written guide)](https://www.labsmartlis.com/blog/pathology-lab-software-price-in-india)
- [Dr.Lably: pricing models](https://drlably.com/resources/lis-software-india-pricing-models-explained)
- [Techjockey: Drlogy](https://www.techjockey.com/detail/drlogy-lab)
- [Techjockey: PathoGold](https://techjockey.com/detail/birlamedisoft-pathogold)
- [Techjockey: Flabs](https://www.techjockey.com/detail/hospito-pathology-software)
- [SamLab](https://samlab.in/)
- [Codingclave comparison, June 2026 (the author sells custom builds)](https://codingclave.com/guides/best-diagnostic-lab-software-india-2026)

**Primary sources to check before go-live**

- Gazette of India: egazette.gov.in
- MeitY (DPDP Act and Rules): meity.gov.in
- CERT-In: cert-in.org.in
- ABDM sandbox and NHA: sandbox.abdm.gov.in
- NRCeS (FHIR profiles, SNOMED CT): nrces.in
- NABL (NABL 112A, 112B, 111, 163): nabl-india.org
- CDSCO: cdsco.gov.in
- CPCB (biomedical waste): cpcb.nic.in
- Clinical Establishments portal (MoHFW): clinicalestablishments.mohfw.gov.in
- State health departments and pollution control boards: Delhi (DPCC), Haryana (HSPCB), Uttar Pradesh (UPPCB)

---

### Change log

| Version | Date | Change |
|---|---|---|
| 1.0 | 25 Oct 2026 | First baseline plan, taken from the planning discussion |
| 1.1 | 25 Oct 2026 | AI/ML removed from scope. All automation is now deterministic and rule-based, Python is dropped from the stack, and local-language summaries use human-reviewed templates |
| 1.2 | 25 Oct 2026 | Re-cut for one developer building SaaS for many labs, with a pilot in Delhi NCR. Stack confirmed: Kotlin/JVM, React, native Android. A thin Lab Connect agent replaces the per-lab edge server in Phase 1, and the edge server becomes a later tier. New sections: how an Indian lab runs (§3) and the SaaS operating model (§5). Compliance updated: NABL 112A/112B/111, the final CDSCO software guidance, DPDP status, Delhi NCR rule-packs, NCAHP registration, the Rule 9(ii) case, and a retention schedule. Roadmap re-cut, with the pilot going live in Jan 2028. Sections renumbered; v1.1 is kept in `archive/plan-v1.1.md` |
| 1.3 | 25 Oct 2026 | Plans for every lab size: Comply, Solo, Lab, Chain and Enterprise, with launch price hypotheses, a feature matrix, add-ons and onboarding fees (§5.2–5.6). The product now carries the full feature set, including histopathology and cytology, molecular diagnostics, hub-and-spoke chains, enterprise SSO and dedicated hosting, with radiology reporting, digital pathology and genomics later (no AI). Compliance features are in every plan. New: how needs change with lab size (§3.10), the entitlement principle (§6.1) and hosting options (§6.3). Roadmap extended with Phase 4 (Enterprise, 2030). AI/ML stays out of scope. v1.2 is kept in `archive/plan-v1.2.md` |
| 1.4 | 3 Nov 2026 | The product family. Clinic-OS, our clinic software, integrates as a peer through the public API: tenant connections, electronic orders, status events, critical-value notices and results, with contract tests across products. Our company owns the patient super app and launches it later. Data walls keep processor data out of it (§10.1), and one consent mechanism, modelled on ABDM's consent artefacts, serves the ABDM and direct routes. Practitioner identity anchored on HPR. Lab OS never links patients across labs. One codebase for the lab-branded patient app and the super app. New §6.7: the scaling path (scale up, split out heavy parts, cells) and maintainability rules. §10 rewritten; new principles 13–14, engineering rules 11–13, risks and ADR-016 to ADR-021. v1.3 is kept in `archive/plan-v1.3.md` |

