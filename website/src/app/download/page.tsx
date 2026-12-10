import type { Metadata } from "next";
import Link from "next/link";
import { Github, ShieldCheck } from "lucide-react";
import { PageHero } from "@/components/page-hero";
import { ReleasesList } from "@/components/releases-list";
import { getReleases } from "@/lib/github";
import { site } from "@/lib/site";
export const metadata: Metadata = { title: "Download", description: "Download the latest official JARVIS Android APK from verified GitHub Release assets." };
export default async function DownloadPage() { let releases = []; try { releases = await getReleases(); } catch {} return <><PageHero eyebrow="Official Android download" title="Get JARVIS from its source." summary="The download below is populated from the latest public GitHub Release. Install only APK files attached to the official Sukant Codes repository." /><section className="section"><div className="shell"><ReleasesList releases={releases} compact /><div className="download-trust"><ShieldCheck size={28} /><div><h2>Before you install</h2><p>Minimum project SDK: Android 8.0. Android will ask you to allow installation from the browser or file manager you use. Keep that permission limited and switch it off afterwards.</p></div><Link className="button button-secondary" href="/installation">Read installation guide</Link></div><a className="github-source" href={site.releases} rel="noreferrer"><Github /> Browse every official GitHub release</a></div></section></>; }
