import type { Metadata } from "next";
import Link from "next/link";
import { notFound } from "next/navigation";
import { ArrowUpRight, Check, ShieldAlert } from "lucide-react";
import { FeatureVisual } from "@/components/feature-visual";
import { featureBySlug, features } from "@/lib/features";

export const dynamicParams = false;
export function generateStaticParams() { return features.map(({ slug }) => ({ slug })); }
export async function generateMetadata({ params }: { params: Promise<{ slug: string }> }): Promise<Metadata> {
  const feature = featureBySlug((await params).slug);
  return feature ? { title: feature.eyebrow.split(" / ")[0], description: feature.summary } : {};
}

export default async function FeaturePage({ params }: { params: Promise<{ slug: string }> }) {
  const feature = featureBySlug((await params).slug);
  if (!feature) notFound();
  return <>
    <section className="page-hero feature-detail-hero"><div className="shell section-grid"><div><span className="eyebrow">{feature.eyebrow}</span><h1 className="display">{feature.title}</h1><p className="subtitle">{feature.summary}</p><div className="hero-actions"><Link className="button button-primary" href="/download">Download JARVIS <ArrowUpRight size={17} /></Link><Link className="button button-secondary" href="/features">All features</Link></div></div><FeatureVisual mode={feature.mode} /></div></section>
    <section className="section"><div className="shell"><span className="eyebrow">What it does</span><div className="content-grid">{feature.capabilities.map((item) => <article className="content-panel" key={item.title}><Check size={24} /><h3>{item.title}</h3><p>{item.copy}</p></article>)}</div><p className="implementation-proof">{feature.proof}</p></div></section>
    <section className="section process-section"><div className="shell section-grid"><div><span className="eyebrow">A clear workflow</span><h2 className="title">From setup to result.</h2></div><ol className="process-list">{feature.workflow.map((item, i) => <li key={item}><span>0{i+1}</span>{item}</li>)}</ol></div></section>
    <section className="section"><div className="shell two-panels"><article><span className="eyebrow">What you need</span><h2>Requirements</h2><ul>{feature.requirements.map((item) => <li key={item}>{item}</li>)}</ul></article><article className="limits"><ShieldAlert size={28} /><span className="eyebrow">No inflated claims</span><h2>Current limits</h2><ul>{feature.limits.map((item) => <li key={item}>{item}</li>)}</ul></article></div></section>
  </>;
}
