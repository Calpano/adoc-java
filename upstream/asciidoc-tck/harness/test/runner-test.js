import { afterEach, describe, it } from 'node:test'
import assert from 'node:assert'
import ospath from 'node:path'
import runner from '#runner'
import { toModuleContext } from '../lib/helpers.js'

const ECHO_ADAPTER_DIR = ospath.join(toModuleContext(import.meta).__dirname, 'sample-adapters/echo')

import loadTests from '../lib/test-loader.js'

const PACKAGE_DIR = ospath.join(toModuleContext(import.meta).__dirname, '../..')
const countTests = (entries) =>
  entries.reduce((acc, entry) => acc + (entry.type === 'test' ? 1 : countTests(entry.entries)), 0)

const tests = await loadTests(ospath.join(PACKAGE_DIR, 'tests'))
const testsCount = countTests(tests)

describe('runner()', () => {
  afterEach(() => {
    // the runner passes the tests directory to the test suite as an environment variable
    delete process.env.ASCIIDOC_TCK_TESTS
  })
  it('should fail when using an non existing command adapter', async () => {
    const testsResult = await runner({
      adapter: {
        cli: {
          command: 'non-existing-command-adapter',
        },
      },
      reporter: false,
    })
    assert.strictEqual(testsResult.fail, testsCount)
  })
  it('should fail when using an non existing server adapter', async () => {
    const testsResult = await runner({
      adapter: {
        server: {
          url: 'http://noop',
        },
      },
      reporter: false,
    })
    assert.strictEqual(testsResult.fail, testsCount)
  })
  it('should succeed when using the echo adapter', async () => {
    const testsResult = await runner({
      adapter: {
        cli: {
          command: `npx node ${ECHO_ADAPTER_DIR}/index.js`,
        },
      },
      reporter: false,
    })
    assert.deepStrictEqual(testsResult.errors, [])
    assert.strictEqual(testsResult.fail, 0)
    assert.strictEqual(testsResult.pass, testsCount)
  })
  it('should run only the tests from a directory located inside a type directory', async () => {
    const testsDir = ospath.join(PACKAGE_DIR, 'tests/block/section')
    const expectedCount = countTests(await loadTests(testsDir))
    const testsResult = await runner({
      testsDir,
      adapter: {
        cli: {
          command: `npx node ${ECHO_ADAPTER_DIR}/index.js`,
        },
      },
      reporter: false,
    })
    assert.deepStrictEqual(testsResult.errors, [])
    assert.strictEqual(testsResult.fail, 0)
    assert.strictEqual(testsResult.pass, expectedCount)
  })
  it('should fail when the test type cannot be determined from the tests directory', async () => {
    const testsResult = await runner({
      testsDir: ospath.join(toModuleContext(import.meta).__dirname, 'sample-adapters'),
      adapter: {
        cli: {
          command: `npx node ${ECHO_ADAPTER_DIR}/index.js`,
        },
      },
      reporter: false,
    })
    assert.strictEqual(testsResult.pass, 0)
    assert.strictEqual(testsResult.fail, 1)
  })
})
