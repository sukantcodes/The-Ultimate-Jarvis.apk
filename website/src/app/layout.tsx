import type { Metadata, Viewport } from "next";
import { Header } from "@/components/header";
import { Footer } from "@/components/footer";
import { SmoothScroll } from "@/components/smooth-scroll";
import { site } from "@/lib/site";
import "./globals.css";

const base = process.env.NEXT_PUBLIC_SITE_URL || "https://jarvis.sukant.codes";

export const metadata: Metadata = {
  metadataBase: new URL(base),
  title: { default: "JARVIS — Android AI Assistant", template: "%s | JARVIS" },
  description: site.description,
  applicationName: "JARVIS",
  alternates: { canonical: "/" },
  openGraph: { type: "website", siteName: "JARVIS", title: "Your Android. Reimagined around you.", description: site.description, url: base },
  twitter: { card: "summary_large_image", title: "JARVIS — Android AI Assistant", description: site.description },
};

export const viewport: Viewport = { colorScheme: "dark", themeColor: "#05070B", width: "device-width", initialScale: 1 };

export default function RootLayout({ children }: Readonly<{ children: React.ReactNode }>) {
  return (
    <html lang="en">
      <body>
        <a className="skip-link" href="#main">Skip to content</a>
        <SmoothScroll />
        <Header />
        <main id="main">{children}</main>
        <Footer />
      </body>
    </html>
  );
}
