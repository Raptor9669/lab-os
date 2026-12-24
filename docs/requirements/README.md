# Requirement registry

One file per area, named by its code in lower case: `plat.yaml` holds every `REQ-PLAT-…`
(implementation guide §13.1). Area codes follow the modules (PLAT, SAAS, INTG, CONN, IDEN, CONS,
CATL, PRIC, ORDR, BILL, SPEC, INST, QUAL, RSLT, REPT, ANLY, STAT); cross-cutting requirements use
SEC, PRIV, PERF and OPS.

```yaml
- id: REQ-PLAT-007                # never reused, even after a requirement is dropped
  title: One line, as a fact the software makes true
  statement: >
    What must hold, precisely enough to test.
  source: [guide §7.2]            # plan, guide, law or standard sections
  risk: medium                    # high = could harm a patient or break the law
  verify: automated               # automated | manual | inspection
```

Tests name what they verify with `@Verifies("REQ-PLAT-007")`. `./gradlew check` builds the
traceability matrix (`tools/validation-report`) and fails when a high-risk requirement has no
passing test, a test fails, or a test names a requirement that isn't here.
