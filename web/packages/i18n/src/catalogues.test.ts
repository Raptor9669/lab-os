import { languages, resources } from './resources';

type Catalogue = Record<string, unknown>;

/** Every message in [catalogue], by its dotted key. */
function messages(catalogue: Catalogue, prefix = ''): Map<string, string> {
  const found = new Map<string, string>();
  for (const [key, value] of Object.entries(catalogue)) {
    const path = prefix + key;
    if (typeof value === 'string') found.set(path, value);
    else for (const [nested, message] of messages(value as Catalogue, `${path}.`)) found.set(nested, message);
  }
  return found;
}

function placeholders(message: string): string[] {
  return [...message.matchAll(/{{\s*(\w+)\s*}}/g)].map((match) => match[1] ?? '').sort();
}

const english = messages(resources.en);

describe.each(languages.filter((language) => language !== 'en'))('the %s catalogue', (language) => {
  const translated = messages(resources[language]);

  it('has every English message, and no others', () => {
    expect([...translated.keys()].sort()).toEqual([...english.keys()].sort());
  });

  it('keeps every placeholder of the English message', () => {
    for (const [key, message] of english) {
      expect({ key, placeholders: placeholders(translated.get(key) ?? '') }).toEqual({
        key,
        placeholders: placeholders(message),
      });
    }
  });
});

describe.each(languages)('every %s message', (language) => {
  const catalogue = messages(resources[language]);

  it('has text', () => {
    for (const [key, message] of catalogue)
      expect({ key, empty: message.trim() === '' }).toEqual({ key, empty: false });
  });

  it('comes in every plural form English needs', () => {
    for (const key of catalogue.keys()) {
      if (key.endsWith('_one')) expect(catalogue.has(key.replace(/_one$/, '_other'))).toBe(true);
    }
  });
});

describe('problem messages', () => {
  // Every problem code the server defines, so a new code can't reach a screen untranslated. Codes
  // start with the module's name (guide §7.2), which is a folder under com/labos.
  const sources = import.meta.glob<string>('../../../../server/src/main/kotlin/com/labos/**/*.kt', {
    query: '?raw',
    import: 'default',
    eager: true,
  });
  const modules = new Set(
    Object.keys(sources).flatMap((path) => /\/com\/labos\/([a-z]+)\//.exec(path)?.slice(1, 2) ?? []),
  );
  const codePattern = new RegExp(`"((?:${[...modules].map((name) => name.toUpperCase()).join('|')})_[A-Z0-9_]+)"`, 'g');
  const serverCodes = new Set(
    Object.values(sources).flatMap((source) => [...source.matchAll(codePattern)].map((match) => match[1])),
  );

  it('finds the server code', () => {
    expect(modules).toContain('platform');
    expect(serverCodes).toContain('PLATFORM_NOT_FOUND');
  });

  it.each(languages)('cover every code the server returns, in %s', (language) => {
    const errors = Object.keys(resources[language].common.errors);
    const missing = [...serverCodes].filter((code) => code !== undefined && !errors.includes(code));
    expect(missing).toEqual([]);
  });
});
