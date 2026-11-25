/** Loaded after adoc.js, so that nothing else takes this for Node.js. */
delete globalThis.process;
