/** What the engine needs of Node.js; in a browser there are no files. */
const process_ = globalThis['process'];
const node = process_ && process_['versions'] && process_['versions']['node'] ? process_ : null;
const builtin = name => node && node['getBuiltinModule'] ? node['getBuiltinModule'](name) : null;
const fs = builtin('node:fs');
const path = builtin('node:path');

Host.matchIndex = function(match) {
  return match.index;
};

Host.names = function(map) {
  return Array.from(map.keys());
};

Host.at = function(array, index) {
  return array[index];
};

Host.set = function(array, index, value) {
  array[index] = value;
};

Host.indexOfEven = function(array, value) {
  for (let i = 0; i < array.length; i += 2) {
    if (array[i] === value) {
      return i;
    }
  }
  return -1;
};

Host.even = function(array) {
  return array.filter((it, i) => i % 2 === 0);
};

Host.escape = function(text) {
  return /[&<>]/.test(text) ? text.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;') : text;
};

Host.workingDir = function() {
  return node ? node['cwd']().replace(/\\/g, '/') : '/';
};

Host.home = function() {
  const os = builtin('node:os');
  return os ? os['homedir']() : '.';
};

Host.env = function(name) {
  const value = node ? node['env'][name] : undefined;
  return value === undefined ? null : value;
};

Host.isFile = function(file) {
  const stat = fs ? fs['statSync'](file, {'throwIfNoEntry': false}) : null;
  return !!stat && stat['isFile']();
};

Host.readFile = function(file) {
  try {
    const bytes = fs['readFileSync'](file);
    return Array.from(new Int8Array(bytes['buffer'], bytes['byteOffset'], bytes['length']));
  } catch (e) {
    return null;
  }
};

Host.relativePath = function(file, base) {
  return path ? path['relative'](base, file).replace(/\\/g, '/') : file;
};

Host.absolutePath = function(file) {
  return path ? path['resolve'](file).replace(/\\/g, '/') : file;
};

Host.decode = function(data, from, to, charset) {
  const bytes = Uint8Array.from(data.slice(from, to));
  let decoder;
  try {
    decoder = new TextDecoder(charset, {fatal: true, ignoreBOM: true});
  } catch (e) {
    decoder = new TextDecoder('utf-8', {fatal: true, ignoreBOM: true});
  }
  try {
    return decoder.decode(bytes);
  } catch (e) {
    return null;
  }
};

Host.base64 = function(data) {
  let text = '';
  for (let i = 0; i < data.length; i++) {
    text += String.fromCharCode(data[i] & 0xff);
  }
  return btoa(text);
};

Host.fromBase64 = function(text) {
  try {
    const decoded = atob(text.replace(/[^A-Za-z0-9+/=]/g, ''));
    const data = [];
    for (let i = 0; i < decoded.length; i++) {
      data.push(decoded.charCodeAt(i) << 24 >> 24);
    }
    return data;
  } catch (e) {
    return null;
  }
};

Host.encodeUriComponent = function(text) {
  return encodeURIComponent(text).replace(/[!'()]/g, c => '%' + c.charCodeAt(0).toString(16).toUpperCase());
};

Host.time = function(epochMilli, utc) {
  const date = isNaN(epochMilli) ? new Date() : new Date(epochMilli);
  const two = n => (n < 10 ? '0' : '') + n;
  const minutes = utc ? 0 : -date.getTimezoneOffset();
  const local = new Date(date.getTime() + minutes * 60000);
  const zone = minutes === 0 ? 'UTC'
      : (minutes < 0 ? '-' : '+') + two(Math.floor(Math.abs(minutes) / 60)) + two(Math.abs(minutes) % 60);
  return local.getUTCFullYear() + '-' + two(local.getUTCMonth() + 1) + '-' + two(local.getUTCDate()) + ' '
      + two(local.getUTCHours()) + ':' + two(local.getUTCMinutes()) + ':' + two(local.getUTCSeconds()) + ' ' + zone;
};
