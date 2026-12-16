import { expect, type Locator, type Page } from '@playwright/test';
import { type ChildProcess, execFileSync, spawn } from 'node:child_process';
import { mkdtempSync, rmSync } from 'node:fs';
import { createServer, type AddressInfo } from 'node:net';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

import { expectAccessible } from './accessibility';

const ROOT = join(import.meta.dirname, '../../../..');
const AGENT = join(ROOT, 'lab-connect/agent/build/install/lab-connect/bin/lab-connect');

/** Builds the Lab Connect agent from this checkout, so journeys run the code under test. */
export function buildAgent(): void {
  execFileSync(join(ROOT, 'gradlew'), ['--quiet', ':lab-connect:agent:installDist'], { cwd: ROOT, stdio: 'inherit' });
}

/** A label printer on the loopback, listening as network label printers do: it keeps each job it receives. */
export interface FakePrinter {
  port: number;
  /** Each connection's bytes, as ASCII, once the agent has finished sending. */
  jobs: string[];
  close: () => Promise<void>;
}

export async function startFakePrinter(): Promise<FakePrinter> {
  const jobs: string[] = [];
  const server = createServer((socket) => {
    const chunks: Buffer[] = [];
    socket.on('data', (chunk: Buffer) => chunks.push(chunk));
    socket.on('end', () => {
      jobs.push(Buffer.concat(chunks).toString('ascii'));
      socket.end();
    });
  });
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
  return {
    port: (server.address() as AddressInfo).port,
    jobs,
    close: () =>
      new Promise<void>((resolve) => {
        server.close(() => {
          resolve();
        });
      }),
  };
}

/**
 * A Lab Connect agent with a home folder of its own, as on a PC of the lab's: enrolled with a code
 * the lab admin made, then running until stopped.
 */
export class Agent {
  private readonly home = mkdtempSync(join(tmpdir(), 'lab-connect-e2e-'));
  private running: ChildProcess | undefined;

  enrol(server: string, lab: string, code: string): void {
    execFileSync(AGENT, ['enrol', '--server', server, '--lab', lab, '--code', code, '--home', this.home], {
      stdio: 'inherit',
    });
  }

  run(): void {
    this.running = spawn(AGENT, ['run', '--home', this.home], { stdio: 'inherit' });
  }

  async stop(): Promise<void> {
    const running = this.running;
    if (running?.exitCode === null) {
      const exited = new Promise((resolve) => running.once('exit', resolve));
      running.kill('SIGTERM');
      await exited;
    }
    rmSync(this.home, { recursive: true, force: true });
  }
}

/**
 * The lab admin, signed in on [admin], adds a PC named [pc] at the main site, and [agent] enrols
 * with the code it shows and runs, until the PC is online. Returns the PC's card on the screen.
 */
export async function enrolPc(admin: Page, agent: Agent, server: string, pc: string): Promise<Locator> {
  await admin.goto('/lab-connect');
  await admin.getByRole('button', { name: 'Add a PC' }).click();
  const enrol = admin.getByRole('region', { name: 'Add a PC' });
  await enrol.getByRole('combobox', { name: 'Site' }).selectOption({ label: 'Demo Diagnostics, Sector 14' });
  await enrol.getByRole('textbox', { name: "The PC's name" }).fill(pc);
  await enrol.getByRole('button', { name: 'Make a code' }).click();
  const made = admin.getByRole('region', { name: `Enrol ${pc}` });
  await expect(made.getByText('One-time code')).toBeVisible();
  const command = (await made.locator('code').textContent()) ?? '';
  const [, lab = '', oneTimeCode = ''] = /--lab (\S+) --code (\S+)$/.exec(command) ?? [];
  await expectAccessible(admin);

  agent.enrol(server, lab, oneTimeCode);
  agent.run();
  await made.getByRole('button', { name: 'Done' }).click();
  const device = admin.getByRole('region', { name: pc, exact: true });
  await expect(async () => {
    await admin.reload();
    await expect(device.getByText('Online', { exact: true })).toBeVisible({ timeout: 1_000 });
  }).toPass({ timeout: 30_000 });
  return device;
}
