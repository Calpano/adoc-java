/** Loaded before adoc.js, which takes its files from globalThis.process. See files.js. */
import { PROCESS } from './files.js';

globalThis.process = PROCESS;
