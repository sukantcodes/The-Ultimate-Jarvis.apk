---
name: trip-planning
description: Poori trip ka ek zinda plan: kaise jaana, kahan rukna, kya karna; dates, budget, pace ke hisaab se
---
# Trip Planning
Jab user trip plan karna chahe (ghoomne, family trip, workation).

## Steps
1. Pakdo: maqsad, dates ya lachak, kaun-kaun, budget, pace, kuch na-pasand. Purani pasand `memory_search` se. Bohot kuch missing ho to ek hi sawaal me sab.
2. Ek hi "trip plan" document rakho: `create_document` (md/xlsx), baad me `edit_document` se badlo, naya mat banao. Usme: din-ba-din plan, aana-jaana, rukna, khana, kharch, aur "pakka / pending / sirf idea" ka nishan.
3. Jagah aur sahi doori: `maps_find_nearby`, `maps_navigate`, `web_search`. Ek din me zyada mat thoso; safar ka samay jodo, season, tyohar, band hone ke din dekho.
4. Aana-jaana aur rukna: trip-transport aur hotel-booking skill. Jab tak kisi site/operator ne confirm na kiya ho, kuch "book" mat likho.
5. Kharch ka andaza daalo (kam / aam / zyada) aur kaunse hisse ka daam pakka hai.
6. Aakhir me chhota summary, aur plan file `deliver_file` se. Pasand/aadat `memory_save` me, user kahe tab.

## Mat karna
- Ek bounded kaam (sirf ek hotel ya ek train) ho to poori trip plan mat banao, seedha usi kaam par jao.
- Booking, payment ya ID details Jarvis nahi bharta.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
