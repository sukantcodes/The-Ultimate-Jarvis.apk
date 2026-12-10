import type { Metadata } from "next";
import { PageHero } from "@/components/page-hero";
import { ReleasesList } from "@/components/releases-list";
import { getReleases } from "@/lib/github";
export const metadata: Metadata = { title: "Releases", description: "Live official JARVIS GitHub releases, notes, dates and APK assets." };
export default async function Releases() { let releases = []; try { releases = await getReleases(); } catch {} return <><PageHero eyebrow="Live from the official repository" title="Every release, without fabrication." summary="Version names, publish dates, notes, APK files and sizes are read from GitHub and refreshed automatically. Missing assets stay missing." /><section className="section"><div className="shell"><ReleasesList releases={releases} /></div></section></>; }
