# Runbook: setting up a lab

Status: draft for the pilot (guide §16.3, §19 iteration 1a.5 and §24.2). It covers a lab in
Comply mode, which uses Lab OS for its privacy duties only, and, for a lab on an LIS plan, its
label printing through Lab Connect (step 8) and the checks before connecting its analyzers (step 9).
The other steps for labs on higher plans, and tenant exit, come with the iterations that build
them.

The goal of iteration 1a.5 is that a second lab can be set up in a day: from a signed contract to
the lab admin signed in and the privacy notice published.

## Before you start

- The contract and the data processing agreement are signed. Lab OS is the lab's processor; the
  lab is the Data Fiduciary (plan §6.5).
- You have, from the lab:
  - its registered name, as on its certificate of incorporation or registration, and the shorter
    name its staff and patients know it by;
  - its first site's name, state or union territory, and PIN code;
  - its lab admin's full name and work email address: the person who manages its staff and its
    privacy notice;
  - the plan it signed for, and the date the plan renews;
  - if it wants its existing patients in Lab OS, a CSV export of them from its LIS (step 4).
- Choose the lab's address, its slug: lower-case letters, digits and hyphens, such as
  `sharma-diagnostics`. Staff sign in with it, and it can't be changed later.

## 1. Set the lab up in the ops console

1. Open the ops console, `ops.<domain>`, and sign in with your password and authenticator. A
   session lasts 8 hours at most.
2. Choose **Set up a lab** and fill in the form. The first site's code is `MAIN` unless the lab
   has its own codes for its sites. The state is its ISO code, such as `IN-MH` for Maharashtra.
3. Choose the plan; the form shows what it includes. Check the renewal date: it defaults to a year
   from today.
4. Choose **Set up the lab**. The lab's page opens and confirms it is set up.

One request sets up the lab, its first site, its lab admin and its plan, or nothing at all. If the
page can't reach Lab OS, choose **Set up the lab** again without changing anything: the lab is set
up once. If the address is taken, choose another; if the lab is already there, find it in
**Labs** instead.

What you do in a lab is recorded in that lab's audit trail under your name (ADR-035). You never
see its patients.

## 2. The lab admin signs in

Keycloak emails the lab admin an invitation to set a password, from the address the realm sends
from. The link works for 72 hours (`labos.platform.staff-directory.invitation-lifespan`).

1. The lab admin opens the link and sets a password.
2. They open the staff web and sign in with their email address and password.
3. Lab OS asks them to set up an authenticator app, such as Google Authenticator or Microsoft
   Authenticator, and then to sign in once more with a code from it.

If the link has expired, or the email didn't arrive, tell them to use **Forgot password?** on the
sign-in page with the same email address.

## 3. The lab admin adds their staff

Under **Staff**, the lab admin adds each person with **Add a staff member**: their full name, their
work email and their roles. Each role gives only the access that job needs; the lab admin role is
always for every site. A lab with more than one site can give a role for one site only.

- Someone new to Lab OS gets the same invitation as the lab admin, and signs in the same way.
- Someone who already works for another lab on Lab OS keeps their account, and sees the new lab
  at their next sign-in.
- Every active account counts towards the plan's limit on users. Comply has none.

When someone leaves, the lab admin opens them under **Staff** and chooses **Deactivate**. They
lose access at their next action, even if they are signed in, and can't sign in to the lab again.
Their record and everything they did stay. **Reactivate** restores the roles they had.

The lab always keeps at least one active lab admin, and nobody can deactivate their own account.
If the only lab admin leaves, the lab names another: add them as lab admin first.

## 4. The lab admin imports the lab's patients

A Comply lab keeps its LIS, and Lab OS knows each patient by the ID that LIS gave them (ADR-036).
Importing is optional: a lab can start with no patients and add each one as they register.

Under **Patients**, the lab admin chooses **Import patients** and picks a CSV export from the
LIS. The screen lists the columns:

- `lab_reference`, `full_name` and `sex` are required.
- Each row needs one of `date_of_birth` (YYYY-MM-DD), `birth_year` or `age_years`.
- `mobile`, `mobile_relationship`, `address` and `pincode` are optional.

Columns are found by their header, so the export's own order and extra columns don't matter.

- A file with any invalid row imports nothing. The screen lists each row and column to fix, the
  first 100 at most. Fix them in the file and import it again.
- A patient whose LIS ID is already in Lab OS is left as they are. Importing the same export again
  changes nothing, so a lab can import a newer export, or everything again.
- A file has at most 10,000 patients. Split a bigger export into parts.
- Lab OS never stores an Aadhaar number. A row with one in its address or LIS ID is refused.

## 5. The lab publishes its privacy notice

The lab admin publishes the lab's privacy notice in the staff web, under **Privacy notice**, from
the approved notice text. Consent can't be taken until a notice is published. Help them with the
lab's privacy contact and the purposes it collects data for; the text itself is the lab's.

## 6. The desk takes consent as patients register

The desk registers each patient in the lab's LIS first, as now. Then, in Lab OS, under
**Patients**, it enters the ID the LIS gave them.

- **Found:** open the patient and take consent.
- **Not found:** choose **Add this patient**. The form keeps the ID; enter the name, sex and age
  or date of birth, and register. Then take consent.

There is no name search without the full LIS. The LIS's ID keeps each patient apart, as
duplicate matching does in the full LIS.

## 7. The lab admin checks that every registration has consent

Under **Privacy notice**, **Consent coverage** shows the last 30 days: how many patients were
registered, how many of them have consent, and the share covered, day by day and by where consent
was taken (at the desk, by QR code or on the web). Below it are the patients registered without
consent, newest first; open one to take their consent. The quality manager sees the same.

Patients imported from the LIS are not registrations, so they don't count: the report starts
from the day the desk starts registering in Lab OS. Aim for 100% (plan §9.3); in the first days,
check it daily with the desk.

## 8. A lab on an LIS plan sets up Lab Connect and its label printers

Lab Connect is the program on a PC at each site that prints the site's labels (ADR-042). It
connects out to Lab OS; nothing on the lab's network needs to accept connections.

Before installing it, check with the lab that:

- the PC and the label printer are on the lab's own wired network, not guest Wi-Fi. Labels carry
  the patient's name, number, sex and age, and label printers take them unencrypted;
- the printer has a fixed IP address, and takes raw jobs on port 9100, in ZPL (Zebra) or TSPL
  (TSC);
- the PC reaches the internet on port 443, and its clock is set automatically.

Then:

1. The lab admin opens **Lab Connect** and chooses **Add a PC**, picks the site and names the PC,
   such as *Front desk PC*. The screen shows the lab ID, a one-time code and the command to run.
   The code works once, for 30 minutes.
2. On the PC, run the command shown. Lab Connect enrols and keeps its certificate, which it renews
   itself. Then start it with `lab-connect run`.
3. Within a minute the PC shows as **Online**. The lab admin chooses **Add a printer**, and enters
   its name, language and IP address.
4. The desk makes a visit's labels and chooses **Print all labels**; the screen says when the
   printer has them. Scan the barcode to check it reads as the sample ID under it.

A lost or replaced PC is revoked under **Lab Connect**: it disconnects at once, its waiting labels
are cancelled, and it can connect again only with a new code.

## 9. A lab connects its analyzers

Lab Connect also talks to the lab's analyzers over ASTM (ADR-043): it answers their host queries
from the orders it was sent, and keeps every message they send until Lab OS has it. The staff
web's screens for adding analyzers, mapping their codes and approving the interface validation
come with the rest of iteration 1.3; until then, do only the checks below.

Before an analyzer is connected, check with the lab that:

- the Lab Connect PC uses full-disk encryption (BitLocker on Windows), and only Lab Connect's own
  user can read its folder. The messages it keeps for an analyzer are encrypted there (ADR-122), but
  on Linux and macOS the key is in a file beside them;
- the analyzer is on the lab's own wired network with the PC, not guest Wi-Fi, and has a fixed IP
  address, or is wired to the PC's serial port. ASTM and HL7 are unencrypted, as analyzers speak them;
- the analyzer speaks ASTM (CLSI LIS01-A2 and LIS02-A2) or HL7 v2 over MLLP. Its manual says which side
  connects and on which port, or the serial line's settings: baud rate, data bits, parity, stop bits and
  flow control. No real HL7 or serial analyzer has been tried yet, so allow more time for the first;
- the analyzer marks its controls, and the lab knows the sample ID it gives each, so its QC values are
  recorded without typing (ADR-123). One that reads the sample ID from OBR-3 doesn't mark them;
- the lab has its interface validation plan: samples to run, and who compares the values the
  analyzer shows with those Lab OS received (plan §4.3). Results reach patients only once a
  signatory approves it.

## Changing a lab's plan

Open the lab in **Labs**, choose the plan under **Move to** and choose **Change the plan**. A move
to a higher tier starts at once. Any other move waits for the renewal date, and the lab's page
shows it until then. Choosing the lab's own plan again cancels a move that is waiting, when the
lab is on that plan's latest version.

## If something goes wrong

| What you see | What to do |
|---|---|
| "That lab address is already taken." | Choose another address, or find the lab in **Labs** if it is already set up. |
| "The renewal date must be after today." | Enter the renewal date from the contract. |
| The lab is set up, but the invitation didn't arrive | Ask the lab admin to check their spam folder, then to use **Forgot password?**. |
| The lab admin is asked to sign in again after setting up the authenticator | That is expected: the first sign-in with a code completes it. |
| "That person is already on the lab's staff." | Open them under **Staff** to change their roles, or reactivate them. |
| "The lab needs at least one active lab admin." | Make someone else lab admin first, then change the roles. |
| "Some rows of the patient list are invalid, so nothing was imported." | Fix the rows listed in the file, then import it again. |
| "The file is too large." | Split the export into parts of up to 10,000 patients, and import each. |
| "Another patient has this ID in your LIS." | Choose **Open the patient with this ID**: they are in Lab OS already. |
| Consent coverage shows fewer registrations than the desk made | A registration shows within a few seconds. If it still doesn't, check that the desk registered the patient in Lab OS, not only in the LIS. |
| "Choose a period of a year or less." | Look at a year at a time. |
| "The code is mistyped, used or expired. Make a new one." | Make a new code under **Lab Connect**, and enrol within 30 minutes. |
| The PC stays **Offline** | Check that Lab Connect is running and that the PC reaches the internet on port 443. A PC that was revoked needs a new code. |
| "This PC's clock is … seconds slow" or "fast" | Turn on the PC's automatic date and time. |
| "Nothing printed: the Lab Connect PC didn't take the job in time." | The PC is off or offline. Start it, then print again. |
| "… couldn't print: …" | Check that the printer is on, has labels, and has the IP address entered for it. |
