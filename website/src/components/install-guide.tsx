"use client";
import { useState } from "react";
import { Check, ChevronLeft, ChevronRight } from "lucide-react";
const steps = [
  ["Download the official APK", "Open the Download page and choose an APK asset attached to the latest official GitHub Release. If no APK is attached, do not download a similarly named file from another site."],
  ["Read the release", "Check the version name, publish date and release notes. JARVIS releases can be frequent, and older builds remain available for troubleshooting."],
  ["Check the device", "The project minimum is Android 8.0 (API 26). Keep enough free space for the APK, app data and any optional local speech assets."],
  ["Allow this installation", "Open the downloaded APK. Android may ask you to allow installs from that browser or file manager. Grant it only to the app handling this download."],
  ["Install and open", "Review Android's package screen, install JARVIS and open it from the completion screen or launcher."],
  ["Choose access mode", "Continue as a guest, sign in with email and password, or use Google when the project provider is configured. Sign-in is identity, not Pro activation."],
  ["Grant permissions deliberately", "Microphone is needed for voice. Camera or screen capture is needed only for visual workflows. Accessibility is needed only for supported interaction tasks. Android presents each request."],
  ["Configure AI services", "Open provider settings, add credentials for a supported provider and test the connection. Credentials are stored through Android's encrypted key mechanisms."],
  ["Start with a simple task", "Try a normal text prompt before enabling advanced voice, vision or automation workflows. This isolates setup problems quickly."],
  ["Secure the device", "Turn off the temporary install-source permission if you do not need it, and never share provider keys, auth tokens or owner credentials."],
];
export function InstallGuide() { const [active, setActive] = useState(0); return <div className="install-experience"><nav aria-label="Installation steps">{steps.map(([title], i) => <button className={i === active ? "active" : ""} onClick={() => setActive(i)} key={title}><span>{i < active ? <Check size={14} /> : String(i+1).padStart(2,"0")}</span>{title}</button>)}</nav><article><span className="eyebrow">Step {String(active+1).padStart(2,"0")} of {steps.length}</span><h2>{steps[active][0]}</h2><p>{steps[active][1]}</p><div className="install-controls"><button className="button button-secondary" disabled={active === 0} onClick={() => setActive(v => Math.max(0,v-1))}><ChevronLeft size={17} /> Previous</button><button className="button button-cyan" disabled={active === steps.length-1} onClick={() => setActive(v => Math.min(steps.length-1,v+1))}>Next <ChevronRight size={17} /></button></div></article></div>; }
