---
name: hotel-booking
description: Hotel/stay compare karna: poore stay ka kul daam, location, room, cancellation; checkout tak, payment user ka
---
# Hotel Booking
Jab user hotel, homestay ya rental dhoondhna/compare karna chahe.

## Steps
1. Pakdo: shehar/ilaaka, check-in/out, kitne log, budget, zaroori suvidhayein (AC, parking, breakfast), purpose. Purani pasand `memory_search`.
2. Dhundo: OTA (MakeMyTrip, Booking, Agoda) aur hotel ki apni site `web_search` + `web_fetch`/`browser_open`. Wahi room/tarikh par daam milao.
3. Compare poore stay ke kul daam se (tax aur fees ke saath), cancellation (free kab tak), room type, bed, location (office/station se doori `maps_navigate`/`maps_find_nearby`), haal ke reviews (sirf score nahi; baar-baar kya shikayat). Pay-at-hotel vs abhi pay alag likho.
4. 2-3 options: link, kul daam, kyun, kya risk. Hotel ki apni site par aksar sasta ya behtar shart milti hai; check karo.
5. Mehman ke naam aur ID user ke hisaab se. Jarvis personal details/ID nahi bharta.
6. Checkout tak le jao aur ruko: "yahan se aap pay kar dijiye." Confirmation mail/page dikhe tab hi "book ho gaya".

## Mat karna
- "Sabse sasta" tab tak nahi jab tak sabhi charges na ginte hon.
- Card/UPI/OTP kabhi nahi.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
- Payment aur aakhri "Place order/Book/Pay" Jarvis nahi karta: checkout tak le jao aur user ko bolo khud pay kare. Card, UPI PIN, OTP, ID number kabhi type mat karo.
