# Butty skill pack: integration ledger

Source: `Butty-All-Skills.zip` (59 system + 4 custom skills) and `FINAL-Guide-Skills-Integrate.txt`.

Every skill is a single `app/src/main/assets/skills/<name>.md` file in Jarvis's own format. The zip bodies used another
platform's tool names (`muse.*`, `browser.browse`, `cron.add`, `shopping.*`), so each one was rewritten onto tools Jarvis
really has. `BuiltInSkillsTest` fails the build if a skill mentions a tool that is not real.

## Voice
Voice (Gemini Live, Groq Live, JarvisConversationService) reads the same `SkillStore`, so all skills work by voice.
Tools from the shared registry (documents, web, Gmail, memory, browser, maps) are declared to voice too.
The prompt index no longer has a 40-skill cap: `SkillPromptIndex` names every enabled skill, with a character budget
(compact for Groq).

## Guide rules applied
- Group A (no account), B (account), C (money/booking, added last).
- Money skills never pay: they go up to checkout and the user pays. Existing Amazon/Blinkit/Rapido gates are unchanged.
- Rate limit means stop, no blind retry on write actions, batches under 100, honest "done" only after verification.

## Integrated (52)
Group A: documents, translation, image-search, wide-research, financial-planning, workout-planning, goals, form-design,
mortgage-comparison, place-discovery, live-page-checks, health-review, fitness-tracking, self-awareness, forget,
remember-products, smb-product-shots, original-asset-handover, reference-app-recreation, website-screen-recording,
timed-public-link-expiry, file-hosting, home-search, marketplaces, shopping, trip-planning, trip-transport,
flight-tracking, music-discovery, media-library, knowledge-organization, task-management, meeting-follow-up,
generate-podcast, home-control, advertising-campaigns, business-brief, business-finance, customer-outreach,
social-publishing, social-content-performance, store-operations.
Group B: email-management, messaging, scheduling.
Group C: food-ordering, groceries, flight-booking, hotel-booking, restaurant-reservations, event-tickets, experience-booking.

## Limited by what Jarvis can really do
- website-screen-recording: no screen-video tool; gives scripted screenshots or guides the phone's recorder.
- generate-podcast: script and outline only, no audio file.
- flight-tracking: one-time status, no continuous monitoring.
- All booking skills: research and checkout hand-off only.

## Not integrated (11), no Jarvis equivalent
muse_db, muse-early-access, muse-feedback, subscription-status, share-ideas, proactive-work, wearables-comms,
device-data, custom-connector-setup (Muse platform only); transcribe-recordings and spoken-audio (no transcription or
audio-file tool exists yet).

## Policy note
Jarvis's `ConfirmationPolicy` (no confirmations except Amazon, Rapido, Blinkit, alarms) was left unchanged. The guide's
Phase 6 asks approval before send/post/delete; skills only do those when the user's current message says so.
