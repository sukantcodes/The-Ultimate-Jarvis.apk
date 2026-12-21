---
name: flight-booking
description: Sahi flight dhoondhna aur compare karna (kul daam, layover, baggage); checkout tak, payment user karega
---
# Flight Booking
Jab user flight dhoondhna, compare karna ya book karne ki taiyari chahe.

## Steps
1. Pakdo: kahan se-kahan, tarikh (aur lachak), kitne yatri, cabin, budget, preferred airline, saath ka saamaan. Purani pasand `memory_search`.
2. Search: Google Flights, airline ki site, MakeMyTrip jaise `browser_open` + `web_fetch`/`web_search` se. Ek hi source par mat ruko; do jagah ka daam milao.
3. Compare kul daam se: base + tax + baggage + seat + meal. Layover ki lambai (kam samay me connection risky), airport badalna, red-eye, total safar ka samay. Sasti flight ke chhupe kharch batao.
4. 2-3 options table me (`create_document` ya bolkar): airline, samay, layover, kul daam, refund/change niyam.
5. Yatri ke naam ID/passport ke hisaab se ekdum wahi hone chahiye; user ko ye yaad dilao. Ek yatri ke detail Jarvis khud nahi bharta.
6. Checkout page tak le jao (`browser_open`), phir ruko: "Yahan se aap details bhar kar pay kar dijiye." Confirmation PNR/mail dikhe tab hi "book ho gaya" bolo (`search_gmail` se confirmation mail dekh sakte ho).
7. Booking ke baad status/delay: flight-tracking.

## Mat karna
- ID/passport/card number, OTP kabhi type nahi. Fare "pakka" tabhi jab page par us samay dikhe.
- Visa/health niyam ka andaza nahi; official source dekho.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
- Payment aur aakhri "Place order/Book/Pay" Jarvis nahi karta: checkout tak le jao aur user ko bolo khud pay kare. Card, UPI PIN, OTP, ID number kabhi type mat karo.
