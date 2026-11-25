/** What diagrams need of Node.js. */
const process__ = globalThis['process'];
const get = name => process__ && process__['getBuiltinModule'] ? process__['getBuiltinModule'](name) : null;
const files = get('node:fs');
const paths = get('node:path');
const array = bytes => Array.from(new Int8Array(bytes['buffer'], bytes['byteOffset'], bytes['length']));
const attempt = action => {
  try {
    action();
    return null;
  } catch (e) {
    return String(e && e.message || e);
  }
};

DiskHost.present = function() {
  return !!files;
};

DiskHost.write = function(path, bytes) {
  return attempt(() => {
    files['mkdirSync'](paths['dirname'](path), {'recursive': true});
    files['writeFileSync'](path, Uint8Array.from(bytes));
  });
};

DiskHost.copy = function(from, to) {
  return attempt(() => {
    files['mkdirSync'](paths['dirname'](to), {'recursive': true});
    files['copyFileSync'](from, to);
  });
};

DiskHost.remove = function(path) {
  return attempt(() => files['rmSync'](path, {'force': true}));
};

DiskHost.modified = function(path) {
  return Math.floor(files['statSync'](path)['mtimeMs']);
};

DiskHost.resolve = function(dir, path) {
  return paths ? paths['resolve'](dir, path).replace(/\\/g, '/') : path;
};

let count = 0;

DiskHost.temporary = function(suffix) {
  const os = get('node:os');
  const name = 'adoc-' + process__['pid'] + '-' + Date.now().toString(36) + '-' + count++;
  return paths['join'](os['tmpdir'](), name + suffix).replace(/\\/g, '/');
};

DiskHost.isExecutable = function(path) {
  return !!files && attempt(() => {
    files['accessSync'](path, files['constants']['X_OK']);
    if (!files['statSync'](path)['isFile']()) {
      throw new Error('not a file');
    }
  }) === null;
};

DiskHost.pathSeparator = function() {
  return paths ? paths['delimiter'] : ':';
};

DiskHost.utf8 = function(text) {
  return array(new TextEncoder().encode(text));
};

DiskHost.fromUtf8 = function(bytes) {
  return new TextDecoder().decode(Uint8Array.from(bytes));
};

/** MD5 where there is one; otherwise it names nothing that others look for. */
DiskHost.md5 = function(text) {
  const crypto = get('node:crypto');
  if (crypto) {
    return crypto['createHash']('md5')['update'](text, 'utf8')['digest']('hex');
  }
  let hash = 2166136261;
  for (let i = 0; i < text.length; i++) {
    hash = Math.imul(hash ^ text.charCodeAt(i), 16777619);
  }
  return (hash >>> 0).toString(16);
};

/** In a browser, which cannot compress without waiting, what is written is not compressed. */
DiskHost.deflate = function(bytes) {
  const zlib = get('node:zlib');
  if (zlib) {
    return array(zlib['deflateSync'](Uint8Array.from(bytes)));
  }
  const out = [0x78, 0x01];
  let a = 1;
  let b = 0;
  for (let i = 0; i < bytes.length || i === 0; i += 65535) {
    const part = bytes.slice(i, i + 65535);
    out.push(i + 65535 >= bytes.length ? 1 : 0, part.length & 255, part.length >> 8, ~part.length & 255,
        (~part.length >> 8) & 255);
    for (const it of part) {
      out.push(it & 255);
      a = (a + (it & 255)) % 65521;
      b = (b + a) % 65521;
    }
  }
  out.push(b >> 8, b & 255, a >> 8, a & 255);
  return out.map(it => it << 24 >> 24);
};

DiskHost.bytes = function(value) {
  if (typeof value === 'string') {
    return DiskHost.utf8(value);
  }
  return value ? Array.from(value, it => it << 24 >> 24) : null;
};

DiskHost.run = function(command, dir, env, input) {
  const variables = Object.assign({}, process__['env']);
  for (let i = 0; i < env.length; i += 2) {
    variables[env[i]] = env[i + 1];
  }
  return get('node:child_process')['spawnSync'](command[0], command.slice(1), {
    'cwd': dir, 'env': variables, 'input': Uint8Array.from(input), 'maxBuffer': 1 << 28,
  });
};

DiskHost.error = function(result) {
  return result['error'] ? String(result['error']['message']) : null;
};

DiskHost.status = function(result) {
  return result['status'] === null ? -1 : result['status'];
};

DiskHost.out = function(result) {
  return array(result['stdout']);
};

DiskHost.messages = function(result) {
  return DiskHost.fromUtf8(result['stderr']);
};
