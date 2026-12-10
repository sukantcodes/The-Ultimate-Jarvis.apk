import type { Metadata } from "next";
import Link from "next/link";
import { InstallGuide } from "@/components/install-guide";
import { PageHero } from "@/components/page-hero";
export const metadata: Metadata = { title: "Installation", description: "Step-by-step official JARVIS Android APK installation and provider configuration guide." };
const issues = [
  ["Android says the app cannot be installed", "Confirm the download completed, the file ends in .apk, Android is 8.0 or later, and an older build with an incompatible signature is not blocking the install."],
  ["The APK is missing from a release", "That release has no public APK asset. Use another official release with an attached APK or wait for the build workflow to publish one."],
  ["Google sign-in does not complete", "The Supabase redirect URL and Google provider must be configured by the project owner. Guest Mode and email sign-in remain separate paths."],
  ["Voice or automation does nothing", "Check microphone, notification, background and accessibility permissions only for the workflow you are using. Device battery policies can stop background voice."],
  ["AI replies fail", "Open provider settings and test the configured credential and model. Cloud AI requires network access and can be affected by provider quotas."],
];
export default function Installation() { return <><PageHero eyebrow="Installation / guided" title="From APK to first conversation." summary="A careful installation path for Android, account access, permissions and supported AI provider configuration." actions={<Link className="button button-primary" href="/download">Download official APK</Link>} /><section className="section"><div className="shell"><InstallGuide /></div></section><section className="section process-section"><div className="shell"><span className="eyebrow">Troubleshooting</span><h2 className="title">Solve the common blockers.</h2><div className="faq-list">{issues.map(([q,a]) => <details key={q}><summary>{q}</summary><p>{a}</p></details>)}</div></div></section></>; }
