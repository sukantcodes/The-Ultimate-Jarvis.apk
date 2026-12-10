import type { Metadata } from "next";
import Link from "next/link";
import { ArrowUpRight } from "lucide-react";
import { PageHero } from "@/components/page-hero";

export const metadata: Metadata = { title: "How it works", description: "How JARVIS routes requests, uses configured AI providers, asks for Android permissions and presents inspectable results." };
const steps = [
  ["01", "Input", "Speak, type, attach a supported file or share visual context through Android's permission flows."],
  ["02", "Context", "JARVIS assembles the current conversation, selected content and only the context needed for the task."],
  ["03", "Routing", "The request moves to a compatible configured model, local deterministic workflow, Study Board or Android automation module."],
  ["04", "Execution", "Tools and multi-step actions expose status and output. Sensitive actions stay behind permissions and confirmation checks."],
  ["05", "Result", "Review the answer, lesson, file or action result. Correct the direction without starting over."],
];
export default function HowItWorks() { return <><PageHero eyebrow="System architecture, made understandable" title="One request. A deliberate route." summary="JARVIS does not treat every request as plain chat. It chooses a working mode based on available providers, model capability, task context and Android permissions." actions={<><Link className="button button-primary" href="/download">Get JARVIS <ArrowUpRight size={17} /></Link><Link className="button button-secondary" href="/features">Explore features</Link></>} /><section className="section"><div className="shell architecture-flow">{steps.map(([n,t,c]) => <article key={n}><strong>{n}</strong><div><h2>{t}</h2><p>{c}</p></div></article>)}</div></section><section className="section process-section"><div className="shell two-panels"><article><span className="eyebrow">Cloud intelligence</span><h2>Provider-dependent</h2><p>AI chat, live voice, vision and generated lessons depend on a supported provider, a compatible model, valid credentials and network access.</p></article><article><span className="eyebrow">On-device systems</span><h2>Android-native controls</h2><p>Permissions, encrypted credential storage, artifact handling, deterministic routing and selected local actions run within the Android application.</p></article></div></section></>; }
