export const site = {
  name: "JARVIS",
  developer: "Sukant Codes",
  description: "A voice-first Android AI assistant for conversation, learning, creation and supported phone actions.",
  github: "https://github.com/sukantcodes/The-Ultimate-Jarvis.apk",
  releases: "https://github.com/sukantcodes/The-Ultimate-Jarvis.apk/releases",
  issues: "https://github.com/sukantcodes/The-Ultimate-Jarvis.apk/issues",
  minAndroid: "Android 8.0+",
} as const;

export const primaryNav = [
  { href: "/features", label: "Features" },
  { href: "/how-it-works", label: "How it works" },
  { href: "/installation", label: "Install" },
  { href: "/releases", label: "Releases" },
  { href: "/support", label: "Support" },
] as const;

export const featureNav = [
  ["Voice assistant", "/features/voice-assistant"],
  ["AI chat", "/features/ai-chat"],
  ["Live Study Board", "/features/live-study-board"],
  ["Coding assistant", "/features/coding-assistant"],
  ["File analysis", "/features/file-analysis"],
  ["Camera and screen", "/features/camera"],
  ["Offline mode", "/features/offline-mode"],
  ["Automation", "/features/automation"],
] as const;
