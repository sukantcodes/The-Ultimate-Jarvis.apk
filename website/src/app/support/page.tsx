import type { Metadata } from "next";
import { PageHero } from "@/components/page-hero";
import { SupportForm } from "@/components/support-form";
export const metadata: Metadata = { title: "Support", description: "Submit and securely track a JARVIS support request." };
export default function Support() { return <><PageHero eyebrow="JARVIS support" title="Describe the problem once, clearly." summary="Send installation, account, voice, AI, Study Board, automation or bug details to the owner dashboard. Do not include passwords, API keys or authentication tokens." /><section className="section"><div className="shell section-grid"><div><span className="eyebrow">Before submitting</span><h2 className="title">Include the useful context.</h2><p className="subtitle">Add the JARVIS release, Android version, exact action and visible error. For public reproducible bugs, the GitHub issue tracker is also available.</p></div><SupportForm /></div></section></>; }
