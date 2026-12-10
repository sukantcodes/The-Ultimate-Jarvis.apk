export type Feature = {
  slug: string;
  eyebrow: string;
  title: string;
  summary: string;
  proof: string;
  mode: "wave" | "conversation" | "board" | "code" | "document" | "vision" | "offline" | "automation";
  capabilities: { title: string; copy: string }[];
  workflow: string[];
  requirements: string[];
  limits: string[];
};

export const features: Feature[] = [
  {
    slug: "voice-assistant", eyebrow: "Voice / 01", title: "Speak naturally. Stay in control.",
    summary: "Use JARVIS by voice in English, Hindi or Hinglish, with interruptible conversation, configurable responses and an optional wake-word flow.",
    proof: "Implemented in the Android voice, background conversation and speech routing modules.", mode: "wave",
    capabilities: [
      { title: "Conversation that listens", copy: "Talk, pause and continue without rebuilding the task from scratch." },
      { title: "Language-aware input", copy: "English, Hindi and mixed Hinglish prompts are handled across voice and study workflows." },
      { title: "Visible controls", copy: "Mute, stop and conversation-state controls keep voice behaviour explicit." },
    ],
    workflow: ["Grant microphone permission", "Choose a configured voice provider", "Start a conversation", "Interrupt or stop whenever needed"],
    requirements: ["Microphone permission", "A configured online voice provider for live AI conversation", "Background permission for hands-free sessions where required by Android"],
    limits: ["Wake-word reliability varies by device and battery policy.", "Online AI voice requires network access and provider configuration."]
  },
  {
    slug: "ai-chat", eyebrow: "Intelligence / 02", title: "One conversation. The right working mode.",
    summary: "JARVIS routes chat across configured providers, adds relevant context and exposes tool progress instead of pretending work happened invisibly.",
    proof: "Backed by provider profiles, capability probes, task routing, tool loops and execution ledgers in the app.", mode: "conversation",
    capabilities: [
      { title: "Provider configuration", copy: "Connect supported AI providers and models through encrypted local key storage." },
      { title: "Context-aware work", copy: "Prompt context, memory and attached content can be assembled for the current task." },
      { title: "Real progress", copy: "Long-running work can expose steps, outputs and completion checks." },
    ],
    workflow: ["Configure a provider", "Choose or discover a supported model", "Ask by text, voice or attachment", "Review the answer and tool output"],
    requirements: ["A supported provider and valid credentials", "Internet access for cloud models"],
    limits: ["Capabilities depend on the selected model and provider.", "Provider pricing and rate limits are controlled by each provider."]
  },
  {
    slug: "live-study-board", eyebrow: "Learning / 03", title: "A lesson that unfolds in front of you.",
    summary: "Coding and study questions can open a guided workspace with staged explanations, diagrams, check-up questions and follow-up doubt handling.",
    proof: "Implemented through the Study Board controller, lesson assembler, diagram engine, quiz system and verifier.", mode: "board",
    capabilities: [
      { title: "Step-by-step lessons", copy: "Complex topics are broken into sequenced explanations rather than one dense response." },
      { title: "Purpose-built diagrams", copy: "The board can render mathematical, scientific and conceptual diagrams from structured lesson data." },
      { title: "Answer feedback", copy: "Active quizzes distinguish an answer from a new question or follow-up doubt." },
    ],
    workflow: ["Ask a study or coding question", "Open the generated lesson", "Move through steps and diagrams", "Answer a check-up or ask a doubt"],
    requirements: ["A configured AI provider for generated lessons", "Audio permission only when using spoken playback"],
    limits: ["Generated explanations should be checked for high-stakes academic use.", "Diagram coverage varies by topic."]
  },
  {
    slug: "coding-assistant", eyebrow: "Code / 04", title: "Understand the code, not just the answer.",
    summary: "Explain functions, investigate bugs, generate technically structured examples and learn through the Study Board coding workspace.",
    proof: "Uses code parsing, artifact viewers, coding lessons and agent task execution already present in JARVIS.", mode: "code",
    capabilities: [
      { title: "Readable explanations", copy: "Trace behaviour from inputs to outputs with language-aware formatting." },
      { title: "Debugging workflows", copy: "Work through symptoms, likely causes, checks and corrected code." },
      { title: "Code artifacts", copy: "Generated code opens in a dedicated viewer with line numbers and copying." },
    ],
    workflow: ["Paste or attach code", "Describe the intended behaviour", "Review the diagnosis", "Test the proposed change yourself"],
    requirements: ["A coding-capable configured model", "File access when attaching local source files"],
    limits: ["JARVIS cannot guarantee generated code is secure or production-ready.", "Run tests and review changes before applying them."]
  },
  {
    slug: "file-analysis", eyebrow: "Files / 05", title: "Bring the document into the conversation.",
    summary: "Open supported files, ask focused questions and keep generated artifacts organized for later access.",
    proof: "The app includes artifact storage, opening, download, selection and file-recall systems.", mode: "document",
    capabilities: [
      { title: "Document context", copy: "Use selected document content as context for explanation and transformation." },
      { title: "Image understanding", copy: "Share visual context with a model that supports image input." },
      { title: "Artifact recall", copy: "Find and reopen generated files stored by JARVIS." },
    ],
    workflow: ["Choose a supported file", "Select the relevant analysis task", "Review the response", "Open or download generated artifacts"],
    requirements: ["Android file access", "A model that supports the selected content type"],
    limits: ["Actual formats depend on the selected provider and Android document picker.", "Large files may be truncated or rejected to protect memory."]
  },
  {
    slug: "camera", eyebrow: "Vision / 06", title: "Ask about what is on your screen.",
    summary: "Share camera or screen context with JARVIS, then use grounded visual understanding for supported tasks and navigation.",
    proof: "Implemented through screen capture, UI grounding and visual task orchestration modules.", mode: "vision",
    capabilities: [
      { title: "Screen context", copy: "Capture visible UI only after Android presents its system consent flow." },
      { title: "Grounded targets", copy: "Match visual instructions to interface elements before an action runs." },
      { title: "Camera questions", copy: "Use captured images with vision-capable configured models." },
    ],
    workflow: ["Start a visual task", "Approve Android capture or camera access", "Describe the goal", "Confirm sensitive actions"],
    requirements: ["Camera or MediaProjection consent", "A vision-capable model", "Accessibility permission for supported interaction tasks"],
    limits: ["Visual models can misread small or changing controls.", "Financial, destructive and sensitive actions require extra scrutiny."]
  },
  {
    slug: "offline-mode", eyebrow: "Local / 07", title: "Useful essentials when the network disappears.",
    summary: "JARVIS monitors connectivity and provides local intent handling and downloaded speech resources for selected actions; cloud intelligence still needs the internet.",
    proof: "The current Antigravity branch includes local network-state handling, Vosk model hosting and local task intelligence.", mode: "offline",
    capabilities: [
      { title: "Connectivity awareness", copy: "The interface can distinguish network loss from provider failure." },
      { title: "Local speech assets", copy: "Supported Vosk assets can be hosted and downloaded for local recognition workflows." },
      { title: "Local task routing", copy: "Selected deterministic tasks can be interpreted without a cloud model." },
    ],
    workflow: ["Download supported local assets while online", "Allow storage to complete", "Use supported local commands", "Reconnect for cloud AI tasks"],
    requirements: ["Enough free device storage", "One-time network access to download optional assets"],
    limits: ["This is not a claim of fully offline AI chat.", "Cloud models, web research and connected services remain online-only."]
  },
  {
    slug: "automation", eyebrow: "Action / 08", title: "From request to supported phone action.",
    summary: "JARVIS can route supported Android actions across phone, contacts, typing, maps, WhatsApp, YouTube and selected service workflows with explicit permissions.",
    proof: "The repository contains dedicated automation gates, parsers and executors for each supported integration.", mode: "automation",
    capabilities: [
      { title: "Permission-aware actions", copy: "Android permissions and accessibility access are requested only for workflows that need them." },
      { title: "Task gates", copy: "Sensitive or partner-specific actions pass through capability and confirmation checks." },
      { title: "Visible execution", copy: "Agent progress and action status make multi-step work inspectable." },
    ],
    workflow: ["Describe the intended action", "Review the interpreted task", "Grant the required permission", "Confirm sensitive steps"],
    requirements: ["Accessibility permission for screen interaction", "Relevant app installed and signed in", "Network access for connected services"],
    limits: ["App UI changes can break accessibility-driven flows.", "Availability varies by installed apps, region and Android version."]
  }
];

export const featureBySlug = (slug: string) => features.find((feature) => feature.slug === slug);
