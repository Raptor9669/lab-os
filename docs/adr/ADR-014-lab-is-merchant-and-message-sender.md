# ADR-014: Each lab is the merchant for its payments and the sender of its messages

- **Status:** Accepted
- **Date:** 2026-12-14
- **Decided in:** plan v1.4 §4.2, §4.5, §11; implementation guide v1.0 §2 row 14, §12.1–§12.5, §17, §24.2

## Context

RBI rules require a licensed payment aggregator (plan §4.5). Under TRAI's TCCCPR, SMS headers and templates must be registered on DLT, and only whitelisted URLs may appear in SMS (plan §4.5). WhatsApp is the main delivery channel (plan §11).

## Decision

- Each lab is the merchant for its payments. It connects its own payment-gateway account, and its API keys are stored encrypted with the tenant's keys. Money goes straight to the lab; Lab OS never holds it (guide §2 row 14, §12.5).
- Each lab is the sender of its messages (guide §2 row 14).
- WhatsApp: each lab sends from its own WhatsApp Business account and number, connected through our provider's embedded sign-up, with us as the technology provider (guide §12.2).
- SMS: each lab registers on a DLT platform as the principal entity, with its own headers and templates, and names our SMS provider in its delivery chain (guide §12.3).

## Consequences

- We stay outside RBI's payment-aggregator licensing, and under TRAI's rules the lab is the registered sender (guide §2 row 14).
- Onboarding each lab includes its WhatsApp account, DLT registration and template approval, and connecting its gateway or using manual UPI only (guide §24.2).
- These steps take time. For the pilot, DLT and WhatsApp start in Dec 2026 and the gateway account in Apr 2027 (guide §17).
- Our link domain is whitelisted in each lab's SMS templates. OTP templates are registered separately from report notices (guide §12.3).
- At the desk, a dynamic UPI QR is shown and the gateway's webhook marks the bill paid. A UPI payment can also be recorded by hand and is reconciled at day-end close (guide §12.5).
- Email works differently: Solo and Lab labs send from our domain under the lab's name, and Chain and Enterprise can use their own domain (guide §12.4).
- Every provider is on the sub-processor list (guide §12.1; plan §4.2).
