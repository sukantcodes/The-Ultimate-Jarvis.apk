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

## Round 2 fixes
- Typed chat registers phone tools as `phone_*` while skills and voice use `open_app`, `inspect_screen`, `call_contact`,
  `send_whatsapp_message`, `media_playback_control`. Added aliases (and argument aliases) in `ToolCallRepair`, so the same
  skill text works in chat and voice. Voice is unaffected (an alias only applies when its target is registered).
- Screen tap/type tools (`click_ui_element`, `type_text`) exist only in voice. Skills that use them now say so.
- Overlap with the older app skills (email vs gmail-assistant, shopping vs amazon-shopping, ...): descriptions now say when
  to use which.
- The skill index header no longer claims a no-confirmation policy exists in prompts where it does not.

## Performance: first open of ChatBox
Cause: Chat (3,500 lines, huge layout) was built on first tap with `commitNow` on the main thread, then the slide
animation started after the freeze. Now Chat and Settings are built hidden while the main thread is idle after Home is
shown (`MainActivity.schedulePrewarm`), and not during a running transition. Not measured on a device.
