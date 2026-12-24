import { expect, type Locator, type Page } from '@playwright/test';
import { type ChildProcess, execFileSync, spawn } from 'node:child_process';
import { mkdtempSync, rmSync } from 'node:fs';
import { createServer, type AddressInfo } from 'node:net';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

import { expectAccessible } from './accessibility';

const ROOT = join(import.meta.dirname, '../../../..');
const AGENT = join(ROOT, 'lab-connect/agent/build/install/lab-connect/bin/lab-connect');
const SIGNER = join(ROOT, 'lab-connect/signer/build/test-signer/bin/lab-connect-test-signer');
/** The local signing PKI the development server trusts for DSC certificates (tools/dev). */
const SIGNING_PKI = process.env['LABOS_E2E_SIGNING_PKI'] ?? join(ROOT, 'tools/dev/.state/signing-pki/signing-pki.p12');

/**
 * Builds the Lab Connect agent, and the signing helper with a test token in place of a DSC, from
 * this checkout, so journeys run the code under test.
 */
export function buildAgent(): void {
  execFileSync(
    join(ROOT, 'gradlew'),
    ['--quiet', ':lab-connect:agent:installDist', ':lab-connect:signer:installTestSigner'],
    { cwd: ROOT, stdio: 'inherit' },
  );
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

/**
 * A signing helper with a home folder of its own, as on a signatory's PC. Its token is a test one,
 * with a certificate in the name it is given from the local signing PKI, and it enters the PIN at
 * once. It pairs with the code it prints, then runs until stopped.
 */
export class SigningHelper {
  private readonly home = mkdtempSync(join(tmpdir(), 'lab-connect-signer-e2e-'));
  private pairing: ChildProcess | undefined;
  private running: ChildProcess | undefined;

  /** Starts pairing with [lab] at [server], and resolves with the code the signatory enters. */
  startPairing(server: string, lab: string): Promise<string> {
    const pairing = spawn(SIGNER, ['pair', '--server', server, '--lab', lab, '--home', this.home], {
      stdio: ['ignore', 'pipe', 'inherit'],
    });
    this.pairing = pairing;
    return new Promise((resolve, reject) => {
      let printed = '';
      pairing.stdout.on('data', (chunk: Buffer) => {
        printed += chunk.toString('utf8');
        const code = /Pairing code: (\S+)/.exec(printed)?.[1];
        if (code !== undefined) resolve(code);
      });
      pairing.once('exit', (status) => {
        reject(new Error(`The signing helper stopped pairing with status ${String(status)}: ${printed}`));
      });
    });
  }

  /** Waits until the signatory has entered the code, and the helper holds its certificate. */
  async paired(): Promise<void> {
    const pairing = this.pairing;
    if (pairing === undefined) throw new Error('The signing helper has not started pairing');
    if (pairing.exitCode === null) await new Promise((resolve) => pairing.once('exit', resolve));
    if (pairing.exitCode !== 0) throw new Error(`The signing helper failed to pair: ${String(pairing.exitCode)}`);
  }

  /** Runs the helper, its token's certificate issued in [registeredName]. */
  run(registeredName: string): void {
    this.running = spawn(SIGNER, ['run', '--home', this.home, '--name', registeredName, '--pki', SIGNING_PKI], {
      stdio: 'inherit',
    });
  }

  async stop(): Promise<void> {
    for (const child of [this.pairing, this.running]) {
      if (child?.exitCode === null) {
        const exited = new Promise((resolve) => child.once('exit', resolve));
        child.kill('SIGTERM');
        await exited;
      }
    }
    rmSync(this.home, { recursive: true, force: true });
  }
}
