import type { MetadataRoute } from "next";
import { features } from "@/lib/features";
const base = process.env.NEXT_PUBLIC_SITE_URL || "https://jarvis.sukant.codes";
export default function sitemap(): MetadataRoute.Sitemap {
  const routes = ["", "/features", ...features.map(f => `/features/${f.slug}`), "/how-it-works", "/download", "/installation", "/activation", "/releases", "/faq", "/support", "/about", "/privacy", "/terms"];
  return routes.map((route) => ({ url: `${base}${route}`, lastModified: new Date(), changeFrequency: route.includes("release") || route === "/download" ? "daily" : "monthly", priority: route === "" ? 1 : .7 }));
}
