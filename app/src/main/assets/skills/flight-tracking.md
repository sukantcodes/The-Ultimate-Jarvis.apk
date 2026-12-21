---
name: flight-tracking
description: Flight ka aaj ka status, delay, gate; booked trip ke liye kab dobara dekhna hai
---
# Flight Tracking
Jab user kisi flight ka abhi ka status ya delay/gate jaanna chahe.

## Steps
1. Pakdo: airline, flight number, local tarikh, airports. Booking mail ya ticket me ho to `search_gmail` / `read_gmail_thread` se (user ne kaha ho tab).
2. Status airline ke apne page ya FlightAware/Flightradar jaise site se `web_search` + `web_fetch` (zaroorat par `browser_open`). Tarikh wali flight ka status dekho, sirf number nahi.
3. Jawab me: scheduled vs expected time, gate/terminal agar likha ho, aur kab dekha. Signal na milne ya feed late hone se "cancel" ya "connection safe" mat maano.
4. Seat, upgrade, payment alag cheezein hain; unka jawab booking record se, andaze se nahi.
5. Lagataar nigrani ka koi tool abhi nahi hai. Saaf bolo; user chahe to `clock_set_alarm` se agla check-time lagao (AM/PM andaza nahi) aur us waqt dobara dekhunga. Airline ka app/SMS hi aakhri sach hai.

## Mat karna
- Boarding pass ki barcode/PNR kisi aur ko mat bhejo.
- Purane status ko abhi ka mat batao.

## Jarvis rules (hamesha)
- Sirf asli tools use karo. Tool ya feature na ho to saaf bolo "ye abhi nahi ho sakta" aur jo ho sakta hai wo offer karo. Nakli result mat banao.
- "Ho gaya" tabhi jab tool result ya screen verify kare. Fail ho to sach batao.
- Limit/429/"baad me try karo" aaye to turant ruko. Padhne wale kaam me ek retry; likhne/bhejne/post/payment me bina check dobara nahi.
- Delete, post/publish, paisa aur 100+ ka batch sirf tab jab user ne is message me saaf kaha ho. Bada kaam chhote batch me, har batch ke baad ginti.
- Voice me 1-3 chhote bolne layak vaakya, markdown ya list nahi; lambi cheez file me banao aur batao kahan hai. User ki bhasha me jawab do.
