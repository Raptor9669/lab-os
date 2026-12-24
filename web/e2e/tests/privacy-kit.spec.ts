import { devices, expect, test } from '@playwright/test';
import { randomUUID } from 'node:crypto';

import { expectAccessible } from './support/accessibility';
import { inventedFamilyName, inventedLabCode, inventedLabPhone, inventedMobile } from './support/demo-tenant';
import { choose } from './support/forms';
import { messageTo } from './support/messages';
import { signIn } from './support/staff';
import { addOrderableTest, priceWalkIn } from './support/tests';
import { makeVisit, registerWalkIn } from './support/visits';

/*
 * The demo tenant's notice text is tools/dev/demo-notices/, and its breach notices'
 * tools/dev/demo-breach-notices/: demo text that counsel has not approved.
 * Each run publishes the notice's next version, with a phone number of its own. The journeys run in
 * order, because consent is taken under the notice the first one publishes.
 */
test.describe('The privacy kit', () => {
  test.describe.configure({ mode: 'serial' });

  test('[REQ-CONS-002] the admin previews and publishes the notice; the desk sees it in English and Hindi', async ({
    browser,
  }) => {
    const phone = inventedLabPhone();

    // Each person in a browser of their own.
    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', '/privacy-notice');
    await admin.getByRole('button', { name: /^Publish (the privacy notice|a new version)$/ }).click();
    await admin.getByLabel("Lab's legal name").fill('Demo Diagnostics Private Limited');
    await admin.getByLabel('Address', { exact: true }).fill('12 Fixture Road, Pune 411001');
    await admin.getByLabel('Email for privacy requests').fill('privacy@demo-diagnostics.example');
    await admin.getByLabel('Phone for privacy requests').fill(phone);
    await admin.getByRole('button', { name: 'Preview', exact: true }).click();

    const preview = admin.getByRole('region', { name: /^Preview of version \d+$/ });
    await expect(preview.getByText(phone, { exact: false }).first()).toBeVisible();
    await preview.getByRole('button', { name: 'हिन्दी' }).click();
    await expect(preview.getByRole('heading', { name: 'गोपनीयता सूचना' })).toBeVisible();
    await expectAccessible(admin);
    const publish = admin.getByRole('button', { name: /^Publish version \d+$/ });
    const number = (await publish.textContent())?.replace('Publish version ', '');
    await publish.click();
    await expect(admin.getByText(`Version ${number ?? ''} of the privacy notice is published.`)).toBeFocused();
    await adminBrowser.close();

    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/privacy-notice');
    await expect(desk.getByText(`Version ${number ?? ''}`, { exact: true })).toBeVisible();
    await expect(desk.getByText(phone, { exact: false }).first()).toBeVisible();
    await expect(desk.getByRole('button', { name: /^Publish/ })).toHaveCount(0);
    await desk.getByRole('button', { name: 'हिन्दी' }).click();
    await expect(desk.getByRole('heading', { name: 'गोपनीयता सूचना', level: 2 })).toBeVisible();
    await expectAccessible(desk);
    await deskBrowser.close();
  });

  test("[REQ-CONS-003] the desk takes a new patient's consent on the tablet, confirmed by a code sent to their mobile", async ({
    browser,
    request,
  }) => {
    const mobile = inventedMobile();
    const fullName = `Kavita ${inventedFamilyName()}`;
    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/patients/new');
    await desk.getByLabel('Full name').fill(fullName);
    await choose(desk, 'Sex', 'Female');
    await choose(desk, 'Date of birth or age', 'Age');
    await desk.getByRole('textbox', { name: 'Age' }).fill('41');
    await desk.getByLabel('Mobile number 1').fill(mobile);
    await desk.getByRole('button', { name: 'Register patient' }).click();
    await expect(desk.getByRole('heading', { level: 1, name: fullName })).toBeVisible();

    const choices = desk.getByRole('region', { name: 'Privacy choices' });
    await expect(choices.getByText('Not asked')).toHaveCount(7);
    await choices.getByRole('link', { name: 'Ask for consent' }).click();

    // The patient reads the notice in Hindi, and agrees to two purposes of seven.
    await desk.getByRole('button', { name: 'हिन्दी' }).click();
    await desk.getByRole('checkbox', { name: 'मैं इसके लिए सहमत हूँ: आपके नमूनों की जाँच और रिपोर्ट' }).check();
    await desk.getByRole('checkbox', { name: 'मैं इसके लिए सहमत हूँ: दोबारा जाँच की याद' }).check();
    await expectAccessible(desk);
    await desk.getByRole('button', { name: 'Send code' }).click();
    await expect(
      desk.getByText(`A code was sent to the number ending ${mobile.slice(-4)} by SMS.`, { exact: false }),
    ).toBeVisible();

    // The code arrives in Hindi, through the outbox and the fake sender.
    const message = await messageTo(request, mobile, 'consent.mobile-check');
    expect(message).toContain('Demo Diagnostics में अपनी गोपनीयता संबंधी पसंद या अनुरोध');
    const code = /\d{6}/.exec(message)?.[0];
    if (code === undefined) throw new Error(`No code in “${message}”`);
    await desk.getByRole('textbox', { name: 'Code from the message' }).fill(code);
    await desk.getByRole('button', { name: 'Record choices' }).click();

    await expect(desk.getByText(/^Choices recorded on \d{2}-\d{2}-\d{4} /)).toBeFocused();
    await expectAccessible(desk);
    expect(await messageTo(request, mobile, 'consent.receipt')).toContain('Demo Diagnostics ने');

    await desk.getByRole('link', { name: 'Back to the record' }).click();
    await expect(choices.getByText('Agreed')).toHaveCount(2);
    await expect(choices.getByText('Declined')).toHaveCount(5);
    await deskBrowser.close();
  });

  test('[REQ-CONS-004] the patient makes their choices on their own phone, from a link the desk sends them', async ({
    browser,
    request,
  }) => {
    const mobile = inventedMobile();
    const fullName = `Meera ${inventedFamilyName()}`;
    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/patients/new');
    await desk.getByLabel('Full name').fill(fullName);
    await choose(desk, 'Sex', 'Female');
    await choose(desk, 'Date of birth or age', 'Age');
    await desk.getByRole('textbox', { name: 'Age' }).fill('36');
    await desk.getByLabel('Mobile number 1').fill(mobile);
    await desk.getByRole('button', { name: 'Register patient' }).click();
    await expect(desk.getByRole('heading', { level: 1, name: fullName })).toBeVisible();

    await desk
      .getByRole('region', { name: 'Privacy choices' })
      .getByRole('link', { name: "On the patient's phone" })
      .click();
    await choose(desk, 'How', 'Send a link');
    await choose(desk, 'In', 'हिन्दी');
    await expectAccessible(desk);
    await desk.getByRole('button', { name: 'Send the link' }).click();
    await expect(
      desk.getByText(`A link was sent to the number ending ${mobile.slice(-4)} by SMS.`, { exact: false }),
    ).toBeVisible();
    await expect(desk.getByText('Waiting for the patient to record their choices.')).toBeVisible();

    // The patient opens the link on their phone, which reads Hindi; it knows nothing of the desk's session.
    const invitation = await messageTo(request, mobile, 'consent.invitation');
    expect(invitation).toContain('Demo Diagnostics की गोपनीयता सूचना पढ़ें');
    const link = /https?:\/\/\S+\/c\/[A-Za-z0-9_-]{43}/.exec(invitation)?.[0];
    if (link === undefined) throw new Error(`No link in “${invitation}”`);
    const phoneBrowser = await browser.newContext({ ...devices['Pixel 7'], locale: 'hi-IN' });
    const phone = await phoneBrowser.newPage();
    await phone.goto(link);
    await expect(phone.getByRole('heading', { level: 1, name: 'आपकी गोपनीयता संबंधी पसंद' })).toBeVisible();
    await expect(phone.getByText(fullName)).toHaveCount(0);
    await phone.getByRole('checkbox', { name: 'मैं सहमत हूँ: आपके नमूनों की जाँच और रिपोर्ट' }).check();
    await expectAccessible(phone);
    await phone.getByRole('button', { name: 'कोड भेजें' }).click();

    const message = await messageTo(request, mobile, 'consent.mobile-check');
    const code = /\d{6}/.exec(message)?.[0];
    if (code === undefined) throw new Error(`No code in “${message}”`);
    await expect(phone.getByRole('checkbox', { name: 'मैं सहमत हूँ: आपके नमूनों की जाँच और रिपोर्ट' })).toBeChecked();
    await phone.getByRole('textbox', { name: 'संदेश में आया कोड' }).fill(code);
    await expectAccessible(phone);
    await phone.getByRole('button', { name: 'मेरी पसंद दर्ज करें' }).click();

    await expect(phone.getByRole('heading', { name: 'आपकी पसंद दर्ज हो गई है' })).toBeVisible();
    await expectAccessible(phone);
    expect((await phoneBrowser.cookies()).length).toBe(0);
    await phoneBrowser.close();

    // The desk sees the answer without reloading.
    await expect(desk.getByText('The patient has recorded their choices.')).toBeVisible();
    await desk.getByRole('link', { name: 'Back to the record' }).click();
    const choices = desk.getByRole('region', { name: 'Privacy choices' });
    await expect(choices.getByText('Agreed')).toHaveCount(1);
    await expect(choices.getByText('Declined')).toHaveCount(6);
    await deskBrowser.close();
  });

  test('[REQ-CONS-005] the patient withdraws consent at the desk, and from the link in the receipt on their phone', async ({
    browser,
    request,
  }) => {
    const mobile = inventedMobile();
    const fullName = `Sunita ${inventedFamilyName()}`;
    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/patients/new');
    await desk.getByLabel('Full name').fill(fullName);
    await choose(desk, 'Sex', 'Female');
    await choose(desk, 'Date of birth or age', 'Age');
    await desk.getByRole('textbox', { name: 'Age' }).fill('52');
    await desk.getByLabel('Mobile number 1').fill(mobile);
    await desk.getByRole('button', { name: 'Register patient' }).click();
    await expect(desk.getByRole('heading', { level: 1, name: fullName })).toBeVisible();

    // The patient agrees to three purposes at the desk.
    const choices = desk.getByRole('region', { name: 'Privacy choices' });
    await choices.getByRole('link', { name: 'Ask for consent' }).click();
    for (const purpose of [
      'Testing your samples and reporting the results',
      'Reports by WhatsApp',
      'Reminders for repeat tests',
    ])
      await desk.getByRole('checkbox', { name: `I agree to: ${purpose}` }).check();
    await desk.getByRole('button', { name: 'Send code' }).click();
    const code = /\d{6}/.exec(await messageTo(request, mobile, 'consent.mobile-check'))?.[0];
    if (code === undefined) throw new Error('No code in the message');
    await desk.getByRole('textbox', { name: 'Code from the message' }).fill(code);
    await desk.getByRole('button', { name: 'Record choices' }).click();
    await expect(desk.getByText(/^Choices recorded on /)).toBeFocused();
    await desk.getByRole('link', { name: 'Back to the record' }).click();

    // They ask the desk to stop the reminders: a tick and a button, with no code.
    await choices.getByRole('link', { name: 'Withdraw consent' }).click();
    await desk.getByRole('checkbox', { name: 'Withdraw: Reminders for repeat tests' }).check();
    await expectAccessible(desk);
    await desk.getByRole('button', { name: 'Withdraw', exact: true }).click();
    await expect(desk.getByRole('status')).toContainText('Reminders for repeat tests');
    await expect(desk.getByRole('status')).toBeFocused();
    await desk.getByRole('link', { name: 'Back to the record' }).click();
    await expect(choices.getByText('Withdrawn')).toHaveCount(1);

    // Later, on their phone, they open the link in the receipt and stop the WhatsApp reports themselves.
    const receipt = await messageTo(request, mobile, 'consent.withdrawal');
    expect(receipt).toContain('that you withdrew consent');
    const link = /https?:\/\/\S+\/p\/[A-Za-z0-9_-]{43}/.exec(receipt)?.[0];
    if (link === undefined) throw new Error(`No link in “${receipt}”`);
    const phoneBrowser = await browser.newContext({ ...devices['Pixel 7'], locale: 'en-IN' });
    const phone = await phoneBrowser.newPage();
    await phone.goto(link);
    await expect(phone.getByRole('heading', { level: 1, name: 'Your privacy' })).toBeVisible();
    await expect(phone.getByText(fullName)).toHaveCount(0);
    await expect(phone.getByText(/^You withdrew your consent on /)).toHaveCount(1);
    await phone.getByRole('checkbox', { name: 'Withdraw my consent to: Reports by WhatsApp' }).check();
    await expectAccessible(phone);
    await phone.getByRole('button', { name: 'Withdraw my consent' }).click();

    await expect(phone.getByRole('status')).toHaveText(
      'Your consent is withdrawn. The lab no longer uses your data for those purposes.',
    );
    await expect(phone.getByText(/^You withdrew your consent on /)).toHaveCount(2);
    await expectAccessible(phone);
    expect((await phoneBrowser.cookies()).length).toBe(0);
    await phoneBrowser.close();

    await desk.reload();
    await expect(choices.getByText('Withdrawn')).toHaveCount(2);
    await expect(choices.getByText('Agreed')).toHaveCount(1);
    await deskBrowser.close();
  });

  test("[REQ-CONS-013] a child's choices are their parent's, by name and by a code to the parent's own number", async ({
    browser,
    request,
  }) => {
    const mobile = inventedMobile();
    const fullName = `Aarav ${inventedFamilyName()}`;
    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/patients/new');
    await desk.getByLabel('Full name').fill(fullName);
    await choose(desk, 'Sex', 'Male');
    await choose(desk, 'Date of birth or age', 'Age');
    await desk.getByRole('textbox', { name: 'Age' }).fill('9');
    await desk.getByLabel('Mobile number 1').fill(mobile);
    await desk.getByRole('combobox', { name: 'Whose number' }).selectOption({ label: 'Parent' });
    await desk.getByRole('button', { name: 'Register patient' }).click();
    await expect(desk.getByRole('heading', { level: 1, name: fullName })).toBeVisible();

    const choices = desk.getByRole('region', { name: 'Privacy choices' });
    await choices.getByRole('link', { name: 'Ask for consent' }).click();
    await expect(desk.getByText(/^This patient may be under 18\./)).toBeVisible();
    await desk.getByRole('checkbox', { name: 'I agree to: Testing your samples and reporting the results' }).check();
    await desk.getByRole('button', { name: 'Send code' }).click();
    const code = /\d{6}/.exec(await messageTo(request, mobile, 'consent.mobile-check'))?.[0];
    if (code === undefined) throw new Error('No code in the message');
    await desk.getByRole('textbox', { name: 'Code from the message' }).fill(code);
    await desk.getByRole('button', { name: 'Record choices' }).click();
    // The code alone is not enough: the parent says who they are.
    await expect(desk.getByText('Enter the name of the parent or guardian.')).toBeVisible();
    await expectAccessible(desk);
    const parent = `Rohan ${inventedFamilyName()}`;
    await desk.getByRole('textbox', { name: "Parent's or guardian's name" }).fill(parent);
    await desk.getByRole('button', { name: 'Record choices' }).click();
    await expect(desk.getByText(/^Choices recorded on /)).toBeFocused();

    await desk.getByRole('link', { name: 'Back to the record' }).click();
    await expect(choices.getByText(`Chosen by ${parent}, their parent.`)).toBeVisible();
    await expectAccessible(desk);
    await deskBrowser.close();
  });

  test('[REQ-ORDR-021] a patient who withdraws consent to testing is listed until the desk cancels their tests', async ({
    browser,
    request,
  }) => {
    test.slow();
    const labCode = inventedLabCode();
    await addOrderableTest(browser, labCode, `Blood count ${labCode}`);
    await priceWalkIn(browser, labCode, '450');
    const mobile = inventedMobile();
    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    await registerWalkIn(desk, mobile);
    const record = desk.url();
    await desk.getByRole('region', { name: 'Privacy choices' }).getByRole('link', { name: 'Ask for consent' }).click();
    await desk.getByRole('checkbox', { name: 'I agree to: Testing your samples and reporting the results' }).check();
    await desk.getByRole('button', { name: 'Send code' }).click();
    const code = /\d{6}/.exec(await messageTo(request, mobile, 'consent.mobile-check'))?.[0];
    if (code === undefined) throw new Error('No code in the message');
    await desk.getByRole('textbox', { name: 'Code from the message' }).fill(code);
    await desk.getByRole('button', { name: 'Record choices' }).click();
    await desk.getByRole('link', { name: 'Back to the record' }).click();
    await makeVisit(desk, labCode);
    const visit = desk.url();
    const heading = await desk.getByRole('heading', { level: 1, name: /^Visit MAIN-/ }).textContent();
    const number = /MAIN-\d{6}-\d{4,}/.exec(heading ?? '')?.[0];
    if (number === undefined) throw new Error('No visit number');

    await desk.goto(record);
    await desk.getByRole('region', { name: 'Privacy choices' }).getByRole('link', { name: 'Withdraw consent' }).click();
    await desk.getByRole('checkbox', { name: 'Withdraw: Testing your samples and reporting the results' }).check();
    await desk.getByRole('button', { name: 'Withdraw', exact: true }).click();
    await expect(desk.getByRole('status')).toContainText('Testing your samples');

    // The visit is marked once orders hears of it, and stays on the list until its test is cancelled.
    await expect(async () => {
      await desk.goto('/withdrawn-testing');
      await expect(desk.getByRole('link', { name: number })).toBeVisible({ timeout: 2_000 });
    }).toPass({ timeout: 20_000 });
    await expectAccessible(desk);
    await desk.goto(visit);
    const withdrawn = desk.getByText(/^The patient withdrew their consent to testing on /);
    await expect(withdrawn).toBeVisible();
    await desk.getByRole('button', { name: 'Cancel tests' }).click();
    await desk.getByRole('checkbox', { name: new RegExp(labCode) }).check();
    await desk.getByRole('textbox', { name: 'Why they are cancelled' }).fill('The patient withdrew their consent');
    await expectAccessible(desk);
    await desk.getByRole('button', { name: 'Cancel the tests chosen' }).click();
    await expect(withdrawn).toHaveCount(0);
    await desk.goto('/withdrawn-testing');
    await expect(desk.getByRole('heading', { level: 1, name: 'Withdrawn consent to testing' })).toBeVisible();
    await expect(desk.getByRole('link', { name: number })).toHaveCount(0);
    await deskBrowser.close();
  });

  test('[REQ-BILL-032] a patient who agreed to bills by WhatsApp is sent what theirs came to, naming no test', async ({
    browser,
    request,
  }) => {
    test.slow();
    const labCode = inventedLabCode();
    await addOrderableTest(browser, labCode, `Blood count ${labCode}`);
    await priceWalkIn(browser, labCode, '450');
    const mobile = inventedMobile();
    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/');
    await registerWalkIn(desk, mobile);
    await desk.getByRole('region', { name: 'Privacy choices' }).getByRole('link', { name: 'Ask for consent' }).click();
    for (const purpose of ['Testing your samples and reporting the results', 'Bills by WhatsApp'])
      await desk.getByRole('checkbox', { name: `I agree to: ${purpose}` }).check();
    await desk.getByRole('button', { name: 'Send code' }).click();
    const code = /\d{6}/.exec(await messageTo(request, mobile, 'consent.mobile-check'))?.[0];
    if (code === undefined) throw new Error('No code in the message');
    await desk.getByRole('textbox', { name: 'Code from the message' }).fill(code);
    await desk.getByRole('button', { name: 'Record choices' }).click();
    await desk.getByRole('link', { name: 'Back to the record' }).click();
    await makeVisit(desk, labCode);
    await desk.getByRole('region', { name: 'Bill' }).getByRole('button', { name: 'Make bill' }).click();
    await expect(desk.getByRole('heading', { level: 1, name: 'Bill of Supply' })).toBeVisible();

    await desk.getByRole('button', { name: 'Send the amounts to the patient' }).click();

    await expect(desk.getByText(/^Sent to the patient by WhatsApp on /)).toBeVisible();
    await expectAccessible(desk);
    const message = await messageTo(request, mobile, 'billing.bill-summary', 'whatsapp');
    expect(message).toContain('is for Rs 450.00. Paid Rs 0.00, due Rs 450.00.');
    expect(message).not.toContain(labCode);
    await deskBrowser.close();
  });

  test('[REQ-CONS-006] [REQ-CONS-007] the patient asks for erasure at the desk and complains from their phone; the admin answers by the deadline', async ({
    browser,
    request,
  }) => {
    const mobile = inventedMobile();
    const fullName = `Kavita ${inventedFamilyName()}`;
    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/patients/new');
    await desk.getByLabel('Full name').fill(fullName);
    await choose(desk, 'Sex', 'Female');
    await choose(desk, 'Date of birth or age', 'Age');
    await desk.getByRole('textbox', { name: 'Age' }).fill('47');
    await desk.getByLabel('Mobile number 1').fill(mobile);
    await desk.getByRole('button', { name: 'Register patient' }).click();
    await expect(desk.getByRole('heading', { level: 1, name: fullName })).toBeVisible();
    const record = desk.url();

    // At the desk the patient asks for erasure, and shows an identity document.
    const requests = desk.getByRole('region', { name: 'Rights requests' });
    await requests.getByRole('link', { name: 'Record a request' }).click();
    await desk.getByRole('radio', { name: 'Erasure' }).check();
    await desk.getByRole('textbox', { name: 'Their request' }).fill('Please erase the data you hold about me.');
    await choose(desk, 'Checked by', 'Identity document');
    await desk.getByRole('combobox', { name: 'Document seen' }).selectOption({ label: 'Voter ID' });
    await expectAccessible(desk);
    await desk.getByRole('button', { name: 'Record request' }).click();
    await expect(desk.getByRole('status')).toContainText('Erasure: Recorded. It is due on');
    await expect(desk.getByRole('status')).toBeFocused();
    await desk.getByRole('link', { name: 'Back to the record' }).click();
    await expect(requests.getByText('In progress')).toHaveCount(1);
    await deskBrowser.close();

    // On their phone, from the link in the receipt, they see it and add a complaint, confirmed by a code.
    const receipt = await messageTo(request, mobile, 'consent.rights-request');
    expect(receipt).toContain('received your request on');
    const link = /https?:\/\/\S+\/p\/[A-Za-z0-9_-]{43}/.exec(receipt)?.[0];
    if (link === undefined) throw new Error(`No link in “${receipt}”`);
    const phoneBrowser = await browser.newContext({ ...devices['Pixel 7'], locale: 'en-IN' });
    const phone = await phoneBrowser.newPage();
    await phone.goto(link);
    await expect(phone.getByRole('heading', { level: 2, name: 'Your requests' })).toBeVisible();
    await expect(phone.getByText('The lab is working on it.')).toHaveCount(1);
    await expect(phone.getByText(/^Received on [\d-]+\. The lab answers by [\d-]+\.$/)).toHaveCount(1);
    await expect(phone.getByText('The lab answers within 30 days.')).toHaveCount(5);
    await expect(phone.getByText(fullName)).toHaveCount(0);
    await phone.getByRole('link', { name: 'Make a request' }).click();
    await phone.getByRole('radio', { name: /^Make a complaint/ }).check();
    await phone.getByRole('button', { name: 'Continue' }).click();
    await phone
      .getByRole('textbox', { name: 'Your request, in your own words' })
      .fill('My report was sent to an old number.');
    await phone.getByRole('button', { name: 'Send code' }).click();
    const code = /\d{6}/.exec(await messageTo(request, mobile, 'consent.mobile-check'))?.[0];
    if (code === undefined) throw new Error('No code in the message');
    await phone.getByRole('textbox', { name: 'Code from the message' }).fill(code);
    await expectAccessible(phone);
    await phone.getByRole('button', { name: 'Send my request' }).click();
    await expect(phone.getByRole('status')).toHaveText(
      'Your request is sent. The lab will write to you when it answers.',
    );
    await expect(phone.getByText('The lab is working on it.')).toHaveCount(2);
    await expectAccessible(phone);

    // The admin finds both in the queue by their deadlines, and answers the erasure in part.
    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', '/rights-requests');
    await expect(admin.getByRole('heading', { level: 1, name: 'Rights requests' })).toBeVisible();
    await expectAccessible(admin);
    await admin.goto(record);
    await admin.getByRole('region', { name: 'Rights requests' }).getByRole('link', { name: 'Erasure' }).click();
    await expect(admin.getByRole('heading', { level: 1, name: 'Erasure request' })).toBeFocused();
    await expect(admin.getByText(/with an identity document: Voter ID\.$/)).toBeVisible();
    await expect(admin.getByText(/^Due \d{2}-\d{2}-\d{4} /)).toBeVisible();
    await expect(admin.getByText('In progress')).toBeVisible();
    await choose(admin, 'Outcome', 'Partly completed');
    await admin
      .getByRole('textbox', { name: 'Answer to the patient' })
      .fill('We erased your data, except the records below.');
    await admin.getByRole('checkbox', { name: /^Signed reports and result data/ }).check();
    await expectAccessible(admin);
    await admin.getByRole('button', { name: 'Close request' }).click();
    await expect(admin.getByRole('heading', { name: /^Closed on .*: Partly completed\.$/ })).toBeVisible();
    await adminBrowser.close();

    // The patient reads the answer on their page, with the records kept and why.
    const answer = await messageTo(request, mobile, 'consent.rights-answer');
    expect(answer).toContain('has answered your request of');
    await phone.reload();
    await expect(phone.getByText(/^Done in part, on /)).toBeVisible();
    await expect(phone.getByText('We erased your data, except the records below.')).toBeVisible();
    await expect(phone.getByText(/^Signed reports and result data: kept for 10 years\. Basis: /)).toBeVisible();
    await expectAccessible(phone);
    expect((await phoneBrowser.cookies()).length).toBe(0);
    await phoneBrowser.close();
  });

  test('[REQ-CONS-008] [REQ-CONS-009] [REQ-CONS-010] the desk reports a breach; the admin assesses it, tells the Board and the patient affected, and closes it', async ({
    browser,
    request,
  }) => {
    const mobile = inventedMobile();
    const fullName = `Rekha ${inventedFamilyName()}`;
    const incident = `A desk tablet went missing, case ${randomUUID().slice(0, 8)}`;
    const deskBrowser = await browser.newContext();
    const desk = await deskBrowser.newPage();
    await signIn(desk, 'desk', '/patients/new');
    await desk.getByLabel('Full name').fill(fullName);
    await choose(desk, 'Sex', 'Female');
    await choose(desk, 'Date of birth or age', 'Age');
    await desk.getByRole('textbox', { name: 'Age' }).fill('39');
    await desk.getByLabel('Mobile number 1').fill(mobile);
    await desk.getByRole('button', { name: 'Register patient' }).click();
    const registered = desk.getByText(/^Patient P\d{8} registered\.$/);
    await expect(registered).toBeVisible();
    const patientNumber = /P\d{8}/.exec((await registered.textContent()) ?? '')?.[0];
    if (patientNumber === undefined) throw new Error('No patient ID after registering');

    // Whoever notices it reports it at once, with what they know; the desk can't see the register.
    await desk.getByRole('link', { name: 'Report a breach' }).click();
    await desk.getByRole('textbox', { name: 'What happened, in one line' }).fill(incident);
    await desk
      .getByRole('textbox', { name: 'What you know' })
      .fill('The tablet used for consent was not on the desk this morning. It has a screen lock.');
    await desk.getByRole('textbox', { name: 'Where it happened, if known' }).fill('The front desk');
    await expectAccessible(desk);
    await desk.getByRole('button', { name: 'Report the breach' }).click();
    await expect(
      desk.getByText(`Reported: ${incident}. The lab admin will see it on the breach register.`),
    ).toBeVisible();
    await deskBrowser.close();

    // The admin finds it on the register and assesses it: personal data, but not for CERT-In.
    const adminBrowser = await browser.newContext();
    const admin = await adminBrowser.newPage();
    await signIn(admin, 'admin', '/breaches');
    await expect(admin.getByRole('heading', { level: 1, name: 'Breach register' })).toBeVisible();
    await expectAccessible(admin);
    await admin.getByRole('link', { name: incident }).click();
    await expect(admin.getByRole('heading', { level: 1, name: incident })).toBeFocused();
    await choose(admin, 'Is it a personal data breach?', 'Yes');
    await choose(admin, 'Must CERT-In be told?', 'No');
    await admin.getByRole('combobox', { name: 'What kind of breach' }).selectOption({ label: 'Lost or stolen device' });
    await admin.getByRole('checkbox', { name: 'Name, age and sex' }).check();
    await admin.getByRole('checkbox', { name: 'Mobile numbers and addresses' }).check();
    await admin.getByRole('textbox', { name: 'About how many patients may be affected' }).fill('1');
    await admin.getByRole('checkbox', { name: 'Unwanted calls or messages' }).check();
    await admin.getByRole('checkbox', { name: 'Removed the access that was misused' }).check();
    await admin.getByRole('checkbox', { name: 'Never share a one-time code' }).check();
    await admin
      .getByRole('textbox', { name: 'Likely impact' })
      .fill('Someone holding the tablet could see the names and mobiles of patients who consented on it.');
    await expectAccessible(admin);
    await admin.getByRole('button', { name: 'Save as version 1' }).click();
    await expect(admin.getByText(/^Version 1, saved on /)).toBeVisible();
    await expect(admin.getByText("The assessment says CERT-In needn't be told.")).toBeVisible();
    await expect(admin.getByRole('heading', { level: 3, name: 'Notice of a personal data breach' })).toBeVisible();

    // The Board's intimation is copied into the Board's form, outside Lab OS, then recorded here.
    await choose(admin, 'Notice', 'Board: intimation');
    await expect(admin.getByRole('heading', { level: 3, name: 'Intimation of a personal data breach' })).toBeVisible();
    await choose(admin, 'Duty done', 'Board: intimation');
    await admin.getByRole('textbox', { name: 'Reference given back, if any' }).fill('E2E-INTIMATION');
    await admin.getByRole('button', { name: 'Record it' }).click();
    await expect(admin.getByText(/^Done on .*\. Reference: E2E-INTIMATION\.$/)).toBeVisible();

    // The patient affected is told by message, with a link to the notice on their privacy page.
    await choose(admin, 'Choose patients', 'By patient number');
    await admin.getByRole('textbox', { name: 'Patient numbers' }).fill(patientNumber);
    await admin.getByRole('button', { name: 'Add these patients' }).click();
    await expect(admin.getByText('Added 1 patient.')).toBeVisible();
    await expect(admin.getByText(/^The patients' notice was fixed on /)).toBeVisible();
    const message = await messageTo(request, mobile, 'consent.breach-notice');
    expect(message).toContain('must tell you about a breach that may affect your personal data');
    const link = /https?:\/\/\S+\/p\/[A-Za-z0-9_-]{43}/.exec(message)?.[0];
    if (link === undefined) throw new Error(`No link in “${message}”`);
    const phoneBrowser = await browser.newContext({ ...devices['Pixel 7'], locale: 'en-IN' });
    const phone = await phoneBrowser.newPage();
    await phone.goto(link);
    const notices = phone.getByRole('region', { name: 'Data breach notices' });
    await expect(notices.getByRole('heading', { level: 3, name: 'Notice of a personal data breach' })).toBeVisible();
    await expect(notices.getByText(/^Sent on /)).toBeVisible();
    await expect(notices.getByText('Never share a one-time code with anyone.')).toBeVisible();
    await expect(phone.getByText(fullName)).toHaveCount(0);
    await expectAccessible(phone);
    expect((await phoneBrowser.cookies()).length).toBe(0);
    await phoneBrowser.close();

    // The Board's report follows, from the assessment updated with the facts and what the lab is
    // changing; with every duty done, the admin closes it with what the lab learnt.
    await admin.reload();
    await expect(admin.getByText('Told', { exact: true })).toBeVisible();
    await admin
      .getByRole('textbox', { name: 'Facts and circumstances' })
      .fill('The tablet was left on the desk overnight and was gone in the morning.');
    await admin
      .getByRole('textbox', { name: 'Measures to prevent it happening again' })
      .fill('Tablets are locked away at the end of each day.');
    await admin.getByRole('button', { name: 'Save as version 2' }).click();
    await expect(admin.getByText(/^Version 2, saved on /)).toBeVisible();
    await choose(admin, 'Notice', 'Board: report');
    await expect(admin.getByRole('heading', { level: 3, name: 'Report on a personal data breach' })).toBeVisible();
    await choose(admin, 'Duty done', 'Board: report');
    await admin.getByRole('textbox', { name: 'Reference given back, if any' }).fill('E2E-REPORT');
    await admin.getByRole('button', { name: 'Record it' }).click();
    await expect(admin.getByText(/^Done on .*\. Reference: E2E-REPORT\.$/)).toBeVisible();
    await admin
      .getByRole('textbox', { name: 'Lessons learnt' })
      .fill('Tablets are locked away at the end of each day.');
    await expectAccessible(admin);
    await admin.getByRole('button', { name: 'Close the incident' }).click();
    await expect(admin.getByRole('heading', { level: 2, name: /^Closed on / })).toBeVisible();
    await admin.getByRole('link', { name: 'Back to the breach register' }).click();
    await choose(admin, 'Show', 'Closed');
    await expect(admin.getByRole('row', { name: new RegExp(incident) })).toBeVisible();

    // The records of processing, generated from the published notice, are reviewed and kept.
    await admin.getByRole('link', { name: 'Privacy notice' }).click();
    await admin.getByRole('link', { name: 'Records of processing' }).click();
    await expect(admin.getByRole('heading', { level: 1, name: 'Records of processing' })).toBeVisible();
    await expect(admin.getByText(/^Generated on .* from privacy notice version \d+\.$/)).toBeVisible();
    await admin
      .getByRole('textbox', { name: 'What you checked, if you want to say' })
      .fill('Checked after the breach drill.');
    await expectAccessible(admin);
    await admin.getByRole('button', { name: 'Record the review' }).click();
    await expect(admin.getByText(/^Review \d+ recorded\.$/)).toBeVisible();
    await adminBrowser.close();
  });
});
