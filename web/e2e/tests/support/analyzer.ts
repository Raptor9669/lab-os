import { createServer, type AddressInfo, type Server, type Socket } from 'node:net';

/*
 * A synthetic analyzer on the loopback, for journeys only: it speaks ASTM as CLSI LIS01-A2 and
 * LIS02-A2 describe, and is no make or model's traffic. Its header names the sender SYNTHETIC, as
 * tools/replay/corpus/synthetic-lis02-a2 does, and every sample ID and value it sends is made up.
 */

const ENQ = 0x05;
const ACK = 0x06;
const NAK = 0x15;
const EOT = 0x04;
const STX = '\x02';
const ETX = '\x03';
const CR = '\r';
const LF = '\n';
/** How long the host has to answer each step before the analyzer gives up (LIS01-A2 allows 15 seconds). */
const ANSWER_MS = 15_000;

/** One result the analyzer reports for a sample. */
export interface AnalyzerResult {
  sampleId: string;
  code: string;
  value: string;
  units: string;
  flags: string;
}

/** A frame as LIS01-A2 lays it out: its number, the text, ETX, and the checksum of both. */
export function frame(number: number, text: string): string {
  const body = `${String(number % 8)}${text}${CR}${ETX}`;
  let sum = 0;
  for (const char of body) sum = (sum + char.charCodeAt(0)) % 256;
  return `${STX}${body}${sum.toString(16).toUpperCase().padStart(2, '0')}${CR}${LF}`;
}

/** The records of a message reporting [results] for one sample, completed at [completed] (yyyyMMddHHmmss). */
export function resultRecords(results: AnalyzerResult[], completed: string): string[] {
  const sampleId = results[0]?.sampleId ?? '';
  return [
    `H|\\^&|||SYNTHETIC^1.0|||||||P|LIS2-A2|${completed}`,
    'P|1',
    `O|1|${sampleId}||${results.map((result) => `^^^${result.code}`).join('\\')}|R||||||N||||||||||||||F`,
    ...results.map(
      (result, index) =>
        `R|${String(index + 1)}|^^^${result.code}|${result.value}|${result.units}||${result.flags}||F||||${completed}|SYN-1`,
    ),
    'L|1|N',
  ];
}

/**
 * The analyzer, listening on the loopback for the Lab Connect agent to connect to it, as an
 * analyzer on the lab's network does. It sends a message only when told to.
 */
export class SyntheticAnalyzer {
  private readonly server: Server;
  private socket: Socket | undefined;
  private received: number[] = [];
  private waiting: (() => void) | undefined;

  private constructor() {
    this.server = createServer((socket) => {
      this.socket?.destroy();
      this.socket = socket;
      this.received = [];
      socket.on('data', (chunk: Buffer) => {
        this.received.push(...chunk);
        this.waiting?.();
      });
    });
  }

  static async start(): Promise<SyntheticAnalyzer> {
    const analyzer = new SyntheticAnalyzer();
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

  /** Sends [results] in one message: ENQ, each record in a frame the host must acknowledge, then EOT. */
  async send(results: AnalyzerResult[], completed: string): Promise<void> {
    const socket = this.socket;
    if (socket === undefined) throw new Error('The agent has not connected to the analyzer');
    socket.write(Buffer.from([ENQ]));
    await this.expect(ACK, 'ENQ');
    for (const [index, record] of resultRecords(results, completed).entries()) {
      socket.write(frame(index + 1, record), 'ascii');
      await this.expect(ACK, record.slice(0, 1));
    }
    socket.write(Buffer.from([EOT]));
  }

  async close(): Promise<void> {
    this.socket?.destroy();
    await new Promise<void>((resolve) => {
      this.server.close(() => {
        resolve();
      });
    });
  }

  /** Waits for the host's next byte, which must be [wanted]. */
  private async expect(wanted: number, after: string): Promise<void> {
    const byte = await this.next();
    if (byte !== wanted) {
      const answer = byte === NAK ? 'NAK' : `0x${byte.toString(16)}`;
      throw new Error(`The host answered ${after} with ${answer}`);
    }
  }

  private async next(): Promise<number> {
    const deadline = Date.now() + ANSWER_MS;
    while (this.received.length === 0) {
      if (Date.now() > deadline) throw new Error('The host did not answer in time');
      await new Promise<void>((resolve) => {
        const timer = setTimeout(resolve, ANSWER_MS);
        this.waiting = () => {
          clearTimeout(timer);
          resolve();
        };
      });
      this.waiting = undefined;
    }
    return this.received.shift() ?? -1;
  }
}
