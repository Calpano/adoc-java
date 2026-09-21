import { describe, it } from 'node:test'
import assert from 'node:assert'
import ospath from 'node:path'
import loadTests, { resolveTestSuites } from '../lib/test-loader.js'
import { toModuleContext } from '../lib/helpers.js'

const PACKAGE_DIR = ospath.join(toModuleContext(import.meta).__dirname, '../..')
const FIXTURES_DIR = ospath.join(toModuleContext(import.meta).__dirname, 'fixtures/test-loader')

const countTests = (entries) =>
  entries.reduce((acc, entry) => acc + (entry.type === 'test' ? 1 : countTests(entry.entries)), 0)

const findTest = (entries, basename) => {
  for (const entry of entries) {
    const found =
      entry.type === 'test'
        ? entry.data.basename === basename
          ? entry
          : undefined
        : findTest(entry.entries, basename)
    if (found) return found
  }
}

const fixtureTests = await loadTests(FIXTURES_DIR, FIXTURES_DIR)

describe('loadTests()', () => {
  it('should discover exactly one test per input fixture', () => {
    assert.strictEqual(countTests(fixtureTests), 7)
  })
  it('should sort tests before directories and prune directories without tests', () => {
    const outline = (entries) =>
      entries.map((entry) => (entry.type === 'dir' ? { [entry.name]: outline(entry.entries) } : entry.name))
    assert.deepStrictEqual(outline(fixtureTests), [
      'custom name',
      'ensure newline',
      'no output',
      'simple',
      'trim',
      { nested: ['child', { deeper: ['grandchild'] }] },
    ])
  })
  it('should derive the test name from the basename and resolve paths relative to the base directory', () => {
    const { name, condition, data } = findTest(fixtureTests, 'simple')
    assert.strictEqual(name, 'simple')
    assert.strictEqual(condition, undefined)
    assert.strictEqual(data.inputPath, 'simple-input.adoc')
    assert.strictEqual(data.outputPath, 'simple-output.json')
    const { data: nestedData } = findTest(fixtureTests, 'grandchild')
    assert.strictEqual(nestedData.inputPath, ospath.join('nested', 'deeper', 'grandchild-input.adoc'))
    assert.strictEqual(nestedData.outputPath, ospath.join('nested', 'deeper', 'grandchild-output.json'))
  })
  it('should parse the expected output and strip locations', () => {
    const { data } = findTest(fixtureTests, 'simple')
    assert.strictEqual(data.input, 'hello')
    assert.deepStrictEqual(data.expected, [
      {
        name: 'text',
        type: 'string',
        value: 'hello',
        location: [
          { line: 1, col: 1 },
          { line: 1, col: 5 },
        ],
      },
    ])
    assert.deepStrictEqual(data.expectedWithoutLocations, [{ name: 'text', type: 'string', value: 'hello' }])
  })
  it('should apply the name and skip condition from the test config', () => {
    const { name, condition } = findTest(fixtureTests, 'named')
    assert.strictEqual(name, 'custom name')
    assert.strictEqual(condition, 'skip')
  })
  it('should apply the only condition and trim trailing whitespace when configured', () => {
    const { condition, data } = findTest(fixtureTests, 'trim')
    assert.strictEqual(condition, 'only')
    assert.strictEqual(data.input, 'trailing spaces')
  })
  it('should ensure a trailing newline when configured', () => {
    const { data } = findTest(fixtureTests, 'ensure-newline')
    assert.strictEqual(data.input, 'no newline\n')
  })
  it('should leave the expected output undefined when the output file is missing', () => {
    const { data } = findTest(fixtureTests, 'no-output')
    assert.strictEqual(data.input, 'orphan')
    assert.strictEqual(data.expected, undefined)
    assert.strictEqual(data.expectedWithoutLocations, undefined)
  })
})

describe('resolveTestSuites()', () => {
  const inlineEntry = { type: 'test', name: 'strong' }
  const blockEntry = { type: 'test', name: 'paragraph' }

  it('should resolve inline and block suites from the standard tests directory', async () => {
    const testsDir = ospath.join(PACKAGE_DIR, 'tests')
    const suites = resolveTestSuites(await loadTests(testsDir), testsDir)
    assert.deepStrictEqual(
      suites.map((it) => it.type),
      ['inline', 'block']
    )
    for (const suite of suites) {
      assert.ok(suite.entries.length > 0, `expected the ${suite.type} suite to contain entries`)
    }
  })

  it('should resolve inline and block suites when both directories are present', () => {
    const tests = [
      { type: 'dir', name: 'block', entries: [blockEntry] },
      { type: 'dir', name: 'inline', entries: [inlineEntry] },
    ]
    assert.deepStrictEqual(resolveTestSuites(tests, ospath.join(PACKAGE_DIR, 'tests')), [
      { type: 'inline', entries: [inlineEntry] },
      { type: 'block', entries: [blockEntry] },
    ])
  })

  it('should resolve a single suite when only one type directory is present', () => {
    const tests = [{ type: 'dir', name: 'block', entries: [blockEntry] }]
    assert.deepStrictEqual(resolveTestSuites(tests, ospath.join(PACKAGE_DIR, 'custom-tests')), [
      { type: 'block', entries: [blockEntry] },
    ])
  })

  it('should infer the type from the tests directory path when no type directory is present', () => {
    const tests = [{ type: 'dir', name: 'section', entries: [blockEntry] }]
    assert.deepStrictEqual(resolveTestSuites(tests, ospath.join(PACKAGE_DIR, 'tests', 'block', 'section')), [
      { type: 'block', entries: tests },
    ])
  })

  it('should infer the type from the tests directory itself', () => {
    const tests = [inlineEntry]
    assert.deepStrictEqual(resolveTestSuites(tests, ospath.join(PACKAGE_DIR, 'tests', 'inline')), [
      { type: 'inline', entries: tests },
    ])
  })

  it('should infer the type from the deepest matching path segment', () => {
    const tests = [blockEntry]
    assert.deepStrictEqual(resolveTestSuites(tests, ospath.join(ospath.sep, 'inline', 'custom', 'block', 'section')), [
      { type: 'block', entries: tests },
    ])
  })

  it('should resolve a relative tests directory', () => {
    const tests = [blockEntry]
    assert.deepStrictEqual(resolveTestSuites(tests, ospath.join('tests', 'block', 'section')), [
      { type: 'block', entries: tests },
    ])
  })

  it('should throw an explicit error when the type cannot be determined', () => {
    const testsDir = ospath.join(PACKAGE_DIR, 'custom-tests')
    assert.throws(() => resolveTestSuites([{ type: 'dir', name: 'section', entries: [blockEntry] }], testsDir), {
      message: new RegExp(
        'Unable to determine the test type \\(inline or block\\) for the tests directory: .*custom-tests\\n' +
          'The tests directory must either contain an "inline" and/or a "block" subdirectory'
      ),
    })
  })
})
