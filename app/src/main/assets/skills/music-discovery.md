---
name: music-discovery
description: Naya gaana dhoondhna, recommend, playlist idea. Chalte gaane ka control ya DJ mode ho to music-dj
---
# Music Discovery
Jab user kisi gaane ko chalwana, kuch naya sunna ya mood/activity ka playlist chahe. (Seedha DJ-style control: music-dj.)

## Steps
1. Exact gaana ho to title + artist se `search_and_play_youtube` (chalana) ya `search_youtube` (list dikhana). Original, cover, live, remix, karaoke alag hain; user ne jo manga wahi.
2. Gaana na mile to saaf bolo aur ek clearly-labelled alternative do; cover ko original mat bata do.
3. Recommend karna ho to user ke example/mood/activity se 2-3 dishaon me chuno. Jaane-pehchane aur thode alag gaane milao, har ek ke baare me ek line (kaun sa track aur kyun).
4. Playlist: `create_document` (md) me order se list do (workout badhta hua, dinner ek sa). Spotify/YouTube Music app me banana ho to `open_app` + user ki marzi se `inspect_screen`/`click_ui_element`; seedha playlist API nahi hai, ye saaf bolo.
5. Chalane ke baad `media_playback_control` (pause/next/volume).

## Mat karna
- Pirated/illegal download links nahi.
- Gaane ke lyrics poore mat likho; sirf discuss karo.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
- Screen par tap/type (`click_ui_element`, `type_text`) sirf voice mode me chalta hai. Chat me sirf `open_app` aur `inspect_screen` se kholna-padhna ho sakta hai; baaki steps user ko batao ya voice me karwane ko kaho.
