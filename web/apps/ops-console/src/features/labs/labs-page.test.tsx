import { screen, within } from '@testing-library/react';
import { fakeApi, json } from '../../test/fake-api';
import { firstPage, lastPage, LABS_PATH, OPERATOR_SESSION_PATH, signedIn } from '../../test/fixtures';
import { renderApp } from '../../test/render-app';

describe('the labs', () => {
  it('lists each lab with its plan, a page at a time', async () => {
    const api = fakeApi({
      [`GET ${OPERATOR_SESSION_PATH}`]: signedIn(),
      [`GET ${LABS_PATH}`]: [json(firstPage), json(lastPage)],
    });

    const { user } = renderApp('/labs');

    const sharma = (await screen.findByRole('link', { name: 'Sharma Diagnostics' })).closest('tr');
    expect(sharma).not.toBeNull();
    expect(within(sharma as HTMLElement).getByText('starter, version 1')).toBeVisible();
    expect(within(sharma as HTMLElement).getByText('14-12-2027')).toBeVisible();

    await user.click(screen.getByRole('button', { name: 'Show more' }));

    const verma = (await screen.findByRole('link', { name: 'Verma Labs' })).closest('tr');
    expect(within(verma as HTMLElement).getByText('No plan')).toBeVisible();
    expect(within(verma as HTMLElement).getByText('Suspended')).toBeVisible();
    expect(screen.queryByRole('button', { name: 'Show more' })).toBeNull();
    expect(api.sentTo(`GET ${LABS_PATH}`)).toHaveLength(2);
    expect(api.unexpected).toEqual([]);
  });
});
