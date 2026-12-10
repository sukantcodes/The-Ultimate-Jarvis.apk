import Link from "next/link";
import { ArrowUpRight, BookOpen, Bot, Braces, FileSearch, Mic2, Smartphone } from "lucide-react";
import { OrbScene } from "@/components/orb-scene";

const stories = [
  [Mic2, "Voice, naturally", "Speak in English, Hindi or Hinglish. Interrupt, redirect or stop when you need to."],
  [Bot, "Intelligence you configure", "Connect supported providers and models, then see progress when JARVIS works through a task."],
  [BookOpen, "A board built to teach", "Turn study and coding questions into sequenced lessons, diagrams, quizzes and follow-up explanations."],
  [Braces, "Code with context", "Move from a bug report to explanation, corrected code and an inspectable artifact."],
  [FileSearch, "Files in the conversation", "Bring supported documents, images and generated artifacts into focused workflows."],
  [Smartphone, "Actions with boundaries", "Use supported phone interactions through explicit permissions, confirmation gates and visible status."],
] as const;

export default function Home() {
  return <>
    <section className="hero">
      <OrbScene />
      <div className="shell hero-copy">
        <span className="eyebrow">Native Android intelligence</span>
        <h1 className="display">Your Android.<br />Reimagined around you.</h1>
        <p className="subtitle">Meet JARVIS, an intelligent assistant that brings voice, AI, learning, creation and useful phone interactions into one experience.</p>
        <div className="hero-actions"><Link className="button button-primary" href="/download">Download JARVIS <ArrowUpRight size={17} /></Link><Link className="button button-secondary" href="/features">Explore features</Link></div>
        <div className="hero-proof"><span>Android 8.0+</span><span>Open project</span><span>English · Hindi · Hinglish</span></div>
      </div>
      <div className="shell scroll-cue">Scroll to enter</div>
    </section>

    <div className="marquee" aria-label="JARVIS capabilities"><div className="marquee-track">{[0,1].map((copy) => <div key={copy}>{["Voice assistant", "AI chat", "Live Study Board", "Coding", "File workflows", "Camera context", "Offline essentials", "Android actions"].map((item, i) => <span key={`${copy}-${item}`}><b>0{i+1}</b>{item}</span>)}</div>)}</div></div>

    <section className="section"><div className="shell section-grid">
      <div className="editorial-copy"><span className="eyebrow">01 / The experience</span><h2 className="title">Not another chat window.</h2><p>JARVIS is built as an Android experience, not a web prompt box wrapped in an app. Voice, live learning, code, files and supported actions meet inside one interface with a responsive visual core.</p><p>Provider controls, explicit permissions and visible execution keep the system understandable while it works.</p><Link className="button button-secondary" href="/how-it-works">See how it works <ArrowUpRight size={17} /></Link></div>
      <div className="device-stage" aria-label="Conceptual JARVIS interface preview"><div className="float-note float-note-a"><b>Live Study Board</b>Step 03 of 06 · diagram ready</div><div className="phone"><div className="phone-screen"><div className="mini-orb" /><div className="phone-ui"><div className="phone-status">JARVIS is listening</div><div className="phone-prompt">“Show me why this function keeps returning null.”</div><div className="phone-input"><span>Ask anything</span><Mic2 size={18} /></div></div></div></div><div className="float-note float-note-b"><b>Working visibly</b>Inspect the real steps and outputs.</div></div>
    </div></section>

    <section className="section story"><div className="shell"><span className="eyebrow">02 / One system, distinct modes</span><h2 className="title">Move from thought<br />to useful action.</h2><div className="story-list">{stories.map(([Icon, title, copy], index) => <Link className="story-row" href={`/features/${["voice-assistant","ai-chat","live-study-board","coding-assistant","file-analysis","automation"][index]}`} key={title}><span className="story-index">0{index+1}</span><h3>{title}</h3><p>{copy}</p><Icon size={28} /></Link>)}</div></div></section>

    <section className="section workflow"><div className="shell"><span className="eyebrow">03 / A task, end to end</span><h2 className="title">Ask. Understand.<br />Watch it take shape.</h2><div className="workflow-track">{[
      ["01", "Start naturally", "Speak, type or attach a supported file. JARVIS builds context from the current request."],
      ["02", "Route intelligently", "The task is matched to a configured provider, local workflow or specialized Study Board mode."],
      ["03", "Work visibly", "Steps, tools and artifacts appear as real output, not decorative progress theatre."],
      ["04", "Review and act", "Inspect the result, correct the direction and confirm actions that affect the phone or another service."],
    ].map(([n,t,c]) => <article className="workflow-step" key={n}><strong>{n}</strong><h3>{t}</h3><p>{c}</p></article>)}</div></div></section>

    <section className="cta-band"><div className="shell cta-band-inner"><h2>Put JARVIS on your Android.</h2><div className="hero-actions"><Link className="button button-cyan" href="/download">Download APK <ArrowUpRight size={17} /></Link><Link className="button button-secondary" href="/installation">Installation guide</Link></div></div></section>
  </>;
}
