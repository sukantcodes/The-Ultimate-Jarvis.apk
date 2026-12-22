---
name: media-library
description: Phone ki photo/video dhoondhna (date, jagah, naam). Google Photos app ka kaam ho to google-photos-organizer
---
# Photo Library
Jab user apni purani photo/video dhoondhna chahe ya photo se jude kaam ho. (Organize/cleanup: google-photos-organizer.)

## Steps
1. Sawal samjho: kaunsi tarikh, jagah, kaun/kya, kis app ki. `uf_search_files` (folder Pictures/DCIM, date range, extension, naam) se dhoondho.
2. Naam ya date se na mile to `open_app` Google Photos + `inspect_screen` se search karne ka raasta (sirf dekhna), user ne kaha ho tab.
3. Shortlist 3-5 batao (naam, tarikh, folder). User ko dikhane ke liye `deliver_file`.
4. Duplicate/jagah-ghere wali files ke liye `uf_find_duplicates`, `uf_storage_analysis`. Hatane se pehle list dikhao aur user ke saaf "haan" ke baad hi `uf_apply_organize`.
5. Edit ke liye `edit_image`; original ko mat badlo, copy me.

## Privacy
- Photo, location ya log ki pehchaan ka andaza mat lagao. Photo kisi ko bhejni ho to user ne jise kaha usi ko.
- Selfie/private photos `memory_save` me ya online mat daalo.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
