import { cache } from "react";

export type ReleaseAsset = { id: number; name: string; browser_download_url: string; size: number; content_type: string };
export type GithubRelease = {
  id: number;
  tag_name: string;
  name: string | null;
  body: string | null;
  html_url: string;
  published_at: string | null;
  prerelease: boolean;
  assets: ReleaseAsset[];
};

const endpoint = "https://api.github.com/repos/sukantcodes/The-Ultimate-Jarvis.apk/releases?per_page=30";

export const getReleases = cache(async (): Promise<GithubRelease[]> => {
  const headers: HeadersInit = { Accept: "application/vnd.github+json", "X-GitHub-Api-Version": "2022-11-28" };
  if (process.env.GITHUB_TOKEN) headers.Authorization = `Bearer ${process.env.GITHUB_TOKEN}`;
  const response = await fetch(endpoint, { headers, next: { revalidate: 600, tags: ["github-releases"] } });
  if (!response.ok) throw new Error(`GitHub releases request failed: ${response.status}`);
  return response.json() as Promise<GithubRelease[]>;
});

export const formatBytes = (bytes: number) => {
  if (!bytes) return "Size unavailable";
  const mb = bytes / 1024 / 1024;
  return `${mb >= 10 ? mb.toFixed(0) : mb.toFixed(1)} MB`;
};
