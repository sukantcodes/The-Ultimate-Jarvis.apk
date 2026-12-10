import Link from "next/link";
import { featureNav, site } from "@/lib/site";

export function Footer() {
  return <footer className="site-footer"><div className="shell">
    <div className="footer-grid">
      <div><Link className="brand" href="/"><span className="brand-mark" aria-hidden="true" />JARVIS</Link><p className="footer-intro">A native Android assistant for voice, AI, learning, creation and supported phone actions. Developed openly by Sukant Codes.</p></div>
      <div className="footer-col"><h3>Product</h3>{featureNav.slice(0, 5).map(([label, href]) => <Link href={href} key={href}>{label}</Link>)}</div>
      <div className="footer-col"><h3>Get started</h3><Link href="/download">Download</Link><Link href="/installation">Installation</Link><Link href="/activation">Activation</Link><Link href="/releases">Releases</Link><Link href="/faq">FAQ</Link></div>
      <div className="footer-col"><h3>Project</h3><Link href="/about">About</Link><Link href="/support">Support</Link><a href={site.github} rel="noreferrer">GitHub</a><a href={site.issues} rel="noreferrer">Issues</a><Link href="/owner">Owner</Link></div>
    </div>
    <div className="footer-bottom"><span>© {new Date().getFullYear()} Sukant Codes. JARVIS is an independent Android project.</span><span><Link href="/privacy">Privacy</Link> · <Link href="/terms">Terms</Link></span></div>
  </div></footer>;
}
