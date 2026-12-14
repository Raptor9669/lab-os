import { devices, expect, test } from '@playwright/test';

import { expectAccessible } from './support/accessibility';
import { inventedFamilyName, inventedLabPhone, inventedMobile } from './support/demo-tenant';
import { choose } from './support/forms';
import { messageTo } from './support/messages';
import { signIn } from './support/staff';

/*
 * The demo tenant's notice text is tools/dev/demo-notices/: demo text that counsel has not approved.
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
    await expect(choices.getByText('Not asked')).toHaveCount(4);
    await choices.getByRole('link', { name: 'Ask for consent' }).click();

    // The patient reads the notice in Hindi, and agrees to two purposes of four.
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
    expect(message).toContain('Demo Diagnostics में अपनी गोपनीयता संबंधी पसंद');
    const code = /\d{6}/.exec(message)?.[0];
    if (code === undefined) throw new Error(`No code in “${message}”`);
    await desk.getByRole('textbox', { name: 'Code from the message' }).fill(code);
    await desk.getByRole('button', { name: 'Record choices' }).click();

    await expect(desk.getByText(/^Choices recorded on \d{2}-\d{2}-\d{4} /)).toBeFocused();
    await expectAccessible(desk);
    expect(await messageTo(request, mobile, 'consent.receipt')).toContain('Demo Diagnostics ने');

    await desk.getByRole('link', { name: 'Back to the record' }).click();
    await expect(choices.getByText('Agreed')).toHaveCount(2);
    await expect(choices.getByText('Declined')).toHaveCount(2);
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
    await expect(choices.getByText('Declined')).toHaveCount(3);
    await deskBrowser.close();
  });
});
