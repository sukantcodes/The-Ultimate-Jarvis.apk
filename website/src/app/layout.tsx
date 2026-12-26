import type { Metadata } from "next";
import "./globals.css";
import { AppProviders } from "@/components/AppProviders";
import { Navbar } from "@/components/Navbar";
import { Footer } from "@/components/Footer";

export const metadata: Metadata = {
  title: "JARVIS — Voice-First AI Assistant & Pro Power Pass",
  description:
    "Every basic JARVIS feature is free forever. Upgrade with a stackable Prepaid Pro Pass or Activation Key for expanded quotas, unlimited automations, MCP apps, cloud sync, all 30 voices, and exclusive 3D orbs.",
};

export default function RootLayout({ children }: { children: React.ReactNode }) {
  return (
    <html lang="en" data-accent="cyan" data-mode="dark" suppressHydrationWarning>
      <body className="flex min-h-screen flex-col">
        <AppProviders>
          <Navbar />
          <main className="flex-1">{children}</main>
          <Footer />
        </AppProviders>
      </body>
    </html>
  );
}
