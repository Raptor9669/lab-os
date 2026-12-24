import { createServer, type AddressInfo, type Server, type Socket } from 'node:net';

/*
 * A synthetic HL7 v2 analyzer on the loopback, for journeys only. It sends results in ORU^R01
 * messages of version 2.5.1 over MLLP, as the standard describes, and is no make or model's traffic:
 * its header names the sender SYNTHETIC, and every sample ID and value it sends is made up.
 */

const VT = '\x0b';
const FS = '\x1c';
const CR = '\r';
/** How long the host has to acknowledge a message. */
const ANSWER_MS = 15_000;

/** A control's value: the sample ID the analyzer calls it by, and the code and value measured. */
export interface ControlValue {
  sampleId: string;
  code: string;
  value: string;
  units: string;
}

/** The message [id] reporting [control], whose specimen has the role of a control (SPM-11, Q). */
export function controlMessage(id: string, control: ControlValue): string {
  const segments = [
    `MSH|^~\\&|SYNTHETIC|LAB|||20261215093000||ORU^R01^ORU_R01|${id}|P|2.5.1`,
    'PID|1',
    `OBR|1||${id}|QC`,
    `OBX|1|NM|${control.code}||${control.value}|${control.units}|||||F`,
    `SPM|1|${control.sampleId}|||||||||Q`,
  ];
  return `${VT}${segments.map((segment) => segment + CR).join('')}${FS}${CR}`;
}

/** The analyzer, listening on the loopback for the Lab Connect agent to connect to it. */
export class SyntheticHl7Analyzer {
  private readonly server: Server;
  private socket: Socket | undefined;
  private heard = '';
  private sent = 0;

  private constructor() {
    this.server = createServer((socket) => {
      this.socket?.destroy();
      this.socket = socket;
      this.heard = '';
      socket.on('data', (chunk: Buffer) => {
        this.heard += chunk.toString('latin1');
      });
    });
  }

  static async start(): Promise<SyntheticHl7Analyzer> {
    const analyzer = new SyntheticHl7Analyzer();
    await new Promise<void>((resolve) => analyzer.server.listen(0, '127.0.0.1', resolve));
    return analyzer;
  }

  get port(): number {
    return (this.server.address() as AddressInfo).port;
  }

  /** Whether the agent is connected. */
  get connected(): boolean {
    return this.socket !== undefined && !this.socket.destroyed;
  }

  /** Sends [control], and returns how the host acknowledged it, such as AA. */
  async send(control: ControlValue): Promise<string> {
    const socket = this.socket;
    if (socket === undefined) throw new Error('The agent has not connected to the analyzer');
    this.sent += 1;
    const id = String(this.sent);
    const answer = new RegExp(`MSA\\|([A-Z]{2})\\|${id}(?:\\||\r)`);
    socket.write(controlMessage(id, control), 'latin1');
    const deadline = Date.now() + ANSWER_MS;
    while (Date.now() < deadline) {
      const code = answer.exec(this.heard)?.[1];
      if (code !== undefined) return code;
      await new Promise<void>((resolve) => setTimeout(resolve, 50));
    }
    throw new Error('The host did not acknowledge the message in time');
  }

  async close(): Promise<void> {
    this.socket?.destroy();
    await new Promise<void>((resolve) => {
      this.server.close(() => {
        resolve();
      });
    });
  }
}
