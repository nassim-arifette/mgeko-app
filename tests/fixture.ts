import { readFileSync } from 'node:fs';
import { join } from 'node:path';

/** Recorded response of www.mgeko.cc (see tests/fixtures/README.md). */
export const fixture = (name: string): string => readFileSync(join(__dirname, 'fixtures', name), 'utf8');
export const fixtureJSON = <T>(name: string): T => JSON.parse(fixture(name)) as T;
