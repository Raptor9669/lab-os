import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { Button } from './button';
import { ChoiceGroup } from './choice-group';
import { Field } from './field';
import { Input } from './input';
import { Alert } from './surfaces';
import { Table } from './table';

describe('Field', () => {
  it('labels the control and describes it with its hint and error', () => {
    render(
      <Field id="mobile" label="Mobile number" hint="10 digits" error="Enter 10 digits" required>
        {(control) => <Input {...control} />}
      </Field>,
    );

    const input = screen.getByRole('textbox', { name: 'Mobile number' });
    expect(input).toHaveAccessibleDescription('10 digits Enter 10 digits');
    expect(input).toBeInvalid();
    expect(input).toBeRequired();
  });

  it('leaves a valid control unmarked', () => {
    render(
      <Field id="name" label="Name">
        {(control) => <Input {...control} />}
      </Field>,
    );

    const input = screen.getByRole('textbox', { name: 'Name' });
    expect(input).toBeValid();
    expect(input).not.toHaveAttribute('aria-describedby');
  });
});

describe('Button', () => {
  it('keeps the focus in the field while it sends the form, so a message there cannot move it from under the press', async () => {
    const user = userEvent.setup();
    const left = vi.fn();
    const sent = vi.fn((event: { preventDefault: () => void }) => {
      event.preventDefault();
    });
    render(
      <form onSubmit={sent}>
        <input aria-label="Name" onBlur={left} />
        <Button type="submit">Save</Button>
      </form>,
    );

    await user.click(screen.getByRole('textbox', { name: 'Name' }));
    await user.click(screen.getByRole('button', { name: 'Save' }));

    expect(sent).toHaveBeenCalledOnce();
    expect(left).not.toHaveBeenCalled();
  });
});

describe('ChoiceGroup', () => {
  function Sex() {
    const [value, setValue] = useState<'female' | 'male' | 'other' | undefined>(undefined);
    return (
      <ChoiceGroup
        name="sex"
        legend="Sex"
        value={value}
        onChange={setValue}
        choices={[
          { value: 'female', label: 'Female' },
          { value: 'male', label: 'Male' },
          { value: 'other', label: 'Other' },
        ]}
      />
    );
  }

  it('is chosen with the keyboard alone', async () => {
    const user = userEvent.setup();
    render(<Sex />);

    await user.tab();
    await user.keyboard(' ');
    expect(screen.getByRole('radio', { name: 'Female' })).toBeChecked();

    await user.keyboard('{ArrowRight}');
    expect(screen.getByRole('radio', { name: 'Male' })).toBeChecked();
    expect(screen.getByRole('radiogroup', { name: 'Sex' })).toBeInTheDocument();
  });

  it('is marked invalid only once its error shows, though it is required', () => {
    const choices = [
      { value: 'female', label: 'Female' },
      { value: 'male', label: 'Male' },
    ] as const;
    const { rerender } = render(
      <ChoiceGroup name="sex" legend="Sex" value={undefined} onChange={() => undefined} choices={choices} required />,
    );
    const group = screen.getByRole('radiogroup', { name: 'Sex' });
    expect(group).toBeRequired();
    expect(group).not.toBeInvalid();
    expect(screen.getByRole('radio', { name: 'Female' })).not.toBeInvalid();

    rerender(
      <ChoiceGroup
        name="sex"
        legend="Sex"
        value={undefined}
        onChange={() => undefined}
        choices={choices}
        error="Choose the patient's sex."
        required
      />,
    );
    expect(screen.getByRole('radiogroup', { name: 'Sex' })).toBeInvalid();
    expect(screen.getByRole('radiogroup', { name: 'Sex' })).toHaveAccessibleDescription("Choose the patient's sex.");
  });

  it('takes a click anywhere on a choice', async () => {
    const user = userEvent.setup();
    render(<Sex />);

    await user.click(screen.getByRole('radio', { name: 'Male' }));
    expect(screen.getByRole('radio', { name: 'Male' })).toBeChecked();
  });
});

describe('Button', () => {
  it('is a plain button unless told otherwise, so it never submits a form by accident', () => {
    render(<Button>Save</Button>);

    expect(screen.getByRole('button', { name: 'Save' })).toHaveAttribute('type', 'button');
  });

  it('can lend its look to a link', () => {
    render(
      <Button asChild>
        <a href="/patients/new">New patient</a>
      </Button>,
    );

    expect(screen.getByRole('link', { name: 'New patient' })).toHaveClass('bg-primary');
  });
});

describe('Alert', () => {
  it('interrupts for problems and waits for anything else', () => {
    render(
      <>
        <Alert tone="danger">Could not save</Alert>
        <Alert tone="info">Saved</Alert>
      </>,
    );

    expect(screen.getByRole('alert')).toHaveTextContent('Could not save');
    expect(screen.getByRole('status')).toHaveTextContent('Saved');
  });
});

describe('Table', () => {
  it('scrolls in its own positioned box, so hidden header text cannot widen the page', () => {
    render(
      <Table aria-label="Samples">
        <tbody>
          <tr>
            <td>0000000001</td>
          </tr>
        </tbody>
      </Table>,
    );
    const box = screen.getByRole('table', { name: 'Samples' }).parentElement;
    expect(box).toHaveClass('overflow-x-auto', 'relative');
  });

  it('is reached by keyboard only while it is wider than its box', () => {
    const measured: (() => void)[] = [];
    vi.stubGlobal(
      'ResizeObserver',
      class {
        constructor(measure: () => void) {
          measured.push(measure);
        }
        observe = () => undefined;
        disconnect = () => undefined;
      },
    );
    render(
      <Table aria-label="Bills">
        <tbody />
      </Table>,
    );
    const box = screen.getByRole('table', { name: 'Bills' }).parentElement;
    const width = vi.spyOn(Element.prototype, 'scrollWidth', 'get').mockReturnValue(1200);
    vi.spyOn(Element.prototype, 'clientWidth', 'get').mockReturnValue(800);
    expect(box).not.toHaveAttribute('tabindex');

    measured.forEach((measure) => {
      measure();
    });
    expect(box).toHaveAttribute('tabindex', '0');

    width.mockReturnValue(800);
    measured.forEach((measure) => {
      measure();
    });
    expect(box).not.toHaveAttribute('tabindex');
    vi.unstubAllGlobals();
  });
});
