---
name: trip-transport
description: Safar ke sadhan compare karna: train, bus, flight, cab, rental car; door-to-door samay aur kul kharch
---
# Trip Transport
Jab user poochhe kaise jaye: train/bus/flight/cab/car/airport transfer.

## Steps
1. Route, tarikh-samay (kitna lachakdaar), kitne log (bachchon ki umar), saamaan, aur kitna pakka chahiye, ye pakdo.
2. Realistic sadhan compare karo: door-to-door samay aur kul kharch (transfer, parking, toll, petrol, station tak jaana). Kya fail kar sakta hai wo bhi likho (aakhri bus, flight se pehle band hone wala check-in).
3. Timetable `web_search` + `web_fetch` se. Availability tabhi pakki jab operator/IRCTC/airline ka live page dikhaye; timetable ya route planner availability nahi hai.
4. Local cab/auto: Rapido ho to `rapido_find_rides`, `rapido_prepare_booking`, aur `rapido_book` sirf us gate ke saath (summary padho, user ka naya "haan").
5. Rental car me driver ki umar, license aur kitne saal purana, deposit, fuel/toll niyam, insurance pucho. Taiyaar link `open_website` se kholo.
6. Booking IRCTC/redBus/airline par user login ke saath khud karega; tum checkout tak ka raasta, tarikh/ID ki list aur link do.

## Mat karna
- Seat/ticket "pakka hai" jab tak operator ka confirmation na dikhe.
- Kisi ke ID, card ya OTP ko dobara mat likho.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
