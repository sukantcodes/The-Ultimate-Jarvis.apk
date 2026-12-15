import { test } from "node:test";
import assert from "node:assert/strict";
import { abiOfSuffix, pickAsset, ALLOWED_SUFFIXES } from "./logic.ts";

const arm = (s: string) => ({ variant_suffix: s, abi: "arm64" });
const x86 = (s: string) => ({ variant_suffix: s, abi: "x86_64" });

test("exact suffix match wins", () => {
  const assets = [arm(""), arm("-chroot"), x86("-x86_64")];
  assert.equal(pickAsset(assets, "")?.variant_suffix, "");
  assert.equal(pickAsset(assets, "-chroot")?.variant_suffix, "-chroot");
  assert.equal(pickAsset(assets, "-x86_64")?.variant_suffix, "-x86_64");
});

test("arm64 request without suffix falls back to the chroot build", () => {
  const assets = [arm("-chroot")];
  assert.equal(pickAsset(assets, "")?.variant_suffix, "-chroot");
});

test("fallback never crosses ABIs", () => {
  const assets = [x86("-x86_64")];
  assert.equal(pickAsset(assets, ""), null);
});

test("no fallback for an explicit suffix that is missing", () => {
  const assets = [arm("")];
  assert.equal(pickAsset(assets, "-chroot"), null);
});

test("empty asset list yields nothing", () => {
  assert.equal(pickAsset([], ""), null);
});

test("suffix ABI mapping", () => {
  assert.equal(abiOfSuffix(""), "arm64");
  assert.equal(abiOfSuffix("-chroot"), "arm64");
  assert.equal(abiOfSuffix("-x86_64"), "x86_64");
  assert.deepEqual([...ALLOWED_SUFFIXES].sort(), ["", "-chroot", "-x86_64"]);
});
