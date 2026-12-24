# ADR-135: What a bill says of the lab

- **Status:** Proposed. Its wording needs the lab's chartered accountant (see below)
- **Date:** 2026-12-22
- **Changes:** ADR-040, ADR-045, implementation guide §22.3 and §22.12. Requirements REQ-BILL-019 and REQ-PLAT-022
- **Changed by:** ADR-153, which has a bill name whom it is made out to

## Context

A bill showed the lab's legal name and nothing else of it (DEF-011). A Bill of Supply also names its supplier's address
and GSTIN, and is signed. Haryana's rules put the establishment's registration on bills, which the rule-pack already
said and no bill did.

## Decision

1. **The GSTIN is a detail of the site,** beside its address and registration number, because a lab registers in each
   state. Its form and its check character are checked, so a slip in typing is caught. A site may have none.
2. **A bill copies what it says when it is issued:** the legal name, address, GSTIN, registration (only where the
   rule-pack puts it on bills), accounting code and closing words. A later change never alters an issued bill.
3. **The accounting code (SAC) and the closing words are the lab's,** set for each site by the lab admin. Lab OS suggests
   neither. The closing words print with room above them for a signature.
4. **A site with no address still bills.** The desk is warned as the bill is made, and the lab admin sees it under Bill
   numbering. Stopping the desk would turn patients away over a setting.
5. **Bills issued before this show what they showed,** the legal name.
6. **Receipts show the details as they stand.** They acknowledge money and are no tax document.

## For the chartered accountant

- Whether the bill then has everything a Bill of Supply needs, and which SAC code and closing words to use.
- Whether a printed line may stand for a signature, or each bill is signed by hand.

## Alternatives considered

- **One GSTIN for the lab.** Rejected: it would be wrong on the bills of a lab in two states.
- **Refusing to bill without an address.** Rejected for now; the accountant may ask for it.
- **A SAC code filled in for the lab.** Rejected: naming the service for tax is the lab's decision.
