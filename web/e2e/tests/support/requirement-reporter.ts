import type { FullResult, Reporter, TestCase, TestResult } from '@playwright/test/reporter';
import { execFileSync } from 'node:child_process';
import { mkdirSync, rmSync, writeFileSync } from 'node:fs';
import { join, relative } from 'node:path';

/** Where the journeys' results go, for the validation pack (tools/validation-report, ADR-095). */
const RESULTS = join(import.meta.dirname, '../../requirement-results');
const TESTS = join(import.meta.dirname, '..');
const REQUIREMENT = /\[(REQ-[A-Z]+-\d{3})\]/g;

type Status = 'PASSED' | 'FAILED' | 'ABORTED';

/** One journey's outcome for one requirement, as libs/testkit's RequirementResult has it. */
interface RequirementResult {
  requirement: string;
  test: string;
  status: Status;
}

/**
 * Writes the outcome of each journey that names requirements (`[REQ-…]` in its title) in the format
 * the JUnit listener writes, with the commit the journeys ran on, so the validation pack can count
 * them (implementation guide §13.1). Each run replaces the last one's results: the pack wants a run
 * of every journey on the commit it is built from.
 */
export default class RequirementReporter implements Reporter {
  private readonly results: RequirementResult[] = [];

  onBegin(): void {
    rmSync(RESULTS, { recursive: true, force: true });
  }

  onTestEnd(test: TestCase, result: TestResult): void {
    const requirements = new Set([...test.title.matchAll(REQUIREMENT)].map((match) => match[1] ?? ''));
    if (requirements.size === 0) return;
    const name = `e2e ${relative(TESTS, test.location.file)} › ${test.titlePath().slice(3).join(' › ')}`;
    const status = statusOf(result.status);
    for (const requirement of [...requirements].sort()) this.results.push({ requirement, test: name, status });
  }

  onEnd(result: FullResult): void {
    if (this.results.length === 0) return;
    mkdirSync(RESULTS, { recursive: true });
    writeFileSync(join(RESULTS, 'requirements-e2e.json'), `${JSON.stringify(this.results, null, 2)}\n`);
    writeFileSync(
      join(RESULTS, 'run.json'),
      `${JSON.stringify({ commit: commit(), status: result.status }, null, 2)}\n`,
    );
  }

  printsToStdio(): boolean {
    return false;
  }
}

function statusOf(status: TestResult['status']): Status {
  switch (status) {
    case 'passed':
      return 'PASSED';
    case 'skipped':
    case 'interrupted':
      return 'ABORTED';
    case 'failed':
    case 'timedOut':
      return 'FAILED';
  }
}

/** The commit the journeys ran on: CI's, or the checkout's. */
function commit(): string {
  return process.env['GITHUB_SHA'] ?? execFileSync('git', ['rev-parse', 'HEAD'], { encoding: 'utf8' }).trim();
}
