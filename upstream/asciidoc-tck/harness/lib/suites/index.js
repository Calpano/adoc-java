import process from 'node:process'
import testsSuite from './suite.js';
(async () => {
  await testsSuite(process.env.ASCIIDOC_TCK_TESTS)
})().catch((err) => {
  console.error(err.message)
  process.exit(1)
})
