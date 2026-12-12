#!/usr/bin/env node
import fs from 'node:fs';
import path from 'node:path';
import { createHash } from 'node:crypto';

// Generate metadata only; publishing remains an explicit gh release command.
const [apk, code, version, notesFile, output = 'dist/update.json'] = process.argv.slice(2);
if (!apk || !/^\d+$/.test(code || '') || Number(code) < 1
    || !/^\d+\.\d+\.\d+$/.test(version || '') || !notesFile) {
  throw new Error('Usage: node scripts/create-update.mjs APK VERSION_CODE VERSION_NAME NOTES_FILE [OUTPUT]');
}
const name = path.basename(apk);
if (!/^WowListen-[0-9.]+-arm64\.apk$/.test(name)) throw new Error('Use WowListen-VERSION-arm64.apk');
if (name !== `WowListen-${version}-arm64.apk`) throw new Error('APK filename/version mismatch');
const notes = fs.readFileSync(notesFile, 'utf8');
if (notes.length > 8000) throw new Error('Release notes too long');
const size = fs.statSync(apk).size;
if (size < 1 || size > 1024 ** 3) throw new Error('Invalid APK size');
const hash = createHash('sha256');
for await (const chunk of fs.createReadStream(apk)) hash.update(chunk);
const manifest = {
  versionCode: Number(code), versionName: version, size,
  url: `https://github.com/shenh10/WowListen/releases/download/v${version}/${name}`,
  sha256: hash.digest('hex'), notes,
};
fs.mkdirSync(path.dirname(output), { recursive: true });
fs.writeFileSync(output, JSON.stringify(manifest, null, 2) + '\n');
console.log(`Created ${output}: ${version} (${code}), ${size} bytes`);
