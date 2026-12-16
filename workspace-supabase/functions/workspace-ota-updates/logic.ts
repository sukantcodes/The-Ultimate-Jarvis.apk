// Pure, dependency-free asset selection for workspace-ota-updates.
// Runs identically on Deno (Supabase Edge) and Node 24 tests.

export interface AssetLike {
  variant_suffix: string;
  abi: string;
}

export const ALLOWED_SUFFIXES = new Set(["", "-chroot", "-x86_64"]);

// The ABI a suffix targets. "" and "-chroot" are both arm64; "-x86_64" is x86_64.
export function abiOfSuffix(suffix: string): string {
  return suffix === "-x86_64" ? "x86_64" : "arm64";
}

// Picks the asset to serve for a requested suffix:
//   1. an exact suffix match,
//   2. otherwise (for a request without suffix) the same-ABI "-chroot" build, which is a superset
//      of the plain arm64 build (it only adds the Ubuntu chroot bridge),
//   3. nothing.
// Never crosses ABIs: an arm64 request never receives an x86_64 asset.
export function pickAsset<T extends AssetLike>(assets: T[], suffix: string): T | null {
  const exact = assets.find((a) => a.variant_suffix === suffix);
  if (exact) return exact;
  if (suffix === "") {
    const abi = abiOfSuffix(suffix);
    return assets.find((a) => a.variant_suffix === "-chroot" && a.abi === abi) ?? null;
  }
  return null;
}
