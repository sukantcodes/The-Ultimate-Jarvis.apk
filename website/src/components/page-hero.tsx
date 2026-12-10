import type { ReactNode } from "react";

export function PageHero({ eyebrow, title, summary, actions }: { eyebrow: string; title: string; summary: string; actions?: ReactNode }) {
  return <section className="page-hero"><div className="shell"><span className="eyebrow">{eyebrow}</span><h1 className="display">{title}</h1><p className="subtitle">{summary}</p>{actions && <div className="hero-actions">{actions}</div>}</div></section>;
}
