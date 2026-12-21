---
name: experience-booking
description: Ghoomne ki jagah par tours, classes, activities dhoondhna aur compare karna; checkout tak, payment user ka
---
# Experience Booking
Jab user kisi jagah par karne layak cheez (tour, day trip, adventure, workshop, attraction ticket) dhoondhe.

## Steps
1. Jagah aur kya karna pasand hai pakdo. Dates ya log na hon to pehle search, phir poochho.
2. Dhundo: official tourism site, Klook, Viator, GetYourGuide, ya jagah ka apna operator `web_search` + `web_fetch`.
3. Zyada se zyada 4 best chuno: rating aur reviews ki sankhya, daam (kya shamil), kitni der, free cancellation, meeting point, kya saath lana. Sasti nahi, sahi.
4. Har ek ka link aur ek line me kyun. Daam wo jo page par dikha; final daam checkout me alag ho sakta hai.
5. Dates, log, kul daam aur refund niyam checkout par dikhao aur ruko: "aap yahan se pay kar dijiye." Confirmation mail/page par hi "book ho gaya".
6. Plan me jodna ho to trip-planning ka document `edit_document` se.

## Mat karna
- Safety (adventure/water) ki shart chhupana nahi; page par jo likha ho, batao.
- Card/UPI/OTP ya ID kabhi nahi.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
- Payment aur aakhri "Place order/Book/Pay" Jarvis nahi karta: checkout tak le jao aur user ko bolo khud pay kare. Card, UPI PIN, OTP, ID number kabhi type mat karo.
