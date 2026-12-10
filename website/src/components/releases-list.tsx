import { AlertCircle, Download, ExternalLink } from "lucide-react";
import type { GithubRelease } from "@/lib/github";
import { formatBytes } from "@/lib/github";

export function ReleasesList({ releases, compact = false }: { releases: GithubRelease[]; compact?: boolean }) {
  if (!releases.length) return <div className="empty-state"><AlertCircle /><h2>Release data is temporarily unavailable.</h2><p>Use the official GitHub Releases page and verify that the download is attached to a release from sukantcodes/The-Ultimate-Jarvis.apk.</p></div>;
  const shown = compact ? releases.slice(0, 1) : releases;
  return <div className="release-list">{shown.map((release, i) => {
    const apks = release.assets.filter((asset) => asset.name.toLowerCase().endsWith(".apk"));
    return <article className={`release-item ${i === 0 ? "latest" : ""}`} key={release.id}>
      <div className="release-meta"><span>{i === 0 ? "Latest official release" : "Previous release"}</span><time dateTime={release.published_at ?? undefined}>{release.published_at ? new Intl.DateTimeFormat("en", { dateStyle: "medium" }).format(new Date(release.published_at)) : "Unpublished"}</time></div>
      <h2>{release.name || release.tag_name}</h2><p className="release-tag">{release.tag_name}</p>
      {release.body && <p className="release-notes">{release.body}</p>}
      <div className="release-actions">{apks.length ? apks.map((asset) => <a className="button button-cyan" href={asset.browser_download_url} key={asset.id} data-track="download_apk"><Download size={17} /> {asset.name} · {formatBytes(asset.size)}</a>) : <span className="no-asset">No APK asset is attached to this release.</span>}<a className="button button-secondary" href={release.html_url} rel="noreferrer">Release details <ExternalLink size={16} /></a></div>
    </article>;
  })}</div>;
}
