import { Activity, BookOpenCheck, Bot, Braces, Eye, FileText, Network, Smartphone } from "lucide-react";
import type { Feature } from "@/lib/features";

const icons = { wave: Activity, conversation: Bot, board: BookOpenCheck, code: Braces, document: FileText, vision: Eye, offline: Network, automation: Smartphone };

export function FeatureVisual({ mode }: { mode: Feature["mode"] }) {
  const Icon = icons[mode];
  return <div className={`feature-visual feature-visual-${mode}`} aria-hidden="true"><div className="feature-visual-orbit"><Icon size={48} strokeWidth={1.2} /></div><div className="feature-scan" /><div className="feature-data"><span>MODE / {mode.toUpperCase()}</span><span>SYSTEM READY</span></div></div>;
}
