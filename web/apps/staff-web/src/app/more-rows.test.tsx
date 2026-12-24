import { render, screen } from '@testing-library/react';
import { createI18n } from '@labos/i18n';
import { I18nextProvider } from 'react-i18next';
import { MoreRows } from './more-rows';

const show = (props: Parameters<typeof MoreRows>[0]) =>
  render(
    <I18nextProvider i18n={createI18n('en')}>
      <MoreRows {...props} />
    </I18nextProvider>,
  );

describe('a list that was cut', () => {
  it('says there is more, and how to see it', () => {
    show({ more: true });
    expect(
      screen.getByText(/There are more than are listed here. The next ones show as these are done./),
    ).toBeVisible();
  });

  it('gives its own way to see the rest', () => {
    show({ more: true, hint: 'Choose a day.' });
    expect(screen.getByText(/There are more than are listed here. Choose a day./)).toBeVisible();
  });

  it('says nothing about a whole list', () => {
    const { container } = show({ more: undefined });
    expect(container).toBeEmptyDOMElement();
  });
});
