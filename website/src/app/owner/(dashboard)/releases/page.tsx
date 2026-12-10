import { getReleases, type GithubRelease } from "@/lib/github";

export default async function ReleaseManager() {
  let releases: GithubRelease[] = [];
  let unavailable = false;
  try {
    releases = await getReleases();
  } catch {
    unavailable = true;
  }

  return <div className="owner-page">
    <header>
      <span className="eyebrow">Read-only GitHub facts</span>
      <h1>Release manager</h1>
      <p>Official names, tags and dates cannot be edited here.</p>
    </header>
    <section className="owner-panel">
      {unavailable && <p className="form-error" role="alert">GitHub release data is temporarily unavailable.</p>}
      <table>
        <thead><tr><th>Release</th><th>Tag</th><th>Date</th><th>APK assets</th></tr></thead>
        <tbody>{releases.slice(0, 20).map((release) => <tr key={release.id}>
          <td><a href={release.html_url}>{release.name || release.tag_name}</a></td>
          <td>{release.tag_name}</td>
          <td>{release.published_at ? new Date(release.published_at).toLocaleDateString() : "—"}</td>
          <td>{release.assets.filter((asset) => asset.name.endsWith(".apk")).length}</td>
        </tr>)}</tbody>
      </table>
      {!unavailable && !releases.length && <p className="muted">No published GitHub releases were returned.</p>}
    </section>
  </div>;
}
