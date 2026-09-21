import ospath from 'node:path'
import { before, after, describe, makeTests, populateASGDefaults, assert, stringifyASG } from '../test-framework.js'
import { createAdapterManager } from '../adapter-manager.js'
import loadTests, { resolveTestSuites } from '../test-loader.js'
import { toModuleContext } from '../helpers.js'

const PACKAGE_DIR = ospath.join(toModuleContext(import.meta).__dirname, '../../..')
const adapterManager = createAdapterManager()

async function parse (input) {
  return adapterManager.post(input)
}

const testBlocks = {
  inline: async function ({ input, inputPath, expected, expectedWithoutLocations }) {
    const actual = await parse({
      contents: input,
      path: inputPath,
      type: 'inline',
    })
    if (expected == null) {
      // Q: can we write data to expected file automatically?
      // TODO only output expected if environment variable is set
      console.log(stringifyASG(actual))
      this.skip()
    } else {
      const msg = `actual output does not match expected output for ${inputPath}`
      // TODO wrap this in expectAsg helper
      assert.deepStrictEqual(
        actual,
        !actual.length || 'location' in actual[0] ? expected : expectedWithoutLocations,
        msg
      )
    }
  },
  block: async function ({ input, inputPath, expected, expectedWithoutLocations }) {
    const actual = await parse({
      contents: input,
      path: inputPath,
      type: 'block',
    })
    if (expected == null) {
      // Q: can we write data to expect file automatically?
      // TODO only output expected if environment variable is set
      console.log(stringifyASG(actual))
      this.skip()
    } else {
      const msg = `actual output does not match expected output for ${inputPath}`
      // TODO wrap this in expectAsg helper
      assert.deepStrictEqual(
        populateASGDefaults(actual),
        populateASGDefaults('location' in actual ? expected : expectedWithoutLocations),
        msg
      )
    }
  },
}

const testsSuite = async (testDir = ospath.join(PACKAGE_DIR, 'tests')) => {
  const tests = await loadTests(testDir)
  const suites = resolveTestSuites(tests, testDir)
  await describe('tests', () => {
    before(async () => {
      await adapterManager.start()
    })
    after(async () => {
      await adapterManager.stop()
    })
    for (const { type, entries } of suites) {
      describe(type, function () {
        makeTests(entries, testBlocks[type])
      })
    }
  })
}

export default testsSuite
