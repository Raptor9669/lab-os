import { screen } from '@testing-library/react';
import { fakeApi } from '../../test/fake-api';
import { childPatient, consentCapture, patientConsents, patientRecord, signedIn } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

const guardian = { name: 'Test Parent', relationship: 'parent' } as const;

/** The record of a patient whose choices were recorded at the desk, by [chosenBy] if not by them. */
function show(child: boolean, chosenBy?: typeof guardian) {
  const of = childPatient('parent');
  const capture = { ...consentCapture(['testing-and-reporting'], of), ...(chosenBy && { guardian: chosenBy }) };
  fakeApi({
    ...signedIn(),
    ...patientRecord(of, { ...patientConsents(of), child, lastCapture: capture }),
  });
  renderApp(`/patients/${of.id}`);
}

describe('who chose for a patient', () => {
  it("names the parent who chose for a child, and asks for one when nobody's name was kept", async () => {
    show(true, guardian);
    expect(await screen.findByText('Chosen by Test Parent, their parent.')).toBeInTheDocument();
    expect(screen.queryByText(/name no parent or guardian/)).not.toBeInTheDocument();
  });

  it("warns that a child's choices name no parent or guardian", async () => {
    show(true);
    expect(
      await screen.findByText(/^This patient may be under 18, and these choices name no parent/),
    ).toBeInTheDocument();
  });

  it('asks a patient who has turned 18 for their own choices', async () => {
    show(false, guardian);
    expect(
      await screen.findByText(/^A parent or guardian chose for this patient, who is 18 or older now/),
    ).toBeInTheDocument();
  });
});
