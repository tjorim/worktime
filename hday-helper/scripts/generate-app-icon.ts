/**
 * Regenerates assets/app-icon.ico, the EXE's icon, from the web app's PNG
 * icons. An .ico may embed PNG images as they are, so this only writes the
 * directory in front of them. Run after the logo changes:
 *
 *   bun hday-helper/scripts/generate-app-icon.ts
 */

import { readFileSync, writeFileSync } from "fs";
import { join } from "path";

const SIZES = [16, 32, 48, 192];
const ICONS = join(import.meta.dir, "..", "..", "frontend", "public", "assets", "icons");
const images = SIZES.map((size) => readFileSync(join(ICONS, `icon-${size}.png`)));

// ICONDIR (6 bytes), then one 16-byte ICONDIRENTRY per image.
const directory = Buffer.alloc(6 + 16 * images.length);
directory.writeUInt16LE(1, 2); // type: icon
directory.writeUInt16LE(images.length, 4);
let offset = directory.length;
images.forEach((image, index) => {
  const entry = 6 + 16 * index;
  directory.writeUInt8(SIZES[index]!, entry); // width
  directory.writeUInt8(SIZES[index]!, entry + 1); // height
  directory.writeUInt16LE(1, entry + 4); // colour planes
  directory.writeUInt16LE(32, entry + 6); // bits per pixel
  directory.writeUInt32LE(image.length, entry + 8);
  directory.writeUInt32LE(offset, entry + 12);
  offset += image.length;
});
writeFileSync(join(import.meta.dir, "..", "assets", "app-icon.ico"), Buffer.concat([directory, ...images]));
