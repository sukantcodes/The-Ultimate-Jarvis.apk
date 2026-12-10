import type { Metadata } from "next";
import Link from "next/link";
import { ArrowUpRight } from "lucide-react";
import { PageHero } from "@/components/page-hero";
import { FeatureVisual } from "@/components/feature-visual";
import { features } from "@/lib/features";

export const metadata: Metadata = { title: "Features", description: "Explore the verified voice, AI, Study Board, coding, file, camera, offline and Android automation capabilities in JARVIS." };

export default function FeaturesPage() {
  return <><PageHero eyebrow="Complete feature system" title="Different work needs a different interface." summary="JARVIS moves between voice, conversation, visual learning, coding, files and Android actions. Each capability below is grounded in the current Antigravity codebase, with limits called out plainly." />
    <section className="section"><div className="shell feature-index">{features.map((feature, i) => <Link className="feature-index-item" href={`/features/${feature.slug}`} key={feature.slug}><div><span>0{i+1}</span><h2>{feature.title}</h2><p>{feature.summary}</p><strong>Explore {feature.eyebrow.split(" / ")[0]} <ArrowUpRight size={16} /></strong></div><FeatureVisual mode={feature.mode} /></Link>)}</div></section>
  </>;
}
